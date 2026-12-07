package com.blueai.product.pipeline.tier1;

import com.blueai.product.sync.BluecomProductClient;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.repository.ProductRepository;
import com.blueai.auth.exception.ApiException;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.auth.repository.UserRepository;
import com.blueai.rag.chat.dto.AskQuestionRequest;
import com.blueai.rag.chat.service.BilingualReplyService;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.RagChatService;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.rag.chat.service.RagRestClientFactory;
import com.blueai.rag.chat.service.ReplyLanguagePolicy;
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
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.products.api-key=synthetic-audit-key",
        "app.products.auto-sync-enabled=false",
        "app.products.public-advice-enabled=true",
        "app.products.selling-price-currency-confirmed=true",
        "app.rag.retrieval-base-url=http://order-handoff-rag.test"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class OrderSelectionHandoffIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired Validator validator;
    @Autowired BilingualReplyService bilingualReplies;
    @Autowired ProductCatalogService catalog;
    @Autowired ProductAdvisor advisor;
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
        return plan(sku, country, days, gb, price, "VND");
    }

    private ObjectNode plan(String sku, String country, int days, int gb, String price, String currency) {
        ObjectNode value = mapper.createObjectNode()
                .put("sku", sku)
                .put("name", "Travel eSIM")
                .put("sellingPrice", new BigDecimal(price))
                .put("currencyCode", currency);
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
                        new EntityValueInput("supported", List.of("máy hỗ trợ esim", "có hỗ trợ", "mon téléphone est compatible eSIM"))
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
                        DialogNextStep.SKIP_USER_INPUT, null, null, 20, DialogContextReusePolicy.NONE,
                        null, null, null, Map.of("fr-FR", new DialogReplyInput(null,
                                "Vous avez choisi le forfait {{selected_plan_name}} ({{selected_sku}}, {{selected_price}}). Votre téléphone est-il compatible eSIM ? {{selected_sandbox_note}}", null))),
                new DialogNodeInput("Checkout - Ready", DialogNodeType.ROUTE, "Checkout - Confirm Plan", "order_checkout",
                        "device_esim_ready", "supported", null,
                        "Sẵn sàng chốt {{selected_sku}} ({{selected_price}}). {{selected_sandbox_note}}",
                        null, DialogNextStep.WAIT_FOR_REPLY, null, null, 30, DialogContextReusePolicy.NONE,
                        null, null, null, Map.of("fr-FR", new DialogReplyInput(
                                "Votre forfait {{selected_sku}} à {{selected_price}} est prêt à être commandé. {{selected_sandbox_note}}", null, null))),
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
    void frenchCheckoutRetainsVerifiedPlanAndPriceWhenLanguageChangesMidDialog() throws Exception {
        seedJapanPlans();
        var config = botWithCheckoutNode();
        String address = "127.20.1.32";
        var widget = runtime.createSession(config.bot().publicKey(), address);
        var api = runtime.createIntegrationSession(config.bot().publicKey());
        var conversation = conversations.saveAndFlush(new Conversation(owner, "Basculement durant la commande"));
        PreviewContext preview = null;

        for (String turn : List.of("Tư vấn eSIM Nhật Bản 7 ngày", "Lấy cho mình gói rẻ nhất",
                "Répondez en français, s’il vous plaît.", "Oui, mon téléphone est compatible eSIM.")) {
            var webReply = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(turn));
            var previewReply = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(turn, preview));
            preview = previewReply.context();
            var widgetReply = runtime.message(widget.sessionId(), widget.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), turn), address);
            var apiReply = runtime.integrationMessage(api.sessionId(), api.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), turn));

            if (turn.startsWith("Répondez") || turn.startsWith("Oui")) {
                String expectedPrompt = turn.startsWith("Répondez") ? "Votre téléphone est-il compatible" : "est prêt à être commandé";
                for (String text : List.of(webReply.assistantMessage().content(), previewReply.message(),
                        widgetReply.result().message(), apiReply.result().message())) {
                    assertThat(text).contains(expectedPrompt, "JP-FIRST-86K", "86\u202f000 VND", "SANDBOX")
                            .doesNotContain("{{selected_");
                }
            }
        }
        assertThat(persistedChatSelectedSku(conversation.getId())).isEqualTo("JP-FIRST-86K");
        assertThat(preview.productState().selectedSku()).isEqualTo("JP-FIRST-86K");
        assertThat(persistedWidgetSelectedSku(widget.sessionId())).isEqualTo("JP-FIRST-86K");
        assertThat(persistedWidgetSelectedSku(api.sessionId())).isEqualTo("JP-FIRST-86K");
        verifyNoInteractions(completion, retrievalFactory);
    }

    @Test
    void frenchSupportUsesApprovedVietnameseEvidence() {
        botWithoutCheckoutNode();
        var conversation = conversations.saveAndFlush(new Conversation(owner, "Assistance en français"));
        expectKbRetrievalSuccess(1);
        when(completion.complete(anyList())).thenAnswer(invocation -> {
            List<LlmChatMessage> messages = invocation.getArgument(0);
            assertThat(messages.getFirst().content()).contains("French (fr-FR)", "Quy trinh tu van ban hang");
            return "Vérifiez que votre appareil accepte les eSIM en composant le code *#06# pour afficher son EID.";
        });

        String question = "Comment vérifier si mon téléphone est compatible eSIM ?";
        var reply = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(question));
        assertThat(reply.assistantMessage().content()).contains("Vérifiez que votre appareil", "*#06#");
        assertThat(capturedRetrievalQueries).containsExactly(question);
        retrieval.verify();
    }

    @Test
    void frenchHandoffRejectsWrongCataloguePriceAcrossSharedEntryPoints() {
        seedJapanPlans();
        var config = botWithoutCheckoutNode();
        String address = "127.20.1.31";
        var session = runtime.createSession(config.bot().publicKey(), address);
        var conversation = conversations.saveAndFlush(new Conversation(owner, "Checkout en français"));
        expectKbRetrievalSuccess(3);
        when(completion.complete(anyList())).thenReturn(
                "Vous avez choisi le forfait JP-MID-150K à 50 000 VND. Les données sont issues du catalogue SANDBOX.");

        String setup = "Je voudrais un forfait eSIM au Japon pour une semaine.";
        var preview = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(setup, null));
        chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(setup));
        runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), setup), address);

        String selection = "Je prends le deuxième forfait.";
        var previewReply = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(selection, preview.context()));
        var chatReply = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(selection));
        var widgetReply = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), selection), address);

        for (String text : List.of(previewReply.message(), chatReply.assistantMessage().content(), widgetReply.result().message())) {
            assertThat(text).contains("Vous avez sélectionné", "JP-MID-150K", "150\u202f000 VND", "SANDBOX")
                    .doesNotContain("50 000 VND");
        }
        assertThat(capturedRetrievalQueries).hasSize(3).allMatch(query -> query.contains("procédure de commande"));
        retrieval.verify();
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void thaiSalesAndSupportAcrossAuthenticatedChatAndPublishedWidget() throws Exception {
        String thaiFlag = "blueai.chat.thai-enabled";
        String russianFlag = "blueai.chat.russian-enabled";
        String previousThai = System.getProperty(thaiFlag);
        String previousRussian = System.getProperty(russianFlag);
        System.setProperty(thaiFlag, "true");
        System.setProperty(russianFlag, "false");
        try {
            when(upstream.fetchAll()).thenReturn(List.of(
                    plan("VN-TH-FIRST-86K", "VN", 30, 3, "86000"),
                    plan("VN-TH-SECOND-121K", "VN", 30, 5, "121000")
            ));
            catalog.sync();
            var bot = botWithoutCheckoutNode();
            var conversation = conversations.saveAndFlush(new Conversation(owner, "Thai sales and support"));
            String address = "127.20.1.41";
            var widget = runtime.createSession(bot.bot().publicKey(), address);
            expectKbRetrievalSuccess(4);
            when(completion.complete(anyList())).thenAnswer(invocation -> {
                List<LlmChatMessage> messages = invocation.getArgument(0);
                assertThat(messages.getFirst().content()).contains("Thai (th-TH)", "Quy trinh tu van ban hang");
                return messages.getLast().content().contains("ติดตั้ง")
                        ? "ตรวจสอบว่า iPhone รองรับ eSIM และกด *#06# เพื่อดู EID"
                        : "คุณเลือกแพ็กเกจราคา 50,000 VND";
            });
            var turns = List.of("อยากซื้อ eSIM 5G ค่ะ", "ไปเวียดนามค่ะ", "๓๑ วันค่ะ", "เปลี่ยนเป็น 30 วันค่ะ",
                    "ขอซื้อแพ็กเกจราคา 121,000 VND ค่ะ", "ติดตั้ง eSIM บน iPhone ยังไง");
            List<List<String>> expected = List.of(List.of("ประเทศไหน"), List.of("กี่วัน"),
                    List.of("30 วัน", "31 วัน"), List.of("VN-TH-FIRST-86K", "VN-TH-SECOND-121K"),
                    List.of("เลือกแพ็กเกจ", "VN-TH-SECOND-121K", "121,000 VND", "SANDBOX"),
                    List.of("iPhone", "*#06#", "EID"));
            for (int index = 0; index < turns.size(); index++) {
                String turn = turns.get(index);
                var web = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(turn));
                var request = new RuntimeMessageRequest(UUID.randomUUID().toString(), turn);
                var publicResult = runtime.message(widget.sessionId(), widget.accessToken(), request, address);
                for (String answer : List.of(web.assistantMessage().content(), publicResult.result().message())) {
                    assertThat(answer).as("Thai turn %s", turn).contains(expected.get(index)).doesNotContain("[S1]", "50,000 VND");
                }
                if (index == 4) {
                    assertThat(persistedChatSelectedSku(conversation.getId())).isEqualTo("VN-TH-SECOND-121K");
                    assertThat(persistedWidgetSelectedSku(widget.sessionId())).isEqualTo("VN-TH-SECOND-121K");
                    var replay = runtime.message(widget.sessionId(), widget.accessToken(), request, address);
                    assertThat(replay.result().message()).isEqualTo(publicResult.result().message());
                }
            }
            retrieval.verify();
        } finally {
            if (previousThai == null) System.clearProperty(thaiFlag); else System.setProperty(thaiFlag, previousThai);
            if (previousRussian == null) System.clearProperty(russianFlag); else System.setProperty(russianFlag, previousRussian);
        }
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void thaiCheckoutRejectsAmbiguousAndChangedQuotesAndConfirmsAnOrdinal() {
        String flag = "blueai.chat.thai-enabled";
        String previous = System.getProperty(flag);
        System.setProperty(flag, "true");
        try {
            String first = "VN-TH-FIRST-86K";
            String second = "VN-TH-SECOND-86K";
            when(upstream.fetchAll()).thenReturn(List.of(
                    plan(first, "VN", 7, 3, "86000"),
                    plan(second, "VN", 7, 5, "86000")
            ));
            catalog.sync();
            var shown = advisor.grounding("อยากซื้อ eSIM ไปเวียดนาม 7 วัน", List.of());
            String firstDisplayed = shown.facts().getFirst().sku();
            assertThat(shown.facts()).hasSize(2);
            var numbered = advisor.grounding("ขอสั่งซื้อแพ็กเกจแรกค่ะ", List.of(), false, shown.continuation());
            assertThat(numbered.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo(firstDisplayed);
            assertThat(advisor.grounding("ขอซื้อแพ็กเกจราคา 86,000 VND ค่ะ", List.of(), false, shown.continuation()).details())
                    .contains(ProductAdvisor.Detail.SELECTION);
            assertThat(advisor.grounding("ขอสั่งซื้อแพ็กเกจแรกค่ะ", List.of()).isOrderSelection()).isFalse();
            when(upstream.fetchAll()).thenReturn(List.of(
                    plan(first, "VN", 7, 3, "99000"),
                    plan(second, "VN", 7, 5, "99000")
            ));
            catalog.sync();
            var changed = advisor.grounding("ขอสั่งซื้อแพ็กเกจแรกค่ะ", List.of(), false, shown.continuation());
            assertThat(changed.isOrderSelection()).isFalse();
            assertThat(changed.details()).contains(ProductAdvisor.Detail.SELECTION);
        } finally {
            if (previous == null) System.clearProperty(flag); else System.setProperty(flag, previous);
        }
    }

    @Test
    void russianSupportUsesApprovedVietnameseEvidenceAndPreservesTechnicalValues() {
        String flag = "blueai.chat.russian-enabled";
        String previous = System.getProperty(flag);
        System.setProperty(flag, "true");
        try {
            botWithoutCheckoutNode();
            var conversation = conversations.saveAndFlush(new Conversation(owner, "Russian eSIM support"));
            expectKbRetrievalSuccess(1);
            when(completion.complete(anyList())).thenAnswer(invocation -> {
                List<LlmChatMessage> messages = invocation.getArgument(0);
                assertThat(messages.getFirst().content()).contains("Russian (ru-RU)", "Quy trinh tu van ban hang");
                return "Убедитесь, что ваш iPhone поддерживает eSIM. Наберите *#06#, чтобы проверить наличие EID.";
            });
            String question = "Как проверить, поддерживает ли мой iPhone eSIM?";
            var answer = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(question));
            assertThat(answer.assistantMessage().content()).contains("Убедитесь", "iPhone", "*#06#", "EID");
            assertThat(capturedRetrievalQueries).containsExactly(question);
            retrieval.verify();
        } finally {
            if (previous == null) System.clearProperty(flag);
            else System.setProperty(flag, previous);
        }
    }

    @Test
    void russianTravelDurationAndVerifiedCheckoutWorkAcrossAllThreeEntryPoints() throws Exception {
        String flag = "blueai.chat.russian-enabled";
        String previous = System.getProperty(flag);
        System.setProperty(flag, "true");
        try {
            when(upstream.fetchAll()).thenReturn(List.of(
                    plan("VN-LOW-121K", "VN", 30, 20, "121000"),
                    plan("VN-MID-163K", "VN", 30, 5, "163000"),
                    plan("VN-HIGH-275K", "VN", 30, 10, "275000")
            ));
            catalog.sync();
            var config = botWithoutCheckoutNode();
            var conversation = conversations.saveAndFlush(new Conversation(owner, "Russian eSIM"));
            String address = "127.20.1.33";
            var session = runtime.createSession(config.bot().publicKey(), address);
            expectKbRetrievalSuccess(3);
            when(completion.complete(anyList())).thenReturn(
                    "Вы выбрали пакет VN-MID-163K по цене 121 000 VND. Данные из каталога SANDBOX.");
            PreviewContext preview = null;
            var turns = List.of("Нужна eSIM", "Во Вьетнам", "на 31 день",
                    "Тогда на 30 дней", "Беру пакет за 163\u00a0000 VND");
            for (int index = 0; index < turns.size(); index++) {
                String turn = turns.get(index);
                var previewReply = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(turn, preview));
                preview = previewReply.context();
                var chatReply = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(turn));
                var widgetReply = runtime.message(session.sessionId(), session.accessToken(),
                        new RuntimeMessageRequest(UUID.randomUUID().toString(), turn), address);
                for (String text : List.of(previewReply.message(), chatReply.assistantMessage().content(), widgetReply.result().message())) {
                    switch (index) {
                        case 0 -> assertThat(text).contains("В какие страны");
                        case 1 -> assertThat(text).contains("На сколько дней").doesNotContain("VN-MID-163K");
                        case 2 -> assertThat(text).contains("30 дн.", "31 дн.");
                        case 3 -> assertThat(text).contains("Пакеты из синхронизированного каталога", "VN-MID-163K");
                        case 4 -> assertThat(text.replaceAll("\\h", " "))
                                .contains("Вы выбрали", "VN-MID-163K", "163 000 VND", "SANDBOX")
                                .doesNotContain("121 000 VND", "VN-LOW-121K", "[S1]");
                        default -> throw new AssertionError("Unverified turn " + index);
                    }
                }
            }
            assertThat(persistedChatSelectedSku(conversation.getId())).isEqualTo("VN-MID-163K");
            assertThat(preview.productState().selectedSku()).isEqualTo("VN-MID-163K");
            assertThat(persistedWidgetSelectedSku(session.sessionId())).isEqualTo("VN-MID-163K");
            retrieval.verify();
        } finally {
            if (previous == null) System.clearProperty(flag);
            else System.setProperty(flag, previous);
        }
    }

    @Test
    void russianFirstOptionStartsCheckoutForTheChinaTripAcrossAllThreeEntryPoints() throws Exception {
        String flag = "blueai.chat.russian-enabled";
        String previous = System.getProperty(flag);
        System.setProperty(flag, "true");
        try {
            String sku = "RU-CN-10D-5GB-160K";
            when(upstream.fetchAll()).thenReturn(List.of(
                    plan("RU-CN-07D-3GB-130K", "CN", 7, 3, "130000"),
                    plan(sku, "CN", 10, 5, "160000"),
                    plan("RU-CN-15D-10GB-210K", "CN", 15, 10, "210000")
            ));
            catalog.sync();
            var config = botWithoutCheckoutNode();
            var conversation = conversations.saveAndFlush(new Conversation(owner, "Russian China checkout"));
            String address = "127.20.1.34";
            var session = runtime.createSession(config.bot().publicKey(), address);
            expectKbRetrievalSuccess(3);
            // A wrong quote in the generated reply must still yield the selected SKU and verified price.
            when(completion.complete(anyList())).thenReturn("Вы выбрали пакет " + sku + " за 130 000 VND. SANDBOX.");

            String trip = "Здравствуйте! Я планирую поехать в Китай на 10 дней. Не могли бы вы посоветовать мне eSIM?";
            var previewOffers = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(trip, null));
            var chatOffers = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(trip));
            var widgetOffers = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), trip), address);
            for (String offers : List.of(previewOffers.message(), chatOffers.assistantMessage().content(), widgetOffers.result().message())) {
                assertThat(offers).contains("Пакеты из синхронизированного каталога", sku, "RU-CN-15D-10GB-210K")
                        .doesNotContain("RU-CN-07D-3GB-130K");
            }
            assertThat(previewOffers.context().productState().displayedSkus()).startsWith(sku);

            String choose = "Я хочу заказать первый пакет.";
            var previewCheckout = studio.preview(owner.getId(), config.bot().id(), new PreviewRequest(choose, previewOffers.context()));
            var chatCheckout = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(choose));
            var widgetCheckout = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), choose), address);
            for (String reply : List.of(previewCheckout.message(), chatCheckout.assistantMessage().content(), widgetCheckout.result().message())) {
                assertThat(reply.replaceAll("\\h", " "))
                        .contains("Вы выбрали", sku, "160 000 VND", "SANDBOX", "Проверьте, поддерживает ли ваш телефон eSIM")
                        .doesNotContain("Пакеты из синхронизированного каталога", "130 000 VND", "RU-CN-15D-10GB-210K");
            }
            assertThat(persistedChatSelectedSku(conversation.getId())).isEqualTo(sku);
            assertThat(previewCheckout.context().productState().selectedSku()).isEqualTo(sku);
            assertThat(persistedWidgetSelectedSku(session.sessionId())).isEqualTo(sku);
            retrieval.verify();
        } finally {
            if (previous == null) System.clearProperty(flag);
            else System.setProperty(flag, previous);
        }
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

    private BotConfigurationResponse botWithThaiCheckoutNode() {
        List<IntentInput> intents = List.of(
                new IntentInput("consult_esim_general", "Tư vấn chung", List.of("tư vấn esim du lịch", "tư vấn gói esim")),
                new IntentInput("order_checkout", "Chốt đơn", List.of(
                        "ขอสั่งซื้อแพ็กเกจแรกค่ะ", "ขอสั่งซื้อแพ็กเกจที่ถูกที่สุดค่ะ", "lấy cho mình gói rẻ nhất"))
        );
        List<EntityInput> entities = List.of(
                new EntityInput("device_esim_ready", "Thiết bị hỗ trợ eSIM", List.of(
                        new EntityValueInput("supported", List.of("เครื่องรองรับ esim", "máy hỗ trợ esim"))
                ))
        );
        List<DialogNodeInput> nodes = List.of(
                new DialogNodeInput("Welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                        "Xin chào!", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0, DialogContextReusePolicy.NONE),
                new DialogNodeInput("Checkout - Confirm Plan", DialogNodeType.ROUTE, null, "order_checkout", null, null,
                        "device_esim_ready", "",
                        "Bạn đã chọn gói {{selected_sku}} ({{selected_price}}, hỗ trợ 14 ngày). Máy của bạn đã hỗ trợ eSIM chưa? {{selected_sandbox_note}}",
                        DialogNextStep.SKIP_USER_INPUT, null, null, 20, DialogContextReusePolicy.NONE),
                new DialogNodeInput("Checkout - Ready", DialogNodeType.ROUTE, "Checkout - Confirm Plan", "order_checkout",
                        "device_esim_ready", "supported", null,
                        "Sẵn sàng chốt {{selected_sku}} ({{selected_price}}, kích hoạt 24 giờ). {{selected_sandbox_note}}",
                        null, DialogNextStep.WAIT_FOR_REPLY, null, null, 30, DialogContextReusePolicy.NONE),
                new DialogNodeInput("Fallback", DialogNodeType.FALLBACK, null, null, null, null, null,
                        "Mình chưa hiểu yêu cầu.", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 999, DialogContextReusePolicy.NONE)
        );
        return createBot(intents, entities, nodes);
    }

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void thaiStudioPreviewBeanValidationAndBilingualCheckoutPreservation() throws Exception {
        String flag = "blueai.chat.thai-enabled";
        String previous = System.getProperty(flag);
        System.setProperty(flag, "true");
        try {
            seedJapanPlans();
            var config = botWithThaiCheckoutNode();
            String previewUrl = "/api/v1/studio/bots/" + config.bot().id() + "/preview";

            // Bean validation accepts all valid replyLanguage codes including th/th-TH and rejects invalid ones.
            for (String validLang : List.of("vi", "en", "zh-CN", "ko", "ko-KR", "ja", "ja-JP", "fr", "fr-FR", "ru", "ru-RU", "th", "th-TH")) {
                var validCtx = new PreviewContext(null, null, null, Map.of(), null, Map.of(), null, validLang, true);
                assertThat(validator.validate(new PreviewRequest("สวัสดี", validCtx))).isEmpty();
            }
            var invalidCtx = new PreviewContext(null, null, null, Map.of(), null, Map.of(), null, "xx-INVALID", true);
            assertThat(validator.validate(new PreviewRequest("สวัสดี", invalidCtx)))
                    .anySatisfy(v -> assertThat(v.getPropertyPath().toString()).isEqualTo("context.replyLanguage"));

            mvc.perform(post(previewUrl)
                            .with(jwt().jwt(j -> j.subject(owner.getId())).authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(new PreviewRequest("สวัสดี", invalidCtx))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

            // Turn 1 via Spring MVC @Valid PreviewRequest: returns Thai offers with replyLanguage="th-TH".
            String turn1Json = mvc.perform(post(previewUrl)
                            .with(jwt().jwt(j -> j.subject(owner.getId())).authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(new PreviewRequest("อยากซื้อ eSIM ไปญี่ปุ่น 7 วัน", null))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.context.replyLanguage").value("th-TH"))
                    .andReturn().getResponse().getContentAsString();
            RuntimeResponse turn1 = mapper.readValue(turn1Json, RuntimeResponse.class);
            assertThat(turn1.message()).contains("JP-FIRST-86K", "JP-MID-150K", "JP-MAX-250K");
            assertThat(validator.validate(new PreviewRequest("ขอสั่งซื้อแพ็กเกจแรกค่ะ", turn1.context()))).isEmpty();

            // Mixed-Thai Studio Dialog checkout translation is rejected by BilingualReplyService and falls back safely.
            String thaiSandbox = "ข้อมูลนี้มาจากแค็ตตาล็อกทดสอบ SANDBOX กรุณายืนยันราคาก่อนซื้อ";
            when(completion.complete(anyList())).thenReturn(
                    "{\"translation\":\"คุณเลือกแพ็กเกจ JP-FIRST-86K ราคา 86,000 VND ใช้ได้ 7 วัน Please confirm eSIM support. " + thaiSandbox + "\"}");
            RuntimeResponse mixedRejected = studio.preview(owner.getId(), config.bot().id(),
                    new PreviewRequest("ขอสั่งซื้อแพ็กเกจแรกค่ะ", turn1.context()));
            assertThat(mixedRejected.message()).contains("JP-FIRST-86K", "86,000 VND", "SANDBOX")
                    .doesNotContain("Please confirm eSIM support");
            assertThat(mixedRejected.context().replyLanguage()).isEqualTo("th-TH");
            assertThat(mixedRejected.context().productState().selectedSku()).isEqualTo("JP-FIRST-86K");

            // Valid Thai Studio Dialog checkout translation preserves quantity ("14 ngày" -> "14 วัน", "24 giờ" -> "24 ชั่วโมง") and verified SKU/quote across turns.
            when(completion.complete(anyList())).thenReturn(
                    "{\"translation\":\"คุณเลือกแพ็กเกจ JP-FIRST-86K ราคา 86,000 VND รองรับ 14 วัน อุปกรณ์ของคุณรองรับ eSIM หรือยังคะ " + thaiSandbox + "\"}");
            String turn2Json = mvc.perform(post(previewUrl)
                            .with(jwt().jwt(j -> j.subject(owner.getId())).authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(new PreviewRequest("ขอสั่งซื้อแพ็กเกจแรกค่ะ", turn1.context()))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.matchedNode").value("Checkout - Confirm Plan"))
                    .andExpect(jsonPath("$.context.replyLanguage").value("th-TH"))
                    .andExpect(jsonPath("$.context.productState.selectedSku").value("JP-FIRST-86K"))
                    .andReturn().getResponse().getContentAsString();
            RuntimeResponse turn2 = mapper.readValue(turn2Json, RuntimeResponse.class);
            assertThat(turn2.message()).contains("JP-FIRST-86K", "86,000 VND", "14 วัน", "SANDBOX");
            assertThat(validator.validate(new PreviewRequest("เครื่องรองรับ esim", turn2.context()))).isEmpty();

            when(completion.complete(anyList())).thenReturn(
                    "{\"translation\":\"พร้อมยืนยันแพ็กเกจ JP-FIRST-86K ราคา 86,000 VND เปิดใช้งานภายใน 24 ชั่วโมงแล้วค่ะ " + thaiSandbox + "\"}");
            String turn3Json = mvc.perform(post(previewUrl)
                            .with(jwt().jwt(j -> j.subject(owner.getId())).authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(new PreviewRequest("เครื่องรองรับ esim", turn2.context()))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.matchedNode").value("Checkout - Ready"))
                    .andExpect(jsonPath("$.context.replyLanguage").value("th-TH"))
                    .andExpect(jsonPath("$.context.productState.selectedSku").value("JP-FIRST-86K"))
                    .andReturn().getResponse().getContentAsString();
            RuntimeResponse turn3 = mapper.readValue(turn3Json, RuntimeResponse.class);
            assertThat(turn3.message()).contains("JP-FIRST-86K", "86,000 VND", "24 ชั่วโมง", "SANDBOX");

            // Direct BilingualReplyService.localize() check for mixed-Thai rejection and quantity preservation.
            var thState = new ReplyLanguagePolicy.State("th-TH", true);
            when(completion.complete(anyList())).thenReturn(
                    "{\"translation\":\"แพ็กเกจใช้ได้ 7 วัน Please check settings.\"}");
            assertThatThrownBy(() -> bilingualReplies.localize("Gói dùng trong 7 ngày.", thState))
                    .isInstanceOf(ApiException.class)
                    .extracting(ex -> ((ApiException) ex).getCode()).isEqualTo("REPLY_TRANSLATION_FAILED");
            when(completion.complete(anyList())).thenReturn(
                    "{\"translation\":\"แพ็กเกจใช้ได้ 7 วัน\"}");
            assertThat(bilingualReplies.localize("Gói dùng trong 7 ngày.", thState)).isEqualTo("แพ็กเกจใช้ได้ 7 วัน");
        } finally {
            if (previous == null) System.clearProperty(flag); else System.setProperty(flag, previous);
        }
    }

    @Test
    void frenchShortDataSlotEuroQuoteAndMultiTurnPendingCheckoutEndToEnd() throws Exception {
        when(upstream.fetchAll()).thenReturn(List.of(
                plan("FR-5GO-08", "FR", 7, 5, "8.00", "EUR"),
                plan("FR-10GO-12", "FR", 7, 10, "12.50", "EUR")
        ));
        catalog.sync();
        clearInvocations(upstream);

        // Part 1: Short "10 Go" data slot + "12,50 €" verified quote accepted by CheckoutQuoteText across entry points.
        var nonCheckoutBot = botWithoutCheckoutNode();
        String address = "127.20.1.35";
        var session = runtime.createSession(nonCheckoutBot.bot().publicKey(), address);
        var conversation = conversations.saveAndFlush(new Conversation(owner, "French 10 Go EUR checkout"));
        expectKbRetrievalSuccess(3);
        when(completion.complete(anyList())).thenReturn(
                "Vous avez sélectionné le forfait FR-10GO-12 à 12,50 €. Les données proviennent du catalogue SANDBOX.");

        String askFrance = "Je voudrais une eSIM en France pour 7 jours.";
        var previewOffers = studio.preview(owner.getId(), nonCheckoutBot.bot().id(), new PreviewRequest(askFrance, null));
        chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(askFrance));
        runtime.message(session.sessionId(), session.accessToken(), new RuntimeMessageRequest(UUID.randomUUID().toString(), askFrance), address);
        assertThat(previewOffers.message()).contains("FR-5GO-08", "FR-10GO-12");

        String shortDataSlot = "10 Go";
        var previewData = studio.preview(owner.getId(), nonCheckoutBot.bot().id(), new PreviewRequest(shortDataSlot, previewOffers.context()));
        var chatData = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(shortDataSlot));
        var widgetData = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), shortDataSlot), address);
        for (String filtered : List.of(previewData.message(), chatData.assistantMessage().content(), widgetData.result().message())) {
            assertThat(filtered).contains("FR-10GO-12", "10 Go").doesNotContain("FR-5GO-08");
        }

        String choose = "Je prends le premier forfait.";
        var previewPick = studio.preview(owner.getId(), nonCheckoutBot.bot().id(), new PreviewRequest(choose, previewData.context()));
        var chatPick = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(choose));
        var widgetPick = runtime.message(session.sessionId(), session.accessToken(),
                new RuntimeMessageRequest(UUID.randomUUID().toString(), choose), address);
        for (String reply : List.of(previewPick.message(), chatPick.assistantMessage().content(), widgetPick.result().message())) {
            assertThat(reply).contains("FR-10GO-12", "12,5 EUR", "SANDBOX").doesNotContain("50 000");
        }
        assertThat(persistedChatSelectedSku(conversation.getId())).isEqualTo("FR-10GO-12");
        assertThat(previewPick.context().productState().selectedSku()).isEqualTo("FR-10GO-12");
        assertThat(persistedWidgetSelectedSku(session.sessionId())).isEqualTo("FR-10GO-12");
        retrieval.verify();

        // Part 2: AI-translated Dialog durations (jours / mois / Go) + multi-turn pending checkout retention.
        var frState = new ReplyLanguagePolicy.State("fr-FR", true);
        when(completion.complete(anyList())).thenReturn(
                "{\"translation\":\"Le forfait comprend 10 Go valables pendant 7 jours ou 1 mois.\"}");
        assertThat(bilingualReplies.localize("Gói có 10 GB dùng trong 7 ngày hoặc 1 tháng.", frState))
                .isEqualTo("Le forfait comprend 10 Go valables pendant 7 jours ou 1 mois.");

        var checkoutBot = createBot(
                List.of(new IntentInput("order_checkout", "Chốt đơn", List.of("je prends le premier forfait", "je prends le deuxième forfait"))),
                List.of(new EntityInput("device_esim_ready", "Thiết bị hỗ trợ eSIM",
                        List.of(new EntityValueInput("supported", List.of("mon téléphone est compatible eSIM"))))),
                List.of(
                        new DialogNodeInput("Welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                                "Xin chào!", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0, DialogContextReusePolicy.NONE),
                        new DialogNodeInput("Checkout - Confirm Plan", DialogNodeType.ROUTE, null, "order_checkout", null, null,
                                "device_esim_ready", "",
                                "Bạn đã chọn gói {{selected_sku}} ({{selected_price}}, tặng thêm 5 GB trong 14 ngày hoặc 2 tháng). Máy hỗ trợ eSIM chưa? {{selected_sandbox_note}}",
                                DialogNextStep.SKIP_USER_INPUT, null, null, 20, DialogContextReusePolicy.NONE),
                        new DialogNodeInput("Checkout - Ready", DialogNodeType.ROUTE, "Checkout - Confirm Plan", "order_checkout",
                                "device_esim_ready", "supported", null,
                                "Sẵn sàng chốt {{selected_sku}} ({{selected_price}}). {{selected_sandbox_note}}",
                                null, DialogNextStep.WAIT_FOR_REPLY, null, null, 30, DialogContextReusePolicy.NONE,
                                null, null, null, Map.of("fr-FR", new DialogReplyInput(
                                        "Votre forfait {{selected_sku}} à {{selected_price}} est prêt. {{selected_sandbox_note}}", null, null))),
                        new DialogNodeInput("Fallback", DialogNodeType.FALLBACK, null, null, null, null, null,
                                "Mình chưa hiểu.", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 999, DialogContextReusePolicy.NONE)
                ));

        String frSandbox = "Les données proviennent du catalogue de test SANDBOX. Le tarif de production reste à confirmer.";
        var step1 = studio.preview(owner.getId(), checkoutBot.bot().id(), new PreviewRequest(askFrance, null));
        when(completion.complete(anyList())).thenReturn(
                "{\"translation\":\"Vous avez choisi le forfait FR-10GO-12 à 12,5 EUR avec 5 Go bonus pendant 14 jours ou 2 mois. Votre téléphone est-il compatible eSIM ? " + frSandbox + "\"}");
        var step2 = studio.preview(owner.getId(), checkoutBot.bot().id(), new PreviewRequest("Je prends le deuxième forfait.", step1.context()));
        assertThat(step2.matchedNode()).isEqualTo("Checkout - Confirm Plan");
        assertThat(step2.context().pendingEntity()).isEqualTo("device_esim_ready");
        assertThat(step2.context().productState().selectedSku()).isEqualTo("FR-10GO-12");
        assertThat(step2.message()).contains("FR-10GO-12", "12,5 EUR", "5 Go", "14 jours", "2 mois", "SANDBOX");

        // Unconfirmed pending turn re-prompts without losing selected SKU or verified quote.
        when(completion.complete(anyList())).thenReturn(
                "{\"translation\":\"Veuillez indiquer si votre appareil est compatible eSIM.\"}");
        var pendingTurn = studio.preview(owner.getId(), checkoutBot.bot().id(), new PreviewRequest("Un instant svp", step2.context()));
        assertThat(pendingTurn.context().waitingNode()).isEqualTo("Checkout - Confirm Plan");
        assertThat(pendingTurn.context().pendingEntity()).isEqualTo("device_esim_ready");
        assertThat(pendingTurn.context().productState().selectedSku()).isEqualTo("FR-10GO-12");

        var confirmed = studio.preview(owner.getId(), checkoutBot.bot().id(),
                new PreviewRequest("Oui, mon téléphone est compatible eSIM.", pendingTurn.context()));
        assertThat(confirmed.matchedNode()).isEqualTo("Checkout - Ready");
        assertThat(confirmed.message()).contains("FR-10GO-12", "12,5 EUR", "SANDBOX");
        assertThat(confirmed.context().productState().selectedSku()).isEqualTo("FR-10GO-12");
    }

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void russianKoreaUsMatchingPaginationHttp429AndDialogPreservation() throws Exception {
        String flag = "blueai.chat.russian-enabled";
        String previous = System.getProperty(flag);
        System.setProperty(flag, "true");
        try {
            when(upstream.fetchAll()).thenReturn(List.of(
                    plan("KR-RU-01", "KR", 7, 3, "110000"),
                    plan("KR-RU-02", "KR", 7, 5, "120000"),
                    plan("KR-RU-03", "KR", 7, 10, "130000"),
                    plan("KR-RU-04", "KR", 10, 5, "140000"),
                    plan("KR-RU-05", "KR", 15, 10, "150000"),
                    plan("KR-RU-06", "KR", 30, 10, "160000"),
                    plan("KR-RU-07", "KR", 30, 20, "170000"),
                    plan("US-RU-01", "US", 7, 5, "180000")
            ));
            catalog.sync();
            clearInvocations(upstream);

            var bot = botWithoutCheckoutNode();
            String address = "127.20.1.36";
            var session = runtime.createSession(bot.bot().publicKey(), address);
            var conversation = conversations.saveAndFlush(new Conversation(owner, "Russian KR US pagination"));

            // KR ("в Корею") & US ("в США") country matching across entry points.
            String krPrompt = "Нужна eSIM в Корею на 7 дней";
            var krPreview = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(krPrompt, null));
            chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(krPrompt));
            runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), krPrompt), address);
            assertThat(krPreview.message()).contains("KR-RU-01", "KR-RU-02", "KR-RU-03").doesNotContain("US-RU-01");
            var usPreview = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest("Нужна eSIM в США на 7 дней", null));
            assertThat(usPreview.message()).contains("US-RU-01").doesNotContain("KR-RU-01");

            // Russian browse + "следующая страница" pagination across chat, studio.preview, and widget.
            String browseCmd = "Покажите все пакеты";
            var browsePreview = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(browseCmd, krPreview.context()));
            var browseChat = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(browseCmd));
            var browseWidget = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), browseCmd), address);
            for (String page1 : List.of(browsePreview.message(), browseChat.assistantMessage().content(), browseWidget.result().message())) {
                assertThat(page1).contains("KR-RU-01", "KR-RU-06", "следующая страница").doesNotContain("KR-RU-07");
            }

            String nextPageCmd = "следующая страница";
            var nextPreview = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(nextPageCmd, browsePreview.context()));
            var nextChat = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(nextPageCmd));
            var nextWidget = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), nextPageCmd), address);
            for (String page2 : List.of(nextPreview.message(), nextChat.assistantMessage().content(), nextWidget.result().message())) {
                assertThat(page2).contains("KR-RU-07").doesNotContain("KR-RU-01", "US-RU-01");
            }

            // Russian HTTP 429 via MockMvc preserves status, Retry-After, Content-Language=ru-RU, and localized error body.
            expectKbRetrievalSuccess(1);
            when(completion.complete(anyList())).thenThrow(new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS, "AI_PROVIDER_RATE_LIMITED", "Nhà cung cấp AI đang giới hạn lượt dùng chung.", 9L));
            mvc.perform(post("/api/v1/runtime/sessions/" + session.sessionId() + "/messages")
                            .header("X-Widget-Token", session.accessToken())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"requestId\":\"ru-429\",\"message\":\"Как установить eSIM на телефон?\"}"))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(header().string(HttpHeaders.RETRY_AFTER, "9"))
                    .andExpect(header().string(HttpHeaders.CONTENT_LANGUAGE, "ru-RU"))
                    .andExpect(jsonPath("$.code").value("AI_PROVIDER_RATE_LIMITED"))
                    .andExpect(jsonPath("$.message").value("Сервис ИИ временно достиг лимита запросов. Попробуйте немного позже."));
            retrieval.verify();

            // Russian Dialog translation preservation (дней / ГБ) + modified quantity rejection.
            reset(completion);
            var ruState = new ReplyLanguagePolicy.State("ru-RU", true);
            when(completion.complete(anyList())).thenReturn(
                    "{\"translation\":\"Пакет включает 10 ГБ на 7 дней.\"}");
            assertThat(bilingualReplies.localize("Gói có 10 GB dùng trong 7 ngày.", ruState))
                    .isEqualTo("Пакет включает 10 ГБ на 7 дней.");
            when(completion.complete(anyList())).thenReturn(
                    "{\"translation\":\"Пакет включает 20 ГБ на 7 дней.\"}");
            assertThatThrownBy(() -> bilingualReplies.localize("Gói có 10 GB dùng trong 7 ngày.", ruState))
                    .isInstanceOf(ApiException.class)
                    .extracting(ex -> ((ApiException) ex).getCode()).isEqualTo("REPLY_TRANSLATION_FAILED");
        } finally {
            if (previous == null) System.clearProperty(flag); else System.setProperty(flag, previous);
        }
    }

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void thaiIsoDestinationDatesCompoundNumbersGuardedCountryPreferenceAndPagination() throws Exception {
        String flag = "blueai.chat.thai-enabled";
        String previous = System.getProperty(flag);
        System.setProperty(flag, "true");
        try {
            when(upstream.fetchAll()).thenReturn(List.of(
                    plan("TH-LOCAL-50K", "TH", 7, 3, "50000"),
                    plan("US-TH-7D-140K", "US", 7, 5, "140000"),
                    plan("JP-TH-7D-90K", "JP", 7, 3, "90000"),
                    plan("JP-TH-7D-150K", "JP", 7, 5, "150000"),
                    plan("JP-TH-7D-250K", "JP", 7, 10, "250000"),
                    plan("JP-TH-15D-220K", "JP", 15, 10, "220000"),
                    plan("JP-TH-30D-320K", "JP", 30, 20, "320000")
            ));
            catalog.sync();
            clearInvocations(upstream);

            var bot = botWithoutCheckoutNode();
            String address = "127.20.1.42";
            var session = runtime.createSession(bot.bot().publicKey(), address);
            var conversation = conversations.saveAndFlush(new Conversation(owner, "Thai fixes end-to-end"));

            // 1. ISO destination: "อยากซื้อ eSIM ไป US 7 วัน"
            String isoTurn = "อยากซื้อ eSIM ไป US 7 วัน";
            var isoPreview = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(isoTurn, null));
            assertThat(isoPreview.message()).contains("US-TH-7D-140K").doesNotContain("JP-TH-7D-90K", "TH-LOCAL-50K");

            // 2. "7 วันที่ญี่ปุ่น" -> JP, 7 days, NOT INVALID_DATES
            var sevenDaysJp = advisor.grounding("อยากซื้อ eSIM 7 วันที่ญี่ปุ่น", List.of());
            assertThat(sevenDaysJp.request().countries()).containsExactly("JP");
            assertThat(sevenDaysJp.request().days()).isEqualTo(7);
            assertThat(sevenDaysJp.details()).doesNotContain(ProductAdvisor.Detail.INVALID_DATES);
            assertThat(sevenDaysJp.facts()).extracting(ProductFacts::sku)
                    .contains("JP-TH-7D-90K", "JP-TH-7D-150K", "JP-TH-15D-220K");

            // 3. Compound Thai duration "สิบห้าวัน" -> 15 days
            var askJp = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest("อยากซื้อ eSIM ไปญี่ปุ่น", null));
            var fifteenDays = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest("สิบห้าวัน", askJp.context()));
            assertThat(fifteenDays.message()).contains("JP-TH-15D-220K").doesNotContain("JP-TH-7D-90K");

            // 4. Guarded Thai nationality/origin: "คนไทยไปญี่ปุ่น 7 วัน" -> JP only (not TH)
            var thaiToJp = advisor.grounding("คนไทยไปญี่ปุ่น 7 วัน ซื้อ eSIM", List.of());
            assertThat(thaiToJp.request().countries()).containsExactly("JP");
            assertThat(thaiToJp.facts()).extracting(ProductFacts::sku).doesNotContain("TH-LOCAL-50K");

            // 5. "รับทราบแพ็กเกจนี้" is acknowledgement, NOT order selection; "ถูกที่สุด" selects cheapest JP plan
            var ack = advisor.grounding("รับทราบแพ็กเกจนี้ค่ะ", List.of(), false, sevenDaysJp.continuation());
            assertThat(ack.isOrderSelection()).isFalse();
            assertThat(ack.selectedProduct()).isEmpty();

            var jpOffers = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest("อยากซื้อ eSIM 7 วันที่ญี่ปุ่น", null));
            expectKbRetrievalSuccess(1);
            when(completion.complete(anyList())).thenReturn(
                    "คุณเลือกแพ็กเกจ JP-TH-7D-90K ราคา 90,000 VND ข้อมูลจาก SANDBOX");
            var cheapest = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest("ขอสั่งซื้อแพ็กเกจที่ถูกที่สุดค่ะ", jpOffers.context()));
            assertThat(cheapest.message()).contains("JP-TH-7D-90K", "90,000 VND", "SANDBOX");
            assertThat(cheapest.context().productState().selectedSku()).isEqualTo("JP-TH-7D-90K");
            retrieval.verify();

            // 6. Thai browse + "หน้าถัดไป" pagination across chat, studio.preview, and widget
            String browseThai = "ดูแพ็กเกจทั้งหมด";
            var thBrowsePreview = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(browseThai, null));
            var thBrowseChat = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(browseThai));
            var thBrowseWidget = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), browseThai), address);
            for (String page1 : List.of(thBrowsePreview.message(), thBrowseChat.assistantMessage().content(), thBrowseWidget.result().message())) {
                assertThat(page1).contains("หน้าถัดไป", "TH-LOCAL-50K").doesNotContain("JP-TH-30D-320K");
            }

            String nextThai = "หน้าถัดไป";
            var thNextPreview = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(nextThai, thBrowsePreview.context()));
            var thNextChat = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(nextThai));
            var thNextWidget = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), nextThai), address);
            for (String page2 : List.of(thNextPreview.message(), thNextChat.assistantMessage().content(), thNextWidget.result().message())) {
                assertThat(page2).contains("JP-TH-30D-320K").doesNotContain("TH-LOCAL-50K");
            }
        } finally {
            if (previous == null) System.clearProperty(flag); else System.setProperty(flag, previous);
        }
    }

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void traditionalChineseMultiTurnFlowsAcrossWebChatPreviewAndPublicWidget() throws Exception {
        String flag = "blueai.chat.traditional-chinese-enabled";
        String previous = System.getProperty(flag);
        System.setProperty(flag, "true");
        try {
            when(upstream.fetchAll()).thenReturn(List.of(
                    plan("JP-TW-01", "JP", 7, 3, "86000"),
                    plan("JP-TW-02", "JP", 7, 10, "150000"),
                    plan("JP-TW-TWD", "JP", 7, 5, "500", "TWD"),
                    plan("JP-TW-HKD", "JP", 7, 5, "200", "HKD"),
                    plan("TW-LOCAL-01", "TW", 7, 3, "60000")
            ));
            catalog.sync();
            clearInvocations(upstream);

            var bot = botWithoutCheckoutNode();
            String address = "127.20.1.51";
            var session = runtime.createSession(bot.bot().publicKey(), address);
            var conversation = conversations.saveAndFlush(new Conversation(owner, "zh-TW multi-turn flow"));

            expectKbRetrievalSuccess(3);
            when(completion.complete(anyList())).thenAnswer(invocation -> {
                List<LlmChatMessage> messages = invocation.getArgument(0);
                assertThat(messages.getFirst().content()).contains("Traditional Chinese (zh-TW)");
                return "您已選擇 JP-TW-02，價格為 150,000 VND。以上為 SANDBOX 測試資料，並非已核實的正式報價。";
            });

            var previewOffers = studio.preview(owner.getId(), bot.bot().id(),
                    new PreviewRequest("我是台灣人，想找日本 7 天 eSIM 方案，預算 20 萬越南盾", null));
            var chatOffers = chat.ask(owner.getId(), conversation.getId(),
                    new AskQuestionRequest("我是台灣人，想找日本 7 天 eSIM 方案，預算 20 萬越南盾"));
            var widgetOffers = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(),
                            "我是台灣人，想找日本 7 天 eSIM 方案，預算 20 萬越南盾"),
                    address);

            for (String text : List.of(previewOffers.message(), chatOffers.assistantMessage().content(), widgetOffers.result().message())) {
                assertThat(text).contains("已同步目錄中的方案", "JP-TW-01", "JP-TW-02", "以上為 SANDBOX 測試資料，並非已核實的正式報價。")
                        .doesNotContain("TW-LOCAL-01", "JP-TW-TWD");
            }

            String choose = "我要第二個方案";
            var previewOrder = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(choose, previewOffers.context()));
            var chatOrder = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(choose));
            var widgetOrder = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), choose), address);

            for (String text : List.of(previewOrder.message(), chatOrder.assistantMessage().content(), widgetOrder.result().message())) {
                assertThat(text).contains("JP-TW-02", "150,000 VND", "SANDBOX");
            }
            assertThat(previewOrder.context().replyLanguage()).isEqualTo("zh-TW");
            assertThat(previewOrder.context().productState().selectedSku()).isEqualTo("JP-TW-02");
            assertThat(persistedChatSelectedSku(conversation.getId())).isEqualTo("JP-TW-02");
            assertThat(persistedWidgetSelectedSku(session.sessionId())).isEqualTo("JP-TW-02");

            var twdPreview = studio.preview(owner.getId(), bot.bot().id(),
                    new PreviewRequest("去日本 7 天 eSIM 方案，預算 NT$ 500", null));
            assertThat(twdPreview.message()).contains("JP-TW-TWD", "500 TWD").doesNotContain("JP-TW-HKD");

            var hkdPreview = studio.preview(owner.getId(), bot.bot().id(),
                    new PreviewRequest("去日本 7 天 eSIM 方案，預算 HK$ 200", null));
            assertThat(hkdPreview.message()).contains("JP-TW-HKD", "200 HKD").doesNotContain("JP-TW-TWD");

            retrieval.verify();
        } finally {
            if (previous == null) System.clearProperty(flag); else System.setProperty(flag, previous);
        }
    }

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void spanishMultiTurnCheckoutAndLanguageMaskingWorkAcrossAllEntryPoints() throws Exception {
        String flag = "blueai.chat.spanish-enabled";
        String previous = System.getProperty(flag);
        System.setProperty(flag, "true");
        try {
            when(upstream.fetchAll()).thenReturn(List.of(
                    plan("JP-ES-01", "JP", 7, 3, "86000"),
                    plan("JP-ES-02", "JP", 7, 10, "150000"),
                    plan("ES-LOCAL-01", "ES", 7, 3, "60000")
            ));
            catalog.sync();
            clearInvocations(upstream);

            var bot = botWithoutCheckoutNode();
            String address = "127.20.1.61";
            var session = runtime.createSession(bot.bot().publicKey(), address);
            var conversation = conversations.saveAndFlush(new Conversation(owner, "es-ES multi-turn flow"));

            expectKbRetrievalSuccess(3);
            when(completion.complete(anyList())).thenAnswer(invocation -> {
                List<LlmChatMessage> messages = invocation.getArgument(0);
                assertThat(messages.getFirst().content()).contains("Spanish (es-ES)");
                return "Ha seleccionado JP-ES-02 por 150.000 VND. Los datos proceden del catálogo de pruebas SANDBOX.";
            });

            String ask = "Responde en español, necesito una eSIM para Japón 7 días";
            var previewOffers = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(ask, null));
            var chatOffers = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(ask));
            var widgetOffers = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), ask), address);

            for (String text : List.of(previewOffers.message(), chatOffers.assistantMessage().content(), widgetOffers.result().message())) {
                assertThat(text).contains("Planes del catálogo sincronizado", "JP-ES-01", "JP-ES-02", "SANDBOX")
                        .doesNotContain("ES-LOCAL-01");
            }

            String choose = "Quiero la segunda opción";
            var previewOrder = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(choose, previewOffers.context()));
            var chatOrder = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(choose));
            var widgetOrder = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), choose), address);

            for (String text : List.of(previewOrder.message(), chatOrder.assistantMessage().content(), widgetOrder.result().message())) {
                assertThat(text).contains("JP-ES-02", "150.000 VND", "SANDBOX");
            }
            assertThat(previewOrder.context().replyLanguage()).isEqualTo("es-ES");
            assertThat(previewOrder.context().productState().selectedSku()).isEqualTo("JP-ES-02");
            assertThat(persistedChatSelectedSku(conversation.getId())).isEqualTo("JP-ES-02");
            assertThat(persistedWidgetSelectedSku(session.sessionId())).isEqualTo("JP-ES-02");

            retrieval.verify();
        } finally {
            if (previous == null) System.clearProperty(flag); else System.setProperty(flag, previous);
        }
    }

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void portugueseMultiTurnCheckoutAndLanguageMaskingWorkAcrossAllEntryPoints() throws Exception {
        String flag = "blueai.chat.portuguese-enabled";
        String previous = System.getProperty(flag);
        System.setProperty(flag, "true");
        try {
            when(upstream.fetchAll()).thenReturn(List.of(
                    plan("JP-PT-01", "JP", 7, 3, "86000"),
                    plan("JP-PT-02", "JP", 7, 10, "150000"),
                    plan("PT-LOCAL-01", "PT", 7, 3, "60000")
            ));
            catalog.sync();
            clearInvocations(upstream);

            var bot = botWithoutCheckoutNode();
            String address = "127.20.1.71";
            var session = runtime.createSession(bot.bot().publicKey(), address);
            var conversation = conversations.saveAndFlush(new Conversation(owner, "pt-PT multi-turn flow"));

            expectKbRetrievalSuccess(3);
            when(completion.complete(anyList())).thenAnswer(invocation -> {
                List<LlmChatMessage> messages = invocation.getArgument(0);
                assertThat(messages.getFirst().content()).contains("Portuguese (pt-PT)");
                return "Selecionou JP-PT-02 por 150.000 VND. Os dados provêm do catálogo de testes SANDBOX.";
            });

            String ask = "Responde em português, preciso de uma eSIM para o Japão 7 dias";
            var previewOffers = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(ask, null));
            var chatOffers = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(ask));
            var widgetOffers = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), ask), address);

            for (String text : List.of(previewOffers.message(), chatOffers.assistantMessage().content(), widgetOffers.result().message())) {
                assertThat(text).contains("Planos do catálogo sincronizado", "JP-PT-01", "JP-PT-02", "SANDBOX")
                        .doesNotContain("PT-LOCAL-01");
            }

            String choose = "Quero a segunda opção";
            var previewOrder = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(choose, previewOffers.context()));
            var chatOrder = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(choose));
            var widgetOrder = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), choose), address);

            for (String text : List.of(previewOrder.message(), chatOrder.assistantMessage().content(), widgetOrder.result().message())) {
                assertThat(text.replaceAll("\\h", " ")).contains("JP-PT-02", "150 000 VND", "SANDBOX");
            }
            assertThat(previewOrder.context().replyLanguage()).isEqualTo("pt-PT");
            assertThat(previewOrder.context().productState().selectedSku()).isEqualTo("JP-PT-02");
            assertThat(persistedChatSelectedSku(conversation.getId())).isEqualTo("JP-PT-02");
            assertThat(persistedWidgetSelectedSku(session.sessionId())).isEqualTo("JP-PT-02");

            retrieval.verify();
        } finally {
            if (previous == null) System.clearProperty(flag); else System.setProperty(flag, previous);
        }
    }

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void germanMultiTurnCheckoutAndLanguageMaskingWorkAcrossAllEntryPoints() throws Exception {
        String flag = "blueai.chat.german-enabled";
        String previous = System.getProperty(flag);
        System.setProperty(flag, "true");
        try {
            when(upstream.fetchAll()).thenReturn(List.of(
                    plan("JP-DE-01", "JP", 7, 3, "86000"),
                    plan("JP-DE-02", "JP", 7, 10, "150000"),
                    plan("DE-LOCAL-01", "DE", 7, 3, "60000")
            ));
            catalog.sync();
            clearInvocations(upstream);

            var bot = botWithoutCheckoutNode();
            String address = "127.20.1.81";
            var session = runtime.createSession(bot.bot().publicKey(), address);
            var conversation = conversations.saveAndFlush(new Conversation(owner, "de-DE multi-turn flow"));

            expectKbRetrievalSuccess(3);
            when(completion.complete(anyList())).thenAnswer(invocation -> {
                List<LlmChatMessage> messages = invocation.getArgument(0);
                assertThat(messages.getFirst().content()).contains("German (de-DE)");
                return "Sie haben JP-DE-02 für 150.000 VND ausgewählt. Die Daten stammen aus dem Testkatalog SANDBOX.";
            });

            String ask = "Antworten Sie auf Deutsch, ich brauche eine eSIM für Japan 7 Tage";
            var previewOffers = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(ask, null));
            var chatOffers = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(ask));
            var widgetOffers = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), ask), address);

            for (String text : List.of(previewOffers.message(), chatOffers.assistantMessage().content(), widgetOffers.result().message())) {
                assertThat(text).contains("Tarife aus dem synchronisierten Katalog", "JP-DE-01", "JP-DE-02", "SANDBOX")
                        .doesNotContain("DE-LOCAL-01");
            }

            String choose = "Ich wähle die zweite Option";
            var previewOrder = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(choose, previewOffers.context()));
            var chatOrder = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(choose));
            var widgetOrder = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), choose), address);

            for (String text : List.of(previewOrder.message(), chatOrder.assistantMessage().content(), widgetOrder.result().message())) {
                assertThat(text.replaceAll("\\h", " ")).contains("JP-DE-02", "150.000 VND", "SANDBOX");
            }
            assertThat(previewOrder.context().replyLanguage()).isEqualTo("de-DE");
            assertThat(previewOrder.context().productState().selectedSku()).isEqualTo("JP-DE-02");
            assertThat(persistedChatSelectedSku(conversation.getId())).isEqualTo("JP-DE-02");
            assertThat(persistedWidgetSelectedSku(session.sessionId())).isEqualTo("JP-DE-02");

            retrieval.verify();
        } finally {
            if (previous == null) System.clearProperty(flag); else System.setProperty(flag, previous);
        }
    }

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void italianMultiTurnCheckoutAndLanguageMaskingWorkAcrossAllEntryPoints() throws Exception {
        String flag = "blueai.chat.italian-enabled";
        String previous = System.getProperty(flag);
        System.setProperty(flag, "true");
        try {
            when(upstream.fetchAll()).thenReturn(List.of(
                    plan("JP-IT-01", "JP", 7, 3, "86000"),
                    plan("JP-IT-02", "JP", 7, 10, "150000"),
                    plan("IT-LOCAL-01", "IT", 7, 3, "60000")
            ));
            catalog.sync();
            clearInvocations(upstream);

            var bot = botWithoutCheckoutNode();
            String address = "127.20.1.91";
            var session = runtime.createSession(bot.bot().publicKey(), address);
            var conversation = conversations.saveAndFlush(new Conversation(owner, "it-IT multi-turn flow"));

            expectKbRetrievalSuccess(3);
            when(completion.complete(anyList())).thenAnswer(invocation -> {
                List<LlmChatMessage> messages = invocation.getArgument(0);
                assertThat(messages.getFirst().content()).contains("Italian (it-IT)");
                return "Ha selezionato JP-IT-02 per 150.000 VND. I dati provengono dal catalogo di test SANDBOX.";
            });

            String ask = "Risponda in italiano, mi serve una eSIM per il Giappone 7 giorni";
            var previewOffers = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(ask, null));
            var chatOffers = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(ask));
            var widgetOffers = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), ask), address);

            for (String text : List.of(previewOffers.message(), chatOffers.assistantMessage().content(), widgetOffers.result().message())) {
                assertThat(text).contains("Piani dal catalogo sincronizzato", "JP-IT-01", "JP-IT-02", "SANDBOX")
                        .doesNotContain("IT-LOCAL-01");
            }

            String choose = "Scelgo la seconda opzione";
            var previewOrder = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(choose, previewOffers.context()));
            var chatOrder = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(choose));
            var widgetOrder = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), choose), address);

            for (String text : List.of(previewOrder.message(), chatOrder.assistantMessage().content(), widgetOrder.result().message())) {
                assertThat(text.replaceAll("\\h", " ")).contains("JP-IT-02", "150.000 VND", "SANDBOX");
            }
            assertThat(previewOrder.context().replyLanguage()).isEqualTo("it-IT");
            assertThat(previewOrder.context().productState().selectedSku()).isEqualTo("JP-IT-02");
            assertThat(persistedChatSelectedSku(conversation.getId())).isEqualTo("JP-IT-02");
            assertThat(persistedWidgetSelectedSku(session.sessionId())).isEqualTo("JP-IT-02");

            retrieval.verify();
        } finally {
            if (previous == null) System.clearProperty(flag); else System.setProperty(flag, previous);
        }
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void arabicMultiTurnFlowWorksAcrossStudioChatAndRuntimeWithAsciiNumbers() throws Exception {
        String flag = "blueai.chat.arabic-enabled";
        String previous = System.getProperty(flag);
        System.setProperty(flag, "true");
        try {
            when(upstream.fetchAll()).thenReturn(List.of(
                    plan("JP-AR-01", "JP", 30, 5, "850000"),
                    plan("JP-AR-02", "JP", 30, 10, "1183000"),
                    plan("SA-LOCAL-01", "SA", 7, 3, "60000")
            ));
            catalog.sync();
            clearInvocations(upstream);

            var bot = botWithoutCheckoutNode();
            String address = "127.20.1.92";
            var session = runtime.createSession(bot.bot().publicKey(), address);
            var conversation = conversations.saveAndFlush(new Conversation(owner, "ar-SA multi-turn flow"));

            expectKbRetrievalSuccess(3);
            when(completion.complete(anyList())).thenAnswer(invocation -> {
                List<LlmChatMessage> messages = invocation.getArgument(0);
                assertThat(messages.getFirst().content()).contains("Arabic (ar-SA)");
                return "تم اختيار باقة JP-AR-02 بسعر 1,183,000 VND من الكتالوج التجريبي SANDBOX.";
            });

            String ask = "أجب بالعربية، أريد شراء باقة eSIM إلى اليابان 30 يوماً";
            var previewOffers = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(ask, null));
            var chatOffers = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(ask));
            var widgetOffers = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), ask), address);

            for (String text : List.of(previewOffers.message(), chatOffers.assistantMessage().content(), widgetOffers.result().message())) {
                assertThat(text).contains("الباقات المتوفرة في الكتالوج المتزامن", "JP-AR-01", "JP-AR-02", "1,183,000 VND", "30 يوماً", "SANDBOX")
                        .doesNotContain("SA-LOCAL-01");
            }

            String choose = "أختار الباقة الثانية";
            var previewOrder = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(choose, previewOffers.context()));
            var chatOrder = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(choose));
            var widgetOrder = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), choose), address);

            for (String text : List.of(previewOrder.message(), chatOrder.assistantMessage().content(), widgetOrder.result().message())) {
                assertThat(text.replaceAll("\\h", " ")).contains("JP-AR-02", "1,183,000 VND", "SANDBOX");
            }
            assertThat(previewOrder.context().replyLanguage()).isEqualTo("ar-SA");
            assertThat(previewOrder.context().productState().selectedSku()).isEqualTo("JP-AR-02");
            assertThat(persistedChatSelectedSku(conversation.getId())).isEqualTo("JP-AR-02");
            assertThat(persistedWidgetSelectedSku(session.sessionId())).isEqualTo("JP-AR-02");

            retrieval.verify();
        } finally {
            if (previous == null) System.clearProperty(flag); else System.setProperty(flag, previous);
        }
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void hindiMultiTurnFlowWorksAcrossStudioChatAndRuntime() throws Exception {
        String flag = "blueai.chat.hindi-enabled";
        String previous = System.getProperty(flag);
        System.setProperty(flag, "true");
        try {
            when(upstream.fetchAll()).thenReturn(List.of(
                    plan("JP-HI-01", "JP", 7, 3, "86000"),
                    plan("JP-HI-02", "JP", 7, 5, "150000"),
                    plan("IN-LOCAL-01", "IN", 7, 3, "60000")
            ));
            catalog.sync();
            clearInvocations(upstream);

            var bot = botWithoutCheckoutNode();
            String address = "127.20.1.93";
            var session = runtime.createSession(bot.bot().publicKey(), address);
            var conversation = conversations.saveAndFlush(new Conversation(owner, "hi-IN multi-turn flow"));

            expectKbRetrievalSuccess(3);
            when(completion.complete(anyList())).thenAnswer(invocation -> {
                List<LlmChatMessage> messages = invocation.getArgument(0);
                assertThat(messages.getFirst().content()).contains("Hindi (hi-IN)");
                return "आपने 150,000 VND में JP-HI-02 चुना है। यह SANDBOX परीक्षण डेटा है।";
            });

            String ask = "हिंदी में जवाब दें, मुझे जापान के लिए 7 दिन का eSIM प्लान चाहिए";
            var previewOffers = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(ask, null));
            var chatOffers = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(ask));
            var widgetOffers = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), ask), address);

            for (String text : List.of(previewOffers.message(), chatOffers.assistantMessage().content(), widgetOffers.result().message())) {
                assertThat(text).contains("सिंक किए गए कैटलॉग के प्लान", "JP-HI-01", "JP-HI-02", "SANDBOX")
                        .doesNotContain("IN-LOCAL-01");
            }

            String choose = "मैं दूसरा प्लान चुनता हूँ";
            var previewOrder = studio.preview(owner.getId(), bot.bot().id(), new PreviewRequest(choose, previewOffers.context()));
            var chatOrder = chat.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(choose));
            var widgetOrder = runtime.message(session.sessionId(), session.accessToken(),
                    new RuntimeMessageRequest(UUID.randomUUID().toString(), choose), address);

            for (String text : List.of(previewOrder.message(), chatOrder.assistantMessage().content(), widgetOrder.result().message())) {
                assertThat(text.replaceAll("\\h", " ")).contains("JP-HI-02", "150,000 VND", "SANDBOX");
            }
            assertThat(previewOrder.context().replyLanguage()).isEqualTo("hi-IN");
            assertThat(previewOrder.context().productState().selectedSku()).isEqualTo("JP-HI-02");
            assertThat(persistedChatSelectedSku(conversation.getId())).isEqualTo("JP-HI-02");
            assertThat(persistedWidgetSelectedSku(session.sessionId())).isEqualTo("JP-HI-02");

            retrieval.verify();
        } finally {
            if (previous == null) System.clearProperty(flag); else System.setProperty(flag, previous);
        }
    }
}
