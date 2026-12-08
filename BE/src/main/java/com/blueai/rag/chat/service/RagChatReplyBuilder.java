package com.blueai.rag.chat.service;

import com.blueai.auth.exception.ApiException;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.pipeline.tier3.ProductCatalogToolAgent;
import com.blueai.quota.AiTokenQuotaService;
import com.blueai.rag.chat.RagChatProperties;
import com.blueai.rag.chat.dto.ConversationContextSourceResponse;
import com.blueai.rag.chat.dto.RagAnswerResponse;
import com.blueai.rag.chat.dto.RagSourceResponse;
import com.blueai.rag.chat.guard.CheckoutQuoteText;
import com.blueai.rag.chat.guard.ProductCatalogReplyGuard;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.rag.context.ConversationContextSource;
import com.blueai.rag.context.ConversationHistoryMessage;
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
import com.blueai.rag.document.repository.RagDocumentRepository;
import com.blueai.studio.dto.BotStudioDtos.CustomizationInput;
import com.blueai.studio.service.BotSnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.ApplicationEventPublisher;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Coordinates product consultation, checkout handoff, LLM reply verification, and message persistence.
 * Knowledge retrieval lives in {@link RagKnowledgeRetriever} and prompts in {@link RagPromptTemplates}.
 */
public final class RagChatReplyBuilder {

    private static final Pattern NATURAL_CANCEL_PHRASE = Pattern.compile(
            "\\b(?:thoi huy|huy khong mua(?: nua)?|thoi khong mua(?: nua)?|khong mua nua|huy mua|huy yeu cau|ket thuc cuoc tro chuyen|ket thuc tro chuyen|ngung tu van|muon huy don|huy don giup|huy don nay|stop buying|cancel my order|cancel this order|cancel request|end conversation|end chat|never\\s?mind|forget it)\\b");
    private static final Pattern CANCEL_POLICY_QUESTION = Pattern.compile(
            "\\b(?:chinh sach|dieu kien|quy dinh|phi huy|co duoc|duoc khong|policy|refund|how to|can i|is it possible)\\b");
    private static final Set<String> EXACT_CANCEL_TOKENS = Set.of(
            "huy", "huy don", "thoi huy", "cancel", "cancel order", "stop", "dung lai");
    private static final Pattern TRAVEL_OR_ESIM_CUE = Pattern.compile(
            "\\b(?:esim|sim|bluecom|blu|sku|roaming|hotspot|apn|eid|imei|iccid|smdp|carrier|iphone|android|samsung|xiaomi|oppo|pixel|travel|trip|du lich|tour|flight|may bay|san bay|airport|hotel|khach san|visa|passport|ho chieu|data|gb|mb|tb|goi|cuoc|mang|song|ngay|day|days|tuan|week|weeks|thang|month|months|chuyen di)\\b");
    private static final Pattern OFF_TOPIC_CODING_OR_NON_TRAVEL = Pattern.compile(
            "\\b(?:python|javascript|typescript|java|golang|rust|sql|html|css|react|angular|vue|docker|kubernetes|leetcode|sort a list|write code|viet code|lap trinh|algorithm|compiler|recipe|cooking|nau an|cong thuc|bitcoin|crypto|stock market|chung khoan|homework|bai tap|write a poem|viet tho|horoscope|tu vi|lottery|xo so|solve equation|giai phuong trinh|weather tomorrow|weather forecast)\\b");
    private static final Pattern WEATHER_WORD = Pattern.compile("\\b(?:weather|thoi tiet)\\b");
    private static final Pattern TRAVEL_VERB_WITH_WEATHER = Pattern.compile("\\b(?:di|du lich|travel|trip|chuyen di|flight|airport|san bay|esim|sim)\\b");
    private static final Pattern INSUFFICIENT_KB_PHRASE = Pattern.compile(
            "(?:chưa tìm thấy đủ thông tin trong kho tri thức|kho tri thức không đủ bằng chứng|do not have enough verified information|does not contain enough evidence|insufficient verified information)");

    private final ConversationMessageRepository messageRepository;
    private final RagChatProperties properties;
    private final RagCompletionClient completionClient;
    private final ApplicationEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;
    private final Supplier<GroundedReplyComposer> replyComposerSupplier;
    private final Supplier<ProductAdvisor> productAdvisorSupplier;
    private final Supplier<ProductCatalogToolAgent> toolAgentSupplier;
    private final RagKnowledgeRetriever retriever;
    private final RagPromptTemplates promptTemplates;

    public RagChatReplyBuilder(
            ConversationMessageRepository messageRepository,
            RagDocumentRepository documentRepository,
            RagChatProperties properties,
            RagRestClientFactory restClientFactory,
            RagCompletionClient completionClient,
            ApplicationEventPublisher eventPublisher,
            ObjectMapper objectMapper,
            String workerApiKey,
            Supplier<AiTokenQuotaService> tokenQuotaSupplier,
            Supplier<GroundedReplyComposer> replyComposerSupplier,
            Supplier<ProductAdvisor> productAdvisorSupplier) {
        this(messageRepository, documentRepository, properties, restClientFactory, completionClient,
                eventPublisher, objectMapper, workerApiKey, tokenQuotaSupplier,
                replyComposerSupplier, productAdvisorSupplier, () -> null);
    }

    public RagChatReplyBuilder(
            ConversationMessageRepository messageRepository,
            RagDocumentRepository documentRepository,
            RagChatProperties properties,
            RagRestClientFactory restClientFactory,
            RagCompletionClient completionClient,
            ApplicationEventPublisher eventPublisher,
            ObjectMapper objectMapper,
            String workerApiKey,
            Supplier<AiTokenQuotaService> tokenQuotaSupplier,
            Supplier<GroundedReplyComposer> replyComposerSupplier,
            Supplier<ProductAdvisor> productAdvisorSupplier,
            Supplier<ProductCatalogToolAgent> toolAgentSupplier) {
        this.messageRepository = messageRepository;
        this.properties = properties;
        this.completionClient = completionClient;
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapper;
        this.replyComposerSupplier = replyComposerSupplier;
        this.productAdvisorSupplier = productAdvisorSupplier;
        this.toolAgentSupplier = toolAgentSupplier == null ? () -> null : toolAgentSupplier;
        this.retriever = new RagKnowledgeRetriever(
                documentRepository, properties, restClientFactory, workerApiKey, tokenQuotaSupplier);
        this.promptTemplates = new RagPromptTemplates(properties);
    }

    GroundedReplyComposer composer() {
        GroundedReplyComposer injected = replyComposerSupplier.get();
        return injected == null ? new GroundedReplyComposer(completionClient, objectMapper) : injected;
    }

    boolean isConversationalModeEnabled() {
        return properties.isConversationalModeEnabled();
    }

    ProductAdvisor.Grounding products(
            String question, List<LlmChatMessage> history, boolean publicAccess, ProductConversationState state) {
        ProductAdvisor advisor = productAdvisorSupplier.get();
        if (advisor == null) {
            return new ProductAdvisor.Grounding("", List.of());
        }
        return advisor.grounding(question, history, publicAccess, state, properties.isConversationalModeEnabled());
    }

    ProductAdvisor.Grounding products(
            String question, ResolvedConversationContext context, ProductConversationState state) {
        if (context.contextRecall()) {
            return new ProductAdvisor.Grounding("", List.of());
        }
        List<LlmChatMessage> history = context.recentHistory().stream()
                .map(item -> new LlmChatMessage(
                        item.role() == MessageRole.USER ? "user" : "assistant",
                        item.content()))
                .toList();
        return products(question, history, false, state);
    }

    ProductCatalogToolAgent.Resolution resolveTier3CatalogFallback(
            String question, List<LlmChatMessage> history, boolean publicAccess, ProductConversationState originalState) {
        ProductCatalogToolAgent agent = toolAgentSupplier.get();
        if (agent == null) {
            return ProductCatalogToolAgent.Resolution.passToKb();
        }
        try {
            return agent.resolve(question, history, publicAccess, originalState);
        } catch (ApiException exception) {
            if (RagKnowledgeRetriever.isAiOrQuotaException(exception)) {
                throw exception;
            }
            return ProductCatalogToolAgent.Resolution.passToKb();
        }
    }

    ProductCatalogToolAgent.Resolution resolveTier3CatalogFallback(
            String question, ResolvedConversationContext context, ProductConversationState originalState) {
        if (context.contextRecall()) {
            return ProductCatalogToolAgent.Resolution.passToKb();
        }
        List<LlmChatMessage> history = context.recentHistory().stream()
                .map(item -> new LlmChatMessage(
                        item.role() == MessageRole.USER ? "user" : "assistant",
                        item.content()))
                .toList();
        return resolveTier3CatalogFallback(question, history, false, originalState);
    }

    GroundedReplyComposer.Reply productReply(
            ProductAdvisor.Grounding snapshot, ReplyLanguagePolicy.State language) {
        return snapshot.deterministicReply(language).map(text -> new GroundedReplyComposer.Reply(
                text,
                switch (snapshot.status()) {
                    case NEEDS_DETAILS -> AnswerStatus.NEEDS_DETAILS;
                    case UNAVAILABLE, STALE -> AnswerStatus.SAFE_FALLBACK;
                    case NO_MATCHES -> AnswerStatus.INSUFFICIENT_EVIDENCE;
                    default -> AnswerStatus.ANSWERED;
                },
                false)).orElse(null);
    }

    String composeCustomAssistant(
            String ownerId,
            String assistantName,
            CustomizationInput customization,
            String customInstructions,
            String question,
            ReplyLanguagePolicy.State language) {
        ProductAdvisor.Grounding productSnapshot = products(question, List.of(), false, null);
        GroundedReplyComposer.Reply reply = productReply(productSnapshot, language);
        if (reply != null) {
            return reply.text();
        }
        List<RagSourceResponse> sources = retriever.toVerifiedSources(ownerId, retriever.retrieve(ownerId, question));
        StringBuilder systemPrompt = new StringBuilder(promptTemplates.buildSystemPrompt(
                List.of(), null, sources, List.of(), false,
                customization, assistantName, customInstructions));
        systemPrompt.append("\nYou are the BlueAI custom experience named ‘")
                .append(RagKnowledgeRetriever.shorten(assistantName, 100))
                .append("’. Keep the BlueAI identity and capabilities; do not present yourself as a separate AI product.\n");
        if (customInstructions != null && !customInstructions.isBlank()) {
            systemPrompt.append("Customization instructions set by the BlueAI administrator:\n")
                    .append(RagKnowledgeRetriever.shorten(customInstructions, 2_000));
        }
        systemPrompt.append(ReplyLanguagePolicy.instruction(language));
        return composer().compose(List.of(
                new LlmChatMessage("system", systemPrompt.toString()),
                new LlmChatMessage("user", question)), language, sources).text();
    }

    RagChatService.WidgetCoreReply composeWidgetTurn(
            BotSnapshot snapshot,
            String question,
            List<LlmChatMessage> history,
            ReplyLanguagePolicy.State language,
            ProductConversationState state) {
        ProductAdvisor.Grounding productSnapshot = products(question, history, true, state);
        if (properties.isConversationalModeEnabled()
                && productSnapshot.status() == ProductAdvisor.Status.MATCHES
                && !productSnapshot.isOrderSelection()
                && !productSnapshot.details().contains(ProductAdvisor.Detail.BROWSE)
                && !productSnapshot.facts().isEmpty()) {
            return composeWidgetTier1CatalogConsultation(snapshot, question, history, language, productSnapshot);
        }
        GroundedReplyComposer.Reply reply = productReply(productSnapshot, language);
        if (reply != null) {
            return new RagChatService.WidgetCoreReply(reply, productSnapshot.continuation());
        }
        return composeWidgetKbOnly(snapshot, question, history, language, productSnapshot.continuation());
    }

    RagChatService.WidgetCoreReply composeWidgetKbOnly(
            BotSnapshot snapshot,
            String question,
            List<LlmChatMessage> history,
            ReplyLanguagePolicy.State language,
            ProductConversationState state) {
        ProductConversationState nextState = (shouldClearProductStateOnKbTurn(question)
                || TripPlannerQueryEnricher.shouldClearIncompleteProductState(question, state)) ? null : state;
        List<String> allowed = retriever.readyPublicDocumentIds(snapshot);
        if (!properties.isConversationalModeEnabled()) {
            if (allowed.isEmpty()) {
                return new RagChatService.WidgetCoreReply(
                        GroundedReplyComposer.insufficient(language), nextState);
            }
            List<RagSourceResponse> sources = retriever.retrieveWidgetSources(snapshot.ownerId(), question, allowed, false);
            if (sources.isEmpty()) {
                return new RagChatService.WidgetCoreReply(
                        GroundedReplyComposer.insufficient(language), nextState);
            }
            return composeWidgetKbReply(snapshot, question, history, language, nextState, sources);
        }
        String kbQuery = TripPlannerQueryEnricher.enrichForKbRetrieval(question, history, true, false);
        List<RagSourceResponse> sources = allowed.isEmpty()
                ? List.of()
                : retriever.retrieveWidgetSources(snapshot.ownerId(), kbQuery, allowed, true);
        return composeWidgetKbReply(snapshot, question, history, language, nextState, sources);
    }

    private RagChatService.WidgetCoreReply composeWidgetKbReply(
            BotSnapshot snapshot,
            String question,
            List<LlmChatMessage> history,
            ReplyLanguagePolicy.State language,
            ProductConversationState state,
            List<RagSourceResponse> sources) {
        CustomizationInput customization = widgetCustomization(snapshot);
        List<LlmChatMessage> messages = new ArrayList<>();
        messages.add(new LlmChatMessage(
                "system",
                promptTemplates.buildSystemPrompt(
                        List.of(), null, sources, List.of(), false,
                        customization, snapshot.name(), snapshot.customInstructions())
                        + ReplyLanguagePolicy.instruction(language)));
        appendWidgetHistory(messages, history);
        messages.add(new LlmChatMessage("user", question));
        GroundedReplyComposer.Reply reply = guardUngroundedReply(composer().compose(messages, language, sources), language, state);
        ProductConversationState nextState = shouldClearProductStateOnKbTurn(question) ? null : state;
        return new RagChatService.WidgetCoreReply(reply, nextState);
    }

    public static boolean shouldClearProductStateOnKbTurn(String question) {
        if (question == null || question.isBlank()) {
            return false;
        }
        String folded = Normalizer.normalize(
                        Normalizer.normalize(question, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT),
                        Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd')
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .trim();
        if (folded.isEmpty()) {
            return false;
        }
        if (EXACT_CANCEL_TOKENS.contains(folded)) {
            return true;
        }
        if (!CANCEL_POLICY_QUESTION.matcher(folded).find() && NATURAL_CANCEL_PHRASE.matcher(folded).find()) {
            return true;
        }
        if (TRAVEL_OR_ESIM_CUE.matcher(folded).find()) {
            return false;
        }
        if (OFF_TOPIC_CODING_OR_NON_TRAVEL.matcher(folded).find()) {
            return true;
        }
        return WEATHER_WORD.matcher(folded).find() && !TRAVEL_VERB_WITH_WEATHER.matcher(folded).find();
    }

    OrderSelectionResult composeProductConsultation(
            String ownerId,
            String question,
            ResolvedConversationContext context,
            ProductCatalogToolAgent.Resolution resolution,
            CustomizationInput customization,
            String assistantName,
            String customInstructions,
            ReplyLanguagePolicy.State language) {
        return composeCatalogConsultationForContext(
                ownerId, question, context, resolution.grounding(), resolution.needsKbContext(),
                customization, assistantName, customInstructions, language);
    }

    public OrderSelectionResult composeTier1CatalogConsultation(
            String ownerId,
            String question,
            ResolvedConversationContext context,
            ProductAdvisor.Grounding grounding,
            CustomizationInput customization,
            String assistantName,
            String customInstructions,
            ReplyLanguagePolicy.State language) {
        boolean needsKb = grounding.details().contains(ProductAdvisor.Detail.SUPPORT_FOLLOWUP);
        return composeCatalogConsultationForContext(
                ownerId, question, context, grounding, needsKb,
                customization, assistantName, customInstructions, language);
    }

    private OrderSelectionResult composeCatalogConsultationForContext(
            String ownerId,
            String question,
            ResolvedConversationContext context,
            ProductAdvisor.Grounding grounding,
            boolean retrieveKb,
            CustomizationInput customization,
            String assistantName,
            String customInstructions,
            ReplyLanguagePolicy.State language) {
        List<RagSourceResponse> sources = new ArrayList<>(grounding.sources());
        if (retrieveKb && !context.contextRecall()) {
            List<RagKnowledgeRetriever.RetrievedChunk> chunks = retriever.safeRetrieveChunks(ownerId, context.retrievalQuery(), null);
            sources.addAll(retriever.toVerifiedSources(ownerId, chunks));
        }
        List<LlmChatMessage> messages = new ArrayList<>();
        messages.add(new LlmChatMessage(
                "system",
                promptTemplates.buildSystemPrompt(
                        context.memories(),
                        context.conversationSummary(),
                        sources,
                        context.relatedContexts(),
                        context.contextRecall(),
                        customization,
                        assistantName,
                        customInstructions)
                        + promptTemplates.buildCatalogConsultationDirective(grounding)
                        + ReplyLanguagePolicy.instruction(language)));
        for (ConversationHistoryMessage message : context.recentHistory()) {
            messages.add(new LlmChatMessage(
                    message.role() == MessageRole.USER ? "user" : "assistant",
                    message.content()));
        }
        messages.add(new LlmChatMessage("user", question));
        return composeCatalogConsultationReply(messages, grounding, sources, language);
    }

    RagChatService.WidgetCoreReply composeWidgetProductConsultation(
            BotSnapshot snapshot,
            String question,
            List<LlmChatMessage> history,
            ReplyLanguagePolicy.State language,
            ProductCatalogToolAgent.Resolution resolution) {
        return composeWidgetCatalogConsultation(
                snapshot, question, history, language, resolution.grounding(), resolution.needsKbContext());
    }

    RagChatService.WidgetCoreReply composeWidgetTier1CatalogConsultation(
            BotSnapshot snapshot,
            String question,
            List<LlmChatMessage> history,
            ReplyLanguagePolicy.State language,
            ProductAdvisor.Grounding grounding) {
        boolean needsKb = grounding.details().contains(ProductAdvisor.Detail.SUPPORT_FOLLOWUP);
        return composeWidgetCatalogConsultation(snapshot, question, history, language, grounding, needsKb);
    }

    private RagChatService.WidgetCoreReply composeWidgetCatalogConsultation(
            BotSnapshot snapshot,
            String question,
            List<LlmChatMessage> history,
            ReplyLanguagePolicy.State language,
            ProductAdvisor.Grounding grounding,
            boolean retrieveKb) {
        List<String> allowed = retriever.readyPublicDocumentIds(snapshot);
        List<RagSourceResponse> sources = new ArrayList<>(grounding.sources());
        if (retrieveKb && !allowed.isEmpty()) {
            sources.addAll(retriever.retrieveWidgetSources(snapshot.ownerId(), question, allowed, true));
        }
        CustomizationInput customization = widgetCustomization(snapshot);
        List<LlmChatMessage> messages = new ArrayList<>();
        messages.add(new LlmChatMessage(
                "system",
                promptTemplates.buildSystemPrompt(
                        List.of(), null, sources, List.of(), false,
                        customization, snapshot.name(), snapshot.customInstructions())
                        + promptTemplates.buildCatalogConsultationDirective(grounding)
                        + ReplyLanguagePolicy.instruction(language)));
        appendWidgetHistory(messages, history);
        messages.add(new LlmChatMessage("user", question));
        OrderSelectionResult result = composeCatalogConsultationReply(messages, grounding, sources, language);
        return new RagChatService.WidgetCoreReply(result.reply(), grounding.continuation());
    }

    private static CustomizationInput widgetCustomization(BotSnapshot snapshot) {
        return (snapshot.customization() == null
                ? CustomizationInput.defaults()
                : snapshot.customization()).withDefaults();
    }

    private static void appendWidgetHistory(List<LlmChatMessage> messages, List<LlmChatMessage> history) {
        if (history == null) {
            return;
        }
        history.stream()
                .filter(item -> "user".equals(item.role()) || "assistant".equals(item.role()))
                .skip(Math.max(0, history.size() - 20))
                .forEach(item -> messages.add(new LlmChatMessage(
                        item.role(), RagKnowledgeRetriever.shorten(item.content(), 2000))));
    }

    public OrderSelectionResult composeOrderSelectionHandoff(
            String ownerId,
            String question,
            ResolvedConversationContext context,
            ProductAdvisor.Grounding product,
            CustomizationInput customization,
            String assistantName,
            String customInstructions,
            ReplyLanguagePolicy.State language) {
        ProductFacts selected = product.selectedProduct().orElseThrow();
        List<RagKnowledgeRetriever.RetrievedChunk> chunks = retriever.safeRetrieveChunks(
                ownerId, orderSelectionRetrievalQuery(question, language), null);
        List<RagSourceResponse> sources = new ArrayList<>(product.sources());
        sources.addAll(retriever.toVerifiedSources(ownerId, chunks));
        List<LlmChatMessage> messages = new ArrayList<>();
        messages.add(new LlmChatMessage(
                "system",
                promptTemplates.buildSystemPrompt(
                        context.memories(),
                        context.conversationSummary(),
                        sources,
                        context.relatedContexts(),
                        context.contextRecall(),
                        customization,
                        assistantName,
                        customInstructions)
                        + promptTemplates.buildOrderSelectionLockDirective(
                                selected, product.selectedProductVariables(language), product.continuation())
                        + ReplyLanguagePolicy.instruction(language)));
        for (ConversationHistoryMessage message : context.recentHistory()) {
            messages.add(new LlmChatMessage(
                    message.role() == MessageRole.USER ? "user" : "assistant",
                    message.content()));
        }
        messages.add(new LlmChatMessage("user", question));
        return composeOrderSelectionReply(messages, selected, product, sources, language);
    }

    public RagChatService.WidgetCoreReply composeWidgetOrderSelectionHandoff(
            BotSnapshot snapshot,
            String question,
            List<LlmChatMessage> history,
            ReplyLanguagePolicy.State language,
            ProductAdvisor.Grounding product) {
        ProductFacts selected = product.selectedProduct().orElseThrow();
        List<String> allowed = retriever.readyPublicDocumentIds(snapshot);
        if (allowed.isEmpty()) {
            return deterministicOrderSelectionWidgetReply(product, language);
        }
        List<RagKnowledgeRetriever.RetrievedChunk> chunks = retriever.safeRetrieveChunks(
                snapshot.ownerId(), orderSelectionRetrievalQuery(question, language), allowed);
        List<RagSourceResponse> kbSources = new ArrayList<>();
        for (RagKnowledgeRetriever.RetrievedChunk chunk : chunks) {
            if (!allowed.contains(chunk.documentId()) || chunk.chunkId() == null || chunk.content() == null) {
                continue;
            }
            retriever.findReadyKnowledgeDocument(snapshot.ownerId(), chunk.documentId())
                    .ifPresent(document -> kbSources.add(retriever.toSource(document, chunk)));
        }
        if (kbSources.isEmpty()) {
            return deterministicOrderSelectionWidgetReply(product, language);
        }
        List<RagSourceResponse> sources = new ArrayList<>(product.sources());
        sources.addAll(kbSources);
        CustomizationInput customization = widgetCustomization(snapshot);
        List<LlmChatMessage> messages = new ArrayList<>();
        messages.add(new LlmChatMessage(
                "system",
                promptTemplates.buildSystemPrompt(
                        List.of(), null, sources, List.of(), false,
                        customization, snapshot.name(), snapshot.customInstructions())
                        + promptTemplates.buildOrderSelectionLockDirective(
                                selected, product.selectedProductVariables(language), product.continuation())
                        + ReplyLanguagePolicy.instruction(language)));
        appendWidgetHistory(messages, history);
        messages.add(new LlmChatMessage("user", question));
        OrderSelectionResult composed = composeOrderSelectionReply(messages, selected, product, sources, language);
        return new RagChatService.WidgetCoreReply(composed.reply(), product.continuation());
    }

    private RagChatService.WidgetCoreReply deterministicOrderSelectionWidgetReply(
            ProductAdvisor.Grounding product, ReplyLanguagePolicy.State language) {
        return new RagChatService.WidgetCoreReply(
                GroundedReplyComposer.Reply.answered(product.orderSelectionFallbackReply(language).orElseThrow()),
                product.continuation());
    }

    private OrderSelectionResult composeOrderSelectionReply(
            List<LlmChatMessage> messages,
            ProductFacts selected,
            ProductAdvisor.Grounding product,
            List<RagSourceResponse> sources,
            ReplyLanguagePolicy.State language) {
        GroundedReplyComposer.Reply reply;
        try {
            reply = composer().compose(messages, language, sources);
        } catch (ApiException exception) {
            if (RagKnowledgeRetriever.isAiOrQuotaException(exception)) {
                throw exception;
            }
            reply = null;
        } catch (RuntimeException exception) {
            reply = null;
        }
        boolean sandbox = RagPromptTemplates.isSandbox(selected);
        Optional<String> verifiedText = reply == null ? Optional.empty() : CheckoutQuoteText.verified(
                reply.text(), selected, product.selectedProductVariables(language).get("selected_price"));
        boolean missingContract = reply == null
                || reply.fallback()
                || verifiedText.isEmpty()
                || !CheckoutQuoteText.hasSku(reply.text(), selected.sku())
                || (sandbox && !reply.text().toUpperCase(Locale.ROOT).contains("SANDBOX"));
        if (missingContract) {
            GroundedReplyComposer.Reply fallbackReply = GroundedReplyComposer.Reply.answered(
                    product.orderSelectionFallbackReply(language).orElseThrow());
            return new OrderSelectionResult(fallbackReply, product.sources());
        }
        String text = verifiedText.orElseThrow();
        String note = product.selectedProductVariables(language).get("selected_sandbox_note");
        if (sandbox && note != null && !note.isBlank() && !text.toUpperCase(Locale.ROOT).contains("SANDBOX")) {
            text += "\n" + note;
        }
        var verifiedReply = new GroundedReplyComposer.Reply(text, reply.status(), reply.repaired());
        return new OrderSelectionResult(verifiedReply, sources);
    }

    private OrderSelectionResult composeCatalogConsultationReply(
            List<LlmChatMessage> messages,
            ProductAdvisor.Grounding grounding,
            List<RagSourceResponse> combinedSources,
            ReplyLanguagePolicy.State language) {
        GroundedReplyComposer.Reply reply;
        try {
            reply = composer().compose(messages, language, combinedSources);
        } catch (ApiException exception) {
            if (RagKnowledgeRetriever.isAiOrQuotaException(exception)) {
                throw exception;
            }
            reply = null;
        } catch (RuntimeException exception) {
            reply = null;
        }
        GroundedReplyComposer.Reply verified = ProductCatalogReplyGuard.verifyOrFallback(
                reply, grounding, language);
        boolean keptLlmReply = reply != null
                && !reply.fallback()
                && reply.text() != null
                && verified.text().startsWith(reply.text().stripTrailing());
        return new OrderSelectionResult(verified, keptLlmReply ? combinedSources : grounding.sources());
    }

    public String buildCatalogConsultationDirective(ProductAdvisor.Grounding grounding) {
        return promptTemplates.buildCatalogConsultationDirective(grounding);
    }

    public static String orderSelectionRetrievalQuery(String question, ReplyLanguagePolicy.State language) {
        return RagPromptTemplates.orderSelectionRetrievalQuery(question, language);
    }

    public String buildOrderSelectionLockDirective(ProductFacts selected, java.util.Map<String, String> vars) {
        return buildOrderSelectionLockDirective(selected, vars, null);
    }

    public String buildOrderSelectionLockDirective(
            ProductFacts selected, java.util.Map<String, String> vars, ProductConversationState continuation) {
        return promptTemplates.buildOrderSelectionLockDirective(selected, vars, continuation);
    }

    public record OrderSelectionResult(GroundedReplyComposer.Reply reply, List<RagSourceResponse> sources) {}

    RagAnswerResponse saveAnswer(
            Conversation conversation,
            String question,
            String answer,
            List<RagSourceResponse> sources,
            List<ConversationContextSource> contextSources,
            AnswerOrigin origin,
            AnswerStatus status) {
        ConversationMessage userMessage = messageRepository.save(new ConversationMessage(
                conversation, MessageRole.USER, question));
        ConversationMessage pendingAssistant = new ConversationMessage(
                conversation,
                MessageRole.ASSISTANT,
                answer,
                new MessageEvidence(
                        sources,
                        contextSources.stream().map(ConversationContextSourceResponse::from).toList(),
                        origin));
        pendingAssistant.setAnswerStatus(status);
        ConversationMessage assistantMessage = messageRepository.save(pendingAssistant);
        conversation.touch();
        // Pure Dialog turns must remain zero-AI even after the history becomes long.
        // A later Core turn can summarize the preceding mixed history within its AI budget.
        if (origin == AnswerOrigin.CORE
                && status == AnswerStatus.ANSWERED
                && sources.stream().noneMatch(source -> "PRODUCT_CATALOG".equals(source.sourceType()))) {
            eventPublisher.publishEvent(new ConversationTurnCompletedEvent(conversation.getId()));
        }
        return new RagAnswerResponse(
                ConversationMessageResponse.from(userMessage),
                ConversationMessageResponse.from(assistantMessage),
                sources,
                contextSources.stream().map(ConversationContextSourceResponse::from).toList());
    }

    List<RagKnowledgeRetriever.RetrievedChunk> retrieve(String ownerId, String question) {
        return retriever.retrieve(ownerId, question);
    }

    List<RagSourceResponse> toVerifiedSources(String ownerId, List<RagKnowledgeRetriever.RetrievedChunk> chunks) {
        return retriever.toVerifiedSources(ownerId, chunks);
    }

    GroundedReplyComposer.Reply askLlm(
            String question,
            ResolvedConversationContext context,
            List<RagSourceResponse> sources,
            CustomizationInput customization,
            String assistantName,
            String customInstructions,
            ReplyLanguagePolicy.State language) {
        return askLlm(question, context, sources, customization, assistantName, customInstructions, language, null);
    }

    GroundedReplyComposer.Reply askLlm(
            String question,
            ResolvedConversationContext context,
            List<RagSourceResponse> sources,
            CustomizationInput customization,
            String assistantName,
            String customInstructions,
            ReplyLanguagePolicy.State language,
            ProductConversationState productState) {
        List<LlmChatMessage> messages = new ArrayList<>();
        messages.add(new LlmChatMessage(
                "system",
                promptTemplates.buildSystemPrompt(
                        context.memories(),
                        context.conversationSummary(),
                        sources,
                        context.relatedContexts(),
                        context.contextRecall(),
                        customization,
                        assistantName,
                        customInstructions)
                        + ReplyLanguagePolicy.instruction(language)));
        for (ConversationHistoryMessage message : context.recentHistory()) {
            messages.add(new LlmChatMessage(
                    message.role() == MessageRole.USER ? "user" : "assistant",
                    message.content()));
        }
        messages.add(new LlmChatMessage("user", question));
        return guardUngroundedReply(composer().compose(messages, language, sources), language, productState);
    }

    private GroundedReplyComposer.Reply guardUngroundedReply(
            GroundedReplyComposer.Reply reply,
            ReplyLanguagePolicy.State language,
            ProductConversationState state) {
        if (reply == null) {
            return null;
        }
        if (properties.isConversationalModeEnabled()
                && !reply.fallback()
                && ProductCatalogReplyGuard.containsUnauthorizedSkuToken(reply.text(), allowedSkusFromState(state))) {
            ReplyLanguagePolicy.State safeLang = language == null
                    ? new ReplyLanguagePolicy.State("vi", false)
                    : language;
            return GroundedReplyComposer.safeFallback(safeLang);
        }
        if (reply.status() == AnswerStatus.ANSWERED
                && reply.text() != null
                && INSUFFICIENT_KB_PHRASE.matcher(reply.text().toLowerCase(Locale.ROOT)).find()) {
            return new GroundedReplyComposer.Reply(reply.text(), AnswerStatus.INSUFFICIENT_EVIDENCE, reply.repaired());
        }
        return reply;
    }

    private static Set<String> allowedSkusFromState(ProductConversationState state) {
        if (state == null) {
            return Set.of();
        }
        Set<String> allowed = new LinkedHashSet<>();
        if (state.displayedSkus() != null) {
            allowed.addAll(state.displayedSkus());
        }
        if (state.selectedSku() != null && !state.selectedSku().isBlank()) {
            allowed.add(state.selectedSku());
        }
        return allowed;
    }

    static String shorten(String value, int maxChars) {
        return RagKnowledgeRetriever.shorten(value, maxChars);
    }
}
