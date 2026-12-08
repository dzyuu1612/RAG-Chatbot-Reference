package com.blueai.rag.chat.service;

import com.blueai.auth.exception.ApiException;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.pipeline.tier3.ProductCatalogToolAgent;
import com.blueai.rag.chat.dto.ConversationContextSourceResponse;
import com.blueai.rag.chat.dto.RagAnswerResponse;
import com.blueai.rag.chat.dto.RagSourceResponse;
import com.blueai.rag.chat.guard.CheckoutQuoteText;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.rag.context.ResolvedConversationContext;
import com.blueai.rag.conversation.model.AnswerOrigin;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.blueai.rag.conversation.model.Conversation;
import com.blueai.studio.dto.BotStudioDtos.DialogTrace;
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.dto.BotStudioDtos.PreviewRequest;
import com.blueai.studio.dto.BotStudioDtos.RuntimeResponse;
import com.blueai.studio.service.BotSnapshot;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Shared turn-routing helpers for ask, preview, order-selection handoff, and checkout dialogs,
 * keeping {@link RagChatService} concise and focused on public entrypoints, auth, and quotas.
 */
final class RagChatTurnPipeline {

    private final RagChatDialogCoordinator dialogCoordinator;
    private final RagChatReplyBuilder replyBuilder;
    private final Supplier<ProductAdvisor> productAdvisorSupplier;

    RagChatTurnPipeline(
            RagChatDialogCoordinator dialogCoordinator,
            RagChatReplyBuilder replyBuilder,
            Supplier<ProductAdvisor> productAdvisorSupplier) {
        this.dialogCoordinator = dialogCoordinator;
        this.replyBuilder = replyBuilder;
        this.productAdvisorSupplier = productAdvisorSupplier;
    }

    String localizedRephrase(ReplyLanguagePolicy.State language) {
        return dialogCoordinator.localizeBuiltIn(
                "Mình chưa hiểu yêu cầu này. Bạn thử diễn đạt theo cách khác nhé.", language);
    }

    ProductAdvisor.Grounding pendingCheckoutProduct(BotSnapshot snapshot, PreviewContext context, boolean publicAccess) {
        ProductAdvisor advisor = productAdvisorSupplier.get();
        if (advisor == null || snapshot == null || !snapshot.isDialogEnabled()
                || Boolean.FALSE.equals(snapshot.blueAiCoreEnabled())
                || !dialogCoordinator.hasPendingOrderCheckout(snapshot, context)
                || context.productState() == null || context.productState().selectedSku() == null) {
            return null;
        }
        return advisor.recheckCheckoutSelection(context.productState(), publicAccess);
    }

    RuntimeResponse checkoutDialogReply(RuntimeResponse result, PreviewContext original,
                                        ReplyLanguagePolicy.State language, BotSnapshot snapshot,
                                        ProductAdvisor.Grounding checkout) {
        if (!checkout.isOrderSelection()) {
            var reply = replyBuilder.productReply(checkout, language);
            if (reply == null) {
                reply = GroundedReplyComposer.safeFallback(language);
            }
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
                : Optional.<String>empty();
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

    RagAnswerResponse handleOrderSelectionAsk(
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

    RuntimeResponse handleOrderSelectionPreview(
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

    RagAnswerResponse resolveAskTier3AndKb(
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
            boolean coreEnabled) {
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
                        language,
                        originalProductState);
                ProductConversationState nextKbState = (RagChatReplyBuilder.shouldClearProductStateOnKbTurn(question)
                        || TripPlannerQueryEnricher.shouldClearIncompleteProductState(question, originalProductState))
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

    RuntimeResponse resolvePreviewTier3AndKb(
            String ownerId,
            Conversation selected,
            BotSnapshot snapshot,
            PreviewRequest request,
            ResolvedConversationContext base,
            RuntimeResponse result,
            List<ConversationContextSourceResponse> contextSources,
            ReplyLanguagePolicy.State language,
            ProductConversationState originalProductState,
            ProductAdvisor.Grounding deferredTier1Comparison) {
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
                    String kbQuery = TripPlannerQueryEnricher.enrichForKbRetrieval(
                            context.retrievalQuery(), context, replyBuilder.isConversationalModeEnabled());
                    List<RagSourceResponse> sources = context.contextRecall()
                            ? List.of()
                            : replyBuilder.toVerifiedSources(ownerId, replyBuilder.retrieve(ownerId, kbQuery));
                    GroundedReplyComposer.Reply reply = replyBuilder.askLlm(
                            request.message(), context, sources, snapshot.customization(),
                            snapshot.name(), snapshot.customInstructions(), language, originalProductState);
                    ProductConversationState nextKbState = (RagChatReplyBuilder.shouldClearProductStateOnKbTurn(request.message())
                            || TripPlannerQueryEnricher.shouldClearIncompleteProductState(request.message(), originalProductState))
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
}
