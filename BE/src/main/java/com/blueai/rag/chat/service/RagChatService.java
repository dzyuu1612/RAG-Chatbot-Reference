package com.blueai.rag.chat.service;

import com.blueai.auth.exception.ApiException;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserStatus;
import com.blueai.auth.repository.UserRepository;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.pipeline.tier3.ProductCatalogToolAgent;
import com.blueai.product.model.ProductConversationState;
import com.blueai.quota.AiTokenQuotaService;
import com.blueai.rag.chat.RagChatProperties;
import com.blueai.rag.chat.dto.AskQuestionRequest;
import com.blueai.rag.chat.dto.ConversationContextSourceResponse;
import com.blueai.rag.chat.dto.RagAnswerResponse;
import com.blueai.rag.chat.dto.RagSourceResponse;
import com.blueai.rag.context.ConversationContextService;
import com.blueai.rag.context.ResolvedConversationContext;
import com.blueai.rag.conversation.model.AnswerOrigin;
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
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class RagChatService {

    private final UserRepository userRepository;
    private final ConversationRepository conversationRepository;
    private final ConversationContextService conversationContextService;
    private final WidgetRateLimiter rateLimiter;
    private final int requestsPerUserPerMinute;
    private final RagChatDialogCoordinator dialogCoordinator;
    private final RagChatReplyBuilder replyBuilder;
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
        this.userRepository = userRepository;
        this.conversationRepository = conversationRepository;
        this.conversationContextService = conversationContextService;
        this.rateLimiter = rateLimiter;
        this.requestsPerUserPerMinute = requestsPerUserPerMinute;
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
    }

    @Transactional
    public RagAnswerResponse ask(String ownerId, String conversationId, AskQuestionRequest request) {
        String question = request.question().trim();
        BilingualReplyService.bindLanguage(ReplyLanguagePolicy.resolve(question, null, List.of()));
        requireActiveUser(ownerId);
        String normalizedSlot = question.toLowerCase(java.util.Locale.ROOT).replaceFirst("[.!?]+$", "").trim();
        String foldedSlot = java.text.Normalizer.normalize(
                        java.text.Normalizer.normalize(normalizedSlot, java.text.Normalizer.Form.NFKC)
                                .toLowerCase(Locale.ROOT).replace("ß", "ss"),
                        java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd')
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .trim();
        boolean needsLocaleForQuota = ReplyLanguages.russianEnabled() && RussianLanguage.isSlot(normalizedSlot)
                || ReplyLanguages.thaiEnabled() && ThaiLanguage.isQuantitySlot(question)
                || ReplyLanguages.hindiEnabled() && (HindiLanguage.isNeutralSlot(question) || HindiLanguage.isQuantitySlot(question))
                || ReplyLanguages.laoEnabled() && (LaoLanguage.isNeutralSlot(question) || LaoLanguage.isQuantitySlot(question))
                || ReplyLanguages.khmerEnabled() && (KhmerLanguage.isNeutralSlot(question) || KhmerLanguage.isQuantitySlot(question))
                || ReplyLanguages.arabicEnabled() && (ArabicLanguage.isNeutralSlot(question) || ArabicLanguage.isQuantitySlot(question))
                || ReplyLanguages.spanishEnabled() && SpanishLanguage.isNeutralSlot(foldedSlot)
                || ReplyLanguages.portugueseEnabled() && PortugueseLanguage.isNeutralSlot(foldedSlot)
                || ReplyLanguages.germanEnabled() && GermanLanguage.isNeutralSlot(foldedSlot)
                || ReplyLanguages.italianEnabled() && ItalianLanguage.isNeutralSlot(foldedSlot)
                || ReplyLanguages.traditionalChineseEnabled() && normalizedSlot.matches("\\d+\\s*(?:天|日|週|月|人|張|個)")
                || (ReplyLanguages.russianEnabled() || ReplyLanguages.thaiEnabled()
                        || ReplyLanguages.hindiEnabled() || ReplyLanguages.laoEnabled()
                        || ReplyLanguages.khmerEnabled() || ReplyLanguages.arabicEnabled()
                        || ReplyLanguages.spanishEnabled() || ReplyLanguages.portugueseEnabled()
                        || ReplyLanguages.germanEnabled() || ReplyLanguages.italianEnabled()
                        || ReplyLanguages.traditionalChineseEnabled())
                        && normalizedSlot.matches("\\d+(?:[.,]\\d+)?\\s*(?:gb|mb|tb|days?|months?)");
        if (!needsLocaleForQuota) checkUserQuota(ownerId);
        Conversation conversation = findOwnedConversation(ownerId, conversationId);
        RagChatDialogCoordinator.ActiveConfiguration activeConfiguration = dialogCoordinator.loadActiveConfiguration();
        PreviewContext dialogContext = dialogCoordinator.readDialogContext(
                conversation.getDialogStateJson(), activeConfiguration);
        if (needsLocaleForQuota) {
            BilingualReplyService.bindLanguage(ReplyLanguagePolicy.resolve(
                    question, dialogContext == null ? null : dialogContext.languageState(), List.of()));
            checkUserQuota(ownerId);
        }
        ResolvedConversationContext context = conversationContextService.resolve(
                ownerId, conversation, dialogCoordinator.contextLookupQuestion(question, dialogContext));
        ReplyLanguagePolicy.State language = dialogCoordinator.resolveLanguage(question, dialogContext, context);
        BilingualReplyService.bindLanguage(language);
        dialogContext = dialogCoordinator.languageContext(dialogContext, language);
        ProductConversationState originalProductState = dialogContext == null ? null : dialogContext.productState();
        ProductAdvisor.Grounding deferredTier1Comparison = null;
        // Verified product advice/clarification precedes broad Dialog purchase intents.
        // Core-off bots retain their configured operational flow.
        boolean coreEnabled = activeConfiguration == null
                || !Boolean.FALSE.equals(activeConfiguration.snapshot().blueAiCoreEnabled());
        if (coreEnabled) {
            if (isPureEmojiOrPunctuation(question)) {
                conversation.updateDialogState(dialogCoordinator.writeDialogState(
                        activeConfiguration,
                        dialogCoordinator.languageContext(dialogContext, language).withProductState(originalProductState)));
                return replyBuilder.saveAnswer(
                        conversation, question, localizedRephrase(language), List.of(),
                        List.of(), AnswerOrigin.CORE, AnswerStatus.NEEDS_DETAILS);
            }
            if (isGibberish(question)) {
                var insufficient = GroundedReplyComposer.insufficient(language);
                conversation.updateDialogState(dialogCoordinator.writeDialogState(
                        activeConfiguration,
                        dialogCoordinator.languageContext(dialogContext, language).withProductState(originalProductState)));
                return replyBuilder.saveAnswer(
                        conversation, question, insufficient.text(), List.of(),
                        List.of(), AnswerOrigin.CORE, AnswerStatus.INSUFFICIENT_EVIDENCE);
            }
            ProductAdvisor.Grounding product = replyBuilder.products(question, context, originalProductState);
            if (product.isOrderSelection()) {
                return handleOrderSelectionAsk(
                        ownerId, conversation, activeConfiguration, dialogContext, question, context, product, language);
            }
            if (isEligibleForTier1LlmConsultation(product)) {
                RagChatReplyBuilder.OrderSelectionResult consultation = replyBuilder.composeTier1CatalogConsultation(
                        ownerId,
                        question,
                        context,
                        product,
                        activeConfiguration == null ? null : activeConfiguration.snapshot().customization(),
                        activeConfiguration == null ? null : activeConfiguration.snapshot().name(),
                        activeConfiguration == null ? null : activeConfiguration.snapshot().customInstructions(),
                        language);
                conversation.updateDialogState(dialogCoordinator.writeDialogState(
                        activeConfiguration,
                        dialogCoordinator.languageContext(null, language).withProductState(product.continuation())));
                return replyBuilder.saveAnswer(
                        conversation,
                        question,
                        consultation.reply().text(),
                        consultation.sources(),
                        context.sources(),
                        AnswerOrigin.CORE,
                        consultation.reply().status());
            }
            var verified = replyBuilder.productReply(product, language);
            if (verified != null) {
                if (isOpenComparisonEligibleForTier3(product, question, originalProductState)) {
                    deferredTier1Comparison = product;
                } else {
                    conversation.updateDialogState(dialogCoordinator.writeDialogState(
                            activeConfiguration,
                            dialogCoordinator.languageContext(null, language).withProductState(product.continuation())));
                    return replyBuilder.saveAnswer(
                            conversation, question, verified.text(), product.sources(),
                            context.sources(), AnswerOrigin.CORE, verified.status());
                }
            }
        }
        var checkout = activeConfiguration == null ? null : pendingCheckoutProduct(activeConfiguration.snapshot(), dialogContext, false);
        RagChatDialogCoordinator.DialogEvaluation evaluation = activeConfiguration == null
                ? null
                : dialogCoordinator.evaluateOrderSelectionDialog(
                        ownerId, conversation, activeConfiguration.snapshot(), dialogContext, question, context,
                        checkout == null ? Map.of() : checkout.selectedProductVariables(language));
        RuntimeResponse dialogResponse = evaluation == null ? null : evaluation.response();

        // Dialog routing runs before the shared RAG/LLM runtime. A pending slot
        // or irrelevant response is terminal for this turn.
        if (activeConfiguration != null
                && dialogCoordinator.isDialogHandled(dialogResponse, activeConfiguration.snapshot().blueAiCoreEnabled())) {
            boolean continuesCheckout = checkout != null && dialogCoordinator.isOrderCheckoutHandled(activeConfiguration.snapshot(), dialogResponse);
            dialogResponse = continuesCheckout
                    ? checkoutDialogReply(dialogResponse, dialogContext, language, activeConfiguration.snapshot(), checkout)
                    : dialogCoordinator.localizeDialog(dialogResponse, language, activeConfiguration.snapshot().blueAiCoreEnabled()).withProductState(null);
            conversation.updateDialogState(dialogCoordinator.writeDialogState(
                    activeConfiguration, dialogResponse.context()));
            boolean usedContext = dialogResponse.trace() != null && dialogResponse.trace().contextSource() != null;
            AnswerOrigin origin = dialogResponse.trace() != null
                    && "CONTEXT_CONFIRMATION".equals(dialogResponse.trace().route())
                    ? AnswerOrigin.DIALOG_CONTEXT_CONFIRMATION
                    : AnswerOrigin.DIALOG;
            return replyBuilder.saveAnswer(
                    conversation, question, dialogResponse.message(), List.of(),
                    usedContext ? evaluation.grounding().sources() : List.of(),
                    origin, dialogResponse.answerStatus());
        }

        ProductCatalogToolAgent.Resolution tier3 = coreEnabled
                ? replyBuilder.resolveTier3CatalogFallback(question, context, originalProductState)
                : ProductCatalogToolAgent.Resolution.passToKb();
        return switch (tier3.outcome()) {
            case ORDER_SELECTION -> handleOrderSelectionAsk(
                    ownerId, conversation, activeConfiguration, dialogContext, question, context,
                    tier3.grounding(), language);
            case DETERMINISTIC -> {
                ProductAdvisor.Grounding grounding = tier3.grounding();
                GroundedReplyComposer.Reply reply = replyBuilder.productReply(grounding, language);
                if (reply == null) {
                    reply = GroundedReplyComposer.safeFallback(language);
                }
                conversation.updateDialogState(dialogCoordinator.writeDialogState(
                        activeConfiguration,
                        dialogCoordinator.languageContext(
                                dialogResponse == null ? null : dialogResponse.context(), language)
                                .withProductState(grounding.continuation())));
                yield replyBuilder.saveAnswer(
                        conversation, question, reply.text(), grounding.sources(),
                        context.sources(), AnswerOrigin.CORE, reply.status());
            }
            case CATALOG_CONSULTATION -> {
                ProductAdvisor.Grounding grounding = tier3.grounding();
                RagChatReplyBuilder.OrderSelectionResult consultation = replyBuilder.composeProductConsultation(
                        ownerId,
                        question,
                        context,
                        tier3,
                        activeConfiguration == null ? null : activeConfiguration.snapshot().customization(),
                        activeConfiguration == null ? null : activeConfiguration.snapshot().name(),
                        activeConfiguration == null ? null : activeConfiguration.snapshot().customInstructions(),
                        language);
                conversation.updateDialogState(dialogCoordinator.writeDialogState(
                        activeConfiguration,
                        dialogCoordinator.languageContext(
                                dialogResponse == null ? null : dialogResponse.context(), language)
                                .withProductState(grounding.continuation())));
                yield replyBuilder.saveAnswer(
                        conversation, question, consultation.reply().text(), consultation.sources(),
                        context.sources(), AnswerOrigin.CORE, consultation.reply().status());
            }
            case PASS_TO_KB -> {
                if (deferredTier1Comparison != null) {
                    var deferredReply = replyBuilder.productReply(deferredTier1Comparison, language);
                    if (deferredReply != null) {
                        conversation.updateDialogState(dialogCoordinator.writeDialogState(
                                activeConfiguration,
                                dialogCoordinator.languageContext(null, language)
                                        .withProductState(deferredTier1Comparison.continuation())));
                        yield replyBuilder.saveAnswer(
                                conversation, question, deferredReply.text(), deferredTier1Comparison.sources(),
                                context.sources(), AnswerOrigin.CORE, deferredReply.status());
                    }
                }
                List<RagChatReplyBuilder.RetrievedChunk> chunks = context.contextRecall()
                        ? List.of()
                        : replyBuilder.retrieve(ownerId, context.retrievalQuery());
                List<RagSourceResponse> sources = replyBuilder.toVerifiedSources(ownerId, chunks);
                GroundedReplyComposer.Reply reply = replyBuilder.askLlm(
                        question, context, sources,
                        activeConfiguration == null ? null : activeConfiguration.snapshot().customization(),
                        activeConfiguration == null ? null : activeConfiguration.snapshot().name(),
                        activeConfiguration == null ? null : activeConfiguration.snapshot().customInstructions(),
                        language,
                        originalProductState);
                ProductConversationState nextKbState = RagChatReplyBuilder.shouldClearProductStateOnKbTurn(question)
                        ? null
                        : originalProductState;
                conversation.updateDialogState(dialogCoordinator.writeDialogState(
                        activeConfiguration,
                        dialogCoordinator.languageContext(
                                dialogResponse == null ? null : dialogResponse.context(), language)
                                .withProductState(nextKbState)));
                yield replyBuilder.saveAnswer(
                        conversation, question, reply.text(), sources,
                        context.sources(), AnswerOrigin.CORE, reply.status());
            }
        };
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
                        localizedRephrase(language), null, Map.of(), "BlueAI Core",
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
                return handleOrderSelectionPreview(ownerId, selected, snapshot, request, base, product, language);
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

        ResolvedConversationContext context = dialogCoordinator.boundPreviewContext(base, request.history());
        try {
            ProductCatalogToolAgent.Resolution tier3 = Boolean.FALSE.equals(snapshot.blueAiCoreEnabled())
                    ? ProductCatalogToolAgent.Resolution.passToKb()
                    : replyBuilder.resolveTier3CatalogFallback(request.message(), context, originalProductState);
            return switch (tier3.outcome()) {
                case ORDER_SELECTION -> handleOrderSelectionPreview(
                        ownerId, selected, snapshot, request, base, tier3.grounding(), language);
                case DETERMINISTIC -> {
                    ProductAdvisor.Grounding grounding = tier3.grounding();
                    GroundedReplyComposer.Reply reply = replyBuilder.productReply(grounding, language);
                    if (reply == null) {
                        reply = GroundedReplyComposer.safeFallback(language);
                    }
                    yield new RuntimeResponse(
                            reply.text(), result.matchedIntent(), result.recognizedEntities(), "BlueAI Core",
                            dialogCoordinator.languageContext(result.context(), language)
                                    .withProductState(grounding.continuation()),
                            reply.fallback())
                            .withTrace(new DialogTrace(
                                    "CORE",
                                    "Đã xử lý truy vấn danh mục sản phẩm qua công cụ xác minh.",
                                    result.trace() == null ? List.of() : result.trace().visitedNodes(),
                                    Map.of(),
                                    null))
                            .withEvidence(grounding.sources(), contextSources)
                            .withAnswerStatus(reply.status());
                }
                case CATALOG_CONSULTATION -> {
                    ProductAdvisor.Grounding grounding = tier3.grounding();
                    RagChatReplyBuilder.OrderSelectionResult consultation = replyBuilder.composeProductConsultation(
                            ownerId,
                            request.message(),
                            context,
                            tier3,
                            snapshot.customization(),
                            snapshot.name(),
                            snapshot.customInstructions(),
                            language);
                    yield new RuntimeResponse(
                            consultation.reply().text(), result.matchedIntent(), result.recognizedEntities(), "BlueAI Core",
                            dialogCoordinator.languageContext(result.context(), language)
                                    .withProductState(grounding.continuation()),
                            consultation.reply().fallback())
                            .withTrace(new DialogTrace(
                                    "CORE",
                                    "Đã tư vấn danh mục sản phẩm từ dữ kiện đã xác minh.",
                                    result.trace() == null ? List.of() : result.trace().visitedNodes(),
                                    Map.of(),
                                    null))
                            .withEvidence(consultation.sources(), contextSources)
                            .withAnswerStatus(consultation.reply().status());
                }
                case PASS_TO_KB -> {
                    if (deferredTier1Comparison != null) {
                        var deferredReply = replyBuilder.productReply(deferredTier1Comparison, language);
                        if (deferredReply != null) {
                            yield new RuntimeResponse(
                                    deferredReply.text(), null, Map.of(), "BlueAI Core",
                                    dialogCoordinator.languageContext(null, language)
                                            .withProductState(deferredTier1Comparison.continuation()),
                                    deferredReply.fallback())
                                    .withEvidence(deferredTier1Comparison.sources(), List.of())
                                    .withAnswerStatus(deferredReply.status());
                        }
                    }
                    List<RagSourceResponse> sources = context.contextRecall()
                            ? List.of()
                            : replyBuilder.toVerifiedSources(ownerId, replyBuilder.retrieve(ownerId, context.retrievalQuery()));
                    GroundedReplyComposer.Reply reply = replyBuilder.askLlm(
                            request.message(), context, sources, snapshot.customization(),
                            snapshot.name(), snapshot.customInstructions(), language, originalProductState);
                    ProductConversationState nextKbState = RagChatReplyBuilder.shouldClearProductStateOnKbTurn(request.message())
                            ? null
                            : originalProductState;
                    yield new RuntimeResponse(
                            reply.text(), result.matchedIntent(), result.recognizedEntities(), "BlueAI Core",
                            dialogCoordinator.languageContext(result.context(), language)
                                    .withProductState(nextKbState),
                            reply.fallback())
                            .withTrace(new DialogTrace(
                                    "CORE",
                                    "Không có nhánh Dialog phù hợp; đã gọi AI với context được giới hạn và nguồn KB.",
                                    result.trace() == null ? List.of() : result.trace().visitedNodes(),
                                    Map.of(),
                                    null))
                            .withEvidence(sources, contextSources)
                            .withAnswerStatus(reply.status());
                }
            };
        } catch (ApiException unavailable) {
            if (unavailable.getStatus() == HttpStatus.TOO_MANY_REQUESTS
                    || (unavailable.getCode() != null && unavailable.getCode().startsWith("AI_"))) {
                throw unavailable;
            }
            var safe = GroundedReplyComposer.safeFallback(language);
            return new RuntimeResponse(
                    safe.text(), result.matchedIntent(), result.recognizedEntities(), "BlueAI Core",
                    dialogCoordinator.languageContext(result.context(), language), true)
                    .withAnswerStatus(safe.status())
                    .withTrace(new DialogTrace("CORE_UNAVAILABLE", "AI/RAG không khả dụng.", List.of(), Map.of(), null));
        }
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

    @Transactional(readOnly = true)
    public String answerForCustomAssistant(
            String ownerId,
            String assistantName,
            CustomizationInput customization,
            String customInstructions,
            String question) {
        requireActiveUser(ownerId);
        ReplyLanguagePolicy.State language = ReplyLanguagePolicy.resolve(question, null, List.of());
        BilingualReplyService.bindLanguage(language);
        return replyBuilder.composeCustomAssistant(
                ownerId, assistantName, customization, customInstructions, question, language);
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
        if (productAdvisor == null || snapshot == null || !snapshot.isDialogEnabled()
                || Boolean.FALSE.equals(snapshot.blueAiCoreEnabled())
                || !dialogCoordinator.hasPendingOrderCheckout(snapshot, context)
                || context.productState() == null || context.productState().selectedSku() == null) return null;
        return productAdvisor.recheckCheckoutSelection(context.productState(), publicAccess);
    }

    public RuntimeResponse checkoutDialogReply(RuntimeResponse result, PreviewContext original,
                                               ReplyLanguagePolicy.State language, BotSnapshot snapshot,
                                               ProductAdvisor.Grounding checkout) {
        if (!checkout.isOrderSelection()) {
            var reply = replyBuilder.productReply(checkout, language);
            if (reply == null) reply = GroundedReplyComposer.safeFallback(language);
            var continuation = checkout.continuation() == null ? null : checkout.continuation().withSelectedSku(null);
            PreviewContext cleared = (original == null ? new PreviewContext(null, null, null, Map.of()) : original.languageOnly())
                    .withLanguage(language)
                    .withProductState(continuation);
            return new RuntimeResponse(reply.text(), result.matchedIntent(), Map.of(), result.matchedNode(),
                    cleared, true, true).withAnswerStatus(reply.status());
        }
        var variables = checkout.selectedProductVariables(language);
        var localized = dialogCoordinator.localizeCheckoutDialog(result, language, snapshot.blueAiCoreEnabled(), variables)
                .withProductState(checkout.continuation());
        var fact = checkout.selectedProduct().orElseThrow();
        var text = CheckoutQuoteText.hasSku(localized.message(), fact.sku())
                ? CheckoutQuoteText.verified(localized.message(), fact, variables.get("selected_price"))
                : java.util.Optional.<String>empty();
        String note = variables.get("selected_sandbox_note");
        String answer = text.map(verified -> note == null || note.isBlank()
                        || verified.toUpperCase(Locale.ROOT).contains("SANDBOX")
                        ? verified
                        : verified + "\n" + note)
                .orElseGet(() -> checkout.orderSelectionFallbackReply(language).orElseThrow());
        return new RuntimeResponse(answer, localized.matchedIntent(), localized.recognizedEntities(), localized.matchedNode(),
                localized.context(), localized.fallback(), localized.dialogHandled(), localized.trace(),
                localized.sources(), localized.contextSources(), localized.answerStatus());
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
                    new GroundedReplyComposer.Reply(localizedRephrase(language), AnswerStatus.NEEDS_DETAILS, false),
                    state);
        }
        if (isGibberish(question)) {
            return new WidgetCoreReply(GroundedReplyComposer.insufficient(language), state);
        }
        return replyBuilder.composeWidgetTurn(snapshot, question, history, language, state);
    }

    private static final java.util.regex.Pattern EXPLICIT_SKU_TOKEN = java.util.regex.Pattern.compile(
            "(?i)(?<![A-Za-z0-9_])(?:BLU-ESIM-[A-Za-z0-9._-]+|"
                    + "SKU\\s*(?:[:=]\\s*[A-Za-z0-9._-]+|(?=[A-Za-z0-9_-]*(?:\\d|-|_))[A-Za-z0-9._-]+|(?-i:[A-Z0-9]{2,}))|"
                    + "(?-i:(?=[A-Z0-9-]*[A-Z])(?=[A-Z0-9-]*\\d)[A-Z0-9]+(?:-[A-Z0-9]+)+))(?![A-Za-z0-9_])");

    public static boolean isOpenComparisonEligibleForTier3(
            ProductAdvisor.Grounding product,
            String question,
            ProductConversationState originalProductState) {
        return product != null
                && product.status() == ProductAdvisor.Status.NEEDS_DETAILS
                && product.details().contains(ProductAdvisor.Detail.COMPARISON)
                && product.facts().isEmpty()
                && (originalProductState == null || originalProductState.displayedSkus().isEmpty())
                && question != null
                && !EXPLICIT_SKU_TOKEN.matcher(question).find();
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
                    new GroundedReplyComposer.Reply(localizedRephrase(language), AnswerStatus.NEEDS_DETAILS, false),
                    state);
        }
        if (isGibberish(question)) {
            return new WidgetCoreReply(GroundedReplyComposer.insufficient(language), state);
        }
        return replyBuilder.composeWidgetKbOnly(snapshot, question, history, language, state);
    }

    private static final Pattern KEYBOARD_SMASH = Pattern.compile(
            "(?i)(?:asdf|sdfg|dfgh|fghj|ghjk|hjkl|qwer|wert|erty|rtyu|tyui|yuio|uiop|zxcv|xcvb|cvbn|vbnm|qazw|wsxe)");
    private static final Pattern REPEATED_LETTER = Pattern.compile("(?i)([a-z])\\1{4,}");
    private static final Pattern CONSONANT_RUN = Pattern.compile("(?i)[bcdfghjklmnpqrstvwxz]{6,}");
    private static final Pattern LATIN_WORD = Pattern.compile("[A-Za-z]+");
    private static final Set<String> SHORT_KNOWN_LATIN_TOKENS = Set.of(
            "ok", "okay", "hi", "hey", "hello", "sim", "esim", "apn", "eid", "imei", "qr",
            "ios", "vip", "pro", "max", "usd", "vnd", "gb", "mb", "tb", "sms", "otp", "fup", "yes", "no");

    static boolean isPureEmojiOrPunctuation(String text) {
        return text != null && !text.isBlank()
                && text.codePoints().noneMatch(cp -> Character.isLetter(cp) || Character.isDigit(cp));
    }

    static boolean isGibberish(String text) {
        if (text == null || text.isBlank() || isPureEmojiOrPunctuation(text)) {
            return false;
        }
        if (text.codePoints().anyMatch(cp -> Character.isLetter(cp)
                && Character.UnicodeScript.of(cp) != Character.UnicodeScript.LATIN)) {
            return false;
        }
        if (EXPLICIT_SKU_TOKEN.matcher(text).find() || text.contains("*#06#")) {
            return false;
        }
        if (LocalLanguageDetector.detect(text) != null || LocalLanguageDetector.detectLatin(text) != null) {
            return false;
        }
        var matcher = LATIN_WORD.matcher(text);
        List<String> words = new ArrayList<>();
        while (matcher.find()) {
            words.add(matcher.group().toLowerCase(Locale.ROOT));
        }
        if (words.isEmpty()) {
            return false;
        }
        if (words.stream().anyMatch(SHORT_KNOWN_LATIN_TOKENS::contains)) {
            return false;
        }
        if (KEYBOARD_SMASH.matcher(text).find() || REPEATED_LETTER.matcher(text).find()) {
            return true;
        }
        return words.stream().anyMatch(word ->
                (word.length() >= 7 && word.chars().noneMatch(ch -> "aeiouy".indexOf(ch) >= 0))
                        || CONSONANT_RUN.matcher(word).find());
    }

    private String localizedRephrase(ReplyLanguagePolicy.State language) {
        return dialogCoordinator.localizeBuiltIn(
                "Mình chưa hiểu yêu cầu này. Bạn thử diễn đạt theo cách khác nhé.", language);
    }

    private RagAnswerResponse handleOrderSelectionAsk(
            String ownerId,
            Conversation conversation,
            RagChatDialogCoordinator.ActiveConfiguration activeConfiguration,
            PreviewContext dialogContext,
            String question,
            ResolvedConversationContext context,
            ProductAdvisor.Grounding product,
            ReplyLanguagePolicy.State language) {
        if (activeConfiguration != null) {
            RagChatDialogCoordinator.DialogEvaluation orderEvaluation = dialogCoordinator.evaluateOrderSelectionDialog(
                    ownerId,
                    conversation,
                    activeConfiguration.snapshot(),
                    dialogContext,
                    question,
                    context,
                    product.selectedProductVariables(language));
            RuntimeResponse orderDialogResponse = orderEvaluation.response();
            if (dialogCoordinator.isOrderCheckoutHandled(activeConfiguration.snapshot(), orderDialogResponse)) {
                RuntimeResponse localized = checkoutDialogReply(
                        orderDialogResponse, dialogContext, language, activeConfiguration.snapshot(), product);
                conversation.updateDialogState(dialogCoordinator.writeDialogState(
                        activeConfiguration, localized.context()));
                boolean usedContext = localized.trace() != null && localized.trace().contextSource() != null;
                AnswerOrigin origin = localized.trace() != null
                        && "CONTEXT_CONFIRMATION".equals(localized.trace().route())
                        ? AnswerOrigin.DIALOG_CONTEXT_CONFIRMATION
                        : AnswerOrigin.DIALOG;
                return replyBuilder.saveAnswer(
                        conversation,
                        question,
                        localized.message(),
                        product.sources(),
                        usedContext ? orderEvaluation.grounding().sources() : List.of(),
                        origin,
                        localized.answerStatus());
            }
        }
        RagChatReplyBuilder.OrderSelectionResult handoff = replyBuilder.composeOrderSelectionHandoff(
                ownerId,
                question,
                context,
                product,
                activeConfiguration == null ? null : activeConfiguration.snapshot().customization(),
                activeConfiguration == null ? null : activeConfiguration.snapshot().name(),
                activeConfiguration == null ? null : activeConfiguration.snapshot().customInstructions(),
                language);
        conversation.updateDialogState(dialogCoordinator.writeDialogState(
                activeConfiguration,
                dialogCoordinator.languageContext(null, language).withProductState(product.continuation())));
        return replyBuilder.saveAnswer(
                conversation,
                question,
                handoff.reply().text(),
                handoff.sources(),
                context.sources(),
                AnswerOrigin.CORE,
                handoff.reply().status());
    }

    private RuntimeResponse handleOrderSelectionPreview(
            String ownerId,
            Conversation selected,
            BotSnapshot snapshot,
            PreviewRequest request,
            ResolvedConversationContext base,
            ProductAdvisor.Grounding product,
            ReplyLanguagePolicy.State language) {
        List<String> visitedNodes = List.of();
        if (snapshot != null && snapshot.isDialogEnabled()) {
            RagChatDialogCoordinator.DialogEvaluation orderEvaluation = dialogCoordinator.evaluateOrderSelectionDialog(
                    ownerId,
                    selected,
                    snapshot,
                    dialogCoordinator.languageContext(request.context(), language),
                    request.message(),
                    base,
                    product.selectedProductVariables(language));
            RuntimeResponse orderResult = orderEvaluation.response();
            visitedNodes = orderResult.trace() == null ? List.of() : orderResult.trace().visitedNodes();
            if (dialogCoordinator.isOrderCheckoutHandled(snapshot, orderResult)) {
                List<ConversationContextSourceResponse> orderContextSources = orderEvaluation.grounding().sources().stream()
                        .map(ConversationContextSourceResponse::from)
                        .toList();
                return checkoutDialogReply(orderResult, request.context(), language, snapshot, product)
                        .withEvidence(product.sources(), orderContextSources);
            }
        }
        ResolvedConversationContext context = dialogCoordinator.boundPreviewContext(base, request.history());
        List<ConversationContextSourceResponse> contextSources = base.sources().stream()
                .map(ConversationContextSourceResponse::from)
                .toList();
        try {
            RagChatReplyBuilder.OrderSelectionResult handoff = replyBuilder.composeOrderSelectionHandoff(
                    ownerId,
                    request.message(),
                    context,
                    product,
                    snapshot == null ? null : snapshot.customization(),
                    snapshot == null ? null : snapshot.name(),
                    snapshot == null ? null : snapshot.customInstructions(),
                    language);
            return new RuntimeResponse(
                    handoff.reply().text(), null, Map.of(), "BlueAI Core",
                    dialogCoordinator.languageContext(null, language).withProductState(product.continuation()),
                    handoff.reply().fallback())
                    .withTrace(new DialogTrace(
                            "CORE",
                            "Đã chuyển lượt chọn mua sản phẩm sang BlueAI Core với dữ kiện SKU đã xác minh.",
                            visitedNodes,
                            Map.of(),
                            null))
                    .withEvidence(handoff.sources(), contextSources)
                    .withAnswerStatus(handoff.reply().status());
        } catch (ApiException unavailable) {
            if (unavailable.getStatus() == HttpStatus.TOO_MANY_REQUESTS
                    || (unavailable.getCode() != null && unavailable.getCode().startsWith("AI_"))) {
                throw unavailable;
            }
            String fallbackText = product.orderSelectionFallbackReply(language).orElseThrow();
            return new RuntimeResponse(
                    fallbackText, null, Map.of(), "BlueAI Core",
                    dialogCoordinator.languageContext(null, language).withProductState(product.continuation()),
                    false)
                    .withTrace(new DialogTrace(
                            "CORE",
                            "Đã trả về thông tin xác nhận gói sản phẩm đã chọn từ danh mục.",
                            visitedNodes,
                            Map.of(),
                            null))
                    .withEvidence(product.sources(), contextSources)
                    .withAnswerStatus(AnswerStatus.ANSWERED);
        }
    }

    private User requireActiveUser(String ownerId) {
        User user = userRepository.findById(ownerId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "USER_NOT_FOUND", "User no longer exists."));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "USER_DISABLED", "User account is disabled.");
        }
        return user;
    }

    private Conversation findOwnedConversation(String ownerId, String conversationId) {
        return conversationRepository.findByIdAndOwner_Id(conversationId, ownerId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND, "CONVERSATION_NOT_FOUND", "Conversation was not found."));
    }
}
