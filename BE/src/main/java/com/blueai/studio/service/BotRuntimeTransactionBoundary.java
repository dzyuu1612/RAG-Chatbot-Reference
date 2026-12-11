package com.blueai.studio.service;

import com.blueai.auth.exception.ApiException;
import com.blueai.studio.config.WidgetProtectionProperties;
import com.blueai.studio.dto.BotStudioDtos.RuntimeFeedbackResponse;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageResponse;
import com.blueai.studio.model.Bot;
import com.blueai.studio.model.BotRelease;
import com.blueai.studio.model.BotSession;
import com.blueai.studio.model.BotTurn;
import com.blueai.studio.repository.BotReleaseRepository;
import com.blueai.studio.repository.BotSessionRepository;
import com.blueai.studio.repository.BotTurnRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.resource.jdbc.spi.PhysicalConnectionHandlingMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Separates short read/write DB transactions from non-transactional LLM/RAG HTTP I/O
 * in {@link BotRuntimeService} so Hikari connections are never held across outbound calls.
 */
@Service
public class BotRuntimeTransactionBoundary {

    private final BotSessionRepository sessionRepository;
    private final BotReleaseRepository releaseRepository;
    private final BotTurnRepository turnRepository;
    private final WidgetProtectionProperties protectionProperties;
    private final WidgetProtectionMetrics protectionMetrics;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate readTransactionTemplate;
    private final TransactionTemplate writeTransactionTemplate;
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    public BotRuntimeTransactionBoundary(
            BotSessionRepository sessionRepository, BotReleaseRepository releaseRepository,
            BotTurnRepository turnRepository, WidgetProtectionProperties protectionProperties,
            WidgetProtectionMetrics protectionMetrics, ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager) {
        this.sessionRepository = sessionRepository;
        this.releaseRepository = releaseRepository;
        this.turnRepository = turnRepository;
        this.protectionProperties = protectionProperties;
        this.protectionMetrics = protectionMetrics;
        this.objectMapper = objectMapper;
        if (transactionManager == null) {
            this.readTransactionTemplate = null;
            this.writeTransactionTemplate = null;
            return;
        }
        TransactionTemplate readTx = new TransactionTemplate(transactionManager);
        readTx.setReadOnly(true);
        this.readTransactionTemplate = readTx;
        this.writeTransactionTemplate = new TransactionTemplate(transactionManager);
        if (transactionManager instanceof JpaTransactionManager jpaTx) {
            this.entityManagerFactory = jpaTx.getEntityManagerFactory();
        }
    }

    @Autowired(required = false)
    public void setEntityManagerFactory(EntityManagerFactory entityManagerFactory) {
        this.entityManagerFactory = entityManagerFactory;
    }

    PreLockCheck loadPreLockContext(String sessionId, String accessToken, String requestId, String digest) {
        return inReadTransaction(() -> {
            BotSession session = requireActiveSession(sessionId, accessToken);
            RuntimeMessageResponse replay = checkExistingTurnReplay(
                    sessionId, requestId, digest, "requestId has already been used with different content.");
            if (replay != null) return new PreLockCheck(replay, null, 0L);
            return new PreLockCheck(
                    null, WidgetRuntimeSupport.readWidgetState(objectMapper, session.getStateJson()), session.getTurnCount());
        });
    }

    RuntimeMessageResponse checkRaceReplay(String sessionId, String requestId, String digest) {
        return inReadTransaction(() -> checkExistingTurnReplay(
                sessionId, requestId, digest, "requestId đã được dùng với một nội dung khác."));
    }

    void persistDuplicateReplayTurn(String sessionId, String requestId, String digest, String replayedJson) {
        inWriteTransaction(() -> {
            turnRepository.saveAndFlush(new BotTurn(requireExistingSession(sessionId), requestId, digest, replayedJson));
            return null;
        });
    }

    RuntimeMessageResponse findCompletedReplayOnLockTimeout(String sessionId, String requestId, String digest) {
        return inReadTransaction(() -> {
            BotTurn completedTurn = turnRepository.findBySession_IdAndRequestId(sessionId, requestId).orElse(null);
            if (completedTurn != null && MessageDigest.isEqual(
                    completedTurn.getRequestDigest().getBytes(StandardCharsets.US_ASCII),
                    digest.getBytes(StandardCharsets.US_ASCII))) {
                protectionMetrics.record(WidgetProtectionMetrics.Event.IDEMPOTENCY_REPLAY, WidgetProtectionMetrics.Scope.MESSAGE);
                return readJson(completedTurn.getResponseJson(), RuntimeMessageResponse.class);
            }
            return null;
        });
    }

    Phase1Context loadPhase1Context(String sessionId, String requestId, String digest) {
        return inReadTransaction(() -> {
            RuntimeMessageResponse lockedReplay = checkExistingTurnReplay(
                    sessionId, requestId, digest, "requestId has already been used with different content.");
            if (lockedReplay != null) return new Phase1Context(lockedReplay, null, null, 0L, null, null, null);
            BotSession managedSession = requireSessionWithinTurnLimit(sessionId);
            BotRelease release = requireRelease(managedSession.getBot(), managedSession.getReleaseId());
            BotSnapshot snapshot = readJson(release.getConfigurationSnapshot(), BotSnapshot.class);
            BotRuntimeService.WidgetState state = WidgetRuntimeSupport.readWidgetState(objectMapper, managedSession.getStateJson());
            return new Phase1Context(null, managedSession.getId(), release.getId(), release.getRevision(),
                    snapshot, state, resolveOwnerId(snapshot, managedSession));
        });
    }

    TurnOutcome commitTurn(String sessionId, String requestId, String digest, String responseJson,
            RuntimeMessageResponse computedResponse, String updatedStateJson) {
        return inWriteTransaction(() -> {
            RuntimeMessageResponse lockedReplay = checkExistingTurnReplay(
                    sessionId, requestId, digest, "requestId has already been used with different content.");
            if (lockedReplay != null) return new TurnOutcome(lockedReplay, null, false);
            BotSession managedSession = requireSessionWithinTurnLimit(sessionId);
            managedSession.updateState(updatedStateJson);
            managedSession.incrementTurnCount();
            sessionRepository.saveAndFlush(managedSession);
            turnRepository.saveAndFlush(new BotTurn(managedSession, requestId, digest, responseJson));
            return new TurnOutcome(computedResponse, responseJson, true);
        });
    }

    void verifyFeedbackPrecheck(String sessionId, String accessToken, String requestId) {
        inReadTransaction(() -> {
            requireActiveSession(sessionId, accessToken);
            turnRepository.findBySession_IdAndRequestId(sessionId, requestId).orElseThrow(() ->
                    new ApiException(HttpStatus.NOT_FOUND, "TURN_NOT_FOUND", "Không tìm thấy lượt hội thoại."));
            return null;
        });
    }

    RuntimeFeedbackResponse commitFeedback(String sessionId, String requestId, String normalizedRating) {
        return inWriteTransaction(() -> {
            BotSession managedSession = requireExistingSession(sessionId);
            BotRuntimeService.WidgetState current =
                    WidgetRuntimeSupport.readWidgetState(objectMapper, managedSession.getStateJson());
            Map<String, String> updatedFeedback = new LinkedHashMap<>(current.feedback());
            if (normalizedRating == null) updatedFeedback.remove(requestId);
            else updatedFeedback.put(requestId, normalizedRating);
            managedSession.updateState(writeJson(new BotRuntimeService.WidgetState(
                    current.dialogContext(), current.history(), updatedFeedback, current.userMessages())));
            sessionRepository.saveAndFlush(managedSession);
            return new RuntimeFeedbackResponse(managedSession.getId(), requestId, normalizedRating);
        });
    }

    <T> T withKbReadSessionIfNeeded(BotSnapshot snapshot, Supplier<T> action) {
        if (snapshot == null || snapshot.publicDocumentIds().isEmpty()
                || entityManagerFactory == null || TransactionSynchronizationManager.hasResource(entityManagerFactory)) {
            return action.get();
        }
        EntityManager em = entityManagerFactory.unwrap(SessionFactory.class).withOptions()
                .connectionHandlingMode(PhysicalConnectionHandlingMode.DELAYED_ACQUISITION_AND_RELEASE_AFTER_STATEMENT)
                .openSession();
        TransactionSynchronizationManager.bindResource(entityManagerFactory, new EntityManagerHolder(em));
        try { return action.get(); } finally {
            TransactionSynchronizationManager.unbindResourceIfPossible(entityManagerFactory);
            EntityManagerFactoryUtils.closeEntityManager(em);
        }
    }

    BotRelease requireRelease(Bot bot, String releaseId) {
        return releaseRepository.findByIdAndBot_Id(releaseId, bot.getId()).orElseThrow(() ->
                new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "RELEASE_UNAVAILABLE", "Bản phát hành chatbot không khả dụng."));
    }

    String writeJson(Object value) {
        try { return objectMapper.writeValueAsString(value); } catch (JsonProcessingException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "RUNTIME_SERIALIZATION_FAILED", "Không thể lưu trạng thái chatbot.");
        }
    }

    <T> T readJson(String value, Class<T> type) {
        try { return objectMapper.readValue(value, type); } catch (JsonProcessingException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "RUNTIME_CONFIGURATION_INVALID", "Cấu hình chatbot đã lưu không hợp lệ.");
        }
    }

    private BotSession requireExistingSession(String sessionId) {
        return sessionRepository.findById(sessionId).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "Không tìm thấy phiên chatbot."));
    }

    private BotSession requireNonExpiredSession(String sessionId) {
        BotSession session = requireExistingSession(sessionId);
        if (session.getExpiresAt().isBefore(Instant.now())) {
            throw new ApiException(HttpStatus.GONE, "SESSION_EXPIRED", "Phiên chatbot đã hết hạn. Hãy bắt đầu phiên mới.");
        }
        return session;
    }

    private BotSession requireActiveSession(String sessionId, String accessToken) {
        BotSession session = requireNonExpiredSession(sessionId);
        if (accessToken == null || accessToken.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "WIDGET_TOKEN_REQUIRED", "Thiếu widget session token.");
        }
        byte[] expected = session.getAccessTokenHash().getBytes(StandardCharsets.US_ASCII);
        byte[] actual = WidgetRuntimeSupport.sha256Hex(accessToken).getBytes(StandardCharsets.US_ASCII);
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "WIDGET_TOKEN_INVALID", "Widget session token không hợp lệ.");
        }
        return session;
    }

    private BotSession requireSessionWithinTurnLimit(String sessionId) {
        BotSession managedSession = requireNonExpiredSession(sessionId);
        if (managedSession.getTurnCount() >= protectionProperties.getMaxMessagesPerSession()) {
            protectionMetrics.record(WidgetProtectionMetrics.Event.SESSION_TURN_LIMIT, WidgetProtectionMetrics.Scope.MESSAGE);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "SESSION_TURN_LIMIT",
                    "Phiên chatbot đã đạt giới hạn lượt hội thoại. Hãy bắt đầu phiên mới.");
        }
        return managedSession;
    }

    private RuntimeMessageResponse checkExistingTurnReplay(
            String sessionId, String requestId, String digest, String conflictMessage) {
        BotTurn existingTurn = turnRepository.findBySession_IdAndRequestId(sessionId, requestId).orElse(null);
        if (existingTurn == null) return null;
        if (!MessageDigest.isEqual(
                existingTurn.getRequestDigest().getBytes(StandardCharsets.US_ASCII),
                digest.getBytes(StandardCharsets.US_ASCII))) {
            protectionMetrics.record(WidgetProtectionMetrics.Event.IDEMPOTENCY_CONFLICT, WidgetProtectionMetrics.Scope.MESSAGE);
            throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", conflictMessage);
        }
        protectionMetrics.record(WidgetProtectionMetrics.Event.IDEMPOTENCY_REPLAY, WidgetProtectionMetrics.Scope.MESSAGE);
        return readJson(existingTurn.getResponseJson(), RuntimeMessageResponse.class);
    }

    private static String resolveOwnerId(BotSnapshot snapshot, BotSession managedSession) {
        if (snapshot.ownerId() != null && !snapshot.ownerId().isBlank()) return snapshot.ownerId();
        return managedSession.getBot() != null && managedSession.getBot().getOwner() != null
                ? managedSession.getBot().getOwner().getId()
                : null;
    }

    private <T> T inReadTransaction(Supplier<T> action) {
        return readTransactionTemplate == null ? action.get() : readTransactionTemplate.execute(status -> action.get());
    }

    private <T> T inWriteTransaction(Supplier<T> action) {
        return writeTransactionTemplate == null ? action.get() : writeTransactionTemplate.execute(status -> action.get());
    }

    record PreLockCheck(RuntimeMessageResponse replayedResponse, BotRuntimeService.WidgetState state, long turnCount) { }

    record Phase1Context(RuntimeMessageResponse replayedResponse, String sessionId, String releaseId,
            long releaseRevision, BotSnapshot snapshot, BotRuntimeService.WidgetState state, String ownerId) { }

    record TurnOutcome(RuntimeMessageResponse response, String responseJson, boolean recordContext) { }
}
