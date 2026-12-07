package com.blueai.rag.chat.service;

import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.auth.repository.UserRepository;
import com.blueai.product.sync.BluecomProductClient;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.pipeline.tier3.ProductCatalogToolAgent;
import com.blueai.product.repository.ProductRepository;
import com.blueai.rag.chat.dto.AskQuestionRequest;
import com.blueai.rag.conversation.model.AnswerOrigin;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.blueai.rag.conversation.model.Conversation;
import com.blueai.rag.conversation.repository.ConversationRepository;
import com.blueai.rag.document.model.RagDocument;
import com.blueai.rag.document.repository.RagDocumentRepository;
import com.blueai.studio.dto.BotStudioDtos.BotConfigurationResponse;
import com.blueai.studio.dto.BotStudioDtos.CreateBotRequest;
import com.blueai.studio.dto.BotStudioDtos.DialogNodeInput;
import com.blueai.studio.dto.BotStudioDtos.EntityInput;
import com.blueai.studio.dto.BotStudioDtos.IntentInput;
import com.blueai.studio.dto.BotStudioDtos.PreviewRequest;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageRequest;
import com.blueai.studio.dto.BotStudioDtos.SaveConfigurationRequest;
import com.blueai.studio.model.BotCreationTemplate;
import com.blueai.studio.model.DialogContextReusePolicy;
import com.blueai.studio.model.DialogNextStep;
import com.blueai.studio.model.DialogNodeType;
import com.blueai.studio.repository.BotSessionRepository;
import com.blueai.studio.service.BotRuntimeService;
import com.blueai.studio.service.BotStudioService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@SpringBootTest(properties = {
        "app.products.api-key=synthetic-audit-key",
        "app.products.auto-sync-enabled=false",
        "app.products.public-advice-enabled=true",
        "app.products.llm-catalog-fallback-enabled=true",
        "app.products.selling-price-currency-confirmed=true",
        "app.rag.retrieval-base-url=http://tier3-fallback-rag.test"
})
@ActiveProfiles("test")
@Transactional
class Tier3CatalogFallbackIntegrationTest {

    @Autowired ProductCatalogService catalog;
    @Autowired ProductRepository products;
    @Autowired UserRepository users;
    @Autowired ConversationRepository conversations;
    @Autowired RagDocumentRepository documents;
    @Autowired BotStudioService studio;
    @Autowired BotRuntimeService runtime;
    @Autowired BotSessionRepository sessions;
    @Autowired RagChatService chat;
    @Autowired ObjectMapper mapper;

    @MockitoBean BluecomProductClient upstream;
    @MockitoBean RagCompletionClient completion;
    @MockitoBean RagRestClientFactory retrievalFactory;

    private MockRestServiceServer retrieval;
    private User owner;
    private RagDocument kbDoc;
    private List<List<LlmChatMessage>> capturedCompletionPrompts;

    @BeforeEach
    void setUp() {
        products.deleteAll();
        owner = users.saveAndFlush(new User(
                UUID.randomUUID() + "@example.test", "unused", "Tier3 Fallback Admin", UserRole.ADMIN));
        kbDoc = new RagDocument(owner, "Sales_SOP_eSIM.txt", UUID.randomUUID() + "_sales_sop",
                "text/plain", 128, 800, 100);
        kbDoc.markReady(1);
        kbDoc = documents.saveAndFlush(kbDoc);

        RestClient.Builder builder = RestClient.builder();
        retrieval = MockRestServiceServer.bindTo(builder).build();
        when(retrievalFactory.create()).thenAnswer(invocation -> builder.clone());
        capturedCompletionPrompts = new ArrayList<>();
    }

    private ObjectNode plan(String sku, String country, int days, int gb, String price) {
        ObjectNode value = mapper.createObjectNode()
                .put("sku", sku)
                .put("name", "Travel eSIM")
                .put("sellingPrice", new BigDecimal(price))
                .put("currencyCode", "VND");
        value.putObject("extraData")
                .put("location", country)
                .put("duration", days)
                .put("volume", Integer.toString(gb * 1024))
                .put("dataType", 1)
                .put("speed", "5G")
                .put("supportTopUpType", 1);
        return value;
    }

    private void seedJapanPlans() {
        when(upstream.fetchAll()).thenReturn(List.of(
                plan("JP-BUDGET-86K", "JP", 7, 3, "86000"),
                plan("JP-PRO-250K", "JP", 7, 10, "250000")
        ));
        catalog.sync();
        clearInvocations(upstream);
    }

    private BotConfigurationResponse createBot(
            List<IntentInput> intents,
            List<EntityInput> entities,
            List<DialogNodeInput> nodes,
            List<String> publicDocIds) {
        BotConfigurationResponse created = studio.create(owner.getId(), new CreateBotRequest(
                "Tier3 Bot " + UUID.randomUUID(), "Test bot", "vi-VN", "Asia/Ho_Chi_Minh",
                true, BotCreationTemplate.STARTER));
        var bot = created.bot();
        BotConfigurationResponse saved = studio.save(owner.getId(), bot.id(), new SaveConfigurationRequest(
                bot.draftRevision(), bot.name(), bot.description(), bot.locale(), bot.timezone(),
                true, bot.customInstructions(), intents, entities, nodes,
                created.customization(), true, publicDocIds));
        studio.publish(owner.getId(), bot.id());
        studio.activate(owner.getId(), bot.id());
        return saved;
    }

    private BotConfigurationResponse botWithoutCheckoutNode(List<String> publicDocIds) {
        List<IntentInput> intents = List.of(
                new IntentInput("consult_esim_general", "Tư vấn chung",
                        List.of("tư vấn esim du lịch", "tư vấn gói cước"))
        );
        List<DialogNodeInput> nodes = List.of(
                new DialogNodeInput("Welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                        "Xin chào!", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0, DialogContextReusePolicy.NONE),
                new DialogNodeInput("Consultation", DialogNodeType.ROUTE, null, "consult_esim_general", null, null, null,
                        "Bạn muốn đi đâu?", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 10, DialogContextReusePolicy.NONE),
                new DialogNodeInput("Fallback", DialogNodeType.FALLBACK, null, null, null, null, null,
                        "Mình chưa hiểu.", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 999, DialogContextReusePolicy.NONE)
        );
        return createBot(intents, List.of(), nodes, publicDocIds);
    }

    private void expectKbRetrievalSuccess(int times) {
        retrieval.expect(ExpectedCount.times(times), requestTo("http://tier3-fallback-rag.test/v1/retrieval/search"))
                .andExpect(header("X-Worker-Api-Key", "test-worker-api-key-for-integration-tests"))
                .andRespond(withSuccess("""
                        {"matches":[
                          {"documentId":"%s","chunkId":"sop-1","content":"Sales SOP: Ask customer to dial *#06# to check EID before buying. Old demo price 50000 VND (DEMO).","score":0.95}
                        ]}
                        """.formatted(kbDoc.getId()), MediaType.APPLICATION_JSON));
    }

    private JsonNode persistedChatProductState(String conversationId) throws Exception {
        String json = conversations.findById(conversationId).orElseThrow().getDialogStateJson();
        return mapper.readTree(json).path("context").path("productState");
    }

    private JsonNode persistedWidgetProductState(String sessionId) throws Exception {
        String json = sessions.findById(sessionId).orElseThrow().getStateJson();
        return mapper.readTree(json).path("dialogContext").path("productState");
    }

    @Test
    void tier3SelectForCheckoutAndDeterministicNoMatchesWorkAcrossAllThreeChannels() throws Exception {
        seedJapanPlans();

        var nonCheckout = botWithoutCheckoutNode(List.of(kbDoc.getId()));
        String address = "127.30.1.1";
        var session = runtime.createSession(nonCheckout.bot().publicKey(), address);
        var conversation = conversations.saveAndFlush(new Conversation(owner, "Tier3 Select Handoff"));

        expectKbRetrievalSuccess(3);
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"action":"SELECT_FOR_CHECKOUT","confidence":0.95,"countries":["JP"],"min_days":7,"preference":"CHEAPEST"}
                """);
        when(completion.complete(anyList())).thenAnswer(invocation -> {
            capturedCompletionPrompts.add(List.copyOf(invocation.getArgument(0)));
            return "You selected JP-BUDGET-86K for 86,000 VND. Dial *#06# to check your EID. Note: SANDBOX data.";
        });

        String missTier1CheckoutPrompt = "Sign me up for the budget Tokyo connectivity option";
        var chatRes = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(missTier1CheckoutPrompt));
        var previewRes = studio.preview(owner.getId(), nonCheckout.bot().id(), new PreviewRequest(missTier1CheckoutPrompt, null));
        var widgetRes = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), missTier1CheckoutPrompt), address);

        assertThat(chatRes.assistantMessage().evidence().origin()).isEqualTo(AnswerOrigin.CORE);
        assertThat(chatRes.sources()).extracting(s -> s.sourceType()).containsExactly("PRODUCT_CATALOG", "ENTERPRISE_DOCUMENT");
        assertThat(previewRes.sources()).extracting(s -> s.sourceType()).containsExactly("PRODUCT_CATALOG", "ENTERPRISE_DOCUMENT");
        for (String text : List.of(chatRes.assistantMessage().content(), previewRes.message(), widgetRes.result().message())) {
            assertThat(text).contains("JP-BUDGET-86K", "86,000 VND", "SANDBOX", "*#06#");
        }
        assertThat(capturedCompletionPrompts).hasSize(3).allSatisfy(msgs ->
                assertThat(msgs.getFirst().content()).contains("SELECTED_PRODUCT_CHECKOUT_LOCK", "JP-BUDGET-86K"));
        assertThat(persistedChatProductState(conversation.getId()).path("selectedSku").asText()).isEqualTo("JP-BUDGET-86K");
        assertThat(previewRes.context().productState().selectedSku()).isEqualTo("JP-BUDGET-86K");
        assertThat(persistedWidgetProductState(session.sessionId()).path("selectedSku").asText()).isEqualTo("JP-BUDGET-86K");
        retrieval.verify();

        // Tier 3 DETERMINISTIC (NO_MATCHES) returns insufficient-evidence catalog reply without calling complete() or retrieval
        clearInvocations(completion);
        var noMatchConv = conversations.saveAndFlush(new Conversation(owner, "Tier3 No Matches"));
        var noMatchSession = runtime.createSession(nonCheckout.bot().publicKey(), "127.30.1.2");
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"action":"SEARCH_CATALOG","confidence":0.93,"countries":["IS"],"min_days":7}
                """);
        String noMatchPrompt = "What connectivity works best in Reykjavik for a week?";
        var chatNoMatch = chat.ask(owner.getId(), noMatchConv.getId(), new AskQuestionRequest(noMatchPrompt));
        var previewNoMatch = studio.preview(owner.getId(), nonCheckout.bot().id(), new PreviewRequest(noMatchPrompt, null));
        var widgetNoMatch = runtime.message(noMatchSession.sessionId(), noMatchSession.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), noMatchPrompt), "127.30.1.2");

        assertThat(chatNoMatch.assistantMessage().answerStatus()).isEqualTo(AnswerStatus.INSUFFICIENT_EVIDENCE);
        assertThat(previewNoMatch.answerStatus()).isEqualTo(AnswerStatus.INSUFFICIENT_EVIDENCE);
        assertThat(widgetNoMatch.result().answerStatus()).isEqualTo(AnswerStatus.INSUFFICIENT_EVIDENCE);
        verify(completion, times(3)).completeJson(anyList(), anyInt());
    }

    @Test
    void tier3CatalogConsultationPersistsDisplayedSkusAndQuoteSignaturesForNextTurnSelection() throws Exception {
        seedJapanPlans();
        var config = botWithoutCheckoutNode(List.of(kbDoc.getId()));
        String address = "127.30.2.1";
        var session = runtime.createSession(config.bot().publicKey(), address);
        var conversation = conversations.saveAndFlush(new Conversation(owner, "Tier3 Consultation MultiTurn"));

        // Turn 1: Tier 1 & Dialog miss -> Tier 3 CATALOG_CONSULTATION (needs_kb_context = false)
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"action":"SEARCH_CATALOG","confidence":0.94,"needs_kb_context":false,"countries":["JP"],"min_days":7,"sort_order":"PRICE_ASC","limit":6}
                """);
        when(completion.complete(anyList())).thenAnswer(invocation -> {
            capturedCompletionPrompts.add(List.copyOf(invocation.getArgument(0)));
            return "For Tokyo 7 days: JP-BUDGET-86K (3 GB, 86,000 VND) or JP-PRO-250K (10 GB, 250,000 VND). SANDBOX catalog data.";
        });

        String consultationTurn = "What mobile connectivity works best for a week in Tokyo?";
        var chatTurn1 = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(consultationTurn));
        var previewTurn1 = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(consultationTurn, null));
        var widgetTurn1 = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), consultationTurn), address);

        assertThat(chatTurn1.assistantMessage().evidence().origin()).isEqualTo(AnswerOrigin.CORE);
        assertThat(chatTurn1.assistantMessage().answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(chatTurn1.sources()).extracting(s -> s.chunkId()).containsExactly("JP-BUDGET-86K", "JP-PRO-250K");
        for (String text : List.of(chatTurn1.assistantMessage().content(), previewTurn1.message(), widgetTurn1.result().message())) {
            assertThat(text).contains("JP-BUDGET-86K", "86,000 VND", "JP-PRO-250K", "250,000 VND", "SANDBOX");
        }
        assertThat(capturedCompletionPrompts).hasSize(3).allSatisfy(msgs ->
                assertThat(msgs.getFirst().content()).contains("PRODUCT_CATALOG_CONSULTATION_LOCK", "JP-BUDGET-86K", "JP-PRO-250K"));
        verifyNoInteractions(retrievalFactory);

        // Verify displayedSkus + displayedQuoteSignatures persisted in conversation, preview, and widget session
        JsonNode chatState1 = persistedChatProductState(conversation.getId());
        JsonNode widgetState1 = persistedWidgetProductState(session.sessionId());
        for (JsonNode stateNode : List.of(chatState1, widgetState1)) {
            assertThat(stateNode.path("displayedSkus")).hasSize(2);
            assertThat(stateNode.path("displayedSkus").get(0).asText()).isEqualTo("JP-BUDGET-86K");
            assertThat(stateNode.path("displayedSkus").get(1).asText()).isEqualTo("JP-PRO-250K");
            assertThat(stateNode.path("displayedQuoteSignatures").has("JP-BUDGET-86K")).isTrue();
            assertThat(stateNode.path("displayedQuoteSignatures").has("JP-PRO-250K")).isTrue();
        }
        assertThat(previewTurn1.context().productState().displayedSkus())
                .containsExactly("JP-BUDGET-86K", "JP-PRO-250K");
        assertThat(previewTurn1.context().productState().displayedQuoteSignatures())
                .containsKeys("JP-BUDGET-86K", "JP-PRO-250K");

        // Turn 2: Subsequent turn misses Tier 1 (which must NOT wipe originalProductState!) -> Tier 3 SELECT_FOR_CHECKOUT selects offered SKU
        expectKbRetrievalSuccess(3);
        when(completion.completeJson(anyList(), anyInt())).thenAnswer(invocation -> {
            List<LlmChatMessage> toolPrompt = invocation.getArgument(0);
            assertThat(toolPrompt.get(1).content()).contains("JP-BUDGET-86K", "JP-PRO-250K");
            return """
                    {"action":"SELECT_FOR_CHECKOUT","confidence":0.96,"option_index":2}
                    """;
        });
        when(completion.complete(anyList())).thenReturn(
                "You selected JP-PRO-250K at 250,000 VND. Dial *#06# to check your EID. SANDBOX notice.");

        String followUpSelection = "Sign me up for the second Tokyo connectivity option";
        var chatTurn2 = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(followUpSelection));
        var previewTurn2 = studio.preview(owner.getId(), config.bot().id(),
                new PreviewRequest(followUpSelection, previewTurn1.context()));
        var widgetTurn2 = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), followUpSelection), address);

        for (String text : List.of(chatTurn2.assistantMessage().content(), previewTurn2.message(), widgetTurn2.result().message())) {
            assertThat(text).contains("JP-PRO-250K", "250,000 VND", "SANDBOX", "*#06#")
                    .doesNotContain("JP-BUDGET-86K");
        }
        assertThat(persistedChatProductState(conversation.getId()).path("selectedSku").asText()).isEqualTo("JP-PRO-250K");
        assertThat(previewTurn2.context().productState().selectedSku()).isEqualTo("JP-PRO-250K");
        assertThat(persistedWidgetProductState(session.sessionId()).path("selectedSku").asText()).isEqualTo("JP-PRO-250K");
        retrieval.verify();
    }

    @Test
    void tier3ConsultationGuardRejectsHallucinationsAndAppendsMissingSandboxNotice() {
        seedJapanPlans();
        var config = botWithoutCheckoutNode(List.of(kbDoc.getId()));
        String address = "127.30.3.1";
        var session = runtime.createSession(config.bot().publicKey(), address);
        var conversation = conversations.saveAndFlush(new Conversation(owner, "Tier3 Guard Defense"));

        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"action":"SEARCH_CATALOG","confidence":0.95,"needs_kb_context":false,"countries":["JP"],"min_days":7,"sort_order":"PRICE_ASC","limit":6}
                """);

        // Subcase 1: Hallucinated price -> ProductCatalogReplyGuard falls back to verified deterministic catalog formatting
        when(completion.complete(anyList())).thenReturn(
                "Try JP-BUDGET-86K for only 99,000 VND! SANDBOX.");
        String question1 = "What mobile connectivity works best for a week in Tokyo?";
        var chatBadPrice = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(question1));
        var previewBadPrice = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(question1, null));
        var widgetBadPrice = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), question1), address);

        for (String text : List.of(chatBadPrice.assistantMessage().content(), previewBadPrice.message(), widgetBadPrice.result().message())) {
            assertThat(text).contains("JP-BUDGET-86K", "86,000 VND", "SANDBOX").doesNotContain("99,000");
        }

        // Subcase 2: Hallucinated SKU -> ProductCatalogReplyGuard falls back to verified deterministic catalog formatting
        when(completion.complete(anyList())).thenReturn(
                "Try BLU-ESIM-FAKE-99D for 86,000 VND. SANDBOX.");
        String question2 = "Any other connectivity ideas for Tokyo right now?";
        var chatBadSku = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(question2));
        var previewBadSku = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(question2, null));
        var widgetBadSku = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), question2), address);

        for (String text : List.of(chatBadSku.assistantMessage().content(), previewBadSku.message(), widgetBadSku.result().message())) {
            assertThat(text).contains("JP-BUDGET-86K", "86,000 VND", "SANDBOX").doesNotContain("BLU-ESIM-FAKE-99D");
        }

        // Subcase 3: Valid SKU + price, but LLM omits SANDBOX notice -> Guard appends localized SANDBOX notice
        when(completion.complete(anyList())).thenReturn(
                "For Tokyo 7 days, JP-BUDGET-86K costs 86,000 VND with 3 GB data.");
        String question3 = "Tell me about Tokyo connectivity options again";
        var chatNoSandbox = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(question3));
        var previewNoSandbox = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(question3, null));
        var widgetNoSandbox = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), question3), address);

        String expectedEnSandbox = ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("en", true));
        for (String text : List.of(chatNoSandbox.assistantMessage().content(), previewNoSandbox.message(), widgetNoSandbox.result().message())) {
            assertThat(text).contains("JP-BUDGET-86K", "86,000 VND", expectedEnSandbox);
        }
    }

    @Test
    void widgetWithEmptyPublicDocsAnswersCatalogConsultationWhileKbOnlyFailsClosed() {
        seedJapanPlans();
        // Public bot with NO attached KB docs (publicDocumentIds = empty), publicAdviceEnabled = true
        var config = botWithoutCheckoutNode(List.of());
        String address = "127.30.4.1";
        var session = runtime.createSession(config.bot().publicKey(), address);

        // 1. CATALOG_CONSULTATION (even with needs_kb_context = true) answers from products table
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"action":"SEARCH_CATALOG","confidence":0.95,"needs_kb_context":true,"countries":["JP"],"min_days":7,"sort_order":"PRICE_ASC","limit":6}
                """);
        when(completion.complete(anyList())).thenReturn(
                "Available for Tokyo: JP-BUDGET-86K (86,000 VND) and JP-PRO-250K (250,000 VND). SANDBOX data.");

        var catalogReply = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), "What mobile connectivity works best in Tokyo?"),
                address);
        assertThat(catalogReply.result().answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(catalogReply.result().message()).contains("JP-BUDGET-86K", "86,000 VND", "SANDBOX");
        verify(completion, times(1)).complete(anyList());
        verifyNoInteractions(retrievalFactory);

        // 2. KB_ONLY with empty publicDocumentIds fails closed cleanly without calling complete() or retrieval
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"action":"KB_ONLY","confidence":0.98,"needs_kb_context":false}
                """);
        var kbOnlyReply = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), "How do I install eSIM on iPhone?"),
                address);
        assertThat(kbOnlyReply.result().answerStatus()).isEqualTo(AnswerStatus.INSUFFICIENT_EVIDENCE);
        assertThat(kbOnlyReply.result().message()).contains("do not have enough verified information");
        verify(completion, times(1)).complete(anyList());
        verifyNoInteractions(retrievalFactory);
    }

    @Test
    void openComparisonWithoutPriorSkusHandsOffToTier3AndRespectsPassToKbOrDisplayedGuard() throws Exception {
        seedJapanPlans();
        var config = botWithoutCheckoutNode(List.of(kbDoc.getId()));
        String address = "127.30.5.1";
        var session = runtime.createSession(config.bot().publicKey(), address);
        var conversation = conversations.saveAndFlush(new Conversation(owner, "Open Comparison Tier3"));

        String openCompareQuestion = "Mình đi Nhật 7 ngày, hay xem YouTube nhiều nên cần gói nhiều data, bạn so sánh giúp mình gói rẻ nhất và gói đắt nhất rồi tư vấn nên chọn gói nào nhé?";
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"action":"SEARCH_CATALOG","confidence":0.95,"needs_kb_context":false,"countries":["JP"],"min_days":7,"sort_order":"PRICE_SPREAD","limit":6}
                """);
        when(completion.complete(anyList())).thenReturn(
                "So sánh eSIM Nhật Bản 7 ngày: JP-BUDGET-86K (86,000 VND) tiết kiệm, còn JP-PRO-250K (250,000 VND) phù hợp xem YouTube nhiều. SANDBOX.");

        var chatTurn = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(openCompareQuestion));
        var previewTurn = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(openCompareQuestion, null));
        var widgetTurn = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), openCompareQuestion), address);

        for (String text : List.of(chatTurn.assistantMessage().content(), previewTurn.message(), widgetTurn.result().message())) {
            assertThat(text).contains("JP-BUDGET-86K", "86,000 VND", "JP-PRO-250K", "250,000 VND", "SANDBOX");
        }
        assertThat(chatTurn.assistantMessage().answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(previewTurn.answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(widgetTurn.result().answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(persistedChatProductState(conversation.getId()).path("displayedSkus"))
                .hasSize(2);

        // When Tier 3 declines (PASS_TO_KB), deferred Tier 1 comparison clarification still applies safely
        var conversation2 = conversations.saveAndFlush(new Conversation(owner, "Open Comparison Declined"));
        var session2 = runtime.createSession(config.bot().publicKey(), address);
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"action":"KB_ONLY","confidence":0.90}
                """);
        var chatDeclined = chat.ask(owner.getId(), conversation2.getId(), new AskQuestionRequest(openCompareQuestion));
        var previewDeclined = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(openCompareQuestion, null));
        var widgetDeclined = runtime.message(session2.sessionId(), session2.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), openCompareQuestion), address);

        assertThat(chatDeclined.assistantMessage().answerStatus()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        assertThat(previewDeclined.answerStatus()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        assertThat(widgetDeclined.result().answerStatus()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        assertThat(chatDeclined.assistantMessage().content()).contains("mã các gói cần so sánh");
    }
}
