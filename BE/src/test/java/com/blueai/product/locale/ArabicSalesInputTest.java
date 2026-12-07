package com.blueai.product.locale;

import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.pipeline.tier1.ProductCountryMatcher;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.pipeline.tier1.ProductQueryParser;
import com.blueai.product.pipeline.tier1.ProductSelection;
import com.blueai.rag.chat.service.OutputLanguageAssessment;
import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class ArabicSalesInputTest {
    private static final String FLAG = "blueai.chat.arabic-enabled";
    private String previous;
    private final ProductQueryParser parser = new ProductQueryParser();

    @BeforeEach
    void enableArabic() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @ParameterizedTest
    @ValueSource(strings = {"يومان", "يومين", "يومان اثنان"})
    void recognizesDualDurationWithoutTodayTrap(String dual) {
        var opening = parser.parse("أريد شراء باقة سفر إلى اليابان", List.of(), null);
        assertThat(opening.countries()).containsExactly("JP");
        assertThat(opening.details()).contains(ProductAdvisor.Detail.DAYS);

        var followUp = parser.parse(dual, List.of(), opening.continuation());
        assertThat(followUp.countries()).containsExactly("JP");
        assertThat(followUp.days()).isEqualTo(2);

        // "اليوم" means "today", never 1 day
        var today = parser.parse("أريد باقة للسفر اليوم إلى اليابان", List.of(), null);
        assertThat(today.days()).isNull();
        assertThat(today.details()).contains(ProductAdvisor.Detail.DAYS);
    }

    @Test
    void enforcesProcliticCountryBoundariesClosedKeyTaMarbutaAndNegations() {
        assertThat(ProductCountryMatcher.countryCodes("أريد باقة لليابان والسعودية والإمارات")).containsExactlyInAnyOrder("JP", "SA", "AE");
        assertThat(ProductCountryMatcher.countryCodes("ولليابان وللإمارات وللولايات المتحدة وللمملكة المتحدة")).containsExactlyInAnyOrder("JP", "AE", "US", "GB");
        assertThat(ProductCountryMatcher.countryCodes("للصين وللهند وللفلبين ولألمانيا ولفيتنام ولتايوان ولكوريا"))
                .containsExactlyInAnyOrder("CN", "IN", "PH", "DE", "VN", "TW", "KR");
        assertThat(ProductCountryMatcher.countryCodes("كوريا الجنوبيه والْيَـابَان")).containsExactlyInAnyOrder("KR", "JP");
        assertThat(ProductCountryMatcher.countryCodes("لا أريد اليابان بل فيتنام")).containsExactly("VN");
        assertThat(ProductCountryMatcher.countryCodes("باللغة العربية")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("نصف قطر الدائرة")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("ريال عماني")).isEmpty();
    }

    @Test
    void enforcesHijriGuardsLevantineDatesAndGccMenaCurrencies() {
        var opening = parser.parse("أريد باقة إلى فيتنام", List.of(), null);
        for (String badDate : List.of(
                "15 رمضان 1447",
                "1 ذو الحجة 1447",
                "1 محرم 1447",
                "غداً",
                "الأسبوع القادم",
                "15 مايو"
        )) {
            var parsed = parser.parse(badDate, List.of(), opening.continuation());
            assertThat(parsed.details()).as(badDate).contains(ProductAdvisor.Detail.INVALID_DATES);
        }

        var dateRange = parser.parse("السفر ١٥ مايو ٢٠٢٦ والعودة ٢٢ نيسان ٢٠٢٦", List.of(), opening.continuation());
        assertThat(dateRange.details()).contains(ProductAdvisor.Detail.INVALID_DATES); // end before start
        var validRange = parser.parse("السفر ١٥ نيسان ٢٠٢٦ والعودة ٢٢ مايو ٢٠٢٦", List.of(), opening.continuation());
        assertThat(validRange.days()).isEqualTo(37);
        assertThat(validRange.details()).contains(ProductAdvisor.Detail.DATE_RANGE)
                .doesNotContain(ProductAdvisor.Detail.INVALID_DATES);

        assertThat(parser.parse("ميزانية ٥٠ ريال سعودي", List.of(), opening.continuation()).budget())
                .isEqualTo(new ProductCatalogService.Budget(new BigDecimal("50"), "SAR"));
        assertThat(parser.parse("ميزانية 100 درهم إماراتي", List.of(), opening.continuation()).budget())
                .isEqualTo(new ProductCatalogService.Budget(new BigDecimal("100"), "AED"));
        assertThat(parser.parse("ميزانية 1.500 دينار كويتي", List.of(), opening.continuation()).budget())
                .isEqualTo(new ProductCatalogService.Budget(new BigDecimal("1.500"), "KWD"));

        for (String bare : List.of("ميزانية 50 ريال", "ميزانية 50 درهم", "ميزانية 10 دينار", "ميزانية 500 جنيه")) {
            var pending = parser.parse(bare, List.of(), opening.continuation());
            assertThat(pending.budget()).as(bare).isNull();
            assertThat(pending.details()).as(bare).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
        }
    }

    @Test
    void enforcesAsciiLatinPriceFormattingArabicDayPluralsDualSuppressionAndFlagGate() {
        assertThat(ProductLabels.price(new BigDecimal("1183000"), "VND", "ar-SA"))
                .isEqualTo("1,183,000 VND");

        var oneDay = new ProductFacts("AR-1D", "Japan 1D", Set.of("JP"), 1,
                new ProductFacts.DataAllowance(new BigDecimal("1024"), "MB", ProductFacts.DataAllowance.Period.TOTAL),
                new BigDecimal("50"), "SAR",
                new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1", "SANDBOX", "s1", Instant.now()));
        var twoDays = new ProductFacts("AR-2D", "Japan 2D", Set.of("JP"), 2,
                new ProductFacts.DataAllowance(new BigDecimal("2048"), "MB", ProductFacts.DataAllowance.Period.TOTAL),
                new BigDecimal("80"), "SAR",
                new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1", "SANDBOX", "s1", Instant.now()));
        var thirtyDays = new ProductFacts("AR-30D", "Japan 30D", Set.of("JP"), 30,
                new ProductFacts.DataAllowance(new BigDecimal("10240"), "MB", ProductFacts.DataAllowance.Period.TOTAL),
                new BigDecimal("1183000"), "VND",
                new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1", "SANDBOX", "s1", Instant.now()));

        assertThat(ProductLabels.name(oneDay, "ar-SA")).endsWith("يوم واحد");
        assertThat(ProductLabels.name(twoDays, "ar-SA")).endsWith("يومان");
        assertThat(ProductLabels.name(thirtyDays, "ar-SA")).endsWith("30 يوماً");

        var ar = new ReplyLanguagePolicy.State("ar-SA", true);
        String reply = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.MATCHES, List.of(thirtyDays), Set.of())
                .deterministicReply(ar).orElseThrow();
        assertThat(reply).contains("الباقات المتوفرة في الكتالوج المتزامن", "AR-30D", "1,183,000 VND", "30 يوماً", "SANDBOX");
        assertThat(ProductSelection.displayedSkus(reply)).containsExactly("AR-30D");
        assertThat(OutputLanguageAssessment.assess(reply, ar, List.of("AR-30D", "SANDBOX"))).isEqualTo(OutputLanguageAssessment.Result.MATCH);

        // Dual choice and question marks must NEVER close an order
        assertThat(ProductSelection.isOrderSelection("أريد الباقتين")).isFalse();
        assertThat(ProductSelection.isOrderSelection("الخيارين")).isFalse();
        assertThat(ProductSelection.ordinal("أريد الباقتين")).isNull();
        assertThat(ProductSelection.isOrderSelection("كم سعر الباقة الأولى؟")).isFalse();
        assertThat(ProductSelection.isOrderSelection("أختار الباقة الأولى")).isTrue();
        assertThat(ProductSelection.priceChoice("أختار الباقة بسعر 50 ريال سعودي"))
                .isEqualTo(new ProductSelection.PriceChoice(new BigDecimal("50"), "SAR"));

        System.setProperty(FLAG, "false");
        assertThat(ProductSelection.displayedSkus(reply)).isEmpty();
    }
}
