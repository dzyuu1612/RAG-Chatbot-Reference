package com.blueai.studio.service;

import com.blueai.auth.exception.ApiException;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.pipeline.tier3.ProductCatalogToolAgent;
import com.blueai.product.model.ProductConversationState;
import com.blueai.rag.chat.service.GroundedReplyComposer;
import com.blueai.rag.chat.service.RagChatService;
import com.blueai.rag.chat.service.RagChatService.WidgetCoreReply;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import com.blueai.rag.chat.service.ReplyLanguages;
import com.blueai.rag.chat.service.BilingualReplyService;
import com.blueai.studio.config.WidgetProtectionProperties;
import com.blueai.studio.dto.BotStudioDtos.CreateWidgetSessionResponse;
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.dto.BotStudioDtos.PublicRuntimeOutput;
import com.blueai.studio.dto.BotStudioDtos.RuntimeFeedbackRequest;
import com.blueai.studio.dto.BotStudioDtos.RuntimeFeedbackResponse;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageRequest;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageResponse;
import com.blueai.studio.dto.BotStudioDtos.RuntimeResponse;
import com.blueai.studio.model.Bot;
import com.blueai.studio.model.BotRelease;
import com.blueai.studio.model.BotSession;
import com.blueai.studio.model.BotStatus;
import com.blueai.studio.model.BotTurn;
import com.blueai.studio.repository.BotReleaseRepository;
import com.blueai.studio.repository.BotRepository;
import com.blueai.studio.repository.BotSessionRepository;
import com.blueai.studio.repository.BotTurnRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;

@Service
public class BotRuntimeService {

    private static final Pattern POLICY_FOLLOWUP_CUE = Pattern.compile(
            "(?:hotspot|fup|throttl|tether|chia se|phat wifi|giam toc|gioi han|chinh sach|policy|speed|toc do|"
                    + "locked|khoa mang|compatible|tuong thich|hoan tien|refund|cai dat|install|kich hoat|activate|"
                    + "apn|sms|nghe goi|voice|call|phone number|sim lock|sim-lock)"
    );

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
    private final TransactionTemplate transactionTemplate;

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
        this.transactionTemplate = transactionManager == null ? null : new TransactionTemplate(transactionManager);
    }

    @Transactional
    public CreateWidgetSessionResponse createSession(String publicKey, String clientAddress) {
        return createSession(publicKey, clientAddress, null);
    }

    @Transactional
    public CreateWidgetSessionResponse createSession(String publicKey, String clientAddress, String requestedLang) {
        return createSessionInternal(publicKey, clientAddress, true, requestedLang);
    }

    @Transactional
    public CreateWidgetSessionResponse createIntegrationSession(String publicKey) {
        return createSessionInternal(publicKey, "integration", false, null);
    }

    private CreateWidgetSessionResponse createSessionInternal(
            String publicKey,
            String clientAddress,
            boolean widget,
            String requestedLang
    ) {
        ReplyLanguagePolicy.State initialLanguage = resolveInitialLanguage(requestedLang);
        BilingualReplyService.bindLanguage(initialLanguage);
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
        String accessToken = UUID.randomUUID() + "." + UUID.randomUUID();
        Instant expiresAt = Instant.now().plus(protectionProperties.getSessionTtl());
        RuntimeResponse welcome = (requestedLang == null || requestedLang.isBlank())
                ? dialogRuntimeService.welcome(snapshot)
                : dialogRuntimeService.welcome(bilingualReplies.dialogSnapshot(snapshot, initialLanguage), initialLanguage);
        BotSession session = sessionRepository.saveAndFlush(new BotSession(
                bot,
                release.getId(),
                sha256(accessToken),
                writeJson(new WidgetState(welcome.context(), List.of())),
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
        return messageInternal(sessionId, accessToken, request, clientAddress, true);
    }

    public RuntimeMessageResponse integrationMessage(String sessionId, String accessToken, RuntimeMessageRequest request) {
        return messageInternal(sessionId, accessToken, request, "integration", false);
    }

    private RuntimeMessageResponse messageInternal(String sessionId, String accessToken,
            RuntimeMessageRequest request, String clientAddress, boolean widget) {
        BotSession session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "Không tìm thấy phiên chatbot."));
        requireValidToken(session, accessToken);
        if (session.getExpiresAt().isBefore(Instant.now())) {
            throw new ApiException(HttpStatus.GONE, "SESSION_EXPIRED", "Phiên chatbot đã hết hạn. Hãy bắt đầu phiên mới.");
        }

        String trimmedMessage = request.message().trim();
        WidgetState currentState = readWidgetState(session.getStateJson());
        BilingualReplyService.bindLanguage(ReplyLanguagePolicy.resolve(trimmedMessage,
                currentState.dialogContext() == null ? null : currentState.dialogContext().languageState(), currentState.history()));
        String digest = sha256(trimmedMessage);
        // A network retry must not consume a new rate-limit token or invoke the
        // LLM again. requestId is the widget's idempotency key.
        BotTurn existingTurn = turnRepository.findBySession_IdAndRequestId(sessionId, request.requestId()).orElse(null);
        if (existingTurn != null) {
            if (!MessageDigest.isEqual(
                    existingTurn.getRequestDigest().getBytes(StandardCharsets.US_ASCII),
                    digest.getBytes(StandardCharsets.US_ASCII)
            )) {
                protectionMetrics.record(
                        WidgetProtectionMetrics.Event.IDEMPOTENCY_CONFLICT,
                        WidgetProtectionMetrics.Scope.MESSAGE
                );
                throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT",
                        "requestId has already been used with different content.");
            }
            protectionMetrics.record(
                    WidgetProtectionMetrics.Event.IDEMPOTENCY_REPLAY,
                    WidgetProtectionMetrics.Scope.MESSAGE
            );
            return readJson(existingTurn.getResponseJson(), RuntimeMessageResponse.class);
        }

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
        BotTurn raceCompleted = turnRepository.findBySession_IdAndRequestId(sessionId, request.requestId()).orElse(null);
        if (raceCompleted != null) {
            if (!MessageDigest.isEqual(
                    raceCompleted.getRequestDigest().getBytes(StandardCharsets.US_ASCII),
                    digest.getBytes(StandardCharsets.US_ASCII)
            )) {
                protectionMetrics.record(
                        WidgetProtectionMetrics.Event.IDEMPOTENCY_CONFLICT,
                        WidgetProtectionMetrics.Scope.MESSAGE
                );
                throw new ApiException(
                        HttpStatus.CONFLICT,
                        "IDEMPOTENCY_CONFLICT",
                        "requestId đã được dùng với một nội dung khác."
                );
            }
            protectionMetrics.record(
                    WidgetProtectionMetrics.Event.IDEMPOTENCY_REPLAY,
                    WidgetProtectionMetrics.Scope.MESSAGE
            );
            return readJson(raceCompleted.getResponseJson(), RuntimeMessageResponse.class);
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

        if (session.getTurnCount() >= protectionProperties.getMaxMessagesPerSession()) {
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

            TurnOutcome outcome = inWriteTransaction(() -> {
                BotTurn lockedTurn = turnRepository.findBySession_IdAndRequestId(sessionId, request.requestId()).orElse(null);
                if (lockedTurn != null) {
                    if (!MessageDigest.isEqual(
                            lockedTurn.getRequestDigest().getBytes(StandardCharsets.US_ASCII),
                            digest.getBytes(StandardCharsets.US_ASCII)
                    )) {
                        protectionMetrics.record(
                                WidgetProtectionMetrics.Event.IDEMPOTENCY_CONFLICT,
                                WidgetProtectionMetrics.Scope.MESSAGE
                        );
                        throw new ApiException(
                                HttpStatus.CONFLICT,
                                "IDEMPOTENCY_CONFLICT",
                                "requestId has already been used with different content."
                        );
                    }
                    protectionMetrics.record(
                            WidgetProtectionMetrics.Event.IDEMPOTENCY_REPLAY,
                            WidgetProtectionMetrics.Scope.MESSAGE
                    );
                    return new TurnOutcome(readJson(lockedTurn.getResponseJson(), RuntimeMessageResponse.class), null, false);
                }

                BotSession managedSession = sessionRepository.findById(sessionId)
                        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "Không tìm thấy phiên chatbot."));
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
                RuntimeResponse result;
                if (product != null && product.isOrderSelection()) {
                    result = handleWidgetOrderSelection(snapshot, state, trimmedMessage, language, product);
                } else if (isCapabilitiesPolicyKbFollowup(product, trimmedMessage, originalProductState)) {
                    var turn = ragChatService.answerWidgetKbOnly(
                            snapshot, trimmedMessage, state.history(), language, originalProductState);
                    if (turn == null) {
                        turn = new WidgetCoreReply(
                                GroundedReplyComposer.safeFallback(language), originalProductState);
                    }
                    var reply = turn.reply();
                    result = new RuntimeResponse(
                            reply.text(), null, Map.of(), "BlueAI Core",
                            new PreviewContext(null, null, null, Map.of())
                                    .withLanguage(language)
                                    .withProductState(turn.productState()),
                            reply.fallback())
                            .withAnswerStatus(reply.status());
                } else if (ragChatService.isEligibleForTier1LlmConsultation(product)) {
                    var turn = ragChatService.answerWidgetTier1CatalogConsultation(
                            snapshot, trimmedMessage, state.history(), language, product);
                    var reply = turn.reply();
                    result = new RuntimeResponse(
                            reply.text(), null, Map.of(), "BlueAI Core",
                            new PreviewContext(null, null, null, Map.of())
                                    .withLanguage(language)
                                    .withProductState(turn.productState()),
                            reply.fallback())
                            .withAnswerStatus(reply.status());
                } else {
                    var productReply = product == null ? null : ragChatService.widgetProductReply(product, language);
                    if (productReply != null && RagChatService.isOpenComparisonEligibleForTier3(
                            product, trimmedMessage, originalProductState)) {
                        deferredTier1Comparison = product;
                        productReply = null;
                    }
                    if (productReply != null) {
                        var reply = productReply.reply();
                        result = new RuntimeResponse(
                                reply.text(), null, Map.of(), "BlueAI Core",
                                new PreviewContext(null, null, null, Map.of())
                                        .withLanguage(language)
                                        .withProductState(productReply.productState()),
                                reply.fallback())
                                .withAnswerStatus(reply.status());
                    } else {
                        var checkout = ragChatService.pendingCheckoutProduct(snapshot, state.dialogContext(), true);
                        result = dialogRuntimeService.evaluate(
                                bilingualReplies.dialogSnapshot(snapshot, language), state.dialogContext(), trimmedMessage,
                                Map.of(), checkout == null ? Map.of() : checkout.selectedProductVariables(language));
                        boolean handled = result.context().pendingEntity() != null || !result.fallback() || result.dialogHandled();
                        if (handled && !Boolean.FALSE.equals(snapshot.blueAiCoreEnabled())
                                && result.context().pendingEntity() == null
                                && isCannedNonAnswer(result.message())) {
                            handled = false;
                        }
                        if (!handled && !Boolean.FALSE.equals(snapshot.blueAiCoreEnabled())) {
                            // Keep originalProductState into Tier-3 / KB routing so multi-turn checkout
                            // and lock/SKU follow-ups succeed; RagChatReplyBuilder clears it on cancel/off-topic.
                            ProductCatalogToolAgent.Resolution tier3 = ragChatService.resolveTier3CatalogForWidgetTurn(
                                    snapshot, trimmedMessage, state.history(), originalProductState);
                            if (tier3 != null && tier3.outcome() == ProductCatalogToolAgent.Outcome.ORDER_SELECTION) {
                                result = handleWidgetOrderSelection(
                                        snapshot, state, trimmedMessage, language, tier3.grounding());
                            } else {
                                WidgetCoreReply turn;
                                if (tier3 == null) {
                                    turn = deferredTier1Comparison != null
                                            ? ragChatService.widgetProductReply(deferredTier1Comparison, language)
                                            : ragChatService.answerForWidgetTurn(
                                                    snapshot, trimmedMessage, state.history(), language, originalProductState);
                                } else {
                                    turn = switch (tier3.outcome()) {
                                        case DETERMINISTIC -> ragChatService.widgetProductReply(tier3.grounding(), language);
                                        case CATALOG_CONSULTATION -> ragChatService.answerWidgetProductConsultation(
                                                snapshot, trimmedMessage, state.history(), language, tier3);
                                        case PASS_TO_KB, ORDER_SELECTION -> deferredTier1Comparison != null
                                                ? ragChatService.widgetProductReply(deferredTier1Comparison, language)
                                                : ragChatService.answerWidgetKbOnly(
                                                        snapshot, trimmedMessage, state.history(), language, originalProductState);
                                    };
                                }
                                if (turn == null) {
                                    turn = new WidgetCoreReply(
                                            GroundedReplyComposer.safeFallback(language), originalProductState);
                                }
                                var reply = turn.reply();
                                result = new RuntimeResponse(
                                        reply.text(), null, Map.of(), "BlueAI Core",
                                        result.context().withLanguage(language).withProductState(turn.productState()),
                                        reply.fallback())
                                        .withAnswerStatus(reply.status());
                            }
                        } else if (checkout != null && dialogRuntimeService.isOrderCheckoutResponse(snapshot, result)) {
                            result = ragChatService.checkoutDialogReply(result, state.dialogContext(), language, snapshot, checkout);
                        } else {
                            result = bilingualReplies.dialogReply(result, language, snapshot.blueAiCoreEnabled()).withProductState(null);
                        }
                    }
                }
                RuntimeMessageResponse response = new RuntimeMessageResponse(
                        request.requestId(),
                        managedSession.getId(),
                        release.getId(),
                        release.getRevision(),
                        PublicRuntimeOutput.from(result).withRequestId(request.requestId())
                );

                String responseJson = writeJson(response);
                List<LlmChatMessage> updatedHistory = new ArrayList<>(state.history());
                updatedHistory.add(new LlmChatMessage("user", trimmedMessage));
                updatedHistory.add(new LlmChatMessage("assistant", result.message()));
                List<LlmChatMessage> boundedHistory = updatedHistory.subList(Math.max(0, updatedHistory.size() - 12), updatedHistory.size());
                Map<String, String> updatedUserMessages = new LinkedHashMap<>(state.userMessages());
                updatedUserMessages.put(request.requestId(), trimmedMessage);
                managedSession.updateState(writeJson(new WidgetState(
                        result.context(), boundedHistory, state.feedback(), updatedUserMessages)));
                managedSession.incrementTurnCount();
                sessionRepository.saveAndFlush(managedSession);
                turnRepository.saveAndFlush(new BotTurn(managedSession, request.requestId(), digest, responseJson));
                return new TurnOutcome(response, responseJson, true);
            });

            if (outcome.recordContext()) {
                contextStore.recordResponse(sessionId, digest, outcome.responseJson(), trimmedMessage);
            }
            return outcome.response();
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

    public RuntimeFeedbackResponse submitFeedback(
            String sessionId,
            String accessToken,
            RuntimeFeedbackRequest request
    ) {
        BotSession session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "Không tìm thấy phiên chatbot."));
        requireValidToken(session, accessToken);
        if (session.getExpiresAt().isBefore(Instant.now())) {
            throw new ApiException(HttpStatus.GONE, "SESSION_EXPIRED", "Phiên chatbot đã hết hạn. Hãy bắt đầu phiên mới.");
        }
        turnRepository.findBySession_IdAndRequestId(sessionId, request.requestId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "TURN_NOT_FOUND", "Không tìm thấy lượt hội thoại."));

        String normalizedRating = (request.rating() == null || request.rating().isBlank())
                ? null
                : request.rating().trim().toLowerCase(Locale.ROOT);
        try (WidgetSessionRequestCoordinator.LockHandle lock = requestCoordinator.tryAcquire(sessionId)) {
            if (!lock.acquired()) {
                throw new ApiException(
                        HttpStatus.CONFLICT,
                        "WIDGET_REQUEST_IN_PROGRESS",
                        "Another message for this chat session is still being processed. Retry with the same requestId."
                );
            }
            return inWriteTransaction(() -> {
                BotSession managedSession = sessionRepository.findById(sessionId)
                        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "Không tìm thấy phiên chatbot."));
                WidgetState current = readWidgetState(managedSession.getStateJson());
                Map<String, String> updatedFeedback = new LinkedHashMap<>(current.feedback());
                if (normalizedRating == null) {
                    updatedFeedback.remove(request.requestId());
                } else {
                    updatedFeedback.put(request.requestId(), normalizedRating);
                }
                managedSession.updateState(writeJson(new WidgetState(
                        current.dialogContext(), current.history(), updatedFeedback, current.userMessages())));
                sessionRepository.saveAndFlush(managedSession);
                return new RuntimeFeedbackResponse(managedSession.getId(), request.requestId(), normalizedRating);
            });
        }
    }

    public static boolean isCapabilitiesPolicyKbFollowup(
            ProductAdvisor.Grounding product,
            String message,
            ProductConversationState originalProductState
    ) {
        if (product == null
                || originalProductState == null
                || product.isOrderSelection()
                || !product.details().contains(ProductAdvisor.Detail.CAPABILITIES)
                || product.details().contains(ProductAdvisor.Detail.DESTINATION_CHANGE)) {
            return false;
        }
        Set<String> origCountries = originalProductState.countries() == null ? Set.of() : originalProductState.countries();
        Set<String> reqCountries = product.request() == null || product.request().countries() == null
                ? Set.of()
                : product.request().countries();
        if (!reqCountries.isEmpty() && !reqCountries.equals(origCountries)) {
            return false;
        }
        Integer origDays = originalProductState.durations() != null && originalProductState.durations().size() == 1
                ? originalProductState.durations().getFirst()
                : null;
        if (product.request() != null) {
            if (product.request().dates() != null) {
                return false;
            }
            Integer reqDays = product.request().days();
            if (reqDays != null) {
                boolean hasDisplayedSkus = originalProductState.displayedSkus() != null
                        && !originalProductState.displayedSkus().isEmpty();
                boolean allowedDisplayedPlanDays = hasDisplayedSkus
                        && (origDays == null || reqDays >= origDays);
                if (!allowedDisplayedPlanDays && !Objects.equals(reqDays, origDays)) {
                    return false;
                }
            }
        }
        String safe = message == null ? "" : message;
        if (safe.contains("?") || safe.contains("？") || safe.contains("؟")) {
            return true;
        }
        return POLICY_FOLLOWUP_CUE.matcher(DialogRuntimeService.normalize(safe)).find();
    }

    private static boolean isCannedNonAnswer(String message) {
        String normalized = DialogRuntimeService.normalize(message);
        return normalized.contains("chua co thong tin")
                || normalized.contains("khong co thong tin")
                || normalized.contains("chua hieu yeu cau")
                || normalized.contains("could not understand your request")
                || normalized.contains("do not have enough verified information");
    }

    static ReplyLanguagePolicy.State resolveInitialLanguage(String requestedLang) {
        if (requestedLang == null || requestedLang.isBlank()) {
            return new ReplyLanguagePolicy.State("vi", false);
        }
        for (String part : requestedLang.split(",")) {
            String rawTag = part.split(";")[0].trim();
            if (rawTag.isEmpty() || "*".equals(rawTag) || "auto".equalsIgnoreCase(rawTag)) {
                continue;
            }
            String mapped = normalizeLanguageTag(rawTag);
            if (mapped == null) {
                continue;
            }
            String canonical = ReplyLanguages.canonical(mapped);
            if ("vi".equals(canonical) && !"vi".equals(mapped)) {
                continue;
            }
            return new ReplyLanguagePolicy.State(canonical, false);
        }
        return new ReplyLanguagePolicy.State("vi", false);
    }

    private static String normalizeLanguageTag(String rawTag) {
        String clean = rawTag.replace('_', '-').trim().toLowerCase(Locale.ROOT);
        if (clean.isEmpty()) return null;
        if (clean.equals("vi") || clean.startsWith("vi-")) return "vi";
        if (clean.equals("en") || clean.startsWith("en-")) return "en";
        if (clean.equals("zh-tw") || clean.equals("zh-hk") || clean.equals("zh-mo") || clean.startsWith("zh-hant")) {
            return "zh-TW";
        }
        if (clean.equals("zh") || clean.equals("zh-cn") || clean.equals("zh-sg") || clean.startsWith("zh-hans")) {
            return "zh-CN";
        }
        if (clean.equals("ko") || clean.startsWith("ko-")) return "ko-KR";
        if (clean.equals("ja") || clean.startsWith("ja-")) return "ja-JP";
        if (clean.equals("fr") || clean.startsWith("fr-")) return "fr-FR";
        if (clean.equals("es") || clean.startsWith("es-")) return "es-ES";
        if (clean.equals("pt") || clean.startsWith("pt-")) return "pt-PT";
        if (clean.equals("de") || clean.startsWith("de-")) return "de-DE";
        if (clean.equals("it") || clean.startsWith("it-")) return "it-IT";
        if (clean.equals("ru") || clean.startsWith("ru-")) return "ru-RU";
        if (clean.equals("th") || clean.startsWith("th-")) return "th-TH";
        if (clean.equals("hi") || clean.startsWith("hi-")) return "hi-IN";
        if (clean.equals("lo") || clean.startsWith("lo-")) return "lo-LA";
        if (clean.equals("km") || clean.startsWith("km-")) return "km-KH";
        if (clean.equals("ar") || clean.startsWith("ar-")) return "ar-SA";
        return null;
    }

    private record TurnOutcome(RuntimeMessageResponse response, String responseJson, boolean recordContext) { }

    private <T> T inWriteTransaction(Supplier<T> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> action.get());
    }

    record WidgetState(
            PreviewContext dialogContext,
            List<LlmChatMessage> history,
            Map<String, String> feedback,
            Map<String, String> userMessages
    ) {
        WidgetState(PreviewContext dialogContext, List<LlmChatMessage> history) {
            this(dialogContext, history, Map.of(), Map.of());
        }

        WidgetState {
            history = history == null ? List.of() : List.copyOf(history);
            feedback = feedback == null ? Map.of() : Map.copyOf(feedback);
            userMessages = userMessages == null ? Map.of() : Map.copyOf(userMessages);
        }
    }

    WidgetState readWidgetState(String json) {
        return readWidgetState(objectMapper, json);
    }

    static WidgetState readWidgetState(ObjectMapper mapper, String json) {
        if (json == null || json.isBlank()) {
            return new WidgetState(null, List.of(), Map.of(), Map.of());
        }
        try {
            if (mapper.readTree(json).has("dialogContext")) {
                return mapper.readValue(json, WidgetState.class);
            }
            // Sessions created by the earlier Dialog-only runtime remain readable.
            return new WidgetState(mapper.readValue(json, PreviewContext.class), List.of(), Map.of(), Map.of());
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
        return sha256Hex(value);
    }

    static String sha256Hex(String value) {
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
