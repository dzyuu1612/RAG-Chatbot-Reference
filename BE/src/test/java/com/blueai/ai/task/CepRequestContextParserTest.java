package com.blueai.ai.task;

import com.blueai.ai.task.config.CepProperties;
import com.blueai.ai.task.dto.CepMessageModels.CardAction;
import com.blueai.ai.task.dto.CepMessageModels.CardItem;
import com.blueai.ai.task.dto.CepMessageModels.CardListMessage;
import com.blueai.ai.task.dto.CepMessageModels.CepMessage;
import com.blueai.ai.task.dto.CepMessageModels.ImageMessage;
import com.blueai.ai.task.dto.CepMessageModels.QuickReplyButton;
import com.blueai.ai.task.dto.CepMessageModels.QuickReplyMessage;
import com.blueai.ai.task.dto.CepMessageModels.TextMessage;
import com.blueai.ai.task.dto.CepRequestContext;
import com.blueai.ai.task.dto.CepRequestContextParser;
import com.blueai.ai.task.exception.AiTaskException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CepRequestContextParserTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void parsesFullCepSamplePayloadAndHelpers() throws Exception {
        String sampleJson = """
                {
                  "conversation_id": "conv-cep-001",
                  "legacy_conversation_id": "legacy-001",
                  "partner_id": "partner-9",
                  "partner_name": "BlueTravel Partner",
                  "partner_tier": "GOLD",
                  "ai_agent_config_id": "cfg-esim-v2",
                  "channel_type": "WHATSAPP",
                  "channel_account_id": "wa-biz-888",
                  "external_user_id": "+84901234567",
                  "session_window_valid": true,
                  "supported_capabilities": ["TEXT", "IMAGE", "QUICK_REPLY", "CARD_LIST"],
                  "customer_profile": {
                    "customer_id": "cust-77",
                    "phone": "+84901234567",
                    "name": "Nguyen Van A",
                    "email": "a@example.com",
                    "future_profile_flag": true,
                    "past_esim_orders": [
                      {
                        "order_id": "ORD-1001",
                        "product_name": "Japan 5GB 7 Days",
                        "serial": "8984000012345678",
                        "serial_status": 2,
                        "order_status": 4,
                        "created_at": "2026-12-01T10:15:30Z",
                        "extra_order_field": "ignored"
                      }
                    ]
                  },
                  "conversation_state": "ACTIVE_SALES",
                  "session_variables": {
                    "selected_country": "JP",
                    "quantity": 2,
                    "nullable_note": null
                  },
                  "recent_turns": [
                    {
                      "message_id": "m-10",
                      "role": "USER",
                      "text": "Gói eSIM Nhật 7 ngày",
                      "event_type": "TEXT",
                      "timestamp": "2026-12-12T10:00:00Z",
                      "future_turn_meta": {"k": "v"}
                    }
                  ],
                  "inbound_event": {
                    "event_type": "INTERACTIVE_ACTION",
                    "channel_type": "WHATSAPP",
                    "external_user_id": "+84901234567",
                    "text": "Hướng dẫn kích hoạt",
                    "interactive": {
                      "action_id": "act-guide",
                      "title": "Hướng dẫn kích hoạt",
                      "payload": "ESIM_ACTIVATE_GUIDE:ORD-1001",
                      "extra_action_hint": "v2"
                    }
                  },
                  "unknown_future_extension": {
                    "version": 2
                  }
                }
                """;

        CepRequestContext ctx = CepRequestContextParser.parse(mapper.readTree(sampleJson));

        assertThat(ctx).isNotNull();
        assertThat(ctx.conversationId()).isEqualTo("conv-cep-001");
        assertThat(ctx.legacyConversationId()).isEqualTo("legacy-001");
        assertThat(ctx.partnerId()).isEqualTo("partner-9");
        assertThat(ctx.partnerName()).isEqualTo("BlueTravel Partner");
        assertThat(ctx.partnerTier()).isEqualTo("GOLD");
        assertThat(ctx.aiAgentConfigId()).isEqualTo("cfg-esim-v2");
        assertThat(ctx.channelType()).isEqualTo("WHATSAPP");
        assertThat(ctx.channelAccountId()).isEqualTo("wa-biz-888");
        assertThat(ctx.externalUserId()).isEqualTo("+84901234567");
        assertThat(ctx.sessionWindowValid()).isTrue();
        assertThat(ctx.supportedCapabilities()).containsExactlyInAnyOrder("TEXT", "IMAGE", "QUICK_REPLY", "CARD_LIST");
        assertThat(ctx.supports("CARD_LIST")).isTrue();
        assertThat(ctx.supports("card_list")).isTrue();
        assertThat(ctx.supports("CAROUSEL")).isFalse();
        assertThat(ctx.isWhatsApp()).isTrue();
        assertThat(ctx.conversationState()).isEqualTo("ACTIVE_SALES");

        assertThat(ctx.customerProfile()).isNotNull();
        assertThat(ctx.customerProfile().customerId()).isEqualTo("cust-77");
        assertThat(ctx.customerProfile().phone()).isEqualTo("+84901234567");
        assertThat(ctx.customerProfile().name()).isEqualTo("Nguyen Van A");
        assertThat(ctx.customerProfile().email()).isEqualTo("a@example.com");
        assertThat(ctx.customerProfile().pastEsimOrders()).hasSize(1);
        assertThat(ctx.customerProfile().pastEsimOrders().getFirst().orderId()).isEqualTo("ORD-1001");
        assertThat(ctx.customerProfile().pastEsimOrders().getFirst().serialStatus()).isEqualTo(2);
        assertThat(ctx.customerProfile().pastEsimOrders().getFirst().orderStatus()).isEqualTo(4);

        assertThat(ctx.sessionVariables()).containsEntry("selected_country", "JP");
        assertThat(ctx.sessionVariables()).containsEntry("quantity", 2);
        assertThat(ctx.sessionVariables()).containsEntry("nullable_note", null);

        assertThat(ctx.recentTurns()).hasSize(1);
        assertThat(ctx.recentTurns().getFirst().messageId()).isEqualTo("m-10");
        assertThat(ctx.recentTurns().getFirst().role()).isEqualTo("USER");

        assertThat(ctx.inboundEvent()).isNotNull();
        assertThat(ctx.interactivePayload()).contains("ESIM_ACTIVATE_GUIDE:ORD-1001");
    }

    @Test
    void returnsNullForNullOrMissingAndDefaultsCapabilitiesToText() throws Exception {
        assertThat(CepRequestContextParser.parse(null)).isNull();
        assertThat(CepRequestContextParser.parse(mapper.nullNode())).isNull();
        assertThat(CepRequestContextParser.parse(MissingNode.getInstance())).isNull();

        CepRequestContext minimal = CepRequestContextParser.parse(mapper.readTree("{}"));
        assertThat(minimal).isNotNull();
        assertThat(minimal.supportedCapabilities()).containsExactly("TEXT");
        assertThat(minimal.supports("TEXT")).isTrue();
        assertThat(minimal.interactivePayload()).isEmpty();
        assertThat(minimal.isWhatsApp()).isFalse();

        CepRequestContext emptyCaps = CepRequestContextParser.parse(
                mapper.readTree("{\"supported_capabilities\":[], \"inbound_event\":{\"channel_type\":\"whatsapp\",\"interactive\":{\"action_id\":\"ACT_ONLY\"}}}"));
        assertThat(emptyCaps.supportedCapabilities()).containsExactly("TEXT");
        assertThat(emptyCaps.isWhatsApp()).isTrue();
        assertThat(emptyCaps.interactivePayload()).contains("ACT_ONLY");
    }

    @Test
    void rejectsOutOfBoundsAndMalformedStructures() {
        assertBadRequest(mapper.createArrayNode());

        ObjectNode tooManyTopKeys = mapper.createObjectNode();
        for (int i = 0; i < 51; i++) {
            tooManyTopKeys.put("k" + i, "v");
        }
        assertBadRequest(tooManyTopKeys);

        ObjectNode tooManyCaps = mapper.createObjectNode();
        ArrayNode caps = tooManyCaps.putArray("supported_capabilities");
        for (int i = 0; i < 21; i++) {
            caps.add("CAP_" + i);
        }
        assertBadRequest(tooManyCaps);

        ObjectNode tooManyOrders = mapper.createObjectNode();
        ArrayNode orders = tooManyOrders.putObject("customer_profile").putArray("past_esim_orders");
        for (int i = 0; i < 21; i++) {
            orders.addObject().put("order_id", "ORD-" + i);
        }
        assertBadRequest(tooManyOrders);

        ObjectNode tooManyTurns = mapper.createObjectNode();
        ArrayNode turns = tooManyTurns.putArray("recent_turns");
        for (int i = 0; i < 21; i++) {
            turns.addObject().put("message_id", "m-" + i);
        }
        assertBadRequest(tooManyTurns);

        ObjectNode tooManyVars = mapper.createObjectNode();
        ObjectNode vars = tooManyVars.putObject("session_variables");
        for (int i = 0; i < 51; i++) {
            vars.put("var_" + i, i);
        }
        assertBadRequest(tooManyVars);

        ObjectNode badOrdersItem = mapper.createObjectNode();
        badOrdersItem.putObject("customer_profile").putArray("past_esim_orders").add("not-an-object");
        assertBadRequest(badOrdersItem);

        ObjectNode badPartnerBoolean = mapper.createObjectNode();
        badPartnerBoolean.put("partner_id", true);
        assertBadRequest(badPartnerBoolean);
    }

    @Test
    void acceptsNumericAndStringScalarIdsMatchingDuyAnhSpec() throws Exception {
        String numericPayload = """
                {
                  "conversation_id": "conv_9f8e7d6c",
                  "legacy_conversation_id": 45210,
                  "partner_id": 1,
                  "ai_agent_config_id": 12,
                  "channel_type": "ZALO_OA",
                  "channel_account_id": 389104819204819,
                  "external_user_id": 284910481920,
                  "customer_profile": {
                    "customer_id": 1048291,
                    "phone": "0901234567",
                    "past_esim_orders": [
                      {
                        "order_id": 98765,
                        "product_name": "Korea 1GB/Day 5 Days",
                        "serial": 8985100000001253765,
                        "serial_status": "2",
                        "order_status": 1
                      }
                    ]
                  }
                }
                """;
        CepRequestContext ctx = CepRequestContextParser.parse(mapper.readTree(numericPayload));
        assertThat(ctx.partnerId()).isEqualTo("1");
        assertThat(ctx.legacyConversationId()).isEqualTo("45210");
        assertThat(ctx.aiAgentConfigId()).isEqualTo("12");
        assertThat(ctx.channelAccountId()).isEqualTo("389104819204819");
        assertThat(ctx.externalUserId()).isEqualTo("284910481920");
        assertThat(ctx.customerProfile().customerId()).isEqualTo("1048291");
        assertThat(ctx.customerProfile().pastEsimOrders().getFirst().orderId()).isEqualTo("98765");
        assertThat(ctx.customerProfile().pastEsimOrders().getFirst().serialStatus()).isEqualTo(2);
    }

    @Test
    void serializesAjvStrictCepMessageModelsOmittingNullOptionalFields() throws Exception {
        List<CepMessage> messages = List.of(
                new TextMessage("Xin chào"),
                new ImageMessage("https://cdn.example.com/jp.png", "Gói Nhật Bản", "Xem ảnh tại cdn.example.com"),
                new QuickReplyMessage(
                        "Chọn gói bạn muốn xem:",
                        null,
                        List.of(new QuickReplyButton("b1", "Nhật 7 ngày", "PACKAGE_DETAIL:JP-7D"))),
                new CardListMessage(
                        "Danh sách gói eSIM:",
                        "Xem chi tiết",
                        List.of(
                                new CardItem(
                                        "c1",
                                        "JP 5GB",
                                        "7 ngày - 250.000đ",
                                        null,
                                        new CardAction("POSTBACK", "PACKAGE_DETAIL:JP-7D")),
                                new CardItem(
                                        "c2",
                                        "KR 10GB",
                                        null,
                                        "https://cdn.example.com/kr.webp",
                                        new CardAction("URL", "https://example.com/kr"))))
        );

        String json = mapper.writeValueAsString(messages);
        List<Map<String, Object>> parsed = mapper.readValue(json, new TypeReference<>() {});
        assertThat(parsed).hasSize(4);

        assertThat(parsed.get(0)).containsOnly(
                Map.entry("type", "TEXT"),
                Map.entry("text", "Xin chào"),
                Map.entry("parse_mode", "PLAIN"));

        assertThat(parsed.get(1)).containsOnly(
                Map.entry("type", "IMAGE"),
                Map.entry("url", "https://cdn.example.com/jp.png"),
                Map.entry("caption", "Gói Nhật Bản"),
                Map.entry("fallback_text", "Xem ảnh tại cdn.example.com"));

        Map<String, Object> quickReply = parsed.get(2);
        assertThat(quickReply).doesNotContainKey("header_image_url");
        assertThat(quickReply.keySet()).containsExactlyInAnyOrder("type", "text", "buttons");

        Map<String, Object> cardList = parsed.get(3);
        assertThat(cardList.keySet()).containsExactlyInAnyOrder("type", "text", "button_label", "items");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) cardList.get("items");
        assertThat(items.get(0)).doesNotContainKey("image_url");
        assertThat(items.get(0).keySet()).containsExactlyInAnyOrder("id", "title", "subtitle", "action");
        assertThat(items.get(1)).doesNotContainKey("subtitle");
        assertThat(items.get(1).keySet()).containsExactlyInAnyOrder("id", "title", "image_url", "action");
    }

    @Test
    void cepPropertiesValidatesRasterBannerUrlsAndRejectsSvgOrHttp() {
        CepProperties props = new CepProperties();
        props.setCountryBannerUrlsJson("""
                {"jp":"https://cdn.example.com/banners/jp.png?v=1","kr":"https://cdn.example.com/banners/kr.svg"}
                """);
        props.setCountryBannerUrls(Map.of(
                "SG", "https://cdn.example.com/banners/sg.WEBP",
                "TH", "http://cdn.example.com/banners/th.jpg",
                "VN", "https://cdn.example.com/banners/vn.svg?format=png",
                "US", "https://cdn.example.com/banners/us.jpeg",
                "FR", "https://cdn.example.com/banners/fr with space.png"
        ));

        assertThat(props.resolveBannerUrl("JP")).contains("https://cdn.example.com/banners/jp.png?v=1");
        assertThat(props.resolveBannerUrl("sg")).contains("https://cdn.example.com/banners/sg.WEBP");
        assertThat(props.resolveBannerUrl("US")).contains("https://cdn.example.com/banners/us.jpeg");

        assertThat(props.resolveBannerUrl("KR")).isEmpty();
        assertThat(props.resolveBannerUrl("TH")).isEmpty();
        assertThat(props.resolveBannerUrl("VN")).isEmpty();
        assertThat(props.resolveBannerUrl("FR")).isEmpty();
        assertThat(props.resolveBannerUrl("XX")).isEmpty();
        assertThat(props.resolveBannerUrl(" ")).isEmpty();

        props.setCountryBannerUrlsJson("not-json");
        assertThat(props.resolveBannerUrl("SG")).contains("https://cdn.example.com/banners/sg.WEBP");
        assertThat(props.resolveBannerUrl("JP")).isEmpty();
    }

    private void assertBadRequest(JsonNode invalidContext) {
        assertThatThrownBy(() -> CepRequestContextParser.parse(invalidContext))
                .isInstanceOf(AiTaskException.class)
                .satisfies(ex -> {
                    AiTaskException taskEx = (AiTaskException) ex;
                    assertThat(taskEx.status).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(taskEx.code).isEqualTo("INVALID_REQUEST");
                });
    }
}
