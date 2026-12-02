package com.blueai.product;

import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.auth.repository.UserRepository;
import com.blueai.rag.chat.dto.AskQuestionRequest;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.RagChatService;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.rag.chat.service.RagRestClientFactory;
import com.blueai.rag.conversation.model.AnswerOrigin;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.blueai.rag.conversation.model.Conversation;
import com.blueai.rag.conversation.repository.ConversationRepository;
import com.blueai.rag.document.model.RagDocument;
import com.blueai.rag.document.repository.RagDocumentRepository;
import com.blueai.studio.dto.BotStudioDtos.*;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@SpringBootTest(properties = {
        "app.products.api-key=synthetic-audit-key",
        "app.products.auto-sync-enabled=false",
        "app.products.public-advice-enabled=true",
        "app.products.selling-price-currency-confirmed=true",
        "app.rag.retrieval-base-url=http://order-handoff-rag.test"
})
@ActiveProfiles("test")
@Transactional
class OrderSelectionHandoffIntegrationTest {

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
    private List<List<LlmChatMessage>> capturedPrompts;
    private List<String> capturedRetrievalQueries;

    @BeforeEach
    void setUp() {
        products.deleteAll();
        owner = users.saveAndFlush(new User(
                UUID.randomUUID() + "@example.test", "unused", "Order Handoff Admin", UserRole.ADMIN));
        kbDoc = new RagDocument(owner, "Quy trinh tu van ban hang.txt", UUID.randomUUID() + "_sales_sop",
                "text/plain", 128, 800, 100);
        kbDoc.markReady(1);
        kbDoc = documents.saveAndFlush(kbDoc);

        RestClient.Builder builder = RestClient.builder();
        retrieval = MockRestServiceServer.bindTo(builder).build();
        when(retrievalFactory.create()).thenAnswer(invocation -> builder.clone());
        capturedPrompts = new ArrayList<>();
        capturedRetrievalQueries = new ArrayList<>();
    }

    private ObjectNode plan(String sku, String country, int days, int gb, String price) {
        ObjectNode value = mapper.createObjectNode()
                .put("sku", sku)
                .put("name", "Japan Travel eSIM")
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
                plan("JP-FIRST-86K", "JP", 7, 3, "86000"),
                plan("JP-MID-150K", "JP", 7, 5, "150000"),
                plan("JP-MAX-250K", "JP", 7, 10, "250000")
        ));
        catalog.sync();
        clearInvocations(upstream);
    }

    private BotConfigurationResponse createBot(List<IntentInput> intents, List<EntityInput> entities, List<DialogNodeInput> nodes) {
        BotConfigurationResponse created = studio.create(owner.getId(), new CreateBotRequest(
                "Order Handoff " + UUID.randomUUID(), "Test bot", "vi-VN", "Asia/Ho_Chi_Minh",
                true, BotCreationTemplate.STARTER));
        var b = created.bot();
        BotConfigurationResponse saved = studio.save(owner.getId(), b.id(), new SaveConfigurationRequest(
                b.draftRevision(), b.name(), b.description(), b.locale(), b.timezone(),
                true, b.customInstructions(), intents, entities, nodes,
                created.customization(), true, List.of(kbDoc.getId())));
        studio.publish(owner.getId(), b.id());
        studio.activate(owner.getId(), b.id());
        return saved;
    }

    private BotConfigurationResponse botWithCheckoutNode() {
        List<IntentInput> intents = List.of(
                new IntentInput("consult_esim_general", "Tư vấn chung", List.of("tư vấn esim du lịch", "tư vấn gói esim")),
                new IntentInput("order_checkout", "Chốt đơn", List.of(
                        "lấy cho mình gói rẻ nhất", "chốt gói này", "mình lấy gói này", "lấy mình gói đầu tiên đi"))
        );
        List<EntityInput> entities = List.of(
                new EntityInput("device_esim_ready", "Thiết bị hỗ trợ eSIM", List.of(
                        new EntityValueInput("supported", List.of("máy hỗ trợ esim", "có hỗ trợ"))
                ))
        );
        List<DialogNodeInput> nodes = List.of(
                new DialogNodeInput("Welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                        "Xin chào!", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0, DialogContextReusePolicy.NONE),
                new DialogNodeInput("Consultation", DialogNodeType.ROUTE, null, "consult_esim_general", null, null, null,
                        "Bạn muốn đi nước nào?", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 10, DialogContextReusePolicy.NONE),
                new DialogNodeInput("Checkout - Confirm Plan", DialogNodeType.ROUTE, null, "order_checkout", null, null,
                        "device_esim_ready", "",
                        "Bạn đã chọn gói {{selected_plan_name}} (mã {{selected_sku}}, giá {{selected_price}}). Máy của bạn đã hỗ trợ eSIM chưa? {{selected_sandbox_note}}",
                        DialogNextStep.SKIP_USER_INPUT, null, null, 20, DialogContextReusePolicy.NONE),
                new DialogNodeInput("Checkout - Ready", DialogNodeType.ROUTE, "Checkout - Confirm Plan", "order_checkout",
                        "device_esim_ready", "supported", null,
                        "Sẵn sàng chốt {{selected_sku}} ({{selected_price}}). {{selected_sandbox_note}}",
                        null, DialogNextStep.WAIT_FOR_REPLY, null, null, 30, DialogContextReusePolicy.NONE),
                new DialogNodeInput("Fallback", DialogNodeType.FALLBACK, null, null, null, null, null,
                        "Mình chưa hiểu yêu cầu.", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 999, DialogContextReusePolicy.NONE)
        );
        return createBot(intents, entities, nodes);
    }

    private BotConfigurationResponse botWithoutCheckoutNode() {
        List<IntentInput> intents = List.of(
                new IntentInput("consult_esim_general", "Tư vấn chung", List.of(
                        "tư vấn esim du lịch", "tư vấn gói cước", "lấy cho mình gói", "chọn gói eSIM"))
        );
        List<DialogNodeInput> nodes = List.of(
                new DialogNodeInput("Welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                        "Xin chào! Mình là trợ lý CSKH Test.", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0, DialogContextReusePolicy.NONE),
                new DialogNodeInput("Consultation", DialogNodeType.ROUTE, null, "consult_esim_general", null, null, null,
                        "Bạn muốn tư vấn eSIM đi quốc gia nào và bao nhiêu ngày?", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 10, DialogContextReusePolicy.NONE),
                new DialogNodeInput("Fallback", DialogNodeType.FALLBACK, null, null, null, null, null,
                        "Mình chưa hiểu yêu cầu này.", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 999, DialogContextReusePolicy.NONE)
        );
        return createBot(intents, List.of(), nodes);
    }

    private void expectKbRetrievalSuccess(int times) {
        retrieval.expect(ExpectedCount.times(times), requestTo("http://order-handoff-rag.test/v1/retrieval/search"))
                .andExpect(header("X-Worker-Api-Key", "test-worker-api-key-for-integration-tests"))
                .andExpect(request -> {
                    String body = request.getBody().toString();
                    JsonNode json = mapper.readTree(body);
                    capturedRetrievalQueries.add(json.path("query").asText());
                })
                .andRespond(withSuccess("""
                        {"matches":[
                          {"documentId":"%s","chunkId":"sop-1","content":"Quy trinh tu van ban hang: Xac nhan ma goi, nhac khach bam *#06# kiem tra ma EID va may quoc te khong khoa mang, huong dan dat mua qua kenh thanh toan hoac CSKH. Luu y: gia cu trong tai lieu la 50000 VND (DEMO).","score":0.95}
                        ]}
                        """.formatted(kbDoc.getId()), MediaType.APPLICATION_JSON));
    }

    private String persistedChatSelectedSku(String conversationId) throws Exception {
        String json = conversations.findById(conversationId).orElseThrow().getDialogStateJson();
        return mapper.readTree(json).path("context").path("productState").path("selectedSku").asText(null);
    }

    private String persistedWidgetSelectedSku(String sessionId) throws Exception {
        String json = sessions.findById(sessionId).orElseThrow().getStateJson();
        return mapper.readTree(json).path("dialogContext").path("productState").path("selectedSku").asText(null);
    }

    @Test
    void caseA_checkoutDialogNodeHandlesOrderSelectionZeroLlmAndPreservesSelectedSku() throws Exception {
        seedJapanPlans();
        var config = botWithCheckoutNode();
        String address = "127.20.1.1";
        var session = runtime.createSession(config.bot().publicKey(), address);
        var conversation = conversations.saveAndFlush(new Conversation(owner, "Case A"));
        PreviewContext previewContext = null;

        String setup = "Tư vấn eSIM Nhật Bản 7 ngày";
        chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(setup));
        previewContext = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(setup, previewContext)).context();
        runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), setup), address);

        String selectCheapest = "Lấy cho mình gói rẻ nhất";
        var chatRes = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(selectCheapest));
        var previewRes = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(selectCheapest, previewContext));
        var widgetRes = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), selectCheapest), address);

        assertThat(chatRes.assistantMessage().evidence().origin()).isEqualTo(AnswerOrigin.DIALOG);
        assertThat(chatRes.sources()).extracting(s -> s.chunkId()).containsExactly("JP-FIRST-86K");
        assertThat(previewRes.matchedNode()).isEqualTo("Checkout - Confirm Plan");
        assertThat(previewRes.sources()).extracting(s -> s.chunkId()).containsExactly("JP-FIRST-86K");

        for (String text : List.of(chatRes.assistantMessage().content(), previewRes.message(), widgetRes.result().message())) {
            assertThat(text).contains("JP-FIRST-86K", "86.000 VND", "SANDBOX")
                    .doesNotContain("{{selected_sku}}", "{{selected_price}}");
        }
        assertThat(persistedChatSelectedSku(conversation.getId())).isEqualTo("JP-FIRST-86K");
        assertThat(previewRes.context().productState().selectedSku()).isEqualTo("JP-FIRST-86K");
        assertThat(persistedWidgetSelectedSku(session.sessionId())).isEqualTo("JP-FIRST-86K");
        verifyNoInteractions(completion, retrievalFactory);
    }

    @Test
    void caseB_nonCheckoutBotHandsOffOrderSelectionToRagLlmWithProductAndKbSources() throws Exception {
        seedJapanPlans();
        var config = botWithoutCheckoutNode();
        String address = "127.20.1.2";
        var session = runtime.createSession(config.bot().publicKey(), address);
        var conversation = conversations.saveAndFlush(new Conversation(owner, "Case B"));
        PreviewContext previewContext = null;

        String setup = "Tư vấn eSIM Nhật Bản 7 ngày";
        chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(setup));
        previewContext = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(setup, previewContext)).context();
        runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), setup), address);

        expectKbRetrievalSuccess(3);
        when(completion.complete(anyList())).thenAnswer(invocation -> {
            List<LlmChatMessage> msgs = List.copyOf(invocation.getArgument(0));
            capturedPrompts.add(msgs);
            return "Bạn đã chọn gói JP-FIRST-86K với giá 86.000 VND. Vui lòng bấm *#06# kiểm tra EID và liên hệ CSKH để đặt hàng. Lưu ý: đây là dữ liệu SANDBOX.";
        });

        String selectCheapest = "Lấy cho mình gói rẻ nhất";
        var chatRes = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(selectCheapest));
        var previewRes = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(selectCheapest, previewContext));
        var widgetRes = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), selectCheapest), address);

        assertThat(chatRes.assistantMessage().evidence().origin()).isEqualTo(AnswerOrigin.CORE);
        assertThat(chatRes.sources()).extracting(s -> s.sourceType()).containsExactly("PRODUCT_CATALOG", "ENTERPRISE_DOCUMENT");
        assertThat(previewRes.sources()).extracting(s -> s.sourceType()).containsExactly("PRODUCT_CATALOG", "ENTERPRISE_DOCUMENT");
        assertThat(previewRes.matchedNode()).isEqualTo("BlueAI Core");

        for (String text : List.of(chatRes.assistantMessage().content(), previewRes.message(), widgetRes.result().message())) {
            assertThat(text).contains("JP-FIRST-86K", "86.000 VND", "SANDBOX", "*#06#")
                    .doesNotContain("Bạn muốn tư vấn eSIM đi quốc gia nào");
        }
        assertThat(capturedRetrievalQueries).hasSize(3).allSatisfy(q -> assertThat(q).contains("EID"));
        assertThat(capturedPrompts).hasSize(3).allSatisfy(msgs -> {
            String systemPrompt = msgs.getFirst().content();
            assertThat(systemPrompt).contains("SELECTED_PRODUCT_CHECKOUT_LOCK", "JP-FIRST-86K", "86.000 VND", "SANDBOX", "Quy trinh tu van ban hang");
        });
        assertThat(persistedChatSelectedSku(conversation.getId())).isEqualTo("JP-FIRST-86K");
        assertThat(previewRes.context().productState().selectedSku()).isEqualTo("JP-FIRST-86K");
        assertThat(persistedWidgetSelectedSku(session.sessionId())).isEqualTo("JP-FIRST-86K");
        retrieval.verify();
    }

    @Test
    void caseC_llmOrRetrievalFailureTriggersDeterministicFallbackAcrossAllThreeEntryPoints() throws Exception {
        seedJapanPlans();
        var config = botWithoutCheckoutNode();
        String address = "127.20.1.3";
        var session = runtime.createSession(config.bot().publicKey(), address);
        var conversation = conversations.saveAndFlush(new Conversation(owner, "Case C"));
        PreviewContext previewContext = null;

        String setup = "Tư vấn eSIM Nhật Bản 7 ngày";
        chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(setup));
        previewContext = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(setup, previewContext)).context();
        runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), setup), address);

        // Subcase 1: LLM drops SKU / omits SANDBOX / returns blank (SAFE_FALLBACK)
        expectKbRetrievalSuccess(3);
        AtomicInteger callIndex = new AtomicInteger();
        when(completion.complete(anyList())).thenAnswer(invocation -> switch (callIndex.getAndIncrement()) {
            case 0 -> ""; // triggers SAFE_FALLBACK in GroundedReplyComposer
            case 1 -> "Bạn đã chọn gói du lịch Nhật Bản giá 86.000 VND. Lưu ý SANDBOX."; // drops SKU
            default -> "Bạn đã chọn gói JP-FIRST-86K với giá 86.000 VND."; // omits SANDBOX warning
        });

        String selectCheapest = "Lấy cho mình gói rẻ nhất";
        var chatDrop = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(selectCheapest));
        var previewDrop = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(selectCheapest, previewContext));
        var widgetDrop = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), selectCheapest), address);

        for (String text : List.of(chatDrop.assistantMessage().content(), previewDrop.message(), widgetDrop.result().message())) {
            assertThat(text).contains("JP-FIRST-86K", "86.000 VND", "SANDBOX");
        }
        assertThat(chatDrop.assistantMessage().answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(previewDrop.answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(widgetDrop.result().answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(chatDrop.sources()).extracting(s -> s.chunkId()).containsExactly("JP-FIRST-86K");
        assertThat(previewDrop.sources()).extracting(s -> s.chunkId()).containsExactly("JP-FIRST-86K");
        retrieval.verify();

        // Subcase 2: Retrieval fails AND LLM throws runtime error -> deterministic fallback on all 3 entry points
        retrieval.reset();
        retrieval.expect(ExpectedCount.times(3), requestTo("http://order-handoff-rag.test/v1/retrieval/search"))
                .andRespond(withServerError());
        when(completion.complete(anyList())).thenThrow(new IllegalStateException("Simulated LLM failure"));

        var chatErr = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest("mình lấy gói này"));
        var previewErr = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest("mình lấy gói này", previewDrop.context()));
        var widgetErr = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), "mình lấy gói này"), address);

        for (String text : List.of(chatErr.assistantMessage().content(), previewErr.message(), widgetErr.result().message())) {
            assertThat(text).contains("JP-FIRST-86K", "86.000 VND", "SANDBOX");
        }
        assertThat(persistedChatSelectedSku(conversation.getId())).isEqualTo("JP-FIRST-86K");
        assertThat(previewErr.context().productState().selectedSku()).isEqualTo("JP-FIRST-86K");
        assertThat(persistedWidgetSelectedSku(session.sessionId())).isEqualTo("JP-FIRST-86K");
        retrieval.verify();
    }

    @Test
    void caseD_multiTurnOrdinalThenDeicticSelectionLocksSingleSkuWithoutRevertingToThreeOptions() throws Exception {
        seedJapanPlans();
        var config = botWithoutCheckoutNode();
        String address = "127.20.1.4";
        var session = runtime.createSession(config.bot().publicKey(), address);
        var conversation = conversations.saveAndFlush(new Conversation(owner, "Case D"));
        PreviewContext previewContext = null;

        String setup = "Tư vấn eSIM Nhật Bản 7 ngày";
        var chatSetup = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(setup));
        var previewSetup = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(setup, previewContext));
        previewContext = previewSetup.context();
        var widgetSetup = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), setup), address);
        assertThat(chatSetup.sources()).hasSize(3);
        assertThat(widgetSetup.result().message()).contains("JP-FIRST-86K", "JP-MID-150K", "JP-MAX-250K");

        expectKbRetrievalSuccess(6);
        when(completion.complete(anyList())).thenReturn(
                "Đã ghi nhận lựa chọn gói JP-FIRST-86K giá 86.000 VND. Kiểm tra EID *#06# và liên hệ CSKH để đặt hàng. Dữ liệu SANDBOX.");

        // Turn 2: ordinal selection -> locks JP-FIRST-86K
        String turnOrdinal = "lấy mình gói đầu tiên đi";
        var chatT2 = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(turnOrdinal));
        var previewT2 = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(turnOrdinal, previewContext));
        previewContext = mapper.readValue(mapper.writeValueAsString(previewT2.context()), PreviewContext.class);
        var widgetT2 = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), turnOrdinal), address);

        for (String text : List.of(chatT2.assistantMessage().content(), previewT2.message(), widgetT2.result().message())) {
            assertThat(text).contains("JP-FIRST-86K", "86.000 VND", "SANDBOX")
                    .doesNotContain("JP-MID-150K", "JP-MAX-250K");
        }
        assertThat(persistedChatSelectedSku(conversation.getId())).isEqualTo("JP-FIRST-86K");
        assertThat(previewT2.context().productState().selectedSku()).isEqualTo("JP-FIRST-86K");
        assertThat(persistedWidgetSelectedSku(session.sessionId())).isEqualTo("JP-FIRST-86K");

        // Turn 3: deictic confirmation -> keeps exact single SKU JP-FIRST-86K without reverting to 3 options
        String turnDeictic = "mình lấy gói này";
        var chatT3 = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(turnDeictic));
        var previewT3 = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(turnDeictic, previewContext));
        var widgetT3 = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), turnDeictic), address);

        for (String text : List.of(chatT3.assistantMessage().content(), previewT3.message(), widgetT3.result().message())) {
            assertThat(text).contains("JP-FIRST-86K", "86.000 VND", "SANDBOX")
                    .doesNotContain("JP-MID-150K", "JP-MAX-250K");
        }
        assertThat(persistedChatSelectedSku(conversation.getId())).isEqualTo("JP-FIRST-86K");
        assertThat(previewT3.context().productState().selectedSku()).isEqualTo("JP-FIRST-86K");
        assertThat(persistedWidgetSelectedSku(session.sessionId())).isEqualTo("JP-FIRST-86K");
        retrieval.verify();
    }
}
