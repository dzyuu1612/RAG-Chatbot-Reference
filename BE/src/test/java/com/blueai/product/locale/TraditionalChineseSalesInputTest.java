package com.blueai.product.locale;

import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.pipeline.tier1.ProductBudgetInput;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.pipeline.tier3.ProductCatalogToolAgent;
import com.blueai.product.pipeline.tier1.ProductCountryMatcher;
import com.blueai.product.model.ProductDataRequirement;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.pipeline.tier1.ProductQueryParser;
import com.blueai.product.model.ProductSalesFlow;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.product.pipeline.tier1.ProductSelection;
import com.blueai.rag.chat.locale.OutputLanguageAssessment;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.rag.chat.locale.languages.TraditionalChineseLanguage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class TraditionalChineseSalesInputTest {
    private static final String FLAG = "blueai.chat.traditional-chinese-enabled";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\d+}");
    private String previous;
    private final ProductQueryParser parser = new ProductQueryParser();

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
    void masksCurrencyLanguageAndNationalityAndParsesDestinationsCorrectly() {
        var nationalityQuery = parser.parse("我是台灣人，想去日本 7 天，請推薦 eSIM 方案", List.of(), null);
        assertThat(nationalityQuery.intent()).isTrue();
        assertThat(nationalityQuery.countries()).containsExactly("JP");
        assertThat(nationalityQuery.days()).isEqualTo(7);

        var budgetQuery = parser.parse("預算 20 萬越南盾，去日本 7 天 eSIM 方案", List.of(), null);
        assertThat(budgetQuery.intent()).isTrue();
        assertThat(budgetQuery.countries()).containsExactly("JP");
        assertThat(budgetQuery.days()).isEqualTo(7);
        assertThat(budgetQuery.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("200000"), "VND"));

        assertThat(ProductCountryMatcher.countryCodes("請用臺灣中文回答")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("請用繁體中文回答，我想去新加坡幣預算")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("新幣 100 澳大利亞元 50 加拿大元 30 越南語 英語 日語")).isEmpty();
        assertThat(parser.parse("請用臺灣中文回答", List.of(), null).intent()).isFalse();

        assertThat(ProductCountryMatcher.countryCodes("想去臺灣 台灣 南韓 韓國 紐西蘭 澳洲 義大利 荷蘭 星加坡 中國大陸"))
                .containsExactlyInAnyOrder("TW", "KR", "NZ", "AU", "IT", "NL", "SG", "CN");
        assertThat(ProductCountryMatcher.countryCodes("大陸旅遊")).containsExactly("CN");

        assertThat(ProductCountryMatcher.countryInput("不要去日本，不含韓國，只要去越南", true, false).included())
                .containsExactly("VN");
    }

    @Test
    void normalizesCurrenciesAndChineseMultipliersWithoutFxConversion() {
        assertThat(TraditionalChineseSalesInput.money("20萬越南盾")).isEqualTo("200000 vnd");
        assertThat(TraditionalChineseSalesInput.money("1萬5千越南盾")).isEqualTo("15000 vnd");
        assertThat(TraditionalChineseSalesInput.money("500台幣")).isEqualTo("500 twd");
        assertThat(TraditionalChineseSalesInput.money("NT$ 500")).isEqualTo("twd 500");
        assertThat(TraditionalChineseSalesInput.money("HK$ 200")).isEqualTo("hkd 200");
        assertThat(TraditionalChineseSalesInput.money("1000新台幣 300美金 100歐元 5000日圓 10000韓圜 200人民幣"))
                .contains("1000 twd", "300 usd", "100 eur", "5000 jpy", "10000 krw", "200 cny");

        var twdQuery = parser.parse("去日本 7 天 eSIM 方案，預算 500台幣", List.of(), null);
        assertThat(twdQuery.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("500"), "TWD"));

        var ntQuery = parser.parse("去日本 7 天 eSIM 方案，預算 NT$ 500", List.of(), null);
        assertThat(ntQuery.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("500"), "TWD"));

        var hkQuery = parser.parse("去日本 7 天 eSIM 方案，預算 HK$ 200", List.of(), null);
        assertThat(hkQuery.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("200"), "HKD"));

        var compositeVnd = parser.parse("去日本 7 天 eSIM 方案，預算 1萬5千越南盾", List.of(), null);
        assertThat(compositeVnd.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("15000"), "VND"));

        var malformedBudget = new ProductBudgetInput.State();
        assertThat(malformedBudget.accepts("兩千三千台幣")).isTrue();
        malformedBudget.apply("兩千三千台幣");
        assertThat(malformedBudget.pending).isTrue();
        assertThat(malformedBudget.value()).isNull();
    }

    @Test
    void handlesUnlimitedDataCalendarMonthWeeksAndSalesRequirements() {
        var unlimited = parser.parse("想找日本 2週 吃到飽 eSIM 方案", List.of(), null);
        assertThat(unlimited.intent()).isTrue();
        assertThat(unlimited.countries()).containsExactly("JP");
        assertThat(unlimited.days()).isEqualTo(14);
        assertThat(unlimited.data().unlimited()).isTrue();

        var month = parser.parse("想去日本 1個月 eSIM 方案", List.of(), null);
        assertThat(month.details()).contains(ProductAdvisor.Detail.CALENDAR_MONTH);

        assertThat(ProductDataRequirement.parse("無限上網").requirement().unlimited()).isTrue();
        assertThat(ProductDataRequirement.parse("單日 2 GB").requirement().period())
                .isEqualTo(ProductFacts.DataAllowance.Period.DAILY);
        assertThat(ProductDataRequirement.parse("取消數據限制").remove()).isTrue();
        assertThat(ProductDataRequirement.parse("不限流量要求").remove()).isTrue();
        assertThat(ProductDataRequirement.parse("不用限制流量").remove()).isTrue();

        var reqs = ProductSalesRequirements.update(ProductSalesRequirements.empty(), "2 人 需要加值 可以開熱點分享網路嗎", true);
        assertThat(reqs.quantity()).isEqualTo(2);
        assertThat(reqs.topUpRequired()).isTrue();
        assertThat(reqs.pending()).contains(ProductSalesRequirements.Clarification.CAPABILITIES);

        var cleared = ProductSalesRequirements.update(reqs, "不用條件", true);
        assertThat(cleared.topUpRequired()).isNull();
        assertThat(cleared.pending()).doesNotContain(ProductSalesRequirements.Clarification.CAPABILITIES);

        assertThat(ProductSalesFlow.browse("查看全部方案")).isTrue();
        assertThat(ProductSalesFlow.next("更多方案")).isTrue();
        assertThat(ProductSalesFlow.next("看更多")).isTrue();
        assertThat(ProductSalesFlow.bareDays("對，7")).isEqualTo(7);
        assertThat(parser.parse("對，7 天", List.of(), month.continuation()).days()).isEqualTo(7);
        assertThat(ProductSalesFlow.unclearDays("還不確定")).isTrue();
        assertThat(ProductSalesFlow.quantityChange("換成 500台幣")).isTrue();
        assertThat(ProductSalesFlow.quantityChange("改成 2 週")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "檢查裝置支援eSIM嗎",
            "怎麼檢查手機相容性",
            "我的 iPhone 有電信鎖嗎",
            "沒有訊號無法連線怎麼辦",
            "剛抵達日本但無法開通 eSIM"
    })
    void routesTraditionalChineseSupportQueriesOutOfSalesPath(String question) {
        var query = parser.parse(question, List.of(), null);
        assertThat(query.intent()).isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "我要第二個方案|2|NONE",
            "訂這個|0|NONE",
            "選這個|0|NONE",
            "買這個|0|NONE",
            "就要這個|0|NONE",
            "確認下單|0|NONE",
            "請確認下單|0|NONE",
            "我要流量最高的方案|0|HIGHEST_DATA",
            "選網路最多的方案|0|HIGHEST_DATA",
            "買上網量最多的方案|0|HIGHEST_DATA",
            "選容量最大的方案|0|HIGHEST_DATA"
    })
    void recognizesTraditionalChineseOrderSelectionPhrases(String text, int expectedOrdinal, ProductSelection.Preference expectedPref) {
        assertThat(ProductSelection.isOrderSelection(text)).as(text).isTrue();
        if (expectedOrdinal > 0) {
            assertThat(ProductSelection.ordinal(text)).isEqualTo(expectedOrdinal);
        }
        assertThat(ProductSelection.preference(text)).isEqualTo(expectedPref);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "這個方案多少錢？",
            "哪個方案流量最高？",
            "第二個方案的價錢是多少？",
            "最便宜的方案費用是多少？"
    })
    void excludesTraditionalChineseQuestionsFromOrderSelection(String question) {
        assertThat(ProductSelection.isOrderSelection(question)).as(question).isFalse();
    }

    @Test
    void preservesZhTwAndZhHkThroughLabelsRendererAndSandboxNotice() {
        assertThat(ProductLabels.locale("zh-TW")).isEqualTo(Locale.TRADITIONAL_CHINESE);
        assertThat(ProductLabels.locale("zh-HK")).isEqualTo(Locale.TRADITIONAL_CHINESE);
        assertThat(ProductLabels.locale("zh-Hant")).isEqualTo(Locale.TRADITIONAL_CHINESE);
        assertThat(ProductLabels.locale("zh_tw")).isEqualTo(Locale.TRADITIONAL_CHINESE);
        assertThat(ProductLabels.locale("zh-CN")).isEqualTo(Locale.SIMPLIFIED_CHINESE);

        var zhTw = new ReplyLanguagePolicy.State("zh-TW", true);
        var zhHk = new ReplyLanguagePolicy.State("zh-HK", true);
        assertThat(zhHk.code()).isEqualTo("zh-TW");

        String sandboxTw = ProductCatalogToolAgent.sandboxNotice(zhTw);
        String sandboxHk = ProductCatalogToolAgent.sandboxNotice(zhHk);
        assertThat(sandboxTw).isEqualTo("以上為 SANDBOX 測試資料，並非已核實的正式報價。");
        assertThat(sandboxHk).isEqualTo(sandboxTw);
        assertThat(TraditionalChineseLanguage.hasSimplifiedChars(sandboxTw)).isFalse();

        ProductFacts jpFact = new ProductFacts(
                "JP-TW-7D",
                "Japan 5GB 7D",
                Set.of("JP"),
                7,
                new ProductFacts.DataAllowance(BigDecimal.valueOf(5120), "MB", ProductFacts.DataAllowance.Period.TOTAL, false),
                new BigDecimal("500"),
                "TWD",
                new ProductFacts.Provenance("https://sandbox.example/api", "SANDBOX", "snap-1", Instant.now()),
                new ProductFacts.Conditions(Set.of("4G", "5G"), false)
        );
        var listGrounding = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.MATCHES,
                List.of(jpFact), Set.of(), new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null), null);
        String listReply = listGrounding.deterministicReply(zhTw).orElseThrow();
        assertThat(listReply).contains("已同步目錄中的方案（1 個選項）：", "500 TWD", "支援行動網路：4G/5G",
                "不支援加值", "以上為 SANDBOX 測試資料，並非已核實的正式報價。");
        assertThat(TraditionalChineseLanguage.hasSimplifiedChars(listReply)).isFalse();
        assertThat(ProductSelection.displayedSkus(listReply)).containsExactly("JP-TW-7D");

        var orderGrounding = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.MATCHES,
                List.of(jpFact), Set.of(ProductAdvisor.Detail.ORDER_SELECTION),
                new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null), null);
        String orderReply = orderGrounding.deterministicReply(zhTw).orElseThrow();
        assertThat(orderReply).contains("您已選擇以下已同步目錄中的 eSIM 方案：", "已選方案編號：JP-TW-7D");
        assertThat(TraditionalChineseLanguage.hasSimplifiedChars(orderReply)).isFalse();
        assertThat(ProductSelection.displayedSkus(orderReply)).containsExactly("JP-TW-7D");
        assertThat(OutputLanguageAssessment.assess(
                ProductLabels.label("zh-TW", "reply.orderSelected") + " "
                        + ProductLabels.label("zh-TW", "reply.orderNextStep").replace("{0}", "JP-TW-7D"),
                zhTw, List.of("JP-TW-7D"))).isEqualTo(OutputLanguageAssessment.Result.MATCH);
    }

    @Test
    void bundlesHaveUtf8NoBomZeroSimplifiedLeaksAndExactKeyPlaceholderParity() throws Exception {
        assertBundleParity("/com/blueai/product/labels_zh.properties", "/com/blueai/product/labels_zh_TW.properties", 63);
        assertBundleParity("/com/blueai/rag/chat/messages_ja.properties", "/com/blueai/rag/chat/messages_zh_TW.properties", 15);
        assertBundleParity("/com/blueai/rag/chat/ui_terms_zh_CN.properties", "/com/blueai/rag/chat/ui_terms_zh_TW.properties", 23);
    }

    private static void assertBundleParity(String referencePath, String targetPath, int expectedCount) throws Exception {
        try (InputStream stream = TraditionalChineseSalesInputTest.class.getResourceAsStream(targetPath)) {
            assertThat(stream).as(targetPath).isNotNull();
            byte[] bytes = stream.readAllBytes();
            assertThat(bytes.length).isGreaterThan(0);
            assertThat(bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF)
                    .as("No UTF-8 BOM in %s", targetPath).isFalse();
            String content = new String(bytes, StandardCharsets.UTF_8);
            assertThat(TraditionalChineseLanguage.hasSimplifiedChars(content))
                    .as("No simplified chars in %s", targetPath).isFalse();
        }

        Properties reference = loadProps(referencePath);
        Properties target = loadProps(targetPath);
        assertThat(target.keySet()).containsExactlyInAnyOrderElementsOf(reference.keySet()).hasSize(expectedCount);

        for (String key : reference.stringPropertyNames()) {
            Set<String> refPlaceholders = placeholders(reference.getProperty(key));
            Set<String> targetPlaceholders = placeholders(target.getProperty(key));
            assertThat(targetPlaceholders).as("Placeholders for %s in %s", key, targetPath)
                    .containsExactlyInAnyOrderElementsOf(refPlaceholders);
        }
    }

    private static Properties loadProps(String path) throws Exception {
        Properties props = new Properties();
        try (InputStream stream = TraditionalChineseSalesInputTest.class.getResourceAsStream(path)) {
            assertThat(stream).as(path).isNotNull();
            props.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        return props;
    }

    private static Set<String> placeholders(String text) {
        Set<String> found = new LinkedHashSet<>();
        Matcher matcher = PLACEHOLDER.matcher(text == null ? "" : text);
        while (matcher.find()) {
            found.add(matcher.group());
        }
        return found;
    }
}
