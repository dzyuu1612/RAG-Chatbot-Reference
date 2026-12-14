package com.blueai.studio.service;

import com.blueai.auth.exception.ApiException;
import com.blueai.hubcore.service.HubCoreRuntimeContextService;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.pipeline.tier3.ProductCatalogToolAgent;
import com.blueai.product.model.ProductConversationState;
import com.blueai.quota.AiUsageActor;
import com.blueai.rag.chat.service.GroundedReplyComposer;
import com.blueai.rag.chat.service.RagChatService;
import com.blueai.rag.chat.service.RagChatService.WidgetCoreReply;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.rag.chat.locale.BilingualReplyService;
import com.blueai.rag.conversation.model.AnswerStatus;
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
import com.blueai.studio.repository.BotReleaseRepository;
import com.blueai.studio.repository.BotRepository;
import com.blueai.studio.repository.BotSessionRepository;
import com.blueai.studio.repository.BotTurnRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.UUID;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.function.Function;
import java.util.function.UnaryOperator;

@Service
public class BotRuntimeService {

    private final BotRepository botRepository;
    private final BotSessionRepository sessionRepository;
    private final DialogRuntimeService dialogRuntimeService;
    private final WidgetRateLimiter rateLimiter;
    private final WidgetConversationContextStore contextStore;
    private final WidgetSessionRequestCoordinator requestCoordinator;
    private final WidgetProtectionProperties protectionProperties;
    private final WidgetProtectionMetrics protectionMetrics;
    private final ObjectMapper objectMapper;
    private final RagChatService ragChatService;
    private final BilingualReplyService bilingualReplies;
    private final BotRuntimeTransactionBoundary txBoundary;
    private HubCoreRuntimeContextService hubCoreRuntimeContextService;

    @Autowired(required = false)
    public void setHubCoreRuntimeContextService(HubCoreRuntimeContextService hubCoreRuntimeContextService) {
        this.hubCoreRuntimeContextService = hubCoreRuntimeContextService;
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
        this.sessionRepository = sessionRepository;
        this.dialogRuntimeService = dialogRuntimeService;
        this.rateLimiter = rateLimiter;
        this.contextStore = contextStore;
        this.requestCoordinator = requestCoordinator;
        this.protectionProperties = protectionProperties;
        this.protectionMetrics = protectionMetrics;
        this.objectMapper = objectMapper;
        this.ragChatService = ragChatService;
        this.bilingualReplies = bilingualReplies;
        this.txBoundary = new BotRuntimeTransactionBoundary(
                sessionRepository,
                releaseRepository,
                turnRepository,
                protectionProperties,
                protectionMetrics,
                objectMapper,
                transactionManager
        );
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
        BotRelease release = txBoundary.requireRelease(bot, bot.getPublishedReleaseId());
        BotSnapshot snapshot = txBoundary.readJson(release.getConfigurationSnapshot(), BotSnapshot.class);
        String accessToken = UUID.randomUUID() + "." + UUID.randomUUID();
        Instant expiresAt = Instant.now().plus(protectionProperties.getSessionTtl());
        RuntimeResponse welcome = (requestedLang == null || requestedLang.isBlank())
                ? dialogRuntimeService.welcome(snapshot)
                : dialogRuntimeService.welcome(bilingualReplies.dialogSnapshot(snapshot, initialLanguage), initialLanguage);
        BotSession session = sessionRepository.saveAndFlush(new BotSession(
                bot,
                release.getId(),
                sha256(accessToken),
                txBoundary.writeJson(new WidgetState(welcome.context(), List.of())),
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
        return messageInternal(sessionId, accessToken, request, clientAddress, true).response();
    }

    public RuntimeMessageResponse integrationMessage(String sessionId, String accessToken, RuntimeMessageRequest request) {
        return integrationTurn(sessionId, accessToken, request).response();
    }

    public IntegrationTurnResult integrationTurn(String sessionId, String accessToken, RuntimeMessageRequest request) {
        return messageInternal(sessionId, accessToken, request, "integration", false);
    }

    public IntegrationTurnResult recordIntegrationDirectTurn(
            String sessionId,
            String accessToken,
            String requestId,
            String userText,
            String assistantText,
            boolean fallback,
            UnaryOperator<PreviewContext> contextUpdater
    ) {
        if (requestId == null || requestId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "requestId is required.");
        }
        String trimmedUser = userText == null ? "" : userText.trim();
        String digest = sha256(trimmedUser);

        BotRuntimeTransactionBoundary.PreLockCheck preLock =
                txBoundary.loadPreLockContext(sessionId, accessToken, requestId, digest);
        if (preLock.replayedResponse() != null) {
            return replayResult(sessionId, preLock.replayedResponse());
        }
        RuntimeMessageResponse raceReplay = txBoundary.checkRaceReplay(sessionId, requestId, digest);
        if (raceReplay != null) {
            return replayResult(sessionId, raceReplay);
        }

        return commitLockedTurn(sessionId, requestId, trimmedUser, digest, preLock.turnCount(), false, phase1 -> {
            PreviewContext updatedCtx = contextUpdater != null
                    ? contextUpdater.apply(phase1.state().dialogContext())
                    : phase1.state().dialogContext();
            AnswerStatus status = fallback ? AnswerStatus.SAFE_FALLBACK : AnswerStatus.ANSWERED;
            return new ComputedTurn(updatedCtx, new PublicRuntimeOutput(assistantText, fallback, status, requestId));
        });
    }

    private IntegrationTurnResult messageInternal(String sessionId, String accessToken,
            RuntimeMessageRequest request, String clientAddress, boolean widget) {
        String trimmedMessage = request.message().trim();
        String digest = sha256(trimmedMessage);

        BotRuntimeTransactionBoundary.PreLockCheck preLock =
                txBoundary.loadPreLockContext(sessionId, accessToken, request.requestId(), digest);
        if (preLock.replayedResponse() != null) {
            return replayResult(sessionId, preLock.replayedResponse());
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
        rateLimiter.check(
                "message-session:" + sessionId,
                widget
                        ? protectionProperties.getMaxMessagesPerWindowPerSession()
                        : protectionProperties.getMaxMessagesPerWindowPerIntegrationSession(),
                protectionProperties.getRateLimitWindow(),
                "Phiên chatbot đang gửi tin nhắn quá nhanh. Hãy thử lại sau."
        );

        RuntimeMessageResponse raceReplay = txBoundary.checkRaceReplay(sessionId, request.requestId(), digest);
        if (raceReplay != null) {
            return replayResult(sessionId, raceReplay);
        }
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
                    txBoundary.readJson(duplicate.responseJson(), RuntimeMessageResponse.class)
            );
            protectionMetrics.record(
                    WidgetProtectionMetrics.Event.DUPLICATE_REPLAY,
                    WidgetProtectionMetrics.Scope.MESSAGE
            );
            txBoundary.persistDuplicateReplayTurn(sessionId, request.requestId(), digest, txBoundary.writeJson(replayed));
            return replayResult(sessionId, replayed);
        }

        return commitLockedTurn(sessionId, request.requestId(), trimmedMessage, digest, preLock.turnCount(), true, phase1 -> {
            // Phase 2 (Zero outer DB transaction held): compute Dialog/Tier-1..3/RAG/LLM/Bilingual
            // reply in memory + outbound HTTP while attributing AI token usage to the bot owner.
            RuntimeResponse result;
            try (AiUsageActor.Scope ignored = (phase1.ownerId() == null || phase1.ownerId().isBlank())
                    ? () -> { }
                    : AiUsageActor.forOwner(phase1.ownerId())) {
                result = computeRuntimeTurn(phase1.snapshot(), phase1.state(), trimmedMessage);
            }
            return new ComputedTurn(result.context(), PublicRuntimeOutput.from(result).withRequestId(request.requestId()));
        });
    }

    private IntegrationTurnResult commitLockedTurn(
            String sessionId,
            String requestId,
            String trimmedMessage,
            String digest,
            long preLockTurnCount,
            boolean countTowardTurnLimit,
            Function<BotRuntimeTransactionBoundary.Phase1Context, ComputedTurn> producer
    ) {
        if (countTowardTurnLimit && preLockTurnCount >= protectionProperties.getMaxMessagesPerSession()) {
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
                RuntimeMessageResponse completedReplay =
                        txBoundary.findCompletedReplayOnLockTimeout(sessionId, requestId, digest);
                if (completedReplay != null) {
                    return replayResult(sessionId, completedReplay);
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
            BotRuntimeTransactionBoundary.Phase1Context phase1 =
                    txBoundary.loadPhase1Context(sessionId, requestId, digest, countTowardTurnLimit);
            if (phase1.replayedResponse() != null) {
                return replayResult(sessionId, phase1.replayedResponse());
            }

            ComputedTurn computed = producer.apply(phase1);
            RuntimeMessageResponse computedResponse = new RuntimeMessageResponse(
                    requestId,
                    phase1.sessionId(),
                    phase1.releaseId(),
                    phase1.releaseRevision(),
                    computed.output()
            );
            String responseJson = txBoundary.writeJson(computedResponse);
            List<LlmChatMessage> updatedHistory = new ArrayList<>(phase1.state().history());
            updatedHistory.add(new LlmChatMessage("user", trimmedMessage));
            String assistantHistoryText = computed.output().message() == null ? "" : computed.output().message();
            updatedHistory.add(new LlmChatMessage("assistant", assistantHistoryText));
            List<LlmChatMessage> boundedHistory = updatedHistory.subList(
                    Math.max(0, updatedHistory.size() - 12), updatedHistory.size());
            Map<String, String> updatedUserMessages = new LinkedHashMap<>(phase1.state().userMessages());
            updatedUserMessages.put(requestId, trimmedMessage);
            String updatedStateJson = txBoundary.writeJson(new WidgetState(
                    computed.context(), boundedHistory, phase1.state().feedback(), updatedUserMessages));

            // Phase 3 (Short write transaction): re-check idempotency, reload managed BotSession,
            // persist updated session state and BotTurn, and return before releasing LockHandle.
            BotRuntimeTransactionBoundary.TurnOutcome outcome = txBoundary.commitTurn(
                    sessionId, requestId, digest, responseJson, computedResponse, updatedStateJson,
                    phase1.sessionVersion(), countTowardTurnLimit);

            if (outcome.recordContext()) {
                contextStore.recordResponse(sessionId, digest, outcome.responseJson(), trimmedMessage);
                return new IntegrationTurnResult(outcome.response(), computed.context());
            }
            return replayResult(sessionId, outcome.response());
        }
    }

    private IntegrationTurnResult replayResult(String sessionId, RuntimeMessageResponse response) {
        PreviewContext ctx = sessionRepository.findById(sessionId)
                .map(s -> readWidgetState(s.getStateJson()).dialogContext())
                .orElse(null);
        return new IntegrationTurnResult(response, ctx);
    }

    public record IntegrationTurnResult(RuntimeMessageResponse response, PreviewContext dialogContext) {
    }

    private record ComputedTurn(PreviewContext context, PublicRuntimeOutput output) {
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
        if (isCapabilitiesPolicyKbFollowup(product, trimmedMessage, originalProductState)) {
            var turn = ragChatService.answerWidgetKbOnly(
                    snapshot, trimmedMessage, state.history(), language, originalProductState);
            return buildCoreRuntimeResponse(turn, language, null, originalProductState);
        }
        if (ragChatService.isEligibleForTier1LlmConsultation(product)) {
            var turn = ragChatService.answerWidgetTier1CatalogConsultation(
                    snapshot, trimmedMessage, state.history(), language, product);
            return buildCoreRuntimeResponse(turn, language, null, originalProductState);
        }
        var productReply = product == null ? null : ragChatService.widgetProductReply(product, language);
        if (productReply != null && RagChatService.isOpenComparisonEligibleForTier3(
                product, trimmedMessage, originalProductState)) {
            deferredTier1Comparison = product;
            productReply = null;
        }
        if (productReply != null) {
            return buildCoreRuntimeResponse(productReply, language, null, originalProductState);
        }

        var checkout = ragChatService.pendingCheckoutProduct(snapshot, state.dialogContext(), true);
        RuntimeResponse result = dialogRuntimeService.evaluate(
                bilingualReplies.dialogSnapshot(snapshot, language), state.dialogContext(), trimmedMessage,
                Map.of(), checkout == null ? Map.of() : checkout.selectedProductVariables(language));
        boolean handled = result.context().pendingEntity() != null || !result.fallback() || result.dialogHandled();
        if (handled && !Boolean.FALSE.equals(snapshot.blueAiCoreEnabled())
                && result.context().pendingEntity() == null
                && WidgetRuntimeSupport.isCannedNonAnswer(result.message())) {
            handled = false;
        }
        if (!handled && !Boolean.FALSE.equals(snapshot.blueAiCoreEnabled())) {
            HubCoreRuntimeContextService.HubCoreGrounding hubCoreGrounding =
                    hubCoreRuntimeContextService == null
                            ? HubCoreRuntimeContextService.HubCoreGrounding.disabled()
                            : hubCoreRuntimeContextService.resolveRuntimeContext(snapshot, trimmedMessage);
            BotSnapshot effectiveSnapshot = hubCoreRuntimeContextService == null
                    ? snapshot
                    : hubCoreRuntimeContextService.enrichSnapshot(snapshot, hubCoreGrounding);
            // Keep originalProductState into Tier-3 / KB routing so multi-turn checkout
            // and lock/SKU follow-ups succeed; RagChatReplyBuilder clears it on cancel/off-topic.
            ProductCatalogToolAgent.Resolution tier3 = ragChatService.resolveTier3CatalogForWidgetTurn(
                    effectiveSnapshot, trimmedMessage, state.history(), originalProductState);
            if (tier3 != null && tier3.outcome() == ProductCatalogToolAgent.Outcome.ORDER_SELECTION) {
                return handleWidgetOrderSelection(effectiveSnapshot, state, trimmedMessage, language, tier3.grounding());
            }
            WidgetCoreReply turn;
            if (tier3 == null) {
                turn = deferredTier1Comparison != null
                        ? ragChatService.widgetProductReply(deferredTier1Comparison, language)
                        : ragChatService.answerForWidgetTurn(
                                effectiveSnapshot, trimmedMessage, state.history(), language, originalProductState);
            } else {
                turn = switch (tier3.outcome()) {
                    case DETERMINISTIC -> ragChatService.widgetProductReply(tier3.grounding(), language);
                    case CATALOG_CONSULTATION -> ragChatService.answerWidgetProductConsultation(
                            effectiveSnapshot, trimmedMessage, state.history(), language, tier3);
                    case PASS_TO_KB, ORDER_SELECTION -> deferredTier1Comparison != null
                            ? ragChatService.widgetProductReply(deferredTier1Comparison, language)
                            : ragChatService.answerWidgetKbOnly(
                                    effectiveSnapshot, trimmedMessage, state.history(), language, originalProductState);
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
            return buildCoreRuntimeResponse(turn, language, result.context(), originalProductState);
        }
        if (checkout != null && dialogRuntimeService.isOrderCheckoutResponse(snapshot, result)) {
            return ragChatService.checkoutDialogReply(result, state.dialogContext(), language, snapshot, checkout);
        }
        return bilingualReplies.dialogReply(result, language, snapshot.blueAiCoreEnabled()).withProductState(null);
    }

    private RuntimeResponse buildCoreRuntimeResponse(
            WidgetCoreReply turn,
            ReplyLanguagePolicy.State language,
            PreviewContext baseContext,
            ProductConversationState fallbackProductState
    ) {
        WidgetCoreReply effective = turn != null
                ? turn
                : new WidgetCoreReply(GroundedReplyComposer.safeFallback(language), fallbackProductState);
        var reply = effective.reply();
        PreviewContext ctx = baseContext != null ? baseContext : new PreviewContext(null, null, null, Map.of());
        return new RuntimeResponse(
                reply.text(), null, Map.of(), "BlueAI Core",
                ctx.withLanguage(language).withProductState(effective.productState()),
                reply.fallback())
                .withAnswerStatus(reply.status());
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
        return buildCoreRuntimeResponse(turn, language, null, product.continuation());
    }

    public RuntimeFeedbackResponse submitFeedback(
            String sessionId,
            String accessToken,
            RuntimeFeedbackRequest request
    ) {
        txBoundary.verifyFeedbackPrecheck(sessionId, accessToken, request.requestId());
        rateLimiter.check(
                "feedback-session:" + sessionId,
                protectionProperties.getMaxFeedbackPerWindowPerSession(),
                protectionProperties.getRateLimitWindow(),
                "Quá nhiều lượt gửi đánh giá cho phiên này. Hãy thử lại sau."
        );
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
            return txBoundary.commitFeedback(sessionId, request.requestId(), normalizedRating);
        }
    }

    public static boolean isCapabilitiesPolicyKbFollowup(
            ProductAdvisor.Grounding product,
            String message,
            ProductConversationState originalProductState
    ) {
        return WidgetRuntimeSupport.isCapabilitiesPolicyKbFollowup(product, message, originalProductState);
    }

    static ReplyLanguagePolicy.State resolveInitialLanguage(String requestedLang) {
        return WidgetRuntimeSupport.resolveInitialLanguage(requestedLang);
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
        return WidgetRuntimeSupport.readWidgetState(mapper, json);
    }

    private String sha256(String value) {
        return sha256Hex(value);
    }

    static String sha256Hex(String value) {
        return WidgetRuntimeSupport.sha256Hex(value);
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
