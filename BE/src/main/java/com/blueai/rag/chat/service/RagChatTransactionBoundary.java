package com.blueai.rag.chat.service;

import com.blueai.auth.exception.ApiException;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserStatus;
import com.blueai.auth.repository.UserRepository;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.pipeline.tier3.ProductCatalogToolAgent;
import com.blueai.rag.chat.dto.ConversationContextSourceResponse;
import com.blueai.rag.chat.dto.RagAnswerResponse;
import com.blueai.rag.chat.dto.RagSourceResponse;
import com.blueai.rag.chat.guard.ChatInputGuard;
import com.blueai.rag.chat.locale.BilingualReplyService;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.rag.context.ConversationContextService;
import com.blueai.rag.context.ConversationContextSource;
import com.blueai.rag.context.ResolvedConversationContext;
import com.blueai.rag.conversation.dto.ConversationMessageResponse;
import com.blueai.rag.conversation.event.ConversationTurnCompletedEvent;
import com.blueai.rag.conversation.model.AnswerOrigin;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.blueai.rag.conversation.model.Conversation;
import com.blueai.rag.conversation.model.ConversationMessage;
import com.blueai.rag.conversation.model.MessageEvidence;
import com.blueai.rag.conversation.model.MessageRole;
import com.blueai.rag.conversation.repository.ConversationMessageRepository;
import com.blueai.rag.conversation.repository.ConversationRepository;
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.dto.BotStudioDtos.RuntimeResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Isolates short read and write database transactions for {@link RagChatService#ask}
 * so Hikari connections are never held across outbound LLM or retrieval HTTP calls.
 */
@Service
public class RagChatTransactionBoundary {

    private final UserRepository userRepository;
    private final ConversationRepository conversationRepository;
    private final ConversationMessageRepository messageRepository;
    private final ConversationContextService conversationContextService;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate readTransactionTemplate;
    private final TransactionTemplate writeTransactionTemplate;

    @Autowired
    public RagChatTransactionBoundary(
            UserRepository userRepository,
            ConversationRepository conversationRepository,
            ConversationMessageRepository messageRepository,
            ConversationContextService conversationContextService,
            ApplicationEventPublisher eventPublisher,
            @Autowired(required = false) PlatformTransactionManager transactionManager) {
        this.userRepository = userRepository;
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.conversationContextService = conversationContextService;
        this.eventPublisher = eventPublisher;
        if (transactionManager == null) {
            this.readTransactionTemplate = null;
            this.writeTransactionTemplate = null;
            return;
        }
        TransactionTemplate readTx = new TransactionTemplate(transactionManager);
        readTx.setReadOnly(true);
        this.readTransactionTemplate = readTx;
        this.writeTransactionTemplate = new TransactionTemplate(transactionManager);
    }

    User requireActiveUser(String ownerId) {
        return inReadTransaction(() -> {
            User user = userRepository.findById(ownerId)
                    .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "USER_NOT_FOUND", "User no longer exists."));
            if (user.getStatus() != UserStatus.ACTIVE) {
                throw new ApiException(HttpStatus.FORBIDDEN, "USER_DISABLED", "User account is disabled.");
            }
            return user;
        });
    }

    Conversation findOwnedConversation(String ownerId, String conversationId) {
        return inReadTransaction(() -> findOwnedConversationDirect(ownerId, conversationId));
    }

    void bindSavedConversationLocale(
            String ownerId,
            String conversationId,
            String question,
            RagChatDialogCoordinator dialogCoordinator) {
        inReadTransaction(() -> {
            conversationRepository.findByIdAndOwner_Id(conversationId, ownerId).ifPresent(conversation -> {
                RagChatDialogCoordinator.ActiveConfiguration activeConfiguration =
                        dialogCoordinator.loadActiveConfiguration();
                PreviewContext dialogContext = dialogCoordinator.readDialogContext(
                        conversation.getDialogStateJson(), activeConfiguration);
                BilingualReplyService.bindLanguage(ReplyLanguagePolicy.resolve(
                        question,
                        dialogContext == null ? null : dialogContext.languageState(),
                        List.of()));
            });
            return null;
        });
    }

    AskContext loadAskContext(
            String ownerId,
            String conversationId,
            String question,
            RagChatDialogCoordinator dialogCoordinator) {
        return inReadTransaction(() -> {
            Conversation conversation = findOwnedConversationDirect(ownerId, conversationId);
            RagChatDialogCoordinator.ActiveConfiguration activeConfiguration =
                    dialogCoordinator.loadActiveConfiguration();
            PreviewContext dialogContext = dialogCoordinator.readDialogContext(
                    conversation.getDialogStateJson(), activeConfiguration);
            ResolvedConversationContext context = conversationContextService.resolve(
                    ownerId, conversation, dialogCoordinator.contextLookupQuestion(question, dialogContext));
            ReplyLanguagePolicy.State language = dialogCoordinator.resolveLanguage(question, dialogContext, context);
            return new AskContext(conversation, activeConfiguration, dialogContext, context, language);
        });
    }

    /** Executes non-transactional Phase 2 routing/HTTP/LLM work using detached Phase 1 snapshots. */
    AskOutcome executeAskPhase2(
            String ownerId,
            String question,
            AskContext phase1,
            RagChatDialogCoordinator dialogCoordinator,
            RagChatReplyBuilder replyBuilder,
            RagChatTurnPipeline turnPipeline) {
        Conversation conversation = phase1.conversation();
        RagChatDialogCoordinator.ActiveConfiguration activeConfiguration = phase1.activeConfiguration();
        PreviewContext dialogContext = phase1.dialogContext();
        ResolvedConversationContext context = phase1.context();
        ReplyLanguagePolicy.State language = phase1.language();
        ProductConversationState originalProductState = dialogContext == null ? null : dialogContext.productState();
        ProductAdvisor.Grounding deferredTier1Comparison = null;
        boolean coreEnabled = activeConfiguration == null
                || !Boolean.FALSE.equals(activeConfiguration.snapshot().blueAiCoreEnabled());
        if (coreEnabled) {
            if (ChatInputGuard.isPureEmojiOrPunctuation(question) || question.isBlank()) {
                return new AskOutcome(
                        dialogCoordinator.languageContext(dialogContext, language).withProductState(originalProductState),
                        question, turnPipeline.localizedRephrase(language), List.of(), List.of(),
                        AnswerOrigin.CORE, AnswerStatus.NEEDS_DETAILS);
            }
            if (ChatInputGuard.isGibberish(question)) {
                var insufficient = GroundedReplyComposer.insufficient(language);
                return new AskOutcome(
                        dialogCoordinator.languageContext(dialogContext, language).withProductState(originalProductState),
                        question, insufficient.text(), List.of(), List.of(),
                        AnswerOrigin.CORE, AnswerStatus.INSUFFICIENT_EVIDENCE);
            }
            ProductAdvisor.Grounding product = replyBuilder.products(question, context, originalProductState);
            if (product.isOrderSelection()) {
                return computeOrderSelectionOutcome(
                        ownerId, conversation, activeConfiguration, dialogContext, question, context,
                        product, language, dialogCoordinator, replyBuilder, turnPipeline);
            }
            if (isEligibleForTier1LlmConsultation(replyBuilder, product)) {
                var consultation = replyBuilder.composeTier1CatalogConsultation(
                        ownerId, question, context, product,
                        activeConfiguration == null ? null : activeConfiguration.snapshot().customization(),
                        activeConfiguration == null ? null : activeConfiguration.snapshot().name(),
                        activeConfiguration == null ? null : activeConfiguration.snapshot().customInstructions(),
                        language);
                return new AskOutcome(
                        dialogCoordinator.languageContext(null, language).withProductState(product.continuation()),
                        question, consultation.reply().text(), consultation.sources(), context.sources(),
                        AnswerOrigin.CORE, consultation.reply().status());
            }
            var verified = replyBuilder.productReply(product, language);
            if (verified != null) {
                if (ChatInputGuard.isOpenComparisonEligibleForTier3(product, question, originalProductState)) {
                    deferredTier1Comparison = product;
                } else {
                    return new AskOutcome(
                            dialogCoordinator.languageContext(null, language).withProductState(product.continuation()),
                            question, verified.text(), product.sources(), context.sources(),
                            AnswerOrigin.CORE, verified.status());
                }
            }
        }
        var checkout = activeConfiguration == null
                ? null
                : turnPipeline.pendingCheckoutProduct(activeConfiguration.snapshot(), dialogContext, false);
        RagChatDialogCoordinator.DialogEvaluation evaluation = activeConfiguration == null
                ? null
                : dialogCoordinator.evaluateOrderSelectionDialog(
                        ownerId, conversation, activeConfiguration.snapshot(), dialogContext, question, context,
                        checkout == null ? Map.of() : checkout.selectedProductVariables(language));
        RuntimeResponse dialogResponse = evaluation == null ? null : evaluation.response();

        if (activeConfiguration != null
                && dialogCoordinator.isDialogHandled(dialogResponse, activeConfiguration.snapshot().blueAiCoreEnabled())) {
            boolean continuesCheckout = checkout != null
                    && dialogCoordinator.isOrderCheckoutHandled(activeConfiguration.snapshot(), dialogResponse);
            dialogResponse = continuesCheckout
                    ? turnPipeline.checkoutDialogReply(
                            dialogResponse, dialogContext, language, activeConfiguration.snapshot(), checkout)
                    : dialogCoordinator.localizeDialog(
                                    dialogResponse, language, activeConfiguration.snapshot().blueAiCoreEnabled())
                            .withProductState(null);
            boolean usedContext = dialogResponse.trace() != null && dialogResponse.trace().contextSource() != null;
            AnswerOrigin origin = dialogResponse.trace() != null
                    && "CONTEXT_CONFIRMATION".equals(dialogResponse.trace().route())
                    ? AnswerOrigin.DIALOG_CONTEXT_CONFIRMATION
                    : AnswerOrigin.DIALOG;
            return new AskOutcome(
                    dialogResponse.context(), question, dialogResponse.message(), List.of(),
                    usedContext ? evaluation.grounding().sources() : List.of(),
                    origin, dialogResponse.answerStatus());
        }

        return computeTier3AndKbOutcome(
                ownerId, conversation, activeConfiguration, dialogContext, question, context,
                dialogResponse, language, originalProductState, deferredTier1Comparison, coreEnabled,
                dialogCoordinator, replyBuilder, turnPipeline);
    }

    private AskOutcome computeOrderSelectionOutcome(
            String ownerId,
            Conversation conversation,
            RagChatDialogCoordinator.ActiveConfiguration activeConfiguration,
            PreviewContext dialogContext,
            String question,
            ResolvedConversationContext context,
            ProductAdvisor.Grounding product,
            ReplyLanguagePolicy.State language,
            RagChatDialogCoordinator dialogCoordinator,
            RagChatReplyBuilder replyBuilder,
            RagChatTurnPipeline turnPipeline) {
        if (activeConfiguration != null) {
            RagChatDialogCoordinator.DialogEvaluation orderEvaluation = dialogCoordinator.evaluateOrderSelectionDialog(
                    ownerId, conversation, activeConfiguration.snapshot(), dialogContext,
                    question, context, product.selectedProductVariables(language));
            RuntimeResponse orderDialogResponse = orderEvaluation.response();
            if (dialogCoordinator.isOrderCheckoutHandled(activeConfiguration.snapshot(), orderDialogResponse)) {
                RuntimeResponse localized = turnPipeline.checkoutDialogReply(
                        orderDialogResponse, dialogContext, language, activeConfiguration.snapshot(), product);
                boolean usedContext = localized.trace() != null && localized.trace().contextSource() != null;
                AnswerOrigin origin = localized.trace() != null
                        && "CONTEXT_CONFIRMATION".equals(localized.trace().route())
                        ? AnswerOrigin.DIALOG_CONTEXT_CONFIRMATION
                        : AnswerOrigin.DIALOG;
                return new AskOutcome(
                        localized.context(), question, localized.message(), product.sources(),
                        usedContext ? orderEvaluation.grounding().sources() : List.of(),
                        origin, localized.answerStatus());
            }
        }
        RagChatReplyBuilder.OrderSelectionResult handoff = replyBuilder.composeOrderSelectionHandoff(
                ownerId, question, context, product,
                activeConfiguration == null ? null : activeConfiguration.snapshot().customization(),
                activeConfiguration == null ? null : activeConfiguration.snapshot().name(),
                activeConfiguration == null ? null : activeConfiguration.snapshot().customInstructions(),
                language);
        return new AskOutcome(
                dialogCoordinator.languageContext(null, language).withProductState(product.continuation()),
                question, handoff.reply().text(), handoff.sources(), context.sources(),
                AnswerOrigin.CORE, handoff.reply().status());
    }

    private AskOutcome computeTier3AndKbOutcome(
            String ownerId,
            Conversation conversation,
            RagChatDialogCoordinator.ActiveConfiguration activeConfiguration,
            PreviewContext dialogContext,
            String question,
            ResolvedConversationContext context,
            RuntimeResponse dialogResponse,
            ReplyLanguagePolicy.State language,
            ProductConversationState originalProductState,
            ProductAdvisor.Grounding deferredTier1Comparison,
            boolean coreEnabled,
            RagChatDialogCoordinator dialogCoordinator,
            RagChatReplyBuilder replyBuilder,
            RagChatTurnPipeline turnPipeline) {
        ProductCatalogToolAgent.Resolution tier3 = coreEnabled
                ? replyBuilder.resolveTier3CatalogFallback(question, context, originalProductState)
                : ProductCatalogToolAgent.Resolution.passToKb();
        return switch (tier3.outcome()) {
            case ORDER_SELECTION -> computeOrderSelectionOutcome(
                    ownerId, conversation, activeConfiguration, dialogContext, question, context,
                    tier3.grounding(), language, dialogCoordinator, replyBuilder, turnPipeline);
            case DETERMINISTIC -> {
                ProductAdvisor.Grounding grounding = tier3.grounding();
                GroundedReplyComposer.Reply reply = replyBuilder.productReply(grounding, language);
                if (reply == null) {
                    reply = GroundedReplyComposer.safeFallback(language);
                }
                yield new AskOutcome(
                        dialogCoordinator.languageContext(
                                        dialogResponse == null ? null : dialogResponse.context(), language)
                                .withProductState(grounding.continuation()),
                        question, reply.text(), grounding.sources(), context.sources(),
                        AnswerOrigin.CORE, reply.status());
            }
            case CATALOG_CONSULTATION -> {
                ProductAdvisor.Grounding grounding = tier3.grounding();
                RagChatReplyBuilder.OrderSelectionResult consultation = replyBuilder.composeProductConsultation(
                        ownerId, question, context, tier3,
                        activeConfiguration == null ? null : activeConfiguration.snapshot().customization(),
                        activeConfiguration == null ? null : activeConfiguration.snapshot().name(),
                        activeConfiguration == null ? null : activeConfiguration.snapshot().customInstructions(),
                        language);
                yield new AskOutcome(
                        dialogCoordinator.languageContext(
                                        dialogResponse == null ? null : dialogResponse.context(), language)
                                .withProductState(grounding.continuation()),
                        question, consultation.reply().text(), consultation.sources(), context.sources(),
                        AnswerOrigin.CORE, consultation.reply().status());
            }
            case PASS_TO_KB -> {
                if (deferredTier1Comparison != null) {
                    var deferredReply = replyBuilder.productReply(deferredTier1Comparison, language);
                    if (deferredReply != null) {
                        yield new AskOutcome(
                                dialogCoordinator.languageContext(null, language)
                                        .withProductState(deferredTier1Comparison.continuation()),
                                question, deferredReply.text(), deferredTier1Comparison.sources(), context.sources(),
                                AnswerOrigin.CORE, deferredReply.status());
                    }
                }
                String kbQuery = TripPlannerQueryEnricher.enrichForKbRetrieval(
                        context.retrievalQuery(), context, replyBuilder.isConversationalModeEnabled());
                List<RagKnowledgeRetriever.RetrievedChunk> chunks = context.contextRecall()
                        ? List.of()
                        : replyBuilder.retrieve(ownerId, kbQuery);
                List<RagSourceResponse> sources = replyBuilder.toVerifiedSources(ownerId, chunks);
                GroundedReplyComposer.Reply reply = replyBuilder.askLlm(
                        question, context, sources,
                        activeConfiguration == null ? null : activeConfiguration.snapshot().customization(),
                        activeConfiguration == null ? null : activeConfiguration.snapshot().name(),
                        activeConfiguration == null ? null : activeConfiguration.snapshot().customInstructions(),
                        language, originalProductState);
                ProductConversationState nextKbState = (RagChatReplyBuilder.shouldClearProductStateOnKbTurn(question)
                        || TripPlannerQueryEnricher.shouldClearIncompleteProductState(question, originalProductState))
                        ? null
                        : originalProductState;
                yield new AskOutcome(
                        dialogCoordinator.languageContext(
                                        dialogResponse == null ? null : dialogResponse.context(), language)
                                .withProductState(nextKbState),
                        question, reply.text(), sources, context.sources(),
                        AnswerOrigin.CORE, reply.status());
            }
        };
    }

    private static boolean isEligibleForTier1LlmConsultation(
            RagChatReplyBuilder replyBuilder, ProductAdvisor.Grounding product) {
        return replyBuilder.isConversationalModeEnabled()
                && product != null
                && product.status() == ProductAdvisor.Status.MATCHES
                && !product.isOrderSelection()
                && !product.details().contains(ProductAdvisor.Detail.BROWSE)
                && !product.facts().isEmpty();
    }

    RagAnswerResponse saveAskOutcome(
            String ownerId,
            String conversationId,
            RagChatDialogCoordinator.ActiveConfiguration activeConfiguration,
            AskOutcome outcome,
            RagChatDialogCoordinator dialogCoordinator) {
        return inWriteTransaction(() -> {
            Conversation conversation = findOwnedConversationDirect(ownerId, conversationId);
            conversation.updateDialogState(dialogCoordinator.writeDialogState(
                    activeConfiguration, outcome.nextContext()));
            ConversationMessage userMessage = messageRepository.save(new ConversationMessage(
                    conversation, MessageRole.USER, outcome.question()));
            ConversationMessage pendingAssistant = new ConversationMessage(
                    conversation,
                    MessageRole.ASSISTANT,
                    outcome.answer(),
                    new MessageEvidence(
                            outcome.sources(),
                            outcome.contextSources().stream().map(ConversationContextSourceResponse::from).toList(),
                            outcome.origin()));
            pendingAssistant.setAnswerStatus(outcome.status());
            ConversationMessage assistantMessage = messageRepository.save(pendingAssistant);
            conversation.touch();
            conversationRepository.save(conversation);
            // Pure Dialog turns must remain zero-AI even after the history becomes long.
            // Publishing inside the write transaction triggers AFTER_COMMIT summary listeners.
            if (outcome.origin() == AnswerOrigin.CORE
                    && outcome.status() == AnswerStatus.ANSWERED
                    && outcome.sources().stream().noneMatch(source -> "PRODUCT_CATALOG".equals(source.sourceType()))) {
                eventPublisher.publishEvent(new ConversationTurnCompletedEvent(conversation.getId()));
            }
            return new RagAnswerResponse(
                    ConversationMessageResponse.from(userMessage),
                    ConversationMessageResponse.from(assistantMessage),
                    outcome.sources(),
                    outcome.contextSources().stream().map(ConversationContextSourceResponse::from).toList());
        });
    }

    private Conversation findOwnedConversationDirect(String ownerId, String conversationId) {
        return conversationRepository.findByIdAndOwner_Id(conversationId, ownerId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND, "CONVERSATION_NOT_FOUND", "Conversation was not found."));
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

    record AskContext(
            Conversation conversation,
            RagChatDialogCoordinator.ActiveConfiguration activeConfiguration,
            PreviewContext dialogContext,
            ResolvedConversationContext context,
            ReplyLanguagePolicy.State language) {
    }

    record AskOutcome(
            PreviewContext nextContext,
            String question,
            String answer,
            List<RagSourceResponse> sources,
            List<ConversationContextSource> contextSources,
            AnswerOrigin origin,
            AnswerStatus status) {
    }
}
