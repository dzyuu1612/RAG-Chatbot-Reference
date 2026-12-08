package com.blueai.product.locale;

import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.pipeline.tier1.ProductCountryMatcher;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.pipeline.tier1.ProductQueryParser;
import com.blueai.product.pipeline.tier1.ProductSelection;
import com.blueai.rag.chat.locale.OutputLanguageAssessment;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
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
class KhmerSalesInputTest {
    private static final String FLAG = "blueai.chat.khmer-enabled";
    private String previous;
    private final ProductQueryParser parser = new ProductQueryParser();

    @BeforeEach
    void enableKhmer() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @ParameterizedTest
    @ValueSource(strings = {"7 ថ្ងៃ", "៧ ថ្ងៃ", "ប្រាំពីរ ថ្ងៃ", "៧"})
    void remembersDestinationAndFindsDuration(String duration) {
        var opening = parser.parse("ចង់ទិញ eSIM ទៅជប៉ុន", List.of(), null);
        assertThat(opening.countries()).containsExactly("JP");
        assertThat(opening.details()).contains(ProductAdvisor.Detail.DAYS);

        var followUp = parser.parse(duration, List.of(), opening.continuation());
        assertThat(followUp.countries()).containsExactly("JP");
        assertThat(followUp.days()).isEqualTo(7);
    }

    @Test
    void stripsZwspGuardsBuddhistEraAndHandlesKhrBudgets() {
        assertThat(ProductCatalogService.normalize("កូរ៉េ\u200Bខាង\u200Bត្បូង")).isEqualTo("កូរ៉េខាងត្បូង");
        assertThat(ProductCountryMatcher.countryCodes("កូរ៉េ\u200Bខាង\u200Bត្បូង")).containsExactly("KR");
        assertThat(ProductCountryMatcher.countryCodes("ភាសាខ្មែរ")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("ជនជាតិកម្ពុជាទៅជប៉ុន")).containsExactly("JP");
        assertThat(ProductCountryMatcher.countryCodes("មិនទៅជប៉ុន ទៅវៀតណាម")).containsExactly("VN");

        var opening = parser.parse("ចង់ទិញ eSIM ទៅវៀតណាម", List.of(), null);
        for (String badDate : List.of(
                "ថ្ងៃទី ១៥ ព.ស. ២៥៦៩",
                "15/01/2569",
                "2569-01-15",
                "ស្អែក",
                "សប្តាហ៍ក្រោយ",
                "ថ្ងៃទី ១៥"
        )) {
            var parsed = parser.parse(badDate, List.of(), opening.continuation());
            assertThat(parsed.details()).as(badDate).contains(ProductAdvisor.Detail.INVALID_DATES);
        }

        var dateRange = parser.parse("ចេញដំណើរ 15 មករា 2027 ត្រឡប់ 22 មករា 2027", List.of(), opening.continuation());
        assertThat(dateRange.days()).isEqualTo(7);
        assertThat(dateRange.details()).contains(ProductAdvisor.Detail.DATE_RANGE)
                .doesNotContain(ProductAdvisor.Detail.INVALID_DATES);

        var khr = parser.parse("ថវិកា 2 សែន រៀល", List.of(), opening.continuation());
        assertThat(khr.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("200000"), "KHR"));

        var decimalKhr = parser.parse("ថវិកា 20.5 រៀល", List.of(), opening.continuation());
        assertThat(decimalKhr.budget()).isNull();
        assertThat(decimalKhr.details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);

        var thb = parser.parse("ថវិកា 500 បាត", List.of(), opening.continuation());
        assertThat(thb.budget()).isNull();
        assertThat(thb.details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
    }

    @Test
    void handlesDataUnitsOrdersAndFlagGatedDisplayedSkus() {
        var daily = parser.parse("ចង់ទិញ eSIM ទៅជប៉ុន 7 ថ្ងៃ 2 ជីហ្គាបៃ ក្នុងមួយថ្ងៃ", List.of(), null);
        assertThat(daily.data().minimumMb()).isEqualByComparingTo("2048");
        assertThat(daily.data().period()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);
        assertThat(parser.parse("ដំឡើង eSIM យ៉ាងម៉េច", List.of(), daily.continuation()).intent()).isFalse();

        var fact = new ProductFacts("KM-JP-7D", "Japan 7D", Set.of("JP"), 7,
                new ProductFacts.DataAllowance(new BigDecimal("3072"), "MB", ProductFacts.DataAllowance.Period.TOTAL),
                new BigDecimal("200000"), "KHR",
                new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1", "SANDBOX", "s1", Instant.now()));
        var km = new ReplyLanguagePolicy.State("km-KH", true);
        assertThat(ProductLabels.price(new BigDecimal("200000"), "KHR", "km-KH")).isEqualTo("200,000 KHR");
        assertThat(ProductLabels.price(new BigDecimal("12.50"), "USD", "km-KH")).isEqualTo("12.5 USD");
        String reply = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.MATCHES, List.of(fact), Set.of())
                .deterministicReply(km).orElseThrow();
        assertThat(reply).contains("កញ្ចប់ពីកាតាឡុកដែលបានធ្វើសមកាលកម្ម", "KM-JP-7D", "200,000 KHR", "SANDBOX");
        assertThat(ProductSelection.displayedSkus(reply)).containsExactly("KM-JP-7D");
        assertThat(OutputLanguageAssessment.assess(reply, km, List.of("KM-JP-7D", "SANDBOX"))).isEqualTo(OutputLanguageAssessment.Result.MATCH);

        assertThat(ProductSelection.isOrderSelection("សុំបញ្ជាទិញកញ្ចប់ដំបូង")).isTrue();
        assertThat(ProductSelection.ordinal("សុំជ្រើសរើសកញ្ចប់ទី ២")).isEqualTo(2);
        assertThat(ProductSelection.isOrderSelection("សុំកញ្ចប់ដំបូងបានទេ")).isFalse();

        System.setProperty(FLAG, "false");
        assertThat(ProductSelection.displayedSkus(reply)).isEmpty();
    }
}
