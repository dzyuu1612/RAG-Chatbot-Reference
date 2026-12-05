package com.blueai.service.studio;

import com.blueai.config.auth.ApiException;
import com.blueai.model.quota.AiUsageActor;
import com.blueai.service.hubcore.HubCoreRuntimeContextService;
import com.blueai.service.product.ProductAdvisor;
import com.blueai.service.product.ProductCatalogToolAgent;
import com.blueai.model.product.ProductConversationState;
import com.blueai.service.rag.chat.GroundedReplyComposer;
import com.blueai.service.rag.chat.RagChatService;
import com.blueai.service.rag.chat.RagChatService.WidgetCoreReply;
import com.blueai.model.rag.chat.LlmChatMessage;
import com.blueai.service.rag.chat.ReplyLanguagePolicy;
import com.blueai.service.rag.chat.BilingualReplyService;
import com.blueai.config.studio.WidgetProtectionProperties;
import com.blueai.view.studio.BotStudioDtos.CreateWidgetSessionResponse;
import com.blueai.view.studio.BotStudioDtos.PreviewContext;
import com.blueai.view.studio.BotStudioDtos.PublicRuntimeOutput;
import com.blueai.view.studio.BotStudioDtos.RuntimeMessageRequest;
import com.blueai.view.studio.BotStudioDtos.RuntimeMessageResponse;
import com.blueai.view.studio.BotStudioDtos.RuntimeResponse;
import com.blueai.model.studio.Bot;
import com.blueai.model.studio.BotRelease;
import com.blueai.model.studio.BotSession;
import com.blueai.model.studio.BotStatus;
import com.blueai.model.studio.BotTurn;
import com.blueai.repository.studio.BotReleaseRepository;
import com.blueai.repository.studio.BotRepository;
import com.blueai.repository.studio.BotSessionRepository;
import com.blueai.repository.studio.BotTurnRepository;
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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.function.Supplier;
import com.blueai.model.studio.BotSnapshot;

@Service
public class BotRuntimeService {

    private final BotRepository botRepository;
    private final BotReleaseRepository releaseRepository;
    private final BotSessionRepository sessionRepository;
    private final BotTurnRepository turnRepository;
    private final DialogRuntimeService dialogRuntimeService;
    private final WidgetRateLimiter rateLimiter;
    private final WidgetConversationContextStore contextStore;
    private final WidgetSessionRequestCoordinator requestCoordinator;
    private final WidgetProtectionProperties protectionProperties;
    private final WidgetProtectionMetrics protectionMetrics;
    private final ObjectMapper objectMapper;
    private final RagChatService ragChatService;
    private final BilingualReplyService bilingualReplies;
    private final TransactionTemplate readTransactionTemplate;
    private final TransactionTemplate writeTransactionTemplate;
    private EntityManagerFactory entityManagerFactory;
    private HubCoreRuntimeContextService hubCoreRuntimeContextService;
    private WidgetOriginValidator widgetOriginValidator;

    @Autowired(required = false)
    public void setEntityManagerFactory(EntityManagerFactory entityManagerFactory) {
        this.entityManagerFactory = entityManagerFactory;
    }

    @Autowired(required = false)
    public void setHubCoreRuntimeContextService(HubCoreRuntimeContextService hubCoreRuntimeContextService) {
        this.hubCoreRuntimeContextService = hubCoreRuntimeContextService;
    }

    @Autowired(required = false)
    public void setWidgetOriginValidator(WidgetOriginValidator widgetOriginValidator) {
        this.widgetOriginValidator = widgetOriginValidator;
    }

    public BotRuntimeService(
            BotRepository botRepository,
            BotReleaseRepository releaseRepository,
            BotSessionRepository sessionRepository,
            BotTurnRepository turnRepository,
            DialogRuntimeService dialogRuntimeService,
            WidgetRateLimiter rateLimiter,
            WidgetConversationContextStore contextStore,
            WidgetSessionRequestCoordinator requestCoordinator,
            WidgetProtectionProperties protectionProperties,
            WidgetProtectionMetrics protectionMetrics,
            ObjectMapper objectMapper,
            RagChatService ragChatService,
            BilingualReplyService bilingualReplies
    ) {
        this(
                botRepository,
                releaseRepository,
                sessionRepository,
                turnRepository,
                dialogRuntimeService,
                rateLimiter,
                contextStore,
                requestCoordinator,
                protectionProperties,
                protectionMetrics,
                objectMapper,
                ragChatService,
                bilingualReplies,
                null
        );
    }

    @Autowired
    public BotRuntimeService(
            BotRepository botRepository,
            BotReleaseRepository releaseRepository,
            BotSessionRepository sessionRepository,
            BotTurnRepository turnRepository,
            DialogRuntimeService dialogRuntimeService,
            WidgetRateLimiter rateLimiter,
            WidgetConversationContextStore contextStore,
            WidgetSessionRequestCoordinator requestCoordinator,
            WidgetProtectionProperties protectionProperties,
            WidgetProtectionMetrics protectionMetrics,
            ObjectMapper objectMapper,
            RagChatService ragChatService,
            BilingualReplyService bilingualReplies,
            PlatformTransactionManager transactionManager
    ) {
        this.botRepository = botRepository;
        this.releaseRepository = releaseRepository;
        this.sessionRepository = sessionRepository;
        this.turnRepository = turnRepository;
        this.dialogRuntimeService = dialogRuntimeService;
        this.rateLimiter = rateLimiter;
        this.contextStore = contextStore;
        this.requestCoordinator = requestCoordinator;
        this.protectionProperties = protectionProperties;
        this.protectionMetrics = protectionMetrics;
        this.objectMapper = objectMapper;
        this.ragChatService = ragChatService;
        this.bilingualReplies = bilingualReplies;
        if (transactionManager == null) {
            this.readTransactionTemplate = null;
            this.writeTransactionTemplate = null;
        } else {
            TransactionTemplate readTx = new TransactionTemplate(transactionManager);
            readTx.setReadOnly(true);
            this.readTransactionTemplate = readTx;
            this.writeTransactionTemplate = new TransactionTemplate(transactionManager);
            if (transactionManager instanceof JpaTransactionManager jpaTx) {
                this.entityManagerFactory = jpaTx.getEntityManagerFactory();
            }
        }
    }

    @Transactional
    public CreateWidgetSessionResponse createSession(String publicKey, String clientAddress) {
        return createSession(publicKey, clientAddress, null);
    }

    @Transactional
    public CreateWidgetSessionResponse createSession(String publicKey, String clientAddress, String origin) {
        return createSessionInternal(publicKey, clientAddress, origin, true);
    }

    @Transactional
    public CreateWidgetSessionResponse createIntegrationSession(String publicKey) {
        return createSessionInternal(publicKey, "integration", null, false);
    }

    private CreateWidgetSessionResponse createSessionInternal(
            String publicKey,
            String clientAddress,
            String origin,
            boolean widget
    ) {
        if (widget) rateLimiter.check(
                "session:" + rateLimiter.clientKey(clientAddress),
                protectionProperties.getMaxSessionCreationsPerWindow(),
                protectionProperties.getRateLimitWindow(),
                "Quá nhiều phiên widget được tạo từ địa chỉ này. Hãy thử lại sau."
        );
        Bot bot = botRepository.findByPublicKey(publicKey)
                .filter(item -> item.getStatus() == BotStatus.PUBLISHED && item.getPublishedReleaseId() != null)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "BOT_UNAVAILABLE", "Chatbot chưa được xuất bản."));
        BotRelease release = requireRelease(bot, bot.getPublishedReleaseId());
        BotSnapshot snapshot = readJson(release.getConfigurationSnapshot(), BotSnapshot.class);
        if (widget && widgetOriginValidator != null) {
            widgetOriginValidator.verifyWidgetOrigin(
                    snapshot.allowedOrigins(),
                    origin,
                    WidgetProtectionMetrics.Scope.SESSION_CREATION
            );
        }
        String accessToken = UUID.randomUUID() + "." + UUID.randomUUID();
        Instant expiresAt = Instant.now().plus(protectionProperties.getSessionTtl());
        RuntimeResponse welcome = dialogRuntimeService.welcome(snapshot);
        BotSession session = sessionRepository.saveAndFlush(new BotSession(
                bot,
                release.getId(),
                sha256(accessToken),
                writeJson(welcome.context()),
                expiresAt
        ));
        return new CreateWidgetSessionResponse(
                session.getId(),
                accessToken,
                release.getId(),
                release.getRevision(),
                PublicRuntimeOutput.from(welcome),
                expiresAt
        );
    }

    public RuntimeMessageResponse message(
            String sessionId,
            String accessToken,
            RuntimeMessageRequest request,
            String clientAddress
    ) {
        return message(sessionId, accessToken, request, clientAddress, null);
    }

    public RuntimeMessageResponse message(
            String sessionId,
            String accessToken,
            RuntimeMessageRequest request,
            String clientAddress,
            String origin
    ) {
        return messageInternal(sessionId, accessToken, request, clientAddress, origin, true);
    }

    public RuntimeMessageResponse integrationMessage(String sessionId, String accessToken, RuntimeMessageRequest request) {
        return messageInternal(sessionId, accessToken, request, "integration", null, false);
    }

    private RuntimeMessageResponse messageInternal(String sessionId, String accessToken,
            RuntimeMessageRequest request, String clientAddress, String origin, boolean widget) {
        String trimmedMessage = request.message().trim();
        String digest = sha256(trimmedMessage);

        PreLockCheck preLock = inReadTransaction(() -> {
            BotSession session = sessionRepository.findById(sessionId)
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "Không tìm thấy phiên chatbot."));
            requireValidToken(session, accessToken);
            if (session.getExpiresAt().isBefore(Instant.now())) {
                throw new ApiException(HttpStatus.GONE, "SESSION_EXPIRED", "Phiên chatbot đã hết hạn. Hãy bắt đầu phiên mới.");
            }
            Bot bot = session.getBot();
            BotRelease release = bot == null ? null : requireRelease(bot, session.getReleaseId());
            BotSnapshot snapshot = release == null ? null : readJson(release.getConfigurationSnapshot(), BotSnapshot.class);
            if (widget && widgetOriginValidator != null) {
                widgetOriginValidator.verifyWidgetOrigin(
                        snapshot == null ? null : snapshot.allowedOrigins(),
                        origin,
                        WidgetProtectionMetrics.Scope.MESSAGE
                );
            }
            // A network retry must not consume a new rate-limit token or invoke the
            // LLM again. requestId is the widget's idempotency key.
            RuntimeMessageResponse replay = checkExistingTurnReplay(
                    sessionId, request.requestId(), digest, "requestId has already been used with different content.");
            if (replay != null) {
                return new PreLockCheck(replay, null, 0L, null, null);
            }
            String botId = (snapshot != null && snapshot.botId() != null && !snapshot.botId().isBlank())
                    ? snapshot.botId()
                    : (bot == null ? null : bot.getId());
            return new PreLockCheck(null, readWidgetState(session.getStateJson()), session.getTurnCount(), botId, snapshot);
        });
        if (preLock.replayedResponse() != null) {
            return preLock.replayedResponse();
        }

        WidgetState currentState = preLock.state();
        BilingualReplyService.bindLanguage(ReplyLanguagePolicy.resolve(trimmedMessage,
                currentState.dialogContext() == null ? null : currentState.dialogContext().languageState(), currentState.history()));

        if (widget) rateLimiter.check(
                "message-client:" + rateLimiter.clientKey(clientAddress),
                protectionProperties.getMaxMessagesPerWindowPerClient(),
                protectionProperties.getRateLimitWindow(),
                "Quá nhiều tin nhắn widget từ địa chỉ này. Hãy thử lại sau."
        );
        if (widget) rateLimiter.check(
                "message-session:" + sessionId,
                protectionProperties.getMaxMessagesPerWindowPerSession(),
                protectionProperties.getRateLimitWindow(),
                "Phiên chatbot đang gửi tin nhắn quá nhanh. Hãy thử lại sau."
        );

        // Catch a request that completed in another instance between the first
        // idempotency lookup and the shared rate-limit check.
        RuntimeMessageResponse raceReplay = inReadTransaction(() -> checkExistingTurnReplay(
                sessionId, request.requestId(), digest, "requestId đã được dùng với một nội dung khác."));
        if (raceReplay != null) {
            return raceReplay;
        }
        if (widget && preLock.botId() != null && !preLock.botId().isBlank()) {
            BotSnapshot preSnapshot = preLock.snapshot();
            int effectiveBotRpm = (preSnapshot != null && preSnapshot.widgetRpm() != null && preSnapshot.widgetRpm() >= 1)
                    ? preSnapshot.widgetRpm()
                    : protectionProperties.getMaxMessagesPerMinutePerBot();
            int effectiveBotRpd = (preSnapshot != null && preSnapshot.widgetRpd() != null && preSnapshot.widgetRpd() >= 1)
                    ? preSnapshot.widgetRpd()
                    : protectionProperties.getMaxMessagesPerDayPerBot();
            rateLimiter.check(
                    "message-bot-rpm:" + preLock.botId(),
                    effectiveBotRpm,
                    Duration.ofMinutes(1),
                    "Chatbot này đang nhận quá nhiều tin nhắn. Hãy thử lại sau."
            );
            rateLimiter.check(
                    "message-bot-rpd:" + preLock.botId(),
                    effectiveBotRpd,
                    Duration.ofDays(1),
                    "Chatbot này đã đạt giới hạn tin nhắn trong ngày. Hãy thử lại sau."
            );
        }
        if (widget) {
            WidgetConversationContextStore.DuplicateResult duplicate = contextStore.recordDuplicateAttempt(sessionId, digest);
            if (duplicate.isDuplicate()) {
                if (duplicate.repeatCount() > protectionProperties.getDuplicateReplayLimit()) {
                    protectionMetrics.record(
                            WidgetProtectionMetrics.Event.DUPLICATE_BLOCKED,
                            WidgetProtectionMetrics.Scope.MESSAGE
                    );
                    throw new ApiException(
                            HttpStatus.TOO_MANY_REQUESTS,
                            "WIDGET_DUPLICATE_MESSAGE",
                            "The same message was submitted repeatedly. Please wait or rephrase your question.",
                            protectionProperties.getDuplicateWindow().toSeconds()
                    );
                }
                RuntimeMessageResponse replayed = replayResponse(
                        request.requestId(),
                        readJson(duplicate.responseJson(), RuntimeMessageResponse.class)
                );
                protectionMetrics.record(
                        WidgetProtectionMetrics.Event.DUPLICATE_REPLAY,
                        WidgetProtectionMetrics.Scope.MESSAGE
                );
                // Persist the fresh requestId too. Redis is deliberately ephemeral;
                // this keeps an uncertain network retry idempotent after its cache
                // entry has expired without treating the replay as a new AI turn.
                String replayedJson = writeJson(replayed);
                inWriteTransaction(() -> {
                    BotSession managedSession = sessionRepository.findById(sessionId)
                            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "Không tìm thấy phiên chatbot."));
                    turnRepository.saveAndFlush(new BotTurn(managedSession, request.requestId(), digest, replayedJson));
                    return replayed;
                });
                return replayed;
            }
        }

        if (preLock.turnCount() >= protectionProperties.getMaxMessagesPerSession()) {
            protectionMetrics.record(
                    WidgetProtectionMetrics.Event.SESSION_TURN_LIMIT,
                    WidgetProtectionMetrics.Scope.MESSAGE
            );
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "SESSION_TURN_LIMIT",
                    "Phiên chatbot đã đạt giới hạn lượt hội thoại. Hãy bắt đầu phiên mới."
            );
        }

        try (WidgetSessionRequestCoordinator.LockHandle lock = requestCoordinator.tryAcquire(sessionId)) {
            if (!lock.acquired()) {
                RuntimeMessageResponse completedReplay = inReadTransaction(() -> {
                    BotTurn completedTurn = turnRepository.findBySession_IdAndRequestId(sessionId, request.requestId()).orElse(null);
                    if (completedTurn != null && MessageDigest.isEqual(
                            completedTurn.getRequestDigest().getBytes(StandardCharsets.US_ASCII),
                            digest.getBytes(StandardCharsets.US_ASCII)
                    )) {
                        protectionMetrics.record(
                                WidgetProtectionMetrics.Event.IDEMPOTENCY_REPLAY,
                                WidgetProtectionMetrics.Scope.MESSAGE
                        );
                        return readJson(completedTurn.getResponseJson(), RuntimeMessageResponse.class);
                    }
                    return null;
                });
                if (completedReplay != null) {
                    return completedReplay;
                }
                protectionMetrics.record(
                        WidgetProtectionMetrics.Event.REQUEST_IN_PROGRESS,
                        WidgetProtectionMetrics.Scope.MESSAGE
                );
                throw new ApiException(
                        HttpStatus.CONFLICT,
                        "WIDGET_REQUEST_IN_PROGRESS",
                        "Another message for this chat session is still being processed. Retry with the same requestId."
                );
            }

            // Phase 1 (Short read transaction): check idempotency, load BotSession/BotRelease/BotSnapshot
            // and session state, validate expiry & turn limits, then release the JDBC connection immediately.
            Phase1Context phase1 = inReadTransaction(() -> {
                RuntimeMessageResponse lockedReplay = checkExistingTurnReplay(
                        sessionId, request.requestId(), digest, "requestId has already been used with different content.");
                if (lockedReplay != null) {
                    return new Phase1Context(lockedReplay, null, null, 0L, null, null, null);
                }

                BotSession managedSession = sessionRepository.findById(sessionId)
                        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "Không tìm thấy phiên chatbot."));
                if (managedSession.getExpiresAt().isBefore(Instant.now())) {
                    throw new ApiException(HttpStatus.GONE, "SESSION_EXPIRED", "Phiên chatbot đã hết hạn. Hãy bắt đầu phiên mới.");
                }
                if (managedSession.getTurnCount() >= protectionProperties.getMaxMessagesPerSession()) {
                    protectionMetrics.record(
                            WidgetProtectionMetrics.Event.SESSION_TURN_LIMIT,
                            WidgetProtectionMetrics.Scope.MESSAGE
                    );
                    throw new ApiException(
                            HttpStatus.TOO_MANY_REQUESTS,
                            "SESSION_TURN_LIMIT",
                            "Phiên chatbot đã đạt giới hạn lượt hội thoại. Hãy bắt đầu phiên mới."
                    );
                }

                BotRelease release = requireRelease(managedSession.getBot(), managedSession.getReleaseId());
                BotSnapshot snapshot = readJson(release.getConfigurationSnapshot(), BotSnapshot.class);
                WidgetState state = readWidgetState(managedSession.getStateJson());
                String ownerId = (snapshot.ownerId() != null && !snapshot.ownerId().isBlank())
                        ? snapshot.ownerId()
                        : (managedSession.getBot() != null && managedSession.getBot().getOwner() != null
                                ? managedSession.getBot().getOwner().getId()
                                : null);
                return new Phase1Context(
                        null,
                        managedSession.getId(),
                        release.getId(),
                        release.getRevision(),
                        snapshot,
                        state,
                        ownerId
                );
            });

            if (phase1.replayedResponse() != null) {
                return phase1.replayedResponse();
            }

            // Phase 2 (Zero outer DB transaction held): compute Dialog/HubCore/Tier-3/RAG/LLM/Bilingual
            // reply in memory + outbound HTTP while attributing AI token usage to the bot owner.
            RuntimeResponse result;
            try (var ignored = widget
                    ? AiUsageActor.forPublicWidget(phase1.ownerId(), phase1.snapshot().botId(), "COMPLETION")
                    : AiUsageActor.forOwner(phase1.ownerId(), "COMPLETION")) {
                result = computeRuntimeTurn(phase1.snapshot(), phase1.state(), trimmedMessage);
            }

            RuntimeMessageResponse computedResponse = new RuntimeMessageResponse(
                    request.requestId(),
                    phase1.sessionId(),
                    phase1.releaseId(),
                    phase1.releaseRevision(),
                    PublicRuntimeOutput.from(result)
            );
            String responseJson = writeJson(computedResponse);
            List<LlmChatMessage> updatedHistory = new ArrayList<>(phase1.state().history());
            updatedHistory.add(new LlmChatMessage("user", trimmedMessage));
            updatedHistory.add(new LlmChatMessage("assistant", result.message()));
            List<LlmChatMessage> boundedHistory = updatedHistory.subList(
                    Math.max(0, updatedHistory.size() - 12), updatedHistory.size());
            String updatedStateJson = writeJson(new WidgetState(result.context(), boundedHistory));

            // Phase 3 (Short write transaction): re-check idempotency, reload managed BotSession,
            // persist updated session state and BotTurn, and return before releasing LockHandle.
            TurnOutcome outcome = inWriteTransaction(() -> {
                RuntimeMessageResponse lockedReplay = checkExistingTurnReplay(
                        sessionId, request.requestId(), digest, "requestId has already been used with different content.");
                if (lockedReplay != null) {
                    return new TurnOutcome(lockedReplay, null, false);
                }

                BotSession managedSession = sessionRepository.findById(sessionId)
                        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "Không tìm thấy phiên chatbot."));
                if (managedSession.getExpiresAt().isBefore(Instant.now())) {
                    throw new ApiException(HttpStatus.GONE, "SESSION_EXPIRED", "Phiên chatbot đã hết hạn. Hãy bắt đầu phiên mới.");
                }
                if (managedSession.getTurnCount() >= protectionProperties.getMaxMessagesPerSession()) {
                    protectionMetrics.record(
                            WidgetProtectionMetrics.Event.SESSION_TURN_LIMIT,
                            WidgetProtectionMetrics.Scope.MESSAGE
                    );
                    throw new ApiException(
                            HttpStatus.TOO_MANY_REQUESTS,
                            "SESSION_TURN_LIMIT",
                            "Phiên chatbot đã đạt giới hạn lượt hội thoại. Hãy bắt đầu phiên mới."
                    );
                }

                managedSession.updateState(updatedStateJson);
                managedSession.incrementTurnCount();
                sessionRepository.saveAndFlush(managedSession);
                turnRepository.saveAndFlush(new BotTurn(managedSession, request.requestId(), digest, responseJson));
                return new TurnOutcome(computedResponse, responseJson, true);
            });

            if (outcome.recordContext()) {
                contextStore.recordResponse(sessionId, digest, outcome.responseJson(), trimmedMessage);
            }
            return outcome.response();
        }
    }

    private RuntimeMessageResponse checkExistingTurnReplay(
            String sessionId,
            String requestId,
            String digest,
            String conflictMessage
    ) {
        BotTurn existingTurn = turnRepository.findBySession_IdAndRequestId(sessionId, requestId).orElse(null);
        if (existingTurn == null) {
            return null;
        }
        if (!MessageDigest.isEqual(
                existingTurn.getRequestDigest().getBytes(StandardCharsets.US_ASCII),
                digest.getBytes(StandardCharsets.US_ASCII)
        )) {
            protectionMetrics.record(
                    WidgetProtectionMetrics.Event.IDEMPOTENCY_CONFLICT,
                    WidgetProtectionMetrics.Scope.MESSAGE
            );
            throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", conflictMessage);
        }
        protectionMetrics.record(
                WidgetProtectionMetrics.Event.IDEMPOTENCY_REPLAY,
                WidgetProtectionMetrics.Scope.MESSAGE
        );
        return readJson(existingTurn.getResponseJson(), RuntimeMessageResponse.class);
    }

    private RuntimeResponse computeRuntimeTurn(BotSnapshot snapshot, WidgetState state, String trimmedMessage) {
        ReplyLanguagePolicy.State language = ReplyLanguagePolicy.resolve(trimmedMessage,
                state.dialogContext() == null ? null : state.dialogContext().languageState(), state.history());
        ProductConversationState originalProductState = state.dialogContext() == null
                ? null
                : state.dialogContext().productState();
        ProductAdvisor.Grounding product = !Boolean.FALSE.equals(snapshot.blueAiCoreEnabled())
                ? ragChatService.resolveProductForWidgetTurn(
                        snapshot, trimmedMessage, state.history(), originalProductState)
                : null;
        ProductAdvisor.Grounding deferredTier1Comparison = null;
        if (product != null && product.isOrderSelection()) {
            return handleWidgetOrderSelection(snapshot, state, trimmedMessage, language, product);
        }
        var productReply = product == null ? null : ragChatService.widgetProductReply(product, language);
        if (productReply != null && RagChatService.isOpenComparisonEligibleForTier3(
                product, trimmedMessage, originalProductState)) {
            deferredTier1Comparison = product;
            productReply = null;
        }
        if (productReply != null) {
            var reply = productReply.reply();
            return new RuntimeResponse(
                    reply.text(), null, Map.of(), "BlueAI Core",
                    new PreviewContext(null, null, null, Map.of())
                            .withLanguage(language)
                            .withProductState(productReply.productState()),
                    reply.fallback())
                    .withAnswerStatus(reply.status());
        }

        var checkout = ragChatService.pendingCheckoutProduct(snapshot, state.dialogContext(), true);
        RuntimeResponse result = dialogRuntimeService.evaluate(
                bilingualReplies.dialogSnapshot(snapshot, language), state.dialogContext(), trimmedMessage,
                Map.of(), checkout == null ? Map.of() : checkout.selectedProductVariables(language));
        boolean handled = result.context().pendingEntity() != null || !result.fallback() || result.dialogHandled();
        if (!handled && !Boolean.FALSE.equals(snapshot.blueAiCoreEnabled())) {
            HubCoreRuntimeContextService.HubCoreGrounding hubCoreGrounding =
                    hubCoreRuntimeContextService == null
                            ? HubCoreRuntimeContextService.HubCoreGrounding.disabled()
                            : hubCoreRuntimeContextService.resolveRuntimeContext(snapshot, trimmedMessage);
            BotSnapshot effectiveSnapshot = hubCoreRuntimeContextService == null
                    ? snapshot
                    : hubCoreRuntimeContextService.enrichSnapshot(snapshot, hubCoreGrounding);
            ProductCatalogToolAgent.Resolution tier3 = ragChatService.resolveTier3CatalogForWidgetTurn(
                    effectiveSnapshot, trimmedMessage, state.history(), originalProductState);
            if (tier3 != null && tier3.outcome() == ProductCatalogToolAgent.Outcome.ORDER_SELECTION) {
                return handleWidgetOrderSelection(
                        effectiveSnapshot, state, trimmedMessage, language, tier3.grounding());
            }
            WidgetCoreReply turn;
            if (tier3 == null) {
                turn = deferredTier1Comparison != null
                        ? ragChatService.widgetProductReply(deferredTier1Comparison, language)
                        : withKbReadSessionIfNeeded(effectiveSnapshot, () -> ragChatService.answerForWidgetTurn(
                                effectiveSnapshot, trimmedMessage, state.history(), language, originalProductState));
            } else {
                turn = switch (tier3.outcome()) {
                    case DETERMINISTIC -> ragChatService.widgetProductReply(tier3.grounding(), language);
                    case CATALOG_CONSULTATION -> withKbReadSessionIfNeeded(
                            effectiveSnapshot,
                            () -> ragChatService.answerWidgetProductConsultation(
                                    effectiveSnapshot, trimmedMessage, state.history(), language, tier3));
                    case PASS_TO_KB, ORDER_SELECTION -> deferredTier1Comparison != null
                            ? ragChatService.widgetProductReply(deferredTier1Comparison, language)
                            : withKbReadSessionIfNeeded(
                                    effectiveSnapshot,
                                    () -> ragChatService.answerWidgetKbOnly(
                                            effectiveSnapshot, trimmedMessage, state.history(), language, originalProductState));
                };
            }
            if (hubCoreRuntimeContextService != null
                    && hubCoreGrounding.hasRecords()
                    && (turn == null || turn.reply() == null || turn.reply().fallback())) {
                GroundedReplyComposer.Reply hubCoreReply =
                        hubCoreRuntimeContextService.composeGroundedHubCoreReply(
                                snapshot, trimmedMessage, state.history(), language, hubCoreGrounding);
                if (hubCoreReply != null) {
                    turn = new WidgetCoreReply(
                            hubCoreReply,
                            turn == null ? originalProductState : turn.productState()
                    );
                }
            }
            if (turn == null) {
                turn = new WidgetCoreReply(
                        GroundedReplyComposer.safeFallback(language), originalProductState);
            }
            var reply = turn.reply();
            return new RuntimeResponse(
                    reply.text(), null, Map.of(), "BlueAI Core",
                    result.context().withLanguage(language).withProductState(turn.productState()),
                    reply.fallback())
                    .withAnswerStatus(reply.status());
        } else if (checkout != null && dialogRuntimeService.isOrderCheckoutResponse(snapshot, result)) {
            return ragChatService.checkoutDialogReply(result, state.dialogContext(), language, snapshot, checkout);
        } else {
            return bilingualReplies.dialogReply(result, language, snapshot.blueAiCoreEnabled()).withProductState(null);
        }
    }

    private RuntimeResponse handleWidgetOrderSelection(
            BotSnapshot snapshot,
            WidgetState state,
            String trimmedMessage,
            ReplyLanguagePolicy.State language,
            ProductAdvisor.Grounding product) {
        RuntimeResponse dialogResult = snapshot.isDialogEnabled()
                ? dialogRuntimeService.evaluate(
                        bilingualReplies.dialogSnapshot(snapshot, language),
                        state.dialogContext(),
                        trimmedMessage,
                        Map.of(),
                        product.selectedProductVariables(language))
                : null;
        if (dialogResult != null && dialogRuntimeService.isOrderCheckoutResponse(snapshot, dialogResult)) {
            return ragChatService.checkoutDialogReply(dialogResult, state.dialogContext(), language, snapshot, product);
        }
        var turn = ragChatService.answerWidgetOrderSelection(
                snapshot, trimmedMessage, state.history(), language, product);
        var reply = turn.reply();
        return new RuntimeResponse(
                reply.text(), null, Map.of(), "BlueAI Core",
                new PreviewContext(null, null, null, Map.of())
                        .withLanguage(language)
                        .withProductState(turn.productState()),
                reply.fallback())
                .withAnswerStatus(reply.status());
    }

    private record PreLockCheck(
            RuntimeMessageResponse replayedResponse,
            WidgetState state,
            long turnCount,
            String botId,
            BotSnapshot snapshot
    ) { }

    private record Phase1Context(
            RuntimeMessageResponse replayedResponse,
            String sessionId,
            String releaseId,
            long releaseRevision,
            BotSnapshot snapshot,
            WidgetState state,
            String ownerId
    ) { }

    private record TurnOutcome(RuntimeMessageResponse response, String responseJson, boolean recordContext) { }

    private <T> T withKbReadSessionIfNeeded(BotSnapshot snapshot, Supplier<T> action) {
        if (snapshot == null
                || snapshot.publicDocumentIds().isEmpty()
                || entityManagerFactory == null
                || TransactionSynchronizationManager.hasResource(entityManagerFactory)) {
            return action.get();
        }
        EntityManager em = entityManagerFactory.unwrap(SessionFactory.class)
                .withOptions()
                .connectionHandlingMode(PhysicalConnectionHandlingMode.DELAYED_ACQUISITION_AND_RELEASE_AFTER_STATEMENT)
                .openSession();
        TransactionSynchronizationManager.bindResource(entityManagerFactory, new EntityManagerHolder(em));
        try {
            return action.get();
        } finally {
            TransactionSynchronizationManager.unbindResourceIfPossible(entityManagerFactory);
            EntityManagerFactoryUtils.closeEntityManager(em);
        }
    }

    private <T> T inReadTransaction(Supplier<T> action) {
        if (readTransactionTemplate == null) {
            return action.get();
        }
        return readTransactionTemplate.execute(status -> action.get());
    }

    private <T> T inWriteTransaction(Supplier<T> action) {
        if (writeTransactionTemplate == null) {
            return action.get();
        }
        return writeTransactionTemplate.execute(status -> action.get());
    }

    private record WidgetState(PreviewContext dialogContext, List<LlmChatMessage> history) {
        private WidgetState {
            history = history == null ? List.of() : List.copyOf(history);
        }
    }

    private WidgetState readWidgetState(String json) {
        try {
            if (objectMapper.readTree(json).has("dialogContext")) return readJson(json, WidgetState.class);
            // Sessions created by the earlier Dialog-only runtime remain readable.
            return new WidgetState(readJson(json, PreviewContext.class), List.of());
        } catch (JsonProcessingException exception) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "WIDGET_STATE_INVALID", "Không thể đọc trạng thái widget.");
        }
    }

    private void requireValidToken(BotSession session, String accessToken) {
        if (accessToken == null || accessToken.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "WIDGET_TOKEN_REQUIRED", "Thiếu widget session token.");
        }
        byte[] expected = session.getAccessTokenHash().getBytes(StandardCharsets.US_ASCII);
        byte[] actual = sha256(accessToken).getBytes(StandardCharsets.US_ASCII);
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "WIDGET_TOKEN_INVALID", "Widget session token không hợp lệ.");
        }
    }

    private BotRelease requireRelease(Bot bot, String releaseId) {
        return releaseRepository.findByIdAndBot_Id(releaseId, bot.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "RELEASE_UNAVAILABLE", "Bản phát hành chatbot không khả dụng."));
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "RUNTIME_SERIALIZATION_FAILED", "Không thể lưu trạng thái chatbot.");
        }
    }

    private <T> T readJson(String value, Class<T> type) {
        try {
            return objectMapper.readValue(value, type);
        } catch (JsonProcessingException exception) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "RUNTIME_CONFIGURATION_INVALID", "Cấu hình chatbot đã lưu không hợp lệ.");
        }
    }

    private RuntimeMessageResponse replayResponse(String requestId, RuntimeMessageResponse original) {
        return new RuntimeMessageResponse(
                requestId,
                original.sessionId(),
                original.releaseId(),
                original.revision(),
                original.result()
        );
    }
}
