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
import com.blueai.ai.task.service.CepRichMessageMapper;
import com.blueai.ai.task.service.CepRichMessageMapper.CepRichPayload;
import com.blueai.product.catalog.ProductCepCatalogViewService;
import com.blueai.product.catalog.ProductCepCatalogViewService.CepPackageSummary;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductFacts;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.dto.BotStudioDtos.PublicRuntimeOutput;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageResponse;
import com.blueai.studio.service.BotRuntimeService.IntegrationTurnResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CepRichMessageMapperTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> TEXT_KEYS = Set.of("type", "text", "parse_mode");
    private static final Set<String> IMAGE_KEYS = Set.of("type", "url", "caption", "fallback_text");
    private static final Set<String> QUICK_REPLY_KEYS = Set.of("type", "text", "header_image_url", "buttons");
    private static final Set<String> QUICK_BUTTON_KEYS = Set.of("id", "title", "payload");
    private static final Set<String> CARD_LIST_KEYS = Set.of("type", "text", "button_label", "items");
    private static final Set<String> CARD_ITEM_KEYS = Set.of("id", "title", "subtitle", "image_url", "action");
    private static final Set<String> CARD_ACTION_KEYS = Set.of("type", "value");

    private ProductCepCatalogViewService catalogView;
    private CepProperties cepProperties;
    private CepRichMessageMapper mapper;

    @BeforeEach
    void setUp() {
        catalogView = mock(ProductCepCatalogViewService.class);
        cepProperties = new CepProperties();
        cepProperties.setCountryBannerUrls(Map.of("JP", "https://cdn.example.com/banners/jp.png"));
        mapper = new CepRichMessageMapper(catalogView, cepProperties);
    }

    @Test
    void mapsDisplayedSkusToCardListAndBannerWithAjvStrictComplianceAndLengthBounds() throws Exception {
        List<String> skus = List.of("JP-1", "JP-2", "JP-3", "JP-4", "JP-5", "JP-6");
        List<CepPackageSummary> summaries = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            String img = switch (i) {
                case 1 -> "https://cdn.example.com/plans/jp1.webp";
                case 2 -> "https://cdn.example.com/plans/jp2.svg";
                case 3 -> "http://cdn.example.com/plans/jp3.png";
                default -> null;
            };
            summaries.add(new CepPackageSummary(
                    "JP-" + i,
                    "Japan Super Unlimited Travel Plan Number " + i,
                    "Japan",
                    Set.of("JP"),
                    15,
                    "10 GB",
                    ProductFacts.DataAllowance.Period.TOTAL,
                    new BigDecimal(100000 * i),
                    "VND",
                    "5G",
                    List.of("Docomo", "SoftBank"),
                    img,
                    "High speed 10GB then 5Mbps unlimited",
                    "Refund available",
                    90,
                    Boolean.FALSE,
                    "Mô tả tiếng Việt",
                    "English description"
            ));
        }
        when(catalogView.findBySkus(skus)).thenReturn(summaries);

        ProductConversationState state = new ProductConversationState(
                1, Set.of("JP"), List.of(15), false, false, false, false,
                null, null, null, null, false, null, false,
                null, false, skus, null, null, null, null, Map.of());
        IntegrationTurnResult turn = turnResult("Đây là các gói Nhật Bản **phù hợp** [S1].", false, "vi", state);
        CepRequestContext ctx = contextWithCaps(Set.of("TEXT", "IMAGE", "QUICK_REPLY", "CARD_LIST"));

        CepRichPayload payload = mapper.map("gợi ý gói Nhật", turn, ctx, 0);

        assertThat(payload.handover()).isFalse();
        assertThat(payload.handoverReason()).isNull();
        assertThat(payload.waitingUserAction()).isTrue();
        assertThat(payload.confidence()).isEqualTo(0.92);
        assertThat(payload.sessionVariablesPatch())
                .containsEntry("selected_country", "JP")
                .containsEntry("reply_language", "vi");

        JsonNode json = MAPPER.valueToTree(payload.messages());
        assertAjvStrictMessages(json);

        assertThat(json).hasSize(3);
        assertThat(json.get(0).path("type").asText()).isEqualTo("IMAGE");
        assertThat(json.get(0).path("url").asText()).isEqualTo("https://cdn.example.com/banners/jp.png");
        assertThat(json.get(1).path("type").asText()).isEqualTo("TEXT");
        assertThat(json.get(1).path("text").asText()).doesNotContain("**", "[S1]");

        JsonNode cardList = json.get(2);
        assertThat(cardList.path("type").asText()).isEqualTo("CARD_LIST");
        assertThat(cardList.path("items")).hasSize(5);
        assertThat(cardList.path("items").get(0).path("image_url").asText())
                .isEqualTo("https://cdn.example.com/plans/jp1.webp");
        assertThat(cardList.path("items").get(1).has("image_url")).isFalse();
        assertThat(cardList.path("items").get(2).has("image_url")).isFalse();
    }

    @Test
    void degradesGracefullyWhenChannelOnlySupportsText() throws Exception {
        List<String> skus = List.of("JP-1");
        CepPackageSummary pkg = new CepPackageSummary(
                "JP-1", "Japan 5GB", "Japan", Set.of("JP"), 7, "5 GB",
                ProductFacts.DataAllowance.Period.TOTAL, new BigDecimal("250000"), "VND",
                "4G", List.of("Docomo"), "https://cdn.example.com/jp1.png",
                null, null, null, Boolean.FALSE, null, null);
        when(catalogView.findBySkus(skus)).thenReturn(List.of(pkg));

        ProductConversationState state = new ProductConversationState(
                1, Set.of("JP"), List.of(7), false, false, false, false,
                null, null, null, null, false, null, false,
                null, false, skus, null, null, null, null, Map.of());
        IntegrationTurnResult turn = turnResult("Gói Nhật 7 ngày", false, "vi", state);

        CepRichPayload payload = mapper.map("gói Nhật", turn, contextWithCaps(Set.of("TEXT")), 0);

        JsonNode json = MAPPER.valueToTree(payload.messages());
        assertAjvStrictMessages(json);
        for (JsonNode msg : json) {
            assertThat(msg.path("type").asText()).isEqualTo("TEXT");
        }

        List<CepMessage> imageOnlySanitized = mapper.sanitizeMessages(
                List.of(new ImageMessage("https://cdn.example.com/jp.png", "JP", "Xem ảnh tại link")),
                contextWithCaps(Set.of("TEXT")), false);
        assertThat(imageOnlySanitized).hasSize(1);
        assertThat(imageOnlySanitized.getFirst()).isInstanceOf(TextMessage.class);
        assertThat(((TextMessage) imageOnlySanitized.getFirst()).text()).isEqualTo("Xem ảnh tại link");
    }

    @Test
    void mapsSelectedSkuToQuickReplyAndExcludesInvalidImageUrls() throws Exception {
        CepPackageSummary pkg = new CepPackageSummary(
                "KR-10D", "Korea 10 Days", "Korea", Set.of("KR"), 10, "10 GB",
                ProductFacts.DataAllowance.Period.TOTAL, new BigDecimal("320000"), "VND",
                "5G", List.of("SKT"), null, null, null, null, Boolean.TRUE, null, null);
        when(catalogView.findBySku("KR-10D")).thenReturn(java.util.Optional.of(pkg));

        ProductConversationState state = new ProductConversationState(
                1, Set.of("KR"), List.of(10), false, false, false, false,
                null, null, null, null, false, null, false,
                "KR-10D", false, List.of("KR-10D"), null, null, null, null, Map.of());
        IntegrationTurnResult turn = turnResult("You selected KR-10D.", false, "en", state);

        CepRichPayload payload = mapper.map("select KR-10D", turn,
                contextWithCaps(Set.of("TEXT", "QUICK_REPLY", "IMAGE")), 0);

        JsonNode json = MAPPER.valueToTree(payload.messages());
        assertAjvStrictMessages(json);
        assertThat(payload.waitingUserAction()).isTrue();
        assertThat(json.get(1).path("type").asText()).isEqualTo("QUICK_REPLY");
        assertThat(json.get(1).path("buttons")).hasSize(3);

        // SVG & HTTP header/card URLs must be stripped even when IMAGE is supported
        List<CepMessage> sanitized = mapper.sanitizeMessages(List.of(
                new QuickReplyMessage("Pick one", "https://cdn.example.com/header.svg", List.of(
                        new QuickReplyButton("1", "Very Long Quick Reply Title Over Limit", "P1"),
                        new QuickReplyButton("2", "Second", "P2"),
                        new QuickReplyButton("3", "Third", "P3"),
                        new QuickReplyButton("4", "Fourth Dropped", "P4")
                )),
                new CardListMessage("Cards", "View", List.of(
                        new CardItem("c1", "Card Title Over 24 Characters Long", "Sub", "http://bad.com/a.png",
                                new CardAction("POSTBACK", "SELECT_ESIM_SKU:KR-10D"))
                ))
        ), contextWithCaps(Set.of("TEXT", "IMAGE", "QUICK_REPLY", "CARD_LIST")), true);

        JsonNode sanitizedJson = MAPPER.valueToTree(sanitized);
        assertAjvStrictMessages(sanitizedJson);
        assertThat(sanitizedJson.get(0).has("header_image_url")).isFalse();
        assertThat(sanitizedJson.get(0).path("buttons")).hasSize(3);
        assertThat(sanitizedJson.get(1).path("items").get(0).has("image_url")).isFalse();
    }

    @Test
    void triggersAutoHandoverOnFreeTextAgentRequestAndRepeatedFallback() throws Exception {
        IntegrationTurnResult normal = turnResult("Chào bạn", false, "vi", null);
        CepRequestContext ctx = contextWithCaps(Set.of("TEXT", "QUICK_REPLY"));

        CepRichPayload viHandover = mapper.map("Cho tôi gặp tư vấn viên nhé", normal, ctx, 0);
        assertThat(viHandover.handover()).isTrue();
        assertThat(viHandover.handoverReason()).isEqualTo("USER_REQUESTED_AGENT");
        assertThat(viHandover.waitingUserAction()).isFalse();
        assertAjvStrictMessages(MAPPER.valueToTree(viHandover.messages()));

        IntegrationTurnResult enNormal = turnResult("Hello", false, "en", null);
        CepRichPayload enHandover = mapper.map("Can I talk to a human agent please?", enNormal, ctx, 0);
        assertThat(enHandover.handover()).isTrue();
        assertThat(enHandover.handoverReason()).isEqualTo("USER_REQUESTED_AGENT");
        assertThat(enHandover.waitingUserAction()).isFalse();

        IntegrationTurnResult fallbackTurn = turnResult("Xin lỗi mình chưa rõ.", true, "vi", null);
        CepRichPayload firstFallback = mapper.map("asdfgh", fallbackTurn, ctx, 1);
        assertThat(firstFallback.handover()).isFalse();
        assertThat(firstFallback.handoverReason()).isNull();
        assertThat(firstFallback.confidence()).isEqualTo(0.35);
        assertAjvStrictMessages(MAPPER.valueToTree(firstFallback.messages()));

        CepRichPayload secondFallback = mapper.map("zxcvbn", fallbackTurn, ctx, 2);
        assertThat(secondFallback.handover()).isTrue();
        assertThat(secondFallback.handoverReason()).isEqualTo("REPEATED_FALLBACK");
        assertThat(secondFallback.waitingUserAction()).isFalse();
        assertThat(secondFallback.confidence()).isEqualTo(0.25);
        assertAjvStrictMessages(MAPPER.valueToTree(secondFallback.messages()));
    }

    static void assertAjvStrictMessages(JsonNode messagesNode) {
        assertThat(messagesNode.isArray()).isTrue();
        assertThat(messagesNode.size()).isGreaterThanOrEqualTo(1);
        String fullJson = messagesNode.toString();
        assertThat(fullJson).doesNotContainIgnoringCase("costPrice").doesNotContainIgnoringCase("wholesalePrice");

        for (JsonNode msg : messagesNode) {
            assertThat(msg.isObject()).isTrue();
            String type = msg.path("type").asText();
            switch (type) {
                case "TEXT" -> {
                    assertAllowedKeys(msg, TEXT_KEYS);
                    assertThat(msg.path("text").asText()).isNotBlank();
                    assertThat(msg.path("parse_mode").asText()).isEqualTo("PLAIN");
                }
                case "IMAGE" -> {
                    assertAllowedKeys(msg, IMAGE_KEYS);
                    assertThat(ProductCepCatalogViewService.isValidRasterImageUrl(msg.path("url").asText())).isTrue();
                    assertThat(msg.path("fallback_text").asText()).isNotBlank();
                }
                case "QUICK_REPLY" -> {
                    assertAllowedKeys(msg, QUICK_REPLY_KEYS);
                    assertThat(msg.path("text").asText()).isNotBlank();
                    if (msg.has("header_image_url")) {
                        assertThat(ProductCepCatalogViewService.isValidRasterImageUrl(msg.path("header_image_url").asText())).isTrue();
                    }
                    JsonNode buttons = msg.path("buttons");
                    assertThat(buttons.isArray()).isTrue();
                    assertThat(buttons.size()).isBetween(1, 3);
                    for (JsonNode btn : buttons) {
                        assertAllowedKeys(btn, QUICK_BUTTON_KEYS);
                        assertThat(btn.path("id").asText()).isNotBlank();
                        String title = btn.path("title").asText();
                        assertThat(title).isNotBlank();
                        assertThat(title.length()).isLessThanOrEqualTo(20);
                        assertThat(btn.path("payload").asText()).isNotBlank();
                    }
                }
                case "CARD_LIST" -> {
                    assertAllowedKeys(msg, CARD_LIST_KEYS);
                    assertThat(msg.path("text").asText()).isNotBlank();
                    assertThat(msg.path("button_label").asText()).isNotBlank();
                    JsonNode items = msg.path("items");
                    assertThat(items.isArray()).isTrue();
                    assertThat(items.size()).isBetween(1, 5);
                    for (JsonNode item : items) {
                        assertAllowedKeys(item, CARD_ITEM_KEYS);
                        assertThat(item.path("id").asText()).isNotBlank();
                        String title = item.path("title").asText();
                        assertThat(title).isNotBlank();
                        assertThat(title.length()).isLessThanOrEqualTo(24);
                        if (item.has("subtitle")) {
                            assertThat(item.path("subtitle").asText().length()).isLessThanOrEqualTo(72);
                        }
                        if (item.has("image_url")) {
                            assertThat(ProductCepCatalogViewService.isValidRasterImageUrl(item.path("image_url").asText())).isTrue();
                        }
                        JsonNode action = item.path("action");
                        assertAllowedKeys(action, CARD_ACTION_KEYS);
                        assertThat(action.path("type").asText()).isNotBlank();
                        assertThat(action.path("value").asText()).isNotBlank();
                    }
                }
                default -> throw new AssertionError("Unsupported CEP message type: " + type);
            }
        }
    }

    private static void assertAllowedKeys(JsonNode obj, Set<String> allowed) {
        obj.fieldNames().forEachRemaining(field ->
                assertThat(allowed).as("Unexpected Ajv property '%s' in %s", field, obj).contains(field));
    }

    private static IntegrationTurnResult turnResult(
            String message, boolean fallback, String replyLanguage, ProductConversationState productState) {
        PreviewContext ctx = new PreviewContext(null, null, null, Map.of(), null, Map.of(), null,
                replyLanguage, false, productState);
        PublicRuntimeOutput out = new PublicRuntimeOutput(
                message, fallback, fallback ? AnswerStatus.SAFE_FALLBACK : AnswerStatus.ANSWERED, "req-1");
        return new IntegrationTurnResult(new RuntimeMessageResponse("req-1", "sess-1", "rel-1", 1L, out), ctx);
    }

    private static CepRequestContext contextWithCaps(Set<String> caps) {
        return new CepRequestContext(
                "conv-1", null, null, null, null, null, "WHATSAPP", null, null, true,
                caps, null, null, Map.of(), List.of(), null);
    }
}
