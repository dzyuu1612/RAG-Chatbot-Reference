package com.blueai.ai.task;

import com.blueai.BlueAiAuthApplication;
import com.blueai.ai.task.config.CepProperties;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.auth.repository.UserRepository;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.config.ProductProperties;
import com.blueai.product.repository.ProductRepository;
import com.blueai.product.sync.BluecomProductClient;
import com.blueai.rag.chat.service.GroundedReplyComposer.Reply;
import com.blueai.rag.chat.service.RagChatService;
import com.blueai.rag.chat.service.RagChatService.WidgetCoreReply;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BlueAiAuthApplication.class, properties = {
        "app.products.api-key=synthetic-key",
        "app.products.auto-sync-enabled=false",
        "app.widget.protection.max-messages-per-session=120"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CepRichResponseIntegrationTest {

    private static final Set<String> LEGACY_8_KEYS = Set.of(
            "answer", "fallback", "userId", "conversationId", "messageId", "botId", "sessionId", "releaseId"
    );

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",
                () -> "jdbc:h2:mem:cep-rich-response;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired ProductRepository products;
    @Autowired ProductCatalogService catalogService;
    @Autowired ProductProperties productProperties;
    @Autowired CepProperties cepProperties;
    @MockitoBean RagChatService rag;
    @MockitoBean BluecomProductClient productClient;

    private User owner;
    private String apiKey;

    @BeforeEach
    void fixture() throws Exception {
        owner = users.save(new User(UUID.randomUUID() + "@cep-rich.test", "unused", "CEP Owner", UserRole.ADMIN));
        reset(rag, productClient);
        when(rag.answerForWidgetTurn(any(), anyString(), anyList(), any(), any()))
                .thenReturn(new WidgetCoreReply(Reply.answered("Core answer"), null));

        productProperties.setBaseUrl("https://api.sandbox.bluesim.com.vn/api/open/v1");
        productProperties.setSourceEnvironment("AUTO");
        productProperties.setApiKey("synthetic-key");
        productProperties.setProductionApproved(false);
        productProperties.setMaxAge(Duration.ofMinutes(30));
        productProperties.setSellingPriceCurrencyConfirmed(true);
        cepProperties.setCountryBannerUrls(Map.of("JP", "https://cdn.example.com/banners/jp.png"));
        cepProperties.setCountryBannerUrlsJson("");

        products.deleteAll();
        when(productClient.fetchAll()).thenReturn(List.of(
                plan("JP-7D", "Japan 5GB 7 Days", "JP", 7, "5120", 1, "250000", "https://cdn.example.com/img/jp7d.png"),
                plan("JP-SVG", "Japan SVG Plan", "JP", 10, "10240", 1, "320000", "https://cdn.example.com/img/jp.svg")
        ));
        catalogService.sync();

        apiKey = createPublishedBotAndGetKey();
    }

    @AfterEach
    void cleanup() {
        productProperties.setSellingPriceCurrencyConfirmed(false);
        cepProperties.setCountryBannerUrls(Map.of());
        cepProperties.setCountryBannerUrlsJson("");
    }

    @Test
    void marketplaceBackwardCompatibilityWithoutContextReturnsExact8LegacyFieldsOnly() throws Exception {
        ObjectNode body = mapper.createObjectNode()
                .put("userId", "legacy-user-1")
                .put("message", "Mấy giờ cửa hàng đóng cửa?")
                .put("messageId", "legacy-m1");

        String raw = postChat(body).andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("legacy-user-1"))
                .andReturn().getResponse().getContentAsString();
        JsonNode json = mapper.readTree(raw);
        assertThat(json.fieldNames()).toIterable().containsExactlyInAnyOrderElementsOf(LEGACY_8_KEYS);
    }

    @Test
    void cepChannelResolutionProfileMergeAndFreeTextRichMappingWorkEndToEnd() throws Exception {
        ObjectNode body = mapper.createObjectNode()
                .put("userId", "cep-user-1")
                .put("conversationId", "conv-cep-1")
                .put("messageId", "msg-free-1")
                .put("message", "Chào shop");
        ObjectNode explicitCustomerCtx = body.putObject("customerContext");
        explicitCustomerCtx.put("fullName", "Explicit Name");

        ObjectNode cepCtx = body.putObject("context")
                .put("conversation_id", "conv-cep-1")
                .put("channel_type", "WHATSAPP");
        cepCtx.putArray("supported_capabilities").add("TEXT").add("IMAGE").add("QUICK_REPLY").add("CARD_LIST");
        cepCtx.putObject("customer_profile")
                .put("customer_id", "cust-cep-99")
                .put("name", "Profile Name Ignored")
                .put("phone", "+84901234567")
                .put("email", "cep@example.com");

        JsonNode res = mapper.readTree(postChat(body).andExpect(status().isOk())
                .andExpect(jsonPath("$.handover").value(false))
                .andExpect(jsonPath("$.waiting_user_action").value(false))
                .andReturn().getResponse().getContentAsString());

        assertThat(res.path("session_id").asText()).isEqualTo(res.path("sessionId").asText());
        assertThat(res.path("confidence").asDouble()).isGreaterThan(0.5);
        assertThat(res.path("session_variables_patch").isObject()).isTrue();
        CepRichMessageMapperTest.assertAjvStrictMessages(res.path("messages"));

        // Verify explicit fullName was preserved while missing profile fields were merged in customer capture
        String capturedName = jdbc.queryForObject(
                "select full_name from customers where external_id=?", String.class, "cust-cep-99");
        assertThat(capturedName).isEqualTo("Explicit Name");
        String capturedEmail = jdbc.queryForObject(
                "select email from customers where external_id=?", String.class, "cust-cep-99");
        assertThat(capturedEmail).isEqualTo("cep@example.com");

        // Verify resolved channel "whatsapp" isolates session from explicit "api" channel
        ObjectNode apiChannelBody = mapper.createObjectNode()
                .put("userId", "cep-user-1")
                .put("conversationId", "conv-cep-1")
                .put("messageId", "msg-free-2")
                .put("channel", "api")
                .put("message", "Chào shop");
        apiChannelBody.set("context", mapper.createObjectNode().put("channel_type", "WHATSAPP"));
        JsonNode otherSession = mapper.readTree(postChat(apiChannelBody).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(otherSession.path("sessionId").asText()).isNotEqualTo(res.path("sessionId").asText());
    }

    @Test
    void handlesAllEightEsimPostbacksAndHandoverBilinguallyWithZeroCostPriceLeak() throws Exception {
        // 1) SELECT_COUNTRY:JP via inbound_event.interactive.payload
        JsonNode countryRes = postCepInteractive("u-postback", "c-pb", "pb-1", "Nhật Bản", "SELECT_COUNTRY:JP", null);
        CepRichMessageMapperTest.assertAjvStrictMessages(countryRes.path("messages"));
        assertThat(countryRes.path("waiting_user_action").asBoolean()).isTrue();
        assertThat(countryRes.path("messages").get(0).path("type").asText()).isEqualTo("IMAGE");
        assertThat(countryRes.path("messages").get(1).path("type").asText()).isEqualTo("CARD_LIST");
        JsonNode cardItems = countryRes.path("messages").get(1).path("items");
        assertThat(cardItems).hasSize(2);
        assertThat(cardItems.get(0).path("action").path("value").asText()).isEqualTo("SELECT_ESIM_SKU:JP-7D");
        assertThat(cardItems.get(0).path("image_url").asText()).isEqualTo("https://cdn.example.com/img/jp7d.png");
        assertThat(cardItems.get(1).has("image_url")).isFalse(); // .svg excluded!
        assertThat(countryRes.path("messages").get(2).path("type").asText()).isEqualTo("QUICK_REPLY");
        verifyNoInteractions(rag);

        // 2) SELECT_ESIM_SKU:JP-7D
        JsonNode skuRes = postCepInteractive("u-postback", "c-pb", "pb-2", "SELECT_ESIM_SKU:JP-7D", null, null);
        CepRichMessageMapperTest.assertAjvStrictMessages(skuRes.path("messages"));
        assertThat(skuRes.path("session_variables_patch").path("selected_sku").asText()).isEqualTo("JP-7D");
        assertThat(skuRes.path("messages").toString()).contains("BUY_ESIM_SKU:JP-7D", "VIEW_ESIM_DETAIL:JP-7D", "REQUEST_HUMAN_AGENT");

        // 3) VIEW_ESIM_DETAIL:JP-7D -> full public specs, zero costPrice (12345) leak
        JsonNode detailRes = postCepInteractive("u-postback", "c-pb", "pb-3", "Xem chi tiết", "VIEW_ESIM_DETAIL:JP-7D", null);
        CepRichMessageMapperTest.assertAjvStrictMessages(detailRes.path("messages"));
        String detailText = detailRes.path("messages").get(0).path("text").asText();
        assertThat(detailText).contains("JP-7D", "5 GB", "7", "250,000 VND", "4G/5G", "Carrier-JP", "FUP high speed", "Refund available", "90");
        assertThat(detailText).doesNotContain("12345", "12,345", "costPrice", "wholesalePrice");

        // 4) BUY_ESIM_SKU:JP-7D -> checkout_intent=true
        JsonNode buyRes = postCepInteractive("u-postback", "c-pb", "pb-4", "Mua gói này", "BUY_ESIM_SKU:JP-7D", null);
        CepRichMessageMapperTest.assertAjvStrictMessages(buyRes.path("messages"));
        assertThat(buyRes.path("session_variables_patch").path("selected_sku").asText()).isEqualTo("JP-7D");
        assertThat(buyRes.path("session_variables_patch").path("checkout_intent").asBoolean()).isTrue();
        assertThat(buyRes.path("messages").toString()).contains("250,000 VND", "REQUEST_HUMAN_AGENT");

        // 5) GUIDE_ESIM_INSTALL, :IOS, :ANDROID
        JsonNode guideAsk = postCepInteractive("u-postback", "c-pb", "pb-5", "GUIDE_ESIM_INSTALL", null, null);
        CepRichMessageMapperTest.assertAjvStrictMessages(guideAsk.path("messages"));
        assertThat(guideAsk.path("messages").get(0).path("type").asText()).isEqualTo("QUICK_REPLY");
        assertThat(guideAsk.path("messages").toString()).contains("GUIDE_ESIM_INSTALL:IOS", "GUIDE_ESIM_INSTALL:ANDROID");

        JsonNode guideIos = postCepInteractive("u-postback", "c-pb", "pb-6", "GUIDE_ESIM_INSTALL:IOS", null, null);
        CepRichMessageMapperTest.assertAjvStrictMessages(guideIos.path("messages"));
        assertThat(guideIos.path("messages").get(0).path("text").asText()).contains("iPhone (iOS)");

        JsonNode guideAndroid = postCepInteractive("u-postback", "c-pb", "pb-7", "GUIDE_ESIM_INSTALL:ANDROID", null, null);
        CepRichMessageMapperTest.assertAjvStrictMessages(guideAndroid.path("messages"));
        assertThat(guideAndroid.path("messages").get(0).path("text").asText()).contains("Android");

        // 6) CHECK_ORDER_STATUS (with order history and with empty history)
        ArrayNode pastOrders = mapper.createArrayNode();
        pastOrders.addObject()
                .put("order_id", "ORD-1001")
                .put("product_name", "Japan 5GB 7 Days")
                .put("serial", "8984000012345678")
                .put("serial_status", 2)
                .put("order_status", 4)
                .put("created_at", "2026-12-01T10:15:30Z");
        JsonNode orderRes = postCepInteractive("u-postback", "c-pb", "pb-8", "CHECK_ORDER_STATUS:ORD-1001", null, pastOrders);
        CepRichMessageMapperTest.assertAjvStrictMessages(orderRes.path("messages"));
        assertThat(orderRes.path("messages").get(0).path("text").asText()).contains("ORD-1001", "8984000012345678");

        JsonNode emptyOrderRes = postCepInteractive("u-postback", "c-pb", "pb-9", "CHECK_ORDER_STATUS", null, null);
        CepRichMessageMapperTest.assertAjvStrictMessages(emptyOrderRes.path("messages"));
        assertThat(emptyOrderRes.path("messages").get(0).path("text").asText()).doesNotContain("ORD-1001");

        // 7) TOPUP_ESIM:<iccid_or_sku>
        JsonNode topupSku = postCepInteractive("u-postback", "c-pb", "pb-10", "TOPUP_ESIM:JP-7D", null, null);
        CepRichMessageMapperTest.assertAjvStrictMessages(topupSku.path("messages"));
        assertThat(topupSku.path("messages").get(0).path("text").asText()).contains("JP-7D");

        JsonNode topupIccid = postCepInteractive("u-postback", "c-pb", "pb-11", "TOPUP_ESIM:8984000012345678", null, null);
        CepRichMessageMapperTest.assertAjvStrictMessages(topupIccid.path("messages"));
        assertThat(topupIccid.path("messages").get(0).path("text").asText()).contains("8984000012345678");

        // 8) BACK_TO_MAIN_MENU clears ProductConversationState while preserving replyLanguage (test in EN!)
        String sessionId = countryRes.path("sessionId").asText();
        String stateBeforeMenu = jdbc.queryForObject(
                "select state_json from studio_bot_sessions where id=?", String.class, sessionId);
        assertThat(stateBeforeMenu).contains("JP-7D");

        // Switch session language to English via a natural English turn, then test English BACK_TO_MAIN_MENU + handover
        postCepInteractive("u-en", "c-en", "en-1", "Hello, I want an eSIM for Japan please", null, null);
        String enSessionId = postCepInteractive("u-en", "c-en", "en-2", "SELECT_ESIM_SKU:JP-7D", null, null)
                .path("sessionId").asText();
        JsonNode enMenu = postCepInteractive("u-en", "c-en", "en-3", "BACK_TO_MAIN_MENU", null, null);
        CepRichMessageMapperTest.assertAjvStrictMessages(enMenu.path("messages"));
        assertThat(enMenu.path("messages").get(0).path("text").asText()).contains("Welcome back!");
        String enStateAfterMenu = jdbc.queryForObject(
                "select state_json from studio_bot_sessions where id=?", String.class, enSessionId);
        JsonNode enStateJson = mapper.readTree(enStateAfterMenu);
        assertThat(enStateJson.path("dialogContext").path("replyLanguage").asText()).isEqualTo("en");
        JsonNode clearedProductState = enStateJson.path("dialogContext").path("productState");
        assertThat(clearedProductState.isMissingNode() || clearedProductState.isNull()).isTrue();

        // 9) Handover codes
        JsonNode handoverRes = postCepInteractive("u-en", "c-en", "en-4", "Talk to agent", "REQUEST_HUMAN_AGENT", null);
        CepRichMessageMapperTest.assertAjvStrictMessages(handoverRes.path("messages"));
        assertThat(handoverRes.path("handover").asBoolean()).isTrue();
        assertThat(handoverRes.path("handover_reason").asText()).isEqualTo("USER_REQUESTED_AGENT");
        assertThat(handoverRes.path("waiting_user_action").asBoolean()).isFalse();
        assertThat(handoverRes.path("confidence").asDouble()).isEqualTo(0.98);
        assertThat(handoverRes.path("messages").get(0).path("text").asText()).contains("human support agent");

        JsonNode cskhRes = postCepInteractive("u-postback", "c-pb", "pb-12", "CSKH", null, null);
        assertThat(cskhRes.path("handover").asBoolean()).isTrue();
        assertThat(cskhRes.path("handover_reason").asText()).isEqualTo("USER_REQUESTED_AGENT");
    }

    @Test
    void enforcesIdempotencyReplayAndConflictAndTriggersRepeatedFallbackHandover() throws Exception {
        JsonNode first = postCepInteractive("u-idem", "c-idem", "m1", "Nhật Bản", "SELECT_COUNTRY:JP", null);
        String sessionId = first.path("sessionId").asText();

        JsonNode replay = postCepInteractive("u-idem", "c-idem", "m1", "Nhật Bản", "SELECT_COUNTRY:JP", null);
        assertThat(replay.path("messages")).isEqualTo(first.path("messages"));
        assertThat(jdbc.queryForObject(
                "select count(*) from studio_bot_turns where session_id=?", Integer.class, sessionId)).isEqualTo(1);

        // Same messageId, different payload or message -> 409 CONFLICT
        ObjectNode conflictBody = cepBody("u-idem", "c-idem", "m1", "Hàn Quốc", "SELECT_COUNTRY:KR", null,
                List.of("TEXT", "QUICK_REPLY", "CARD_LIST"));
        postChat(conflictBody).andExpect(status().isConflict());

        // Consecutive fallbacks -> 1st has handover=false, 2nd triggers REPEATED_FALLBACK
        when(rag.answerForWidgetTurn(any(), anyString(), anyList(), any(), any()))
                .thenReturn(new WidgetCoreReply(
                        new Reply("Xin lỗi, mình chưa tìm thấy thông tin.", AnswerStatus.SAFE_FALLBACK, false), null));

        JsonNode fb1 = postCepInteractive("u-fb", "c-fb", "fb-1", "Câu hỏi lạ 1 xyz", null, null);
        assertThat(fb1.path("fallback").asBoolean()).isTrue();
        assertThat(fb1.path("handover").asBoolean()).isFalse();

        JsonNode fb2 = postCepInteractive("u-fb", "c-fb", "fb-2", "Câu hỏi lạ 2 abc", null, null);
        assertThat(fb2.path("fallback").asBoolean()).isTrue();
        assertThat(fb2.path("handover").asBoolean()).isTrue();
        assertThat(fb2.path("handover_reason").asText()).isEqualTo("REPEATED_FALLBACK");
        assertThat(fb2.path("waiting_user_action").asBoolean()).isFalse();
        verify(rag, times(2)).answerForWidgetTurn(any(), anyString(), anyList(), any(), any());
    }

    @Test
    void respectsSupportedCapabilitiesTextOnlyEndToEnd() throws Exception {
        ObjectNode body = cepBody("u-cap", "c-cap", "cap-1", "SELECT_COUNTRY:JP", null, null, List.of("TEXT"));
        JsonNode res = mapper.readTree(postChat(body).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());

        CepRichMessageMapperTest.assertAjvStrictMessages(res.path("messages"));
        for (JsonNode msg : res.path("messages")) {
            assertThat(msg.path("type").asText()).isEqualTo("TEXT");
        }
    }

    @Test
    void cepPostbacksDoNotCountToward120TurnLimitAndAreNotDuplicateBlockedWhileFreeTextIsGuarded() throws Exception {
        // 1. Multiple identical deterministic postbacks never trigger WIDGET_DUPLICATE_MESSAGE and keep turn_count == 0
        String sessionId = null;
        for (int i = 0; i < 4; i++) {
            JsonNode pbRes = postCepInteractive(
                    "u-cep-limit", "c-cep-limit", "pb-repeat-" + i,
                    "Nhật Bản", "SELECT_COUNTRY:JP", null);
            CepRichMessageMapperTest.assertAjvStrictMessages(pbRes.path("messages"));
            sessionId = pbRes.path("sessionId").asText();
        }
        assertThat(jdbc.queryForObject("select turn_count from studio_bot_sessions where id=?", Integer.class, sessionId))
                .isZero();
        assertThat(jdbc.queryForObject("select count(*) from studio_bot_turns where session_id=?", Integer.class, sessionId))
                .isEqualTo(4);

        // Even at turn_count = 119, deterministic postbacks bypass the 120 cap and preserve turn_count = 119
        jdbc.update("update studio_bot_sessions set turn_count=119 where id=?", sessionId);
        JsonNode pbAt119 = postCepInteractive(
                "u-cep-limit", "c-cep-limit", "pb-at-119",
                "SELECT_ESIM_SKU:JP-7D", null, null);
        assertThat(pbAt119.path("sessionId").asText()).isEqualTo(sessionId);
        assertThat(jdbc.queryForObject("select turn_count from studio_bot_sessions where id=?", Integer.class, sessionId))
                .isEqualTo(119);

        // 2. Next free-text turn reaches 120, and subsequent call auto-rotates to a fresh session
        JsonNode turn120 = postCepInteractive(
                "u-cep-limit", "c-cep-limit", "free-at-120",
                "Cho mình hỏi về gói Nhật Bản", null, null);
        assertThat(turn120.path("sessionId").asText()).isEqualTo(sessionId);
        assertThat(jdbc.queryForObject("select turn_count from studio_bot_sessions where id=?", Integer.class, sessionId))
                .isEqualTo(120);

        JsonNode rotatedTurn = postCepInteractive(
                "u-cep-limit", "c-cep-limit", "free-rotated",
                "Hỏi tiếp sau 120 lượt", null, null);
        assertThat(rotatedTurn.path("sessionId").asText()).isNotEqualTo(sessionId);
        assertThat(rotatedTurn.path("session_id").asText()).isEqualTo(rotatedTurn.path("sessionId").asText());

        // 3. Free-text CEP calls still enforce duplicate blocking (>2 identical free-text repeats -> 429 WIDGET_DUPLICATE_MESSAGE)
        for (int i = 0; i < 3; i++) {
            ObjectNode freeDup = cepBody("u-cep-dup", "c-cep-dup", "free-dup-" + i,
                    "Câu hỏi trùng lặp", null, null, List.of("TEXT"));
            mvc.perform(post("/api/v1/published/chat")
                            .header("Authorization", "Bearer " + apiKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(freeDup.toString()))
                    .andExpect(status().isOk());
        }
        ObjectNode blockedFreeDup = cepBody("u-cep-dup", "c-cep-dup", "free-dup-3",
                "Câu hỏi trùng lặp", null, null, List.of("TEXT"));
        mvc.perform(post("/api/v1/published/chat")
                        .header("Authorization", "Bearer " + apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(blockedFreeDup.toString()))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("WIDGET_DUPLICATE_MESSAGE"));
    }

    private JsonNode postCepInteractive(
            String userId, String convId, String msgId, String message, String interactivePayload, ArrayNode pastOrders)
            throws Exception {
        ObjectNode body = cepBody(userId, convId, msgId, message, interactivePayload, pastOrders,
                List.of("TEXT", "IMAGE", "QUICK_REPLY", "CARD_LIST"));
        String raw = postChat(body).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(raw);
    }

    private ObjectNode cepBody(
            String userId, String convId, String msgId, String message,
            String interactivePayload, ArrayNode pastOrders, List<String> capabilities) {
        ObjectNode body = mapper.createObjectNode()
                .put("userId", userId)
                .put("conversationId", convId)
                .put("messageId", msgId)
                .put("message", message);
        ObjectNode ctx = body.putObject("context")
                .put("conversation_id", convId)
                .put("partner_id", 1)
                .put("legacy_conversation_id", 45210)
                .put("channel_type", "WHATSAPP");
        ArrayNode caps = ctx.putArray("supported_capabilities");
        capabilities.forEach(caps::add);
        if (pastOrders != null) {
            ctx.putObject("customer_profile")
                    .put("customer_id", "cust-" + userId)
                    .set("past_esim_orders", pastOrders);
        }
        if (interactivePayload != null) {
            ctx.putObject("inbound_event")
                    .put("event_type", "INTERACTIVE_ACTION")
                    .putObject("interactive")
                    .put("action_id", "act-1")
                    .put("payload", interactivePayload);
        }
        return body;
    }

    private ResultActions postChat(ObjectNode body) throws Exception {
        return mvc.perform(post("/api/v1/ai/tasks/chat")
                .header("Authorization", "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.toString()));
    }

    private String createPublishedBotAndGetKey() throws Exception {
        var auth = jwt().jwt(j -> j.subject(owner.getId())).authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
        String botId = mapper.readTree(mvc.perform(post("/api/v1/studio/bots").with(auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"CEP Bot " + UUID.randomUUID() + "\",\"locale\":\"vi-VN\",\"timezone\":\"Asia/Ho_Chi_Minh\",\"includeStarterTemplate\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("bot").path("id").asText();
        mvc.perform(post("/api/v1/studio/bots/" + botId + "/publish").with(auth)).andExpect(status().isOk());
        return mapper.readTree(mvc.perform(get("/api/v1/studio/bots/" + botId + "/api-key").with(auth))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("apiKey").asText();
    }

    private ObjectNode plan(String sku, String name, String cc, int days, String volume, int dataType,
                            String sellingPrice, String imageUrl) {
        ObjectNode item = mapper.createObjectNode()
                .put("sku", sku)
                .put("name", name)
                .put("regional", "Japan")
                .put("currencyCode", "VND")
                .put("price", 12345)
                .put("sellingPrice", new BigDecimal(sellingPrice))
                .put("imageUrl", imageUrl);
        item.putObject("description")
                .put("vi", "Mô tả gói " + sku)
                .put("en", "Plan description " + sku);
        ObjectNode extra = item.putObject("extraData")
                .put("location", cc)
                .put("duration", days)
                .put("dataType", dataType)
                .put("volume", volume)
                .put("speed", "4G/5G")
                .put("fupPolicy", "FUP high speed then 5Mbps")
                .put("unusedValidTime", 90)
                .put("supportTopUpType", 1);
        extra.putObject("refundPolicy").put("status", "available").putObject("fee").put("vnd", 0);
        extra.putObject("operator").putArray("coverages").addObject()
                .put("locationCode", cc).put("locationName", cc).put("operatorName", "Carrier-" + cc);
        return item;
    }
}
