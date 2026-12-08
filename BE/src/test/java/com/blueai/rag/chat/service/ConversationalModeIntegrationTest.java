package com.blueai.rag.chat.service;

import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.auth.repository.UserRepository;
import com.blueai.product.sync.BluecomProductClient;
import com.blueai.product.catalog.ProductCatalogService;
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
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.dto.BotStudioDtos.PreviewHistoryMessage;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@SpringBootTest(properties = {
        "app.rag.conversational-mode-enabled=true",
        "app.products.api-key=synthetic-audit-key",
        "app.products.auto-sync-enabled=false",
        "app.products.public-advice-enabled=true",
        "app.products.llm-catalog-fallback-enabled=true",
        "app.products.hybrid-extractor-enabled=true",
        "app.products.selling-price-currency-confirmed=true",
        "app.rag.retrieval-base-url=http://conv-mode-rag.test"
})
@ActiveProfiles("test")
@Transactional
class ConversationalModeIntegrationTest {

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
    private List<List<LlmChatMessage>> capturedCompletePrompts;
    private List<List<LlmChatMessage>> capturedJsonPrompts;

    @BeforeEach
    void setUp() {
        products.deleteAll();
        owner = users.saveAndFlush(new User(
                UUID.randomUUID() + "@example.test", "unused", "Conv Mode Admin", UserRole.ADMIN));
        kbDoc = new RagDocument(owner, "Carrier_Lock_Policy.txt", UUID.randomUUID() + "_carrier_lock",
                "text/plain", 128, 800, 100);
        kbDoc.markReady(1);
        kbDoc = documents.saveAndFlush(kbDoc);

        RestClient.Builder builder = RestClient.builder();
        retrieval = MockRestServiceServer.bindTo(builder).build();
        when(retrievalFactory.create()).thenAnswer(invocation -> builder.clone());
        capturedCompletePrompts = new ArrayList<>();
        capturedJsonPrompts = new ArrayList<>();
    }

    private ObjectNode plan(String sku, String country, int days, int gb, String price) {
        ObjectNode value = mapper.createObjectNode()
                .put("sku", sku)
                .put("name", "Thailand Travel eSIM")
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

    private void seedThailandPlans() {
        when(upstream.fetchAll()).thenReturn(List.of(
                plan("TH-3GB-30D", "TH", 30, 3, "120000"),
                plan("TH-5GB-30D", "TH", 30, 5, "180000"),
                plan("TH-10GB-30D", "TH", 30, 10, "250000"),
                plan("TH-20GB-30D", "TH", 30, 20, "390000")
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
                "Conv Mode Bot " + UUID.randomUUID(), "Test bot", "vi-VN", "Asia/Ho_Chi_Minh",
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

    private BotConfigurationResponse botWithCheckoutNode(List<String> publicDocIds) {
        List<IntentInput> intents = List.of(
                new IntentInput("order_checkout", "Đặt mua eSIM",
                        List.of("mua gói này", "lấy gói đầu tiên", "chốt đơn"))
        );
        List<DialogNodeInput> nodes = List.of(
                new DialogNodeInput("Welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                        "Xin chào!", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0, DialogContextReusePolicy.NONE),
                new DialogNodeInput("Checkout", DialogNodeType.ROUTE, null, "order_checkout", null, null, null,
                        "Bạn đã chọn {{selected_sku}} giá {{selected_price}}.\nCảnh báo SANDBOX: đây là dữ liệu thử nghiệm.",
                        null, DialogNextStep.WAIT_FOR_REPLY, null, null, 10, DialogContextReusePolicy.NONE),
                new DialogNodeInput("Fallback", DialogNodeType.FALLBACK, null, null, null, null, null,
                        "Mình chưa hiểu.", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 999, DialogContextReusePolicy.NONE)
        );
        return createBot(intents, List.of(), nodes, publicDocIds);
    }

    private void expectCarrierLockKbRetrieval(int times) {
        retrieval.expect(ExpectedCount.times(times), requestTo("http://conv-mode-rag.test/v1/retrieval/search"))
                .andExpect(header("X-Worker-Api-Key", "test-worker-api-key-for-integration-tests"))
                .andRespond(withSuccess("""
                        {"matches":[
                          {"documentId":"%s","chunkId":"lock-1","content":"Carrier Lock Rule: iPhone Lock (khóa mạng/Carrier Lock) KHÔNG hỗ trợ cài đặt eSIM quốc tế cho đến khi được mở khóa nhà mạng. Hãy bấm *#06# hoặc vào Cài đặt > Giới thiệu để kiểm tra.","score":0.96}
                        ]}
                        """.formatted(kbDoc.getId()), MediaType.APPLICATION_JSON));
    }

    private void expectSalesSopKbRetrieval(int times) {
        retrieval.expect(ExpectedCount.times(times), requestTo("http://conv-mode-rag.test/v1/retrieval/search"))
                .andExpect(header("X-Worker-Api-Key", "test-worker-api-key-for-integration-tests"))
                .andRespond(withSuccess("""
                        {"matches":[
                          {"documentId":"%s","chunkId":"sop-1","content":"Sales SOP: Ask customer to dial *#06# to check EID before ordering.","score":0.95}
                        ]}
                        """.formatted(kbDoc.getId()), MediaType.APPLICATION_JSON));
    }

    private void expectEmptyKbRetrieval(int times) {
        retrieval.expect(ExpectedCount.times(times), requestTo("http://conv-mode-rag.test/v1/retrieval/search"))
                .andExpect(header("X-Worker-Api-Key", "test-worker-api-key-for-integration-tests"))
                .andRespond(withSuccess("""
                        {"matches":[]}
                        """, MediaType.APPLICATION_JSON));
    }

    private JsonNode persistedChatProductState(String conversationId) throws Exception {
        String json = conversations.findById(conversationId).orElseThrow().getDialogStateJson();
        return mapper.readTree(json).path("context").path("productState");
    }

    private JsonNode persistedWidgetProductState(String sessionId) throws Exception {
        String json = sessions.findById(sessionId).orElseThrow().getStateJson();
        return mapper.readTree(json).path("dialogContext").path("productState");
    }

    private static int countOccurrencesIgnoreCase(String text, String needle) {
        String upperText = text.toUpperCase();
        String upperNeedle = needle.toUpperCase();
        int count = 0;
        int idx = 0;
        while ((idx = upperText.indexOf(upperNeedle, idx)) != -1) {
            count++;
            idx += upperNeedle.length();
        }
        return count;
    }

    @Test
    void multiTurnThailandSalesFlowWorksAcrossAllThreeChannels() throws Exception {
        seedThailandPlans();
        var config = botWithoutCheckoutNode(List.of(kbDoc.getId()));
        String address = "127.40.1.1";
        var session = runtime.createSession(config.bot().publicKey(), address);
        var conversation = conversations.saveAndFlush(new Conversation(owner, "Thailand Conversational Flow"));

        // Turn 1: Opening Thailand 30d -> Tier-1 enriched diverse tiers (3GB + 20GB) + natural LLM consultation (0 completeJson)
        doAnswer(invocation -> {
            capturedCompletePrompts.add(List.copyOf(invocation.getArgument(0)));
            return "Chào bạn! Với chuyến đi Thái Lan 30 ngày, mình gợi ý:\n"
                    + "- Dùng nhẹ (bản đồ, nhắn tin): TH-3GB-30D (3 GB, 120,000 VND)\n"
                    + "- Dùng thoải mái (video, TikTok): TH-20GB-30D (20 GB, 390,000 VND)\n"
                    + "Cảnh báo SANDBOX: Đây là dữ liệu SANDBOX tham khảo. Bạn dự định dùng nhiều video không?";
        }).when(completion).complete(anyList());

        String turn1Question = "Tư vấn giúp mình gói eSIM đi Thái Lan 30 ngày";
        var chatTurn1 = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(turn1Question));
        var previewTurn1 = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(turn1Question, null));
        var widgetTurn1 = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), turn1Question), address);

        assertThat(chatTurn1.assistantMessage().evidence().origin()).isEqualTo(AnswerOrigin.CORE);
        assertThat(chatTurn1.assistantMessage().answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(previewTurn1.answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(widgetTurn1.result().answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
        for (String text : List.of(chatTurn1.assistantMessage().content(), previewTurn1.message(), widgetTurn1.result().message())) {
            assertThat(text).contains("TH-3GB-30D", "120,000 VND", "TH-20GB-30D", "390,000 VND", "SANDBOX");
        }
        verify(completion, never()).completeJson(anyList(), anyInt());
        verify(completion, times(3)).complete(anyList());
        assertThat(capturedCompletePrompts).hasSize(3).allSatisfy(msgs -> {
            assertThat(msgs.getFirst().content()).contains("PRODUCT_CATALOG_CONSULTATION_LOCK", "Style guidelines:");
            assertThat(msgs.getFirst().content()).contains("TH-3GB-30D", "TH-20GB-30D");
        });
        assertThat(persistedChatProductState(conversation.getId()).path("displayedSkus").toString())
                .contains("TH-3GB-30D", "TH-20GB-30D");
        assertThat(previewTurn1.context().productState().displayedSkus())
                .contains("TH-3GB-30D", "TH-20GB-30D");
        assertThat(persistedWidgetProductState(session.sessionId()).path("displayedSkus").toString())
                .contains("TH-3GB-30D", "TH-20GB-30D");
        verifyNoInteractions(retrievalFactory);

        // Turn 2: Low-data complaint -> skips Zone A (completeJson called ONLY for Tier 3 ProductCatalogToolAgent) -> DATA_DESC
        clearInvocations(completion);
        capturedCompletePrompts.clear();
        capturedJsonPrompts.clear();

        doAnswer(invocation -> {
            capturedJsonPrompts.add(List.copyOf(invocation.getArgument(0)));
            return """
                    {"action":"SEARCH_CATALOG","confidence":0.95,"needs_kb_context":false,"countries":["TH"],"min_days":30,"sort_order":"DATA_DESC","limit":6}
                    """;
        }).when(completion).completeJson(anyList(), anyInt());
        doAnswer(invocation -> {
            capturedCompletePrompts.add(List.copyOf(invocation.getArgument(0)));
            return "Nếu bạn cần nhiều dung lượng hơn cho 30 ngày tại Thái Lan, gói cao nhất là TH-20GB-30D (20 GB, 390,000 VND) hoặc TH-10GB-30D (10 GB, 250,000 VND). Cảnh báo SANDBOX: dữ liệu tham khảo. Bạn muốn chọn gói 20 GB chứ?";
        }).when(completion).complete(anyList());

        String turn2Question = "sao mấy cái này ít dung lượng vậy ?";
        var chatTurn2 = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(turn2Question));
        var previewTurn2 = studio.preview(owner.getId(), config.bot().id(),
                new PreviewRequest(turn2Question, previewTurn1.context()));
        var widgetTurn2 = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), turn2Question), address);

        verify(completion, times(3)).completeJson(anyList(), anyInt());
        assertThat(capturedJsonPrompts).hasSize(3).allSatisfy(msgs ->
                assertThat(msgs.getFirst().content())
                        .contains("You are a catalog routing tool")
                        .doesNotContain("Extract structured eSIM travel query slots"));
        for (String text : List.of(chatTurn2.assistantMessage().content(), previewTurn2.message(), widgetTurn2.result().message())) {
            assertThat(text).contains("TH-20GB-30D", "20 GB", "390,000 VND", "SANDBOX");
        }
        assertThat(previewTurn2.context().productState().displayedSkus().getFirst()).isEqualTo("TH-20GB-30D");
        assertThat(persistedChatProductState(conversation.getId()).path("displayedSkus").get(0).asText()).isEqualTo("TH-20GB-30D");
        assertThat(persistedWidgetProductState(session.sessionId()).path("displayedSkus").get(0).asText()).isEqualTo("TH-20GB-30D");

        // Turn 3: Ordinal selection -> natural checkout handoff with SANDBOX appearing ONLY ONCE
        clearInvocations(completion);
        capturedCompletePrompts.clear();
        expectSalesSopKbRetrieval(3);
        doAnswer(invocation -> {
            capturedCompletePrompts.add(List.copyOf(invocation.getArgument(0)));
            return "Mình xác nhận bạn chọn gói đầu tiên là TH-20GB-30D với giá 390,000 VND.\nCảnh báo SANDBOX: Đây là dữ liệu thử nghiệm, vui lòng kiểm tra EID (*#06#) trước khi đặt mua.";
        }).when(completion).complete(anyList());

        String turn3Question = "lấy cho mình cái đầu tiên đi";
        var chatTurn3 = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(turn3Question));
        var previewTurn3 = studio.preview(owner.getId(), config.bot().id(),
                new PreviewRequest(turn3Question, previewTurn2.context()));
        var widgetTurn3 = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), turn3Question), address);

        for (String text : List.of(chatTurn3.assistantMessage().content(), previewTurn3.message(), widgetTurn3.result().message())) {
            assertThat(text).contains("TH-20GB-30D", "390.000 VND", "Cảnh báo SANDBOX");
            assertThat(countOccurrencesIgnoreCase(text, "SANDBOX")).isEqualTo(1);
        }
        assertThat(persistedChatProductState(conversation.getId()).path("selectedSku").asText()).isEqualTo("TH-20GB-30D");
        assertThat(previewTurn3.context().productState().selectedSku()).isEqualTo("TH-20GB-30D");
        assertThat(persistedWidgetProductState(session.sessionId()).path("selectedSku").asText()).isEqualTo("TH-20GB-30D");
        retrieval.verify();
        retrieval.reset();

        // Turn 4: Standalone iPhone lock -> routes to KB RAG + LLM (NOT Detail.CAPABILITIES), preserves selectedSku
        clearInvocations(completion);
        capturedCompletePrompts.clear();
        expectCarrierLockKbRetrieval(3);
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"action":"KB_ONLY","confidence":0.96,"needs_kb_context":true}
                """);
        doAnswer(invocation -> {
            capturedCompletePrompts.add(List.copyOf(invocation.getArgument(0)));
            return "Với gói SKU TH-20GB-30D bạn đang chọn, máy iPhone Lock (khóa mạng) hiện không hỗ trợ cài eSIM quốc tế cho tới khi mở khóa nhà mạng. Bạn có thể bấm *#06# hoặc kiểm tra mục Giới thiệu để xác nhận tình trạng mở khóa trước khi dùng nhé.";
        }).when(completion).complete(anyList());

        String turn4Question = "mình sử dụng iphone lock";
        var chatTurn4 = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(turn4Question));
        var previewTurn4 = studio.preview(owner.getId(), config.bot().id(),
                new PreviewRequest(turn4Question, previewTurn3.context()));
        var widgetTurn4 = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), turn4Question), address);

        assertThat(chatTurn4.assistantMessage().answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(previewTurn4.answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(widgetTurn4.result().answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
        for (String text : List.of(chatTurn4.assistantMessage().content(), previewTurn4.message(), widgetTurn4.result().message())) {
            assertThat(text).contains("TH-20GB-30D", "iPhone Lock", "mở khóa");
        }
        assertThat(capturedCompletePrompts).hasSize(3).allSatisfy(msgs ->
                assertThat(msgs.getFirst().content()).contains("Carrier Lock Rule"));
        assertThat(persistedChatProductState(conversation.getId()).path("selectedSku").asText()).isEqualTo("TH-20GB-30D");
        assertThat(previewTurn4.context().productState().selectedSku()).isEqualTo("TH-20GB-30D");
        assertThat(persistedWidgetProductState(session.sessionId()).path("selectedSku").asText()).isEqualTo("TH-20GB-30D");
        retrieval.verify();
    }

    @Test
    void tier1GuardFallbackOnHallucinatedSkuAndCheckoutDialogDeduplicatesSandbox() throws Exception {
        seedThailandPlans();
        var config = botWithCheckoutNode(List.of(kbDoc.getId()));
        String address = "127.40.2.1";
        var session = runtime.createSession(config.bot().publicKey(), address);
        var conversation = conversations.saveAndFlush(new Conversation(owner, "Tier1 Guard & Checkout Dedup"));

        // Subcase A: Tier-1 consultation guard rejects hallucinated fake SKU/price -> deterministic fallback
        when(completion.complete(anyList())).thenReturn(
                "Bạn chọn BLU-ESIM-FAKE-99D chỉ 10,000 VND nhé! SANDBOX.");
        String opening = "Tư vấn gói eSIM Thái Lan 30 ngày";
        var chatTurn1 = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(opening));
        var previewTurn1 = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(opening, null));
        var widgetTurn1 = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), opening), address);

        for (String text : List.of(chatTurn1.assistantMessage().content(), previewTurn1.message(), widgetTurn1.result().message())) {
            assertThat(text).contains("TH-3GB-30D", "TH-20GB-30D", "SANDBOX")
                    .doesNotContain("BLU-ESIM-FAKE-99D", "10,000");
        }
        verify(completion, never()).completeJson(anyList(), anyInt());

        // Subcase B: Checkout dialog node already includes "Cảnh báo SANDBOX: ..." -> SANDBOX appears only ONCE
        String selectFirst = "lấy gói đầu tiên đi";
        var chatTurn2 = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(selectFirst));
        var previewTurn2 = studio.preview(owner.getId(), config.bot().id(),
                new PreviewRequest(selectFirst, previewTurn1.context()));
        var widgetTurn2 = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), selectFirst), address);

        for (String text : List.of(chatTurn2.assistantMessage().content(), previewTurn2.message(), widgetTurn2.result().message())) {
            assertThat(text).contains("TH-3GB-30D", "120.000 VND", "Cảnh báo SANDBOX");
            assertThat(countOccurrencesIgnoreCase(text, "SANDBOX")).isEqualTo(1);
        }
    }

    @Test
    void openTravelAndDeviceQuestionsWithZeroKbChunksAnswerNaturallyAcrossAllChannels() throws Exception {
        seedThailandPlans();
        var configWithDocs = botWithoutCheckoutNode(List.of(kbDoc.getId()));
        var configEmptyDocs = botWithoutCheckoutNode(List.of());
        String address = "127.40.3.1";

        List<String> openQuestions = List.of(
                "Đi Thái Lan tháng 12 thời tiết thế nào?",
                "3GB dùng Google Maps và TikTok 30 ngày có đủ không?",
                "Mình dùng Samsung A52 bản Hàn có cài được không?"
        );

        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"action":"KB_ONLY","confidence":0.95,"needs_kb_context":false}
                """);
        doAnswer(invocation -> {
            capturedCompletePrompts.add(List.copyOf(invocation.getArgument(0)));
            return "Tháng 12 ở Thái Lan thời tiết mát mẻ và dễ chịu rất hợp đi du lịch. Mình có thể gợi ý thêm gói eSIM phù hợp cho bạn nhé.";
        }).when(completion).complete(anyList());

        for (String q : openQuestions) {
            capturedCompletePrompts.clear();
            var conv = conversations.saveAndFlush(new Conversation(owner, "Open Question"));
            var sessionWithDocs = runtime.createSession(configWithDocs.bot().publicKey(), address);
            var sessionEmptyDocs = runtime.createSession(configEmptyDocs.bot().publicKey(), address);

            expectEmptyKbRetrieval(3);

            var chatRes = chat.ask(owner.getId(), conv.getId(), new AskQuestionRequest(q));
            var previewRes = studio.preview(owner.getId(), configWithDocs.bot().id(), new PreviewRequest(q, null));
            var widgetWithDocsRes = runtime.message(sessionWithDocs.sessionId(), sessionWithDocs.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), q), address);
            var widgetEmptyDocsRes = runtime.message(sessionEmptyDocs.sessionId(), sessionEmptyDocs.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), q), address);

            assertThat(chatRes.assistantMessage().answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
            assertThat(previewRes.answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
            assertThat(widgetWithDocsRes.result().answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
            assertThat(widgetEmptyDocsRes.result().answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
            assertThat(capturedCompletePrompts).hasSize(4).allSatisfy(msgs ->
                    assertThat(msgs.getFirst().content())
                            .contains("Two-Tier Grounding Policy", "Tier A", "Tier B"));
            retrieval.verify();
            retrieval.reset();
        }
    }

    @Test
    void guardrailsBlockUngroundedSkuLeakAndPreserveCapabilitiesAndTransactionBoundaries() throws Exception {
        seedThailandPlans();
        var config = botWithoutCheckoutNode(List.of(kbDoc.getId()));
        String address = "127.40.4.1";

        // 1. Hallucinated BLU-ESIM-FAKE-99D on PASS_TO_KB -> SAFE_FALLBACK across all 3 channels
        var convLeak = conversations.saveAndFlush(new Conversation(owner, "SKU Leak Guard"));
        var sessionLeak = runtime.createSession(config.bot().publicKey(), address);
        expectEmptyKbRetrieval(3);
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"action":"KB_ONLY","confidence":0.95,"needs_kb_context":false}
                """);
        when(completion.complete(anyList())).thenReturn(
                "Bạn có thể chọn gói BLU-ESIM-FAKE-99D cho chuyến đi Thái Lan nhé.");

        String leakPrompt = "Đi Thái Lan tháng 12 thời tiết thế nào?";
        var chatLeak = chat.ask(owner.getId(), convLeak.getId(), new AskQuestionRequest(leakPrompt));
        var previewLeak = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(leakPrompt, null));
        var widgetLeak = runtime.message(sessionLeak.sessionId(), sessionLeak.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), leakPrompt), address);

        assertThat(chatLeak.assistantMessage().answerStatus()).isEqualTo(AnswerStatus.SAFE_FALLBACK);
        assertThat(previewLeak.answerStatus()).isEqualTo(AnswerStatus.SAFE_FALLBACK);
        assertThat(widgetLeak.result().answerStatus()).isEqualTo(AnswerStatus.SAFE_FALLBACK);
        for (String text : List.of(chatLeak.assistantMessage().content(), previewLeak.message(), widgetLeak.result().message())) {
            assertThat(text).doesNotContain("BLU-ESIM-FAKE-99D");
        }
        retrieval.verify();

        // 2. Hotspot/SMS requirement -> Detail.CAPABILITIES (NEEDS_DETAILS) across all 3 channels
        clearInvocations(completion);
        var convCap = conversations.saveAndFlush(new Conversation(owner, "Capabilities Guard"));
        var sessionCap = runtime.createSession(config.bot().publicKey(), address);
        String capPrompt = "Tư vấn eSIM Thái Lan 30 ngày có phát hotspot và nhận SMS được không?";
        var chatCap = chat.ask(owner.getId(), convCap.getId(), new AskQuestionRequest(capPrompt));
        var previewCap = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(capPrompt, null));
        var widgetCap = runtime.message(sessionCap.sessionId(), sessionCap.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), capPrompt), address);

        assertThat(chatCap.assistantMessage().answerStatus()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        assertThat(previewCap.answerStatus()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        assertThat(widgetCap.result().answerStatus()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        verifyNoInteractions(completion);

        // 3. Payment/cancel request -> Detail.TRANSACTION (NEEDS_DETAILS) across all 3 channels
        var convTx = conversations.saveAndFlush(new Conversation(owner, "Transaction Guard"));
        var sessionTx = runtime.createSession(config.bot().publicKey(), address);
        String txPrompt = "Thanh toán và hủy đơn giúp mình";
        var chatTx = chat.ask(owner.getId(), convTx.getId(), new AskQuestionRequest(txPrompt));
        var previewTx = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(txPrompt, null));
        var widgetTx = runtime.message(sessionTx.sessionId(), sessionTx.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), txPrompt), address);

        assertThat(chatTx.assistantMessage().answerStatus()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        assertThat(previewTx.answerStatus()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        assertThat(widgetTx.result().answerStatus()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        verifyNoInteractions(completion);
    }

    @Test
    void threeTurnSoloEuropeToSwitzerlandSmokingToSevenDayConsultationAcrossAllChannels() throws Exception {
        when(upstream.fetchAll()).thenReturn(List.of(
                plan("CH-5GB-7D", "CH", 7, 5, "190000"),
                plan("CH-10GB-7D", "CH", 7, 10, "290000")));
        catalog.sync();
        clearInvocations(upstream);
        var config = botWithoutCheckoutNode(List.of(kbDoc.getId()));
        String addr = "127.40.5.1";
        var session = runtime.createSession(config.bot().publicKey(), addr);
        var conv = conversations.saveAndFlush(new Conversation(owner, "Europe Switzerland Flow"));

        // Turn 1: solo stress Europe -> PASS_TO_KB
        expectEmptyKbRetrieval(3);
        when(completion.completeJson(anyList(), anyInt())).thenReturn(
                "{\"action\":\"KB_ONLY\",\"confidence\":0.95,\"needs_kb_context\":false}");
        when(completion.complete(anyList())).thenReturn(
                "Đi châu Âu một mình lúc đầu dễ căng thẳng; bạn hãy chia lịch trình nhẹ nhàng và giữ kết nối ổn định nhé.");
        String q1 = "Mình đi du lịch châu Âu một mình thấy hơi căng thẳng nên chuẩn bị gì?";
        var c1 = chat.ask(owner.getId(), conv.getId(), new AskQuestionRequest(q1));
        var p1 = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(q1, null));
        var w1 = runtime.message(session.sessionId(), session.accessToken(), new RuntimeMessageRequest(UUID.randomUUID().toString(), q1), addr);
        for (String text : List.of(c1.assistantMessage().content(), p1.message(), w1.result().message())) {
            assertThat(text).contains("châu Âu").doesNotContain("CH-5GB-7D", "PRODUCT CATALOGUE");
        }
        retrieval.verify();
        retrieval.reset();

        // Turn 2: Switzerland overview + smoking -> PASS_TO_KB preserving natural LLM answer with no raw catalog dump
        expectEmptyKbRetrieval(3);
        String t2Reply = "Thụy Sĩ nổi bật với núi Alps và tàu hỏa đúng giờ. Quy định hút thuốc trong không gian kín khá nghiêm và có mức phạt hành chính (khác khối EU-27).";
        when(completion.complete(anyList())).thenReturn(t2Reply);
        String q2 = "Thụy Sĩ có gì hay và quy định hút thuốc ở đó thế nào?";
        var c2 = chat.ask(owner.getId(), conv.getId(), new AskQuestionRequest(q2));
        var p2 = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(q2, p1.context()));
        var w2 = runtime.message(session.sessionId(), session.accessToken(), new RuntimeMessageRequest(UUID.randomUUID().toString(), q2), addr);
        for (String text : List.of(c2.assistantMessage().content(), p2.message(), w2.result().message())) {
            assertThat(text).isEqualTo(t2Reply).doesNotContain("CH-5GB-7D", "CH-10GB-7D", "PRODUCT CATALOGUE");
        }
        retrieval.verify();
        retrieval.reset();

        // Turn 3: 7-day Switzerland eSIM consultation -> CATALOG_CONSULTATION with verified plan
        capturedCompletePrompts.clear();
        when(completion.completeJson(anyList(), anyInt())).thenReturn(
                "{\"action\":\"SEARCH_CATALOG\",\"confidence\":0.96,\"needs_kb_context\":false,\"countries\":[\"CH\"],\"min_days\":7,\"limit\":6}");
        doAnswer(inv -> {
            capturedCompletePrompts.add(List.copyOf(inv.getArgument(0)));
            return "Với 7 ngày tại Thụy Sĩ, bạn có thể chọn CH-5GB-7D (5 GB, 190,000 VND) hoặc CH-10GB-7D (10 GB, 290,000 VND). Cảnh báo SANDBOX: dữ liệu tham khảo.";
        }).when(completion).complete(anyList());
        String q3 = "So sánh giúp mình các gói eSIM đi Thụy Sĩ 7 ngày";
        var c3 = chat.ask(owner.getId(), conv.getId(), new AskQuestionRequest(q3));
        var p3 = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(q3, p2.context()));
        var w3 = runtime.message(session.sessionId(), session.accessToken(), new RuntimeMessageRequest(UUID.randomUUID().toString(), q3), addr);
        for (String text : List.of(c3.assistantMessage().content(), p3.message(), w3.result().message())) {
            assertThat(text).contains("CH-5GB-7D", "190,000 VND", "CH-10GB-7D", "290,000 VND", "SANDBOX");
        }
        assertThat(capturedCompletePrompts).hasSize(3).allSatisfy(msgs ->
                assertThat(msgs.getFirst().content()).contains("PRODUCT_CATALOG_CONSULTATION_LOCK", "Style guidelines:", "qualitatively"));
        assertThat(p3.context().productState().displayedSkus()).contains("CH-5GB-7D", "CH-10GB-7D");
        assertThat(persistedChatProductState(conv.getId()).path("displayedSkus").toString()).contains("CH-5GB-7D");
        assertThat(persistedWidgetProductState(session.sessionId()).path("displayedSkus").toString()).contains("CH-5GB-7D");
    }

    @Test
    void fourTurnTripPlannerToEsimPivotWorksAcrossAllThreeChannels() throws Exception {
        seedThailandPlans();
        var config = botWithoutCheckoutNode(List.of(kbDoc.getId()));
        String addr = "127.40.6.1";
        var session = runtime.createSession(config.bot().publicKey(), addr);
        var conv = conversations.saveAndFlush(new Conversation(owner, "Trip Planner To eSIM Pivot"));

        // Turn 1: Destination discovery -> PASS_TO_KB with Trip Planner guidance in prompt
        expectEmptyKbRetrieval(3);
        when(completion.completeJson(anyList(), anyInt())).thenReturn(
                "{\"action\":\"KB_ONLY\",\"confidence\":0.95,\"needs_kb_context\":false}");
        doAnswer(inv -> {
            capturedCompletePrompts.add(List.copyOf(inv.getArgument(0)));
            return "Để nghỉ dưỡng biển và xả stress trong 5 ngày, bạn có thể cân nhắc Thái Lan (Phuket), Việt Nam (Phú Quốc) hoặc Indonesia (Bali). Bạn thích không khí yên tĩnh hay sôi động hơn?";
        }).when(completion).complete(anyList());

        String q1 = "Mình thích nghỉ dưỡng biển, dạo này hơi stress muốn đi đâu đó 5 ngày cho khuây khỏa";
        List<PreviewHistoryMessage> previewHistory = new ArrayList<>();
        var c1 = chat.ask(owner.getId(), conv.getId(), new AskQuestionRequest(q1));
        var p1 = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(q1, null, null, previewHistory));
        previewHistory.add(new PreviewHistoryMessage("user", q1));
        previewHistory.add(new PreviewHistoryMessage("assistant", p1.message()));
        var w1 = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), q1), addr);
        for (String text : List.of(c1.assistantMessage().content(), p1.message(), w1.result().message())) {
            assertThat(text).contains("Phuket").doesNotContain("TH-3GB-30D", "PRODUCT CATALOGUE");
        }
        assertThat(capturedCompletePrompts).hasSize(3).allSatisfy(msgs ->
                assertThat(msgs.getFirst().content())
                        .contains("Trip Planner & Travel Companion Behavior:", "Destination Discovery:"));
        retrieval.verify();
        retrieval.reset();

        // Turn 2: Itinerary planning -> PASS_TO_KB enriches query with Thailand
        capturedCompletePrompts.clear();
        retrieval.expect(ExpectedCount.times(3), requestTo("http://conv-mode-rag.test/v1/retrieval/search"))
                .andExpect(header("X-Worker-Api-Key", "test-worker-api-key-for-integration-tests"))
                .andExpect(jsonPath("$.query").value(allOf(
                        containsString("Thái Lan"),
                        containsString("Thailand"),
                        containsString("travel laws customs etiquette"))))
                .andRespond(withSuccess("{\"matches\":[]}", MediaType.APPLICATION_JSON));
        when(completion.complete(anyList())).thenReturn(
                "Lịch trình Thái Lan 5 ngày gợi ý: Day 1 Bangkok, Day 2-4 Phuket nghỉ dưỡng biển, Day 5 mua sắm nhẹ và về.");

        String q2 = "Mình chọn đi Thái Lan nhé, gợi ý giúp mình lịch trình 5 ngày";
        var c2 = chat.ask(owner.getId(), conv.getId(), new AskQuestionRequest(q2));
        var p2 = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(q2, p1.context(), null, previewHistory));
        previewHistory.add(new PreviewHistoryMessage("user", q2));
        previewHistory.add(new PreviewHistoryMessage("assistant", p2.message()));
        var w2 = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), q2), addr);
        for (String text : List.of(c2.assistantMessage().content(), p2.message(), w2.result().message())) {
            assertThat(text).contains("Day 1", "Phuket").doesNotContain("TH-3GB-30D");
        }
        retrieval.verify();
        retrieval.reset();

        // Turn 3: Pronoun follow-up "Ở đó..." -> TripPlannerQueryEnricher resolves Thailand from history & surfaces KB local laws
        capturedCompletePrompts.clear();
        retrieval.expect(ExpectedCount.times(3), requestTo("http://conv-mode-rag.test/v1/retrieval/search"))
                .andExpect(header("X-Worker-Api-Key", "test-worker-api-key-for-integration-tests"))
                .andExpect(jsonPath("$.query").value(allOf(
                        containsString("Thái Lan"),
                        containsString("Thailand"),
                        containsString("travel laws customs etiquette"))))
                .andRespond(withSuccess("""
                        {"matches":[
                          {"documentId":"%s","chunkId":"th-law-1","content":"Thailand Travel Laws: Vaping and e-cigarettes are strictly illegal. Complete the Thailand Digital Arrival Card (TDAC) before entry and dress modestly at temples.","score":0.97}
                        ]}
                        """.formatted(kbDoc.getId()), MediaType.APPLICATION_JSON));
        doAnswer(inv -> {
            capturedCompletePrompts.add(List.copyOf(inv.getArgument(0)));
            return "Khi du lịch Thái Lan, bạn lưu ý cấm mang thuốc lá điện tử (vape), khai tờ khai nhập cảnh điện tử TDAC trước khi đến và mặc trang phục kín đáo khi vào chùa. Nếu cần mình có thể gợi ý eSIM phù hợp cho chuyến đi này.";
        }).when(completion).complete(anyList());

        String q3 = "Ở đó có luật hay kiêng kỵ gì cần lưu ý không?";
        var c3 = chat.ask(owner.getId(), conv.getId(), new AskQuestionRequest(q3));
        var p3 = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(q3, p2.context(), null, previewHistory));
        previewHistory.add(new PreviewHistoryMessage("user", q3));
        previewHistory.add(new PreviewHistoryMessage("assistant", p3.message()));
        var w3 = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), q3), addr);
        for (String text : List.of(c3.assistantMessage().content(), p3.message(), w3.result().message())) {
            assertThat(text).contains("TDAC", "thuốc lá điện tử");
        }
        assertThat(capturedCompletePrompts).hasSize(3).allSatisfy(msgs ->
                assertThat(msgs.getFirst().content())
                        .contains("Trip Planner & Travel Companion Behavior:", "Local Laws & Culture Weaving:")
                        .contains("Thailand Travel Laws:", "TDAC", "strictly illegal"));
        retrieval.verify();
        retrieval.reset();

        // Turn 4: Natural eSIM pivot -> switches cleanly to PRODUCT_CATALOG_CONSULTATION_LOCK across all 3 channels
        clearInvocations(completion);
        capturedCompletePrompts.clear();
        doAnswer(inv -> {
            capturedCompletePrompts.add(List.copyOf(inv.getArgument(0)));
            return "Cho chuyến đi Thái Lan 5 ngày, bạn có thể chọn TH-3GB-30D (3 GB, 120,000 VND) hoặc TH-20GB-30D (20 GB, 390,000 VND). Cảnh báo SANDBOX: dữ liệu thử nghiệm.";
        }).when(completion).complete(anyList());

        String q4 = "tư vấn gói eSIM Thái Lan 5 ngày";
        var c4 = chat.ask(owner.getId(), conv.getId(), new AskQuestionRequest(q4));
        var p4 = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(q4, p3.context(), null, previewHistory));
        var w4 = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), q4), addr);

        verify(completion, never()).completeJson(anyList(), anyInt());
        verify(completion, times(3)).complete(anyList());
        for (String text : List.of(c4.assistantMessage().content(), p4.message(), w4.result().message())) {
            assertThat(text).contains("TH-3GB-30D", "120,000 VND", "TH-20GB-30D", "390,000 VND", "SANDBOX");
        }
        assertThat(capturedCompletePrompts).hasSize(3).allSatisfy(msgs ->
                assertThat(msgs.getFirst().content())
                        .contains("PRODUCT_CATALOG_CONSULTATION_LOCK", "TH-3GB-30D", "TH-20GB-30D"));
        assertThat(persistedChatProductState(conv.getId()).path("displayedSkus").toString()).contains("TH-3GB-30D");
        assertThat(p4.context().productState().displayedSkus()).contains("TH-3GB-30D");
        assertThat(persistedWidgetProductState(session.sessionId()).path("displayedSkus").toString()).contains("TH-3GB-30D");
    }
}
