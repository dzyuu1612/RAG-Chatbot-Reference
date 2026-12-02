package com.blueai.rag.chat.service;

import com.blueai.auth.exception.ApiException;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserStatus;
import com.blueai.auth.repository.UserRepository;
import com.blueai.product.ProductAdvisor;
import com.blueai.product.ProductConversationState;
import com.blueai.quota.AiTokenQuotaService;
import com.blueai.rag.chat.RagChatProperties;
import com.blueai.rag.chat.dto.AskQuestionRequest;
import com.blueai.rag.chat.dto.ConversationContextSourceResponse;
import com.blueai.rag.chat.dto.RagAnswerResponse;
import com.blueai.rag.chat.dto.RagSourceResponse;
import com.blueai.rag.context.ConversationContextService;
import com.blueai.rag.context.ResolvedConversationContext;
import com.blueai.rag.conversation.model.AnswerOrigin;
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
import java.util.Map;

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
    private GroundedReplyComposer replyComposer;

    @Autowired
    public void setReplyComposer(GroundedReplyComposer replyComposer) {
        this.replyComposer = replyComposer;
    }

    @Autowired
    public void setProductAdvisor(ProductAdvisor productAdvisor) {
        this.productAdvisor = productAdvisor;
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
                () -> this.productAdvisor);
    }

    @Transactional
    public RagAnswerResponse ask(String ownerId, String conversationId, AskQuestionRequest request) {
        BilingualReplyService.bindLanguage(ReplyLanguagePolicy.resolve(request.question(), null, List.of()));
        requireActiveUser(ownerId);
        checkUserQuota(ownerId);
        Conversation conversation = findOwnedConversation(ownerId, conversationId);
        String question = request.question().trim();
        RagChatDialogCoordinator.ActiveConfiguration activeConfiguration = dialogCoordinator.loadActiveConfiguration();
        PreviewContext dialogContext = dialogCoordinator.readDialogContext(
                conversation.getDialogStateJson(), activeConfiguration);
        ResolvedConversationContext context = conversationContextService.resolve(
                ownerId, conversation, dialogCoordinator.contextLookupQuestion(question, dialogContext));
        ReplyLanguagePolicy.State language = dialogCoordinator.resolveLanguage(question, dialogContext, context);
        BilingualReplyService.bindLanguage(language);
        dialogContext = dialogCoordinator.languageContext(dialogContext, language);
        // Verified product advice/clarification precedes broad Dialog purchase intents.
        // Core-off bots retain their configured operational flow.
        if (activeConfiguration == null || !Boolean.FALSE.equals(activeConfiguration.snapshot().blueAiCoreEnabled())) {
            ProductAdvisor.Grounding product = replyBuilder.products(question, context, dialogContext.productState());
            var verified = replyBuilder.productReply(product, language);
            if (verified != null) {
                conversation.updateDialogState(dialogCoordinator.writeDialogState(
                        activeConfiguration,
                        dialogCoordinator.languageContext(null, language).withProductState(product.continuation())));
                return replyBuilder.saveAnswer(
                        conversation, question, verified.text(), product.sources(),
                        context.sources(), AnswerOrigin.CORE, verified.status());
            }
        }
        RagChatDialogCoordinator.DialogEvaluation evaluation = activeConfiguration == null
                ? null
                : dialogCoordinator.evaluateDialog(
                        ownerId, conversation, activeConfiguration.snapshot(), dialogContext, question, context);
        RuntimeResponse dialogResponse = evaluation == null ? null : evaluation.response();

        // Dialog routing runs before the shared RAG/LLM runtime. A pending slot
        // or irrelevant response is terminal for this turn.
        if (activeConfiguration != null
                && dialogCoordinator.isDialogHandled(dialogResponse, activeConfiguration.snapshot().blueAiCoreEnabled())) {
            dialogResponse = dialogCoordinator.localizeDialog(
                    dialogResponse, language, activeConfiguration.snapshot().blueAiCoreEnabled()).withProductState(null);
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

        ProductAdvisor.Grounding productSnapshot = replyBuilder.products(question, context, dialogContext.productState());
        GroundedReplyComposer.Reply reply = replyBuilder.productReply(productSnapshot, language);
        List<RagChatReplyBuilder.RetrievedChunk> chunks = context.contextRecall() || reply != null
                ? List.of()
                : replyBuilder.retrieve(ownerId, context.retrievalQuery());
        List<RagSourceResponse> sources = reply == null
                ? replyBuilder.toVerifiedSources(ownerId, chunks)
                : productSnapshot.sources();
        if (reply == null) {
            reply = replyBuilder.askLlm(
                    question, context, sources,
                    activeConfiguration == null ? null : activeConfiguration.snapshot().customization(),
                    activeConfiguration == null ? null : activeConfiguration.snapshot().name(),
                    activeConfiguration == null ? null : activeConfiguration.snapshot().customInstructions(),
                    language);
        }
        conversation.updateDialogState(dialogCoordinator.writeDialogState(
                activeConfiguration,
                dialogCoordinator.languageContext(
                        dialogResponse == null ? null : dialogResponse.context(), language)
                        .withProductState(productSnapshot.continuation())));
        return replyBuilder.saveAnswer(
                conversation, question, reply.text(), sources,
                context.sources(), AnswerOrigin.CORE, reply.status());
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
        ReplyLanguagePolicy.State language = dialogCoordinator.resolveLanguage(request.message(), request.context(), base);
        BilingualReplyService.bindLanguage(language);
        if (!Boolean.FALSE.equals(snapshot.blueAiCoreEnabled())) {
            List<LlmChatMessage> productHistory = new ArrayList<>();
            base.recentHistory().forEach(item -> productHistory.add(
                    new LlmChatMessage(item.role() == MessageRole.USER ? "user" : "assistant", item.content())));
            request.history().forEach(item -> productHistory.add(new LlmChatMessage(item.role(), item.content())));
            var product = replyBuilder.products(
                    request.message(), productHistory, false,
                    request.context() == null ? null : request.context().productState());
            var verified = replyBuilder.productReply(product, language);
            if (verified != null) {
                return new RuntimeResponse(
                        verified.text(), null, Map.of(), "BlueAI Core",
                        dialogCoordinator.languageContext(null, language).withProductState(product.continuation()),
                        verified.fallback())
                        .withEvidence(product.sources(), List.of())
                        .withAnswerStatus(verified.status());
            }
        }
        RagChatDialogCoordinator.DialogEvaluation evaluation = dialogCoordinator.evaluateDialog(
                ownerId, selected, snapshot,
                dialogCoordinator.languageContext(request.context(), language),
                request.message(), base);
        RuntimeResponse result = evaluation.response();
        List<ConversationContextSourceResponse> contextSources = evaluation.grounding().sources().stream()
                .map(ConversationContextSourceResponse::from)
                .toList();
        if (dialogCoordinator.isDialogHandled(result, snapshot.blueAiCoreEnabled())) {
            return dialogCoordinator.localizeDialog(result, language, snapshot.blueAiCoreEnabled())
                    .withProductState(null)
                    .withEvidence(List.of(), contextSources);
        }

        ResolvedConversationContext context = dialogCoordinator.boundPreviewContext(base, request.history());
        try {
            ProductAdvisor.Grounding productSnapshot = replyBuilder.products(
                    request.message(), context, request.context() == null ? null : request.context().productState());
            GroundedReplyComposer.Reply reply = replyBuilder.productReply(productSnapshot, language);
            List<RagSourceResponse> sources = reply != null
                    ? productSnapshot.sources()
                    : context.contextRecall()
                            ? List.of()
                            : replyBuilder.toVerifiedSources(ownerId, replyBuilder.retrieve(ownerId, context.retrievalQuery()));
            if (reply == null) {
                reply = replyBuilder.askLlm(
                        request.message(), context, sources, snapshot.customization(),
                        snapshot.name(), snapshot.customInstructions(), language);
            }
            return new RuntimeResponse(
                    reply.text(), result.matchedIntent(), result.recognizedEntities(), "BlueAI Core",
                    dialogCoordinator.languageContext(result.context(), language)
                            .withProductState(productSnapshot.continuation()),
                    reply.fallback())
                    .withTrace(new DialogTrace(
                            "CORE",
                            "Không có nhánh Dialog phù hợp; đã gọi AI với context được giới hạn và nguồn KB.",
                            result.trace() == null ? List.of() : result.trace().visitedNodes(),
                            Map.of(),
                            null))
                    .withEvidence(sources, contextSources)
                    .withAnswerStatus(reply.status());
        } catch (ApiException unavailable) {
            if (unavailable.getCode().startsWith("AI_")) {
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

    public WidgetCoreReply productForWidgetTurn(
            BotSnapshot snapshot,
            String question,
            List<LlmChatMessage> history,
            ReplyLanguagePolicy.State language,
            ProductConversationState state) {
        if (Boolean.FALSE.equals(snapshot.blueAiCoreEnabled())) {
            return null;
        }
        requireActiveUser(snapshot.ownerId());
        var product = replyBuilder.products(question, history, true, state);
        var reply = replyBuilder.productReply(product, language);
        return reply == null ? null : new WidgetCoreReply(reply, product.continuation());
    }

    public WidgetCoreReply answerForWidgetTurn(
            BotSnapshot snapshot,
            String question,
            List<LlmChatMessage> history,
            ReplyLanguagePolicy.State language,
            ProductConversationState state) {
        BilingualReplyService.bindLanguage(language);
        requireActiveUser(snapshot.ownerId());
        return replyBuilder.composeWidgetTurn(snapshot, question, history, language, state);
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
