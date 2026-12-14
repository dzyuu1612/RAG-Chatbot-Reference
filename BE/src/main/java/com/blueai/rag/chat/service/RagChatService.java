package com.blueai.rag.chat.service;

import com.blueai.auth.exception.ApiException;
import com.blueai.auth.model.User;
import com.blueai.auth.repository.UserRepository;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.pipeline.tier3.ProductCatalogToolAgent;
import com.blueai.quota.AiTokenQuotaService;
import com.blueai.rag.chat.RagChatProperties;
import com.blueai.rag.chat.dto.AskQuestionRequest;
import com.blueai.rag.chat.dto.ConversationContextSourceResponse;
import com.blueai.rag.chat.dto.RagAnswerResponse;
import com.blueai.rag.chat.guard.ChatInputGuard;
import com.blueai.rag.chat.locale.BilingualReplyService;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.rag.context.ConversationContextService;
import com.blueai.rag.context.ResolvedConversationContext;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.blueai.rag.conversation.model.Conversation;
import com.blueai.rag.conversation.model.MessageRole;
import com.blueai.rag.conversation.repository.ConversationMessageRepository;
import com.blueai.rag.conversation.repository.ConversationRepository;
import com.blueai.rag.document.repository.RagDocumentRepository;
import com.blueai.studio.dto.BotStudioDtos.CustomizationInput;
import com.blueai.studio.dto.BotStudioDtos.DialogTrace;
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.dto.BotStudioDtos.PreviewRequest;
import com.blueai.studio.dto.BotStudioDtos.RuntimeResponse;
import com.blueai.studio.repository.BotReleaseRepository;
import com.blueai.studio.repository.BotRepository;
import com.blueai.studio.service.BotSnapshot;
import com.blueai.studio.service.DialogRuntimeService;
import com.blueai.studio.service.WidgetRateLimiter;
import com.blueai.studio.service.WidgetSessionRequestCoordinator;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Primary backend service entrypoint for admin chat, draft preview, custom assistant, and widget core turns.
 * Delegates shared routing to {@link RagChatTurnPipeline}, input filtering to {@link ChatInputGuard},
 * short DB transactions to {@link RagChatTransactionBoundary}, and reply assembly to {@link RagChatReplyBuilder}.
 */
@Service
public class RagChatService {

    private final ConversationContextService conversationContextService;
    private final WidgetRateLimiter rateLimiter;
    private final int requestsPerUserPerMinute;
    private final RagChatDialogCoordinator dialogCoordinator;
    private final RagChatReplyBuilder replyBuilder;
    private final RagChatTurnPipeline turnPipeline;
    private final RagChatTransactionBoundary transactionBoundary;
    private final WidgetSessionRequestCoordinator requestCoordinator;
    private final Map<String, Boolean> fallbackConversationLocks = new ConcurrentHashMap<>();
    private AiTokenQuotaService tokenQuota;
    private ProductAdvisor productAdvisor;
    private ProductCatalogToolAgent productCatalogToolAgent;
    private GroundedReplyComposer replyComposer;

    @Autowired
    public void setReplyComposer(GroundedReplyComposer replyComposer) {
        this.replyComposer = replyComposer;
    }

    @Autowired
    public void setProductAdvisor(ProductAdvisor productAdvisor) {
        this.productAdvisor = productAdvisor;
    }

    @Autowired(required = false)
    public void setProductCatalogToolAgent(ProductCatalogToolAgent productCatalogToolAgent) {
        this.productCatalogToolAgent = productCatalogToolAgent;
    }

    @Autowired
    public void setTokenQuota(AiTokenQuotaService tokenQuota) {
        this.tokenQuota = tokenQuota;
    }

    public RagChatService(
            UserRepository userRepository,
            ConversationRepository conversationRepository,
            ConversationMessageRepository messageRepository,
            RagDocumentRepository documentRepository,
            RagChatProperties properties,
            RagRestClientFactory restClientFactory,
            ConversationContextService conversationContextService,
            RagCompletionClient completionClient,
            ApplicationEventPublisher eventPublisher,
            BotRepository botRepository,
            BotReleaseRepository releaseRepository,
            DialogRuntimeService dialogRuntimeService,
            ObjectMapper objectMapper,
            @Value("${app.worker.api-key}") String workerApiKey,
            WidgetRateLimiter rateLimiter,
            @Value("${app.rag.requests-per-user-per-minute:30}") int requestsPerUserPerMinute,
            BilingualReplyService bilingualReplies
    ) {
        this(
                userRepository,
                conversationRepository,
                messageRepository,
                documentRepository,
                properties,
                restClientFactory,
                conversationContextService,
                completionClient,
                eventPublisher,
                botRepository,
                releaseRepository,
                dialogRuntimeService,
                objectMapper,
                workerApiKey,
                rateLimiter,
                requestsPerUserPerMinute,
                bilingualReplies,
                null,
                null);
    }

    @Autowired
    public RagChatService(
            UserRepository userRepository,
            ConversationRepository conversationRepository,
            ConversationMessageRepository messageRepository,
            RagDocumentRepository documentRepository,
            RagChatProperties properties,
            RagRestClientFactory restClientFactory,
            ConversationContextService conversationContextService,
            RagCompletionClient completionClient,
            ApplicationEventPublisher eventPublisher,
            BotRepository botRepository,
            BotReleaseRepository releaseRepository,
            DialogRuntimeService dialogRuntimeService,
            ObjectMapper objectMapper,
            @Value("${app.worker.api-key}") String workerApiKey,
            WidgetRateLimiter rateLimiter,
            @Value("${app.rag.requests-per-user-per-minute:30}") int requestsPerUserPerMinute,
            BilingualReplyService bilingualReplies,
            @Autowired(required = false) RagChatTransactionBoundary transactionBoundary,
            @Autowired(required = false) WidgetSessionRequestCoordinator requestCoordinator
    ) {
        this.conversationContextService = conversationContextService;
        this.rateLimiter = rateLimiter;
        this.requestsPerUserPerMinute = requestsPerUserPerMinute;
        this.transactionBoundary = transactionBoundary != null
                ? transactionBoundary
                : new RagChatTransactionBoundary(
                        userRepository,
                        conversationRepository,
                        messageRepository,
                        conversationContextService,
                        eventPublisher,
                        null);
        this.requestCoordinator = requestCoordinator;
        this.dialogCoordinator = new RagChatDialogCoordinator(
                botRepository,
                releaseRepository,
                conversationContextService,
                dialogRuntimeService,
                bilingualReplies,
                objectMapper);
        this.replyBuilder = new RagChatReplyBuilder(
                messageRepository,
                documentRepository,
                properties,
                restClientFactory,
                completionClient,
                eventPublisher,
                objectMapper,
                workerApiKey,
                () -> this.tokenQuota,
                () -> this.replyComposer,
                () -> this.productAdvisor,
                () -> this.productCatalogToolAgent);
        this.turnPipeline = new RagChatTurnPipeline(
                this.dialogCoordinator,
                this.replyBuilder,
                () -> this.productAdvisor);
    }

    public RagAnswerResponse ask(String ownerId, String conversationId, AskQuestionRequest request) {
        String question = ChatInputGuard.sanitize(request.question());
        BilingualReplyService.bindLanguage(ReplyLanguagePolicy.resolve(question, null, List.of()));
        try (ConversationLock lock = acquireConversationLock(conversationId)) {
            if (!lock.acquired()) {
                throw new ApiException(
                        HttpStatus.CONFLICT,
                        "CONVERSATION_REQUEST_IN_PROGRESS",
                        "Cuộc hội thoại đang xử lý một câu hỏi khác. Vui lòng thử lại sau.");
            }
            transactionBoundary.requireActiveUser(ownerId);
            boolean needsLocaleForQuota = ChatInputGuard.needsLocaleBeforeQuota(question);
            try {
                checkUserQuota(ownerId);
            } catch (ApiException rateLimited) {
                if (needsLocaleForQuota) {
                    transactionBoundary.bindSavedConversationLocale(ownerId, conversationId, question, dialogCoordinator);
                }
                throw rateLimited;
            }
            RagChatTransactionBoundary.AskContext phase1 = transactionBoundary.loadAskContext(
                    ownerId, conversationId, question, dialogCoordinator);
            BilingualReplyService.bindLanguage(phase1.language());
            RagChatTransactionBoundary.AskOutcome outcome = transactionBoundary.executeAskPhase2(
                    ownerId, question, phase1, dialogCoordinator, replyBuilder, turnPipeline);
            return transactionBoundary.saveAskOutcome(
                    ownerId, conversationId, phase1.activeConfiguration(), outcome, dialogCoordinator);
        }
    }

    /** Read-only draft simulation; never writes to the selected sales conversation. */
    @Transactional(readOnly = true)
    public RuntimeResponse previewWithSnapshot(String ownerId, BotSnapshot snapshot, PreviewRequest request) {
        requireActiveUser(ownerId);
        Conversation selected = request.conversationId() == null || request.conversationId().isBlank()
                ? null
                : findOwnedConversation(ownerId, request.conversationId());
        ResolvedConversationContext base = selected == null
                ? new ResolvedConversationContext(request.message(), List.of(), "", List.of(), List.of(), List.of(), false)
                : conversationContextService.resolve(
                        ownerId, selected, dialogCoordinator.contextLookupQuestion(request.message(), request.context()));
        ReplyLanguagePolicy.State language = dialogCoordinator.resolveLanguage(
                request.message(), request.context(), dialogCoordinator.boundPreviewContext(base, request.history()));
        BilingualReplyService.bindLanguage(language);
        ProductConversationState originalProductState = request.context() == null ? null : request.context().productState();
        ProductAdvisor.Grounding deferredTier1Comparison = null;
        if (!Boolean.FALSE.equals(snapshot.blueAiCoreEnabled())) {
            if (isPureEmojiOrPunctuation(request.message())) {
                return new RuntimeResponse(
                        turnPipeline.localizedRephrase(language), null, Map.of(), "BlueAI Core",
                        dialogCoordinator.languageContext(request.context(), language)
                                .withProductState(originalProductState),
                        false)
                        .withTrace(new DialogTrace("CORE", "Bỏ qua gọi AI cho tin nhắn chỉ gồm biểu tượng hoặc dấu câu.", List.of(), Map.of(), null))
                        .withEvidence(List.of(), List.of())
                        .withAnswerStatus(AnswerStatus.NEEDS_DETAILS);
            }
            if (isGibberish(request.message())) {
                var insufficient = GroundedReplyComposer.insufficient(language);
                return new RuntimeResponse(
                        insufficient.text(), null, Map.of(), "BlueAI Core",
                        dialogCoordinator.languageContext(request.context(), language)
                                .withProductState(originalProductState),
                        true)
                        .withTrace(new DialogTrace("CORE", "Từ chối đầu vào vô nghĩa không gọi AI.", List.of(), Map.of(), null))
                        .withEvidence(List.of(), List.of())
                        .withAnswerStatus(AnswerStatus.INSUFFICIENT_EVIDENCE);
            }
            List<LlmChatMessage> productHistory = new ArrayList<>();
            base.recentHistory().forEach(item -> productHistory.add(
                    new LlmChatMessage(item.role() == MessageRole.USER ? "user" : "assistant", item.content())));
            request.history().forEach(item -> productHistory.add(new LlmChatMessage(item.role(), item.content())));
            var product = replyBuilder.products(
                    request.message(), productHistory, false,
                    originalProductState);
            if (product.isOrderSelection()) {
                return turnPipeline.handleOrderSelectionPreview(ownerId, selected, snapshot, request, base, product, language);
            }
            if (isEligibleForTier1LlmConsultation(product)) {
                ResolvedConversationContext context = dialogCoordinator.boundPreviewContext(base, request.history());
                List<ConversationContextSourceResponse> previewContextSources = base.sources().stream()
                        .map(ConversationContextSourceResponse::from)
                        .toList();
                RagChatReplyBuilder.OrderSelectionResult consultation = replyBuilder.composeTier1CatalogConsultation(
                        ownerId,
                        request.message(),
                        context,
                        product,
                        snapshot.customization(),
                        snapshot.name(),
                        snapshot.customInstructions(),
                        language);
                return new RuntimeResponse(
                        consultation.reply().text(), null, Map.of(), "BlueAI Core",
                        dialogCoordinator.languageContext(null, language).withProductState(product.continuation()),
                        consultation.reply().fallback())
                        .withTrace(new DialogTrace(
                                "CORE",
                                "Đã tư vấn danh mục sản phẩm từ dữ kiện đã xác minh.",
                                List.of(),
                                Map.of(),
                                null))
                        .withEvidence(consultation.sources(), previewContextSources)
                        .withAnswerStatus(consultation.reply().status());
            }
            var verified = replyBuilder.productReply(product, language);
            if (verified != null) {
                if (isOpenComparisonEligibleForTier3(product, request.message(), originalProductState)) {
                    deferredTier1Comparison = product;
                } else {
                    return new RuntimeResponse(
                            verified.text(), null, Map.of(), "BlueAI Core",
                            dialogCoordinator.languageContext(null, language).withProductState(product.continuation()),
                            verified.fallback())
                            .withEvidence(product.sources(), List.of())
                            .withAnswerStatus(verified.status());
                }
            }
        }
        var checkout = pendingCheckoutProduct(snapshot, request.context(), false);
        RagChatDialogCoordinator.DialogEvaluation evaluation = dialogCoordinator.evaluateOrderSelectionDialog(
                ownerId, selected, snapshot,
                dialogCoordinator.languageContext(request.context(), language),
                request.message(), base, checkout == null ? Map.of() : checkout.selectedProductVariables(language));
        RuntimeResponse result = evaluation.response();
        List<ConversationContextSourceResponse> contextSources = evaluation.grounding().sources().stream()
                .map(ConversationContextSourceResponse::from)
                .toList();
        if (dialogCoordinator.isDialogHandled(result, snapshot.blueAiCoreEnabled())) {
            if (checkout != null && dialogCoordinator.isOrderCheckoutHandled(snapshot, result)) {
                return checkoutDialogReply(result, request.context(), language, snapshot, checkout)
                        .withEvidence(checkout.sources(), contextSources);
            }
            return dialogCoordinator.localizeDialog(result, language, snapshot.blueAiCoreEnabled())
                    .withProductState(null)
                    .withEvidence(List.of(), contextSources);
        }

        return turnPipeline.resolvePreviewTier3AndKb(
                ownerId, selected, snapshot, request, base, result, contextSources,
                language, originalProductState, deferredTier1Comparison);
    }

    public void checkUserQuota(String ownerId) {
        rateLimiter.check(
                "rag-user:" + rateLimiter.clientKey(ownerId),
                requestsPerUserPerMinute,
                Duration.ofMinutes(1),
                "Too many conversation requests. Try again later.",
                "RAG_RATE_LIMITED");
    }

    public WidgetRateLimiter.QuotaStatus quota(String ownerId) {
        requireActiveUser(ownerId);
        return rateLimiter.snapshot(
                "rag-user:" + rateLimiter.clientKey(ownerId),
                requestsPerUserPerMinute,
                Duration.ofMinutes(1));
    }

    public String answerForCustomAssistant(
            String ownerId,
            String assistantName,
            CustomizationInput customization,
            String customInstructions,
            String question) {
        String sanitized = ChatInputGuard.sanitize(question);
        requireActiveUser(ownerId);
        checkUserQuota(ownerId);
        ReplyLanguagePolicy.State language = ReplyLanguagePolicy.resolve(sanitized, null, List.of());
        BilingualReplyService.bindLanguage(language);
        if (isPureEmojiOrPunctuation(sanitized) || (sanitized != null && sanitized.isBlank())) {
            return turnPipeline.localizedRephrase(language);
        }
        if (isGibberish(sanitized)) {
            return GroundedReplyComposer.insufficient(language).text();
        }
        return replyBuilder.composeCustomAssistant(
                ownerId, assistantName, customization, customInstructions, sanitized, language);
    }

    @Transactional(readOnly = true)
    public String answerForWidget(BotSnapshot snapshot, String question, List<LlmChatMessage> history) {
        return answerForWidget(snapshot, question, history, ReplyLanguagePolicy.resolve(question, null, history));
    }

    public String answerForWidget(
            BotSnapshot snapshot, String question, List<LlmChatMessage> history, ReplyLanguagePolicy.State language) {
        return answerForWidgetReply(snapshot, question, history, language).text();
    }

    public GroundedReplyComposer.Reply answerForWidgetReply(
            BotSnapshot snapshot, String question, List<LlmChatMessage> history, ReplyLanguagePolicy.State language) {
        return answerForWidgetTurn(snapshot, question, history, language, null).reply();
    }

    public record WidgetCoreReply(GroundedReplyComposer.Reply reply, ProductConversationState productState) {}

    public ProductAdvisor.Grounding pendingCheckoutProduct(BotSnapshot snapshot, PreviewContext context, boolean publicAccess) {
        return turnPipeline.pendingCheckoutProduct(snapshot, context, publicAccess);
    }

    public RuntimeResponse checkoutDialogReply(RuntimeResponse result, PreviewContext original,
                                               ReplyLanguagePolicy.State language, BotSnapshot snapshot,
                                               ProductAdvisor.Grounding checkout) {
        return turnPipeline.checkoutDialogReply(result, original, language, snapshot, checkout);
    }

    public ProductAdvisor.Grounding resolveProductForWidgetTurn(
            BotSnapshot snapshot,
            String question,
            List<LlmChatMessage> history,
            ProductConversationState state) {
        if (snapshot == null || Boolean.FALSE.equals(snapshot.blueAiCoreEnabled())) {
            return null;
        }
        requireActiveUser(snapshot.ownerId());
        return replyBuilder.products(question, history, true, state);
    }

    public WidgetCoreReply widgetProductReply(
            ProductAdvisor.Grounding product,
            ReplyLanguagePolicy.State language) {
        if (product == null) {
            return null;
        }
        var reply = replyBuilder.productReply(product, language);
        return reply == null ? null : new WidgetCoreReply(reply, product.continuation());
    }

    public WidgetCoreReply answerWidgetOrderSelection(
            BotSnapshot snapshot,
            String question,
            List<LlmChatMessage> history,
            ReplyLanguagePolicy.State language,
            ProductAdvisor.Grounding product) {
        BilingualReplyService.bindLanguage(language);
        requireActiveUser(snapshot.ownerId());
        return replyBuilder.composeWidgetOrderSelectionHandoff(snapshot, question, history, language, product);
    }

    public WidgetCoreReply productForWidgetTurn(
            BotSnapshot snapshot,
            String question,
            List<LlmChatMessage> history,
            ReplyLanguagePolicy.State language,
            ProductConversationState state) {
        var product = resolveProductForWidgetTurn(snapshot, question, history, state);
        return widgetProductReply(product, language);
    }

    public WidgetCoreReply answerForWidgetTurn(
            BotSnapshot snapshot,
            String question,
            List<LlmChatMessage> history,
            ReplyLanguagePolicy.State language,
            ProductConversationState state) {
        BilingualReplyService.bindLanguage(language);
        requireActiveUser(snapshot.ownerId());
        if (isPureEmojiOrPunctuation(question)) {
            return new WidgetCoreReply(
                    new GroundedReplyComposer.Reply(turnPipeline.localizedRephrase(language), AnswerStatus.NEEDS_DETAILS, false),
                    state);
        }
        if (isGibberish(question)) {
            return new WidgetCoreReply(GroundedReplyComposer.insufficient(language), state);
        }
        return replyBuilder.composeWidgetTurn(snapshot, question, history, language, state);
    }

    public static boolean isOpenComparisonEligibleForTier3(
            ProductAdvisor.Grounding product,
            String question,
            ProductConversationState originalProductState) {
        return ChatInputGuard.isOpenComparisonEligibleForTier3(product, question, originalProductState);
    }

    public boolean isEligibleForTier1LlmConsultation(ProductAdvisor.Grounding product) {
        return replyBuilder.isConversationalModeEnabled()
                && product != null
                && product.status() == ProductAdvisor.Status.MATCHES
                && !product.isOrderSelection()
                && !product.details().contains(ProductAdvisor.Detail.BROWSE)
                && !product.facts().isEmpty();
    }

    public WidgetCoreReply answerWidgetTier1CatalogConsultation(
            BotSnapshot snapshot,
            String question,
            List<LlmChatMessage> history,
            ReplyLanguagePolicy.State language,
            ProductAdvisor.Grounding product) {
        BilingualReplyService.bindLanguage(language);
        requireActiveUser(snapshot.ownerId());
        return replyBuilder.composeWidgetTier1CatalogConsultation(snapshot, question, history, language, product);
    }

    public ProductCatalogToolAgent.Resolution resolveTier3CatalogForWidgetTurn(
            BotSnapshot snapshot,
            String question,
            List<LlmChatMessage> history,
            ProductConversationState originalState) {
        if (snapshot == null || Boolean.FALSE.equals(snapshot.blueAiCoreEnabled())) {
            return ProductCatalogToolAgent.Resolution.passToKb();
        }
        requireActiveUser(snapshot.ownerId());
        if (isPureEmojiOrPunctuation(question) || isGibberish(question)) {
            return ProductCatalogToolAgent.Resolution.passToKb();
        }
        return replyBuilder.resolveTier3CatalogFallback(question, history, true, originalState);
    }

    public WidgetCoreReply answerWidgetProductConsultation(
            BotSnapshot snapshot,
            String question,
            List<LlmChatMessage> history,
            ReplyLanguagePolicy.State language,
            ProductCatalogToolAgent.Resolution resolution) {
        BilingualReplyService.bindLanguage(language);
        requireActiveUser(snapshot.ownerId());
        return replyBuilder.composeWidgetProductConsultation(snapshot, question, history, language, resolution);
    }

    public WidgetCoreReply answerWidgetKbOnly(
            BotSnapshot snapshot,
            String question,
            List<LlmChatMessage> history,
            ReplyLanguagePolicy.State language,
            ProductConversationState state) {
        BilingualReplyService.bindLanguage(language);
        requireActiveUser(snapshot.ownerId());
        if (isPureEmojiOrPunctuation(question)) {
            return new WidgetCoreReply(
                    new GroundedReplyComposer.Reply(turnPipeline.localizedRephrase(language), AnswerStatus.NEEDS_DETAILS, false),
                    state);
        }
        if (isGibberish(question)) {
            return new WidgetCoreReply(GroundedReplyComposer.insufficient(language), state);
        }
        return replyBuilder.composeWidgetKbOnly(snapshot, question, history, language, state);
    }

    static boolean isPureEmojiOrPunctuation(String text) {
        return ChatInputGuard.isPureEmojiOrPunctuation(text);
    }

    static boolean isGibberish(String text) {
        return ChatInputGuard.isGibberish(text);
    }

    private ConversationLock acquireConversationLock(String conversationId) {
        String key = "lock:conversation:" + conversationId;
        if (requestCoordinator != null) {
            WidgetSessionRequestCoordinator.LockHandle handle = requestCoordinator.tryAcquireKey(key);
            return new ConversationLock(handle.acquired(), handle::close);
        }
        boolean acquired = fallbackConversationLocks.putIfAbsent(key, Boolean.TRUE) == null;
        return new ConversationLock(acquired, () -> {
            if (acquired) {
                fallbackConversationLocks.remove(key);
            }
        });
    }

    private record ConversationLock(boolean acquired, Runnable releaser) implements AutoCloseable {
        @Override
        public void close() {
            releaser.run();
        }
    }

    private User requireActiveUser(String ownerId) {
        return transactionBoundary.requireActiveUser(ownerId);
    }

    private Conversation findOwnedConversation(String ownerId, String conversationId) {
        return transactionBoundary.findOwnedConversation(ownerId, conversationId);
    }
}
