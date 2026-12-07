package com.blueai.rag.chat.locale.languages;

import com.blueai.rag.chat.locale.BilingualReplyService;
import com.blueai.rag.chat.service.GroundedReplyComposer;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.guard.NetworkControlAdvice;
import com.blueai.rag.chat.locale.OutputLanguageAssessment;
import com.blueai.rag.chat.service.RagChatReplyBuilder;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.rag.chat.locale.ReplyLanguages;
import com.blueai.rag.chat.locale.UiTerminology;
import com.blueai.auth.exception.ApiException;
import com.blueai.rag.chat.dto.RagSourceResponse;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.blueai.studio.dto.BotStudioDtos;
import com.blueai.studio.model.BotCreationTemplate;
import com.blueai.studio.model.DialogContextReusePolicy;
import com.blueai.studio.model.DialogNextStep;
import com.blueai.studio.model.DialogNodeType;
import com.blueai.studio.service.BotSnapshot;
import com.blueai.studio.service.DialogRuntimeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.ResourceBundle;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class TraditionalChineseLanguageSupportTest {
    private static final String FLAG = "blueai.chat.traditional-chinese-enabled";
    private String previous;

    @BeforeEach
    void enableTraditionalChinese() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @Test
    void characterSetsAreDisjointAndNeverFlagValidTaiwanOrHongKongHanzi() {
        assertThat(TraditionalChineseLanguage.TRADITIONAL_CHARS)
                .hasSizeGreaterThanOrEqualTo(200)
                .doesNotContainAnyElementsOf(TraditionalChineseLanguage.SIMPLIFIED_CHARS);
        assertThat(TraditionalChineseLanguage.SIMPLIFIED_CHARS).hasSizeGreaterThanOrEqualTo(180);

        for (int cp : "台着里后面系准干制表游没".codePoints().toArray()) {
            assertThat(TraditionalChineseLanguage.SIMPLIFIED_CHARS).doesNotContain(cp);
            assertThat(TraditionalChineseLanguage.TRADITIONAL_CHARS).doesNotContain(cp);
        }

        for (String validTw : List.of("台灣", "台北", "台幣", "限制", "列表", "游泳", "介面", "系統", "確定", "着想")) {
            assertThat(TraditionalChineseLanguage.hasSimplifiedChars(validTw)).as(validTw).isFalse();
            assertThat(TraditionalChineseLanguage.hasSimplifiedLeak(validTw)).as(validTw).isFalse();
        }

        assertThat(TraditionalChineseLanguage.isTraditionalChinese("台灣的設定沒問題")).isTrue();
        assertThat(TraditionalChineseLanguage.hasSimplifiedLeak("請開啟数据漫游")).isTrue();
        assertThat(TraditionalChineseLanguage.hasSimplifiedLeak("请")).isTrue();
    }

    @Test
    void featureFlagDefaultsToFalseAndCanonicalizesZhHkAlias() {
        System.clearProperty(FLAG);
        assertThat(ReplyLanguages.traditionalChineseEnabled()).isFalse();
        assertThat(ReplyLanguages.canonical("zh-TW")).isEqualTo("vi");
        assertThat(ReplyLanguages.canonical("zh-HK")).isEqualTo("vi");

        System.setProperty(FLAG, "true");
        assertThat(ReplyLanguages.traditionalChineseEnabled()).isTrue();
        assertThat(ReplyLanguages.canonical("zh-TW")).isEqualTo("zh-TW");
        assertThat(ReplyLanguages.canonical("zh-HK")).isEqualTo("zh-TW");
        assertThat(ReplyLanguages.name("zh-TW")).isEqualTo("Traditional Chinese");
        assertThat(ReplyLanguages.name("zh-HK")).isEqualTo("Traditional Chinese");
    }

    @ParameterizedTest
    @CsvFileSource(resources = "/language-acceptance.csv", numLinesToSkip = 1)
    void allZhCnRowsInAcceptanceCorpusRemainZhCnEvenWhenZhTwIsEnabled(String expected, String question) {
        assertThat(ReplyLanguagePolicy.resolve(question, null, List.of()).code()).as(question).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "如何安裝旅遊eSIM？", "我的手機無法連接網路。", "請問如何開啟數據漫遊？",
            "這個方案有多少流量？", "怎麼買", "多少錢", "訊號?", "早安", "午安", "晚安", "哈囉"
    })
    void detectsTraditionalChineseQueriesAndGreetings(String message) {
        assertThat(ReplyLanguagePolicy.detect(message)).isEqualTo("zh-TW");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "台灣", "臺灣", "香港", "澳門", "新加坡", "馬來西亞", "印尼", "澳洲",
            "法國", "德國", "英國", "義大利", "高雄", "台中", "臺中", "臺北"
    })
    void neutralTraditionalSlotsRetainSessionLanguage(String slot) {
        assertThat(ReplyLanguagePolicy.detect(slot)).isNull();
        var zhTw = new ReplyLanguagePolicy.State("zh-TW", false);
        assertThat(ReplyLanguagePolicy.resolve(slot, zhTw, List.of())).isEqualTo(zhTw);
    }

    @Test
    void activeZhTwSessionStaysStickyAcrossSharedHanziFollowUpsAndSwitchesOnSimplified() {
        var initial = ReplyLanguagePolicy.resolve("請問如何安裝旅遊eSIM？", null, List.of());
        assertThat(initial).isEqualTo(new ReplyLanguagePolicy.State("zh-TW", false));

        var followUp = ReplyLanguagePolicy.resolve("我想了解退款政策。", initial, List.of());
        assertThat(followUp).isEqualTo(initial);

        var switched = ReplyLanguagePolicy.resolve("请问怎么开启数据漫游？", initial, List.of());
        assertThat(switched.code()).isEqualTo("zh-CN");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "繁體中文", "正體中文", "臺灣中文", "台灣中文", "香港中文",
            "Traditional Chinese please", "Trả lời bằng tiếng Trung phồn thể nhé",
            "Hãy trả lời bằng tiếng Hoa phồn thể", "請用中文回答", "請用繁體中文回答。"
    })
    void explicitTraditionalChineseRequestsPinZhTw(String request) {
        assertThat(ReplyLanguagePolicy.isTraditionalChineseLanguageOnlyRequest(request)).isTrue();
        var state = ReplyLanguagePolicy.resolve(request, new ReplyLanguagePolicy.State("en", true), List.of());
        assertThat(state).isEqualTo(new ReplyLanguagePolicy.State("zh-TW", true));
        assertThat(ReplyLanguagePolicy.resolve("How do I enable roaming?", state, List.of())).isEqualTo(state);
        assertThat(ReplyLanguagePolicy.resolve("請用英文回答。", state, List.of()).code()).isEqualTo("en");
        assertThat(ReplyLanguagePolicy.resolve("請用簡體中文回答。", state, List.of()).code()).isEqualTo("zh-CN");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "不要用中文回答", "請不要用繁體中文回答", "別用繁體中文回答", "勿用繁體中文",
            "不用繁體中文", "Please do not reply in Traditional Chinese", "「請用繁體中文回答」是什麼意思？"
    })
    void negationsAndQuotesDoNotPinZhTw(String message) {
        assertThat(ReplyLanguagePolicy.isTraditionalChineseLanguageOnlyRequest(message)).isFalse();
        var en = new ReplyLanguagePolicy.State("en", true);
        assertThat(ReplyLanguagePolicy.resolve(message, en, List.of())).isEqualTo(en);
    }

    @Test
    void inlineSwitchAndVietnameseChineseGuardWorkProperly() {
        var en = new ReplyLanguagePolicy.State("en", true);
        String inline = "請用繁體中文回答，如何安裝eSIM？";
        assertThat(ReplyLanguagePolicy.isTraditionalChineseLanguageOnlyRequest(inline)).isFalse();
        assertThat(ReplyLanguagePolicy.resolve(inline, en, List.of()))
                .isEqualTo(new ReplyLanguagePolicy.State("zh-TW", true));

        assertThat(ReplyLanguagePolicy.resolve("Trả lời bằng tiếng Trung nhé.", en, List.of()))
                .isEqualTo(new ReplyLanguagePolicy.State("zh-CN", true));
    }

    @Test
    void outputAssessmentAcceptsValidTraditionalAndRejectsSimplifiedOrForeignLeaks() {
        var zhTw = new ReplyLanguagePolicy.State("zh-TW", false);
        for (String valid : List.of("確認", "取消", "不客氣", "了解", "早安", "晚安",
                "請在台灣或台北使用台幣方案，介面列表沒有任何限制。")) {
            assertThat(OutputLanguageAssessment.assess(valid, zhTw, List.of()))
                    .as(valid).isEqualTo(OutputLanguageAssessment.Result.MATCH);
        }

        for (String leak : List.of("请开启数据漫游。", "請開啟数据漫游。", "谢谢", "Please enable Data Roaming.",
                "請開啟 Cài đặt 中的數據漫遊。")) {
            assertThat(OutputLanguageAssessment.assess(leak, zhTw, List.of()))
                    .as(leak).isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
            assertThatThrownBy(() -> ReplyLanguagePolicy.checkedAnswer(leak, zhTw))
                    .isInstanceOf(ApiException.class)
                    .hasMessageContaining("繁體中文");
        }
    }

    @Test
    void instructionIncludesGlossaryAndAntiAssumptionRule() {
        String instruction = ReplyLanguagePolicy.instruction(new ReplyLanguagePolicy.State("zh-TW", false));
        assertThat(instruction).contains(
                "設定", "行動服務", "行動數據", "行動數據選項", "數據漫遊", "開啟此號碼",
                "允許切換行動數據", "旅遊 eSIM", "飛航模式", "加入 eSIM", "掃描 QR Code",
                "連接", "SIM 卡管理員", "行動網路", "TWD", "HKD", "台灣");
    }

    @Test
    void propertyBundlesAreUtf8WithoutBomAndHaveFullKeyParity() throws Exception {
        for (String path : List.of(
                "/com/blueai/rag/chat/messages_zh_TW.properties",
                "/com/blueai/rag/chat/ui_terms_zh_TW.properties")) {
            try (InputStream stream = getClass().getResourceAsStream(path)) {
                assertThat(stream).as(path).isNotNull();
                byte[] bytes = stream.readAllBytes();
                assertThat(bytes.length).isGreaterThan(0);
                assertThat(bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF)
                        .as("No UTF-8 BOM in %s", path).isFalse();
                String content = new String(bytes, StandardCharsets.UTF_8);
                assertThat(TraditionalChineseLanguage.hasSimplifiedChars(content)).as(path).isFalse();
            }
        }

        var jaMessages = loadProps("/com/blueai/rag/chat/messages_ja.properties");
        var twMessages = loadProps("/com/blueai/rag/chat/messages_zh_TW.properties");
        assertThat(twMessages.keySet()).containsExactlyInAnyOrderElementsOf(jaMessages.keySet()).hasSize(15);

        var cnTerms = loadProps("/com/blueai/rag/chat/ui_terms_zh_CN.properties");
        var twTerms = loadProps("/com/blueai/rag/chat/ui_terms_zh_TW.properties");
        assertThat(twTerms.keySet()).containsExactlyInAnyOrderElementsOf(cnTerms.keySet()).hasSize(23);
    }

    @Test
    void bilingualServiceHandlesBuiltInsQuantitiesCurrenciesErrorsAndZhHkFallback() {
        var zhTw = new ReplyLanguagePolicy.State("zh-TW", true);
        var completion = mock(RagCompletionClient.class);
        var service = new BilingualReplyService(completion, new ObjectMapper());

        assertThat(BilingualReplyService.localizedError("AI_TOKEN_QUOTA_EXHAUSTED", "orig", "zh-HK"))
                .contains("AI 使用額度").doesNotContain("orig");
        assertThat(service.localize("Xin chào! Mình có thể giúp gì cho bạn?", zhTw, false))
                .isEqualTo(ResourceBundle.getBundle("com.blueai.rag.chat.messages", Locale.TRADITIONAL_CHINESE)
                        .getString("greeting"));
        assertThat(service.localize("Bạn muốn hỏi về gói eSIM nào?", zhTw, false))
                .contains("繁體中文");

        String source = "Gói có 10 GB trong 7 ngày, 24 giờ, 2 tuần, 3 tháng, giá 500 TWD và 120 HKD.";
        String validTw = "方案包含 10 GB，可用 7 天、24 小時、2 週與 3 個月，價格為 500 TWD 與 120 HKD。";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + validTw + "\"}");
        assertThat(service.localize(source, zhTw)).isEqualTo(validTw);

        String wrongUnit = "方案包含 10 GB，可用 7 天、24 天、2 週與 3 個月，價格為 500 TWD 與 120 HKD。";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + wrongUnit + "\"}");
        assertThatThrownBy(() -> service.localize(source, zhTw)).isInstanceOf(ApiException.class);

        String scLeak = "方案包含 10 GB，可用 7 天、24 小时、2 週與 3 個月，价格为 500 TWD 与 120 HKD。";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + scLeak + "\"}");
        assertThatThrownBy(() -> service.localize(source, zhTw)).isInstanceOf(ApiException.class);

        var node = new BotStudioDtos.DialogNodeInput(
                "welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                "Xin chào", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0,
                DialogContextReusePolicy.NONE, null, null, null,
                Map.of("zh-HK", new BotStudioDtos.DialogReplyInput("您好，香港用戶！", null, null)));
        var snapshot = new BotSnapshot(1, "bot", "owner", "Bot", "", 1, "vi", "Asia/Ho_Chi_Minh",
                false, "", null, List.of(), List.of(), List.of(node));
        assertThat(service.dialogSnapshot(snapshot, zhTw).dialogNodes().getFirst().responseText())
                .isEqualTo("您好，香港用戶！");
    }

    @Test
    void groundedReplyComposerUiTerminologyNetworkAdviceAndDialogWorkForZhTw() {
        var zhTw = new ReplyLanguagePolicy.State("zh-TW", true);
        for (var reply : List.of(
                GroundedReplyComposer.safeFallback(zhTw),
                GroundedReplyComposer.insufficient(zhTw))) {
            assertThat(TraditionalChineseLanguage.hasSimplifiedLeak(reply.text())).isFalse();
            assertThat(OutputLanguageAssessment.assess(reply.text(), zhTw, List.of()))
                    .isEqualTo(OutputLanguageAssessment.Result.MATCH);
        }

        String normalized = UiTerminology.normalize(
                "請開啟 Cài đặt > Di động > Chuyển vùng dữ liệu，以及 Kết nối > Quản lý SIM > Các mạng di động。",
                zhTw, List.of());
        assertThat(normalized).isEqualTo("請開啟 設定 > 行動服務 > 數據漫遊，以及 連接 > SIM 卡管理員 > 行動網路。");

        assertThat(NetworkControlAdvice.conflatesControls("開啟數據漫遊或允許切換行動數據。")).isTrue();
        assertThat(NetworkControlAdvice.conflatesControls("開啟數據漫遊或允許切換流動數據。")).isTrue();
        assertThat(NetworkControlAdvice.conflatesControls("請開啟數據漫遊。這與允許切換行動數據是不同的設定。")).isFalse();

        var completion = mock(RagCompletionClient.class);
        when(completion.complete(anyList())).thenReturn("開啟數據漫遊或允許切換行動數據。");
        var clarified = new GroundedReplyComposer(completion, new ObjectMapper())
                .compose(List.of(new LlmChatMessage("user", "怎麼設定？")), zhTw, List.of(
                        new RagSourceResponse("doc", "guide.txt", "c1", 1.0, "TWD 300", "USER_DOCUMENT", "READY")));
        assertThat(clarified.status()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        assertThat(TraditionalChineseLanguage.hasSimplifiedLeak(clarified.text())).isFalse();

        assertThat(RagChatReplyBuilder.orderSelectionRetrievalQuery("我要買", zhTw)).contains("購買下單流程", "手機相容性");

        var dialogService = new DialogRuntimeService();
        var cancelResp = dialogService.evaluate(
                new BotSnapshot(1, "b", "o", "Bot", "", 1, "vi", "UTC", true, "", null, List.of(), List.of(), List.of(), true, List.of()),
                new BotStudioDtos.PreviewContext("plan", "destination", "plan", Map.of(), "plan"),
                "重新開始");
        assertThat(cancelResp.context().pendingEntity()).isNull();
    }

    private static Properties loadProps(String path) throws Exception {
        var props = new Properties();
        try (InputStream stream = TraditionalChineseLanguageSupportTest.class.getResourceAsStream(path)) {
            assertThat(stream).as(path).isNotNull();
            props.load(new java.io.InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        return props;
    }
}
