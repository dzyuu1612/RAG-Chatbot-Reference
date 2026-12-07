package com.blueai.rag.chat.service;

import com.blueai.rag.chat.locale.BilingualReplyService;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.auth.exception.ApiException;
import com.blueai.rag.context.ConversationContextService;
import com.blueai.rag.context.ConversationHistoryMessage;
import com.blueai.rag.context.ResolvedConversationContext;
import com.blueai.rag.conversation.model.Conversation;
import com.blueai.rag.conversation.model.MessageRole;
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.dto.BotStudioDtos.PreviewHistoryMessage;
import com.blueai.studio.dto.BotStudioDtos.RuntimeResponse;
import com.blueai.studio.model.BotStatus;
import com.blueai.studio.model.DialogContextReusePolicy;
import com.blueai.studio.repository.BotReleaseRepository;
import com.blueai.studio.repository.BotRepository;
import com.blueai.studio.service.BotSnapshot;
import com.blueai.studio.service.DialogContextBridge;
import com.blueai.studio.service.DialogRuntimeService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Coordinates active bot configuration lookup, dialog state persistence, language resolution,
 * and Dialog runtime evaluation for RAG chat turns.
 */
final class RagChatDialogCoordinator {

    private final BotRepository botRepository;
    private final BotReleaseRepository releaseRepository;
    private final ConversationContextService conversationContextService;
    private final DialogRuntimeService dialogRuntimeService;
    private final BilingualReplyService bilingualReplies;
    private final ObjectMapper objectMapper;

    RagChatDialogCoordinator(
            BotRepository botRepository,
            BotReleaseRepository releaseRepository,
            ConversationContextService conversationContextService,
            DialogRuntimeService dialogRuntimeService,
            BilingualReplyService bilingualReplies,
            ObjectMapper objectMapper) {
        this.botRepository = botRepository;
        this.releaseRepository = releaseRepository;
        this.conversationContextService = conversationContextService;
        this.dialogRuntimeService = dialogRuntimeService;
        this.bilingualReplies = bilingualReplies;
        this.objectMapper = objectMapper;
    }

    ActiveConfiguration loadActiveConfiguration() {
        return botRepository.findByActiveTrueOrderByUpdatedAtDesc().stream()
                .filter(bot -> bot.getStatus() == BotStatus.PUBLISHED && bot.getPublishedReleaseId() != null)
                .findFirst()
                .flatMap(bot -> {
                    String releaseId = bot.getActiveReleaseId() == null
                            ? bot.getPublishedReleaseId()
                            : bot.getActiveReleaseId();
                    return releaseRepository.findByIdAndBot_Id(releaseId, bot.getId())
                            .map(release -> new ActiveConfiguration(
                                    readJson(release.getConfigurationSnapshot(), BotSnapshot.class),
                                    release.getId()));
                })
                .orElse(null);
    }

    PreviewContext readDialogContext(String stateJson, ActiveConfiguration activeConfiguration) {
        if (stateJson == null || stateJson.isBlank()) {
            return null;
        }
        try {
            DialogStateEnvelope state = readJson(stateJson, DialogStateEnvelope.class);
            if (state.context() == null) {
                return null;
            }
            if (activeConfiguration == null && state.botId() == null && state.releaseId() == null) {
                return state.context().languageOnly().withProductState(state.context().productState());
            }
            if (activeConfiguration == null
                    || state.botId() == null
                    || state.releaseId() == null
                    || !state.botId().equals(activeConfiguration.snapshot().botId())
                    || !state.releaseId().equals(activeConfiguration.releaseId())
                    || state.revision() != activeConfiguration.snapshot().revision()) {
                return state.context().languageOnly();
            }
            return state.context();
        } catch (ApiException exception) {
            // Legacy PreviewContext rows and malformed state are intentionally reset.
            return null;
        }
    }

    String writeDialogState(ActiveConfiguration activeConfiguration, PreviewContext context) {
        return writeJson(new DialogStateEnvelope(
                activeConfiguration == null ? null : activeConfiguration.snapshot().botId(),
                activeConfiguration == null ? null : activeConfiguration.releaseId(),
                activeConfiguration == null ? 0 : activeConfiguration.snapshot().revision(),
                context));
    }

    String contextLookupQuestion(String question, PreviewContext context) {
        return context == null || context.pendingEntity() == null || context.suggestedVariables().isEmpty()
                ? question
                : question + " " + context.pendingEntity()
                        + " " + (context.pendingIntent() == null ? "" : context.pendingIntent());
    }

    ReplyLanguagePolicy.State resolveLanguage(
            String question, PreviewContext context, ResolvedConversationContext base) {
        List<LlmChatMessage> history = base.recentHistory().stream()
                .map(item -> new LlmChatMessage(
                        item.role() == MessageRole.USER ? "user" : "assistant",
                        item.content()))
                .toList();
        return ReplyLanguagePolicy.resolve(
                question, context == null ? null : context.languageState(), history);
    }

    PreviewContext languageContext(PreviewContext context, ReplyLanguagePolicy.State language) {
        return (context == null ? new PreviewContext(null, null, null, Map.of()) : context)
                .withLanguage(language);
    }

    RuntimeResponse localizeDialog(
            RuntimeResponse result, ReplyLanguagePolicy.State language, Boolean coreEnabled) {
        return bilingualReplies.dialogReply(result, language, coreEnabled);
    }

    String localizeBuiltIn(String text, ReplyLanguagePolicy.State language) {
        return bilingualReplies.localize(text, language, false);
    }

    RuntimeResponse localizeCheckoutDialog(RuntimeResponse result, ReplyLanguagePolicy.State language, Boolean coreEnabled,
                                           Map<String, String> verifiedRenderTerms) {
        return bilingualReplies.dialogReply(result, language, coreEnabled, verifiedRenderTerms);
    }

    boolean isDialogHandled(RuntimeResponse dialogResponse, Boolean blueAiCoreEnabled) {
        return dialogResponse != null
                && (dialogResponse.context().pendingEntity() != null
                        || !dialogResponse.fallback()
                        || dialogResponse.dialogHandled()
                        || Boolean.FALSE.equals(blueAiCoreEnabled));
    }

    DialogEvaluation evaluateDialog(
            String ownerId,
            Conversation conversation,
            BotSnapshot snapshot,
            PreviewContext supplied,
            String question,
            ResolvedConversationContext base) {
        return evaluateDialogInternal(ownerId, conversation, snapshot, supplied, question, base, Map.of());
    }

    DialogEvaluation evaluateOrderSelectionDialog(
            String ownerId,
            Conversation conversation,
            BotSnapshot snapshot,
            PreviewContext supplied,
            String question,
            ResolvedConversationContext base,
            Map<String, String> productVariables) {
        return evaluateDialogInternal(ownerId, conversation, snapshot, supplied, question, base, productVariables);
    }

    boolean hasPendingOrderCheckout(BotSnapshot snapshot, PreviewContext context) {
        return dialogRuntimeService.hasPendingOrderCheckout(snapshot, context);
    }

    boolean isOrderCheckoutHandled(BotSnapshot snapshot, RuntimeResponse dialogResponse) {
        return dialogRuntimeService.isOrderCheckoutResponse(snapshot, dialogResponse);
    }

    private DialogEvaluation evaluateDialogInternal(
            String ownerId,
            Conversation conversation,
            BotSnapshot snapshot,
            PreviewContext supplied,
            String question,
            ResolvedConversationContext base,
            Map<String, String> productVariables) {
        DialogContextBridge bridge = new DialogContextBridge();
        BotSnapshot localizedSnapshot =
                bilingualReplies.dialogSnapshot(snapshot, resolveLanguage(question, supplied, base));
        RuntimeResponse result = dialogRuntimeService.evaluate(
                localizedSnapshot, supplied, question, bridge.suggestions(snapshot, base), productVariables);
        // Initial questions often omit the entity's technical name (e.g. "location").
        // Resolve that slot only after Dialog requests it. Never alter the KB retrieval query.
        boolean maySuggest = conversation != null
                && result.context().pendingEntity() != null
                && snapshot.dialogNodes().stream().anyMatch(node ->
                        node.name().equals(result.context().waitingNode())
                                && node.contextReusePolicy() == DialogContextReusePolicy.CONFIRMED_ONLY);
        if (!maySuggest) {
            return new DialogEvaluation(result, base);
        }
        ResolvedConversationContext targeted = conversationContextService.resolve(
                ownerId, conversation, question + " " + result.context().pendingEntity());
        return new DialogEvaluation(
                dialogRuntimeService.evaluate(
                        localizedSnapshot, supplied, question, bridge.suggestions(snapshot, targeted), productVariables),
                targeted);
    }

    ResolvedConversationContext boundPreviewContext(
            ResolvedConversationContext base, List<PreviewHistoryMessage> requestHistory) {
        List<ConversationHistoryMessage> history = new ArrayList<>(base.recentHistory());
        requestHistory.forEach(item -> history.add(new ConversationHistoryMessage(
                "user".equals(item.role()) ? MessageRole.USER : MessageRole.ASSISTANT,
                item.content())));
        // Only the most recent bounded context goes to the provider; no client system roles.
        int remaining = 12_000;
        List<ConversationHistoryMessage> bounded = new ArrayList<>();
        for (int index = history.size() - 1; index >= 0 && bounded.size() < 20 && remaining > 0; index--) {
            ConversationHistoryMessage item = history.get(index);
            String content = RagChatReplyBuilder.shorten(item.content(), Math.min(4_000, remaining));
            bounded.addFirst(new ConversationHistoryMessage(item.role(), content));
            remaining -= content.length();
        }
        return new ResolvedConversationContext(
                base.retrievalQuery(),
                bounded,
                base.conversationSummary(),
                base.memories(),
                base.relatedContexts(),
                base.sources(),
                base.contextRecall());
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "DIALOG_STATE_SERIALIZATION_FAILED",
                    "Không thể lưu trạng thái Dialog.");
        }
    }

    private <T> T readJson(String value, Class<T> type) {
        try {
            return objectMapper.readValue(value, type);
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "DIALOG_STATE_INVALID",
                    "Trạng thái hội thoại đã lưu không hợp lệ.");
        }
    }

    record ActiveConfiguration(BotSnapshot snapshot, String releaseId) {}

    record DialogStateEnvelope(String botId, String releaseId, long revision, PreviewContext context) {}

    record DialogEvaluation(RuntimeResponse response, ResolvedConversationContext grounding) {}
}
