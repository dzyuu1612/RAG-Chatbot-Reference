package com.blueai.product.locale;

import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.pipeline.tier1.ProductCountryMatcher;
import com.blueai.product.model.ProductDataRequirement;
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
class HindiSalesInputTest {
    private static final String FLAG = "blueai.chat.hindi-enabled";
    private String previous;
    private final ProductQueryParser parser = new ProductQueryParser();

    @BeforeEach
    void enableHindi() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @ParameterizedTest
    @ValueSource(strings = {"7 दिन", "७ दिन", "सात दिन", "७"})
    void remembersDestinationAndFindsDuration(String duration) {
        var opening = parser.parse("मुझे जापान का eSIM चाहिए", List.of(), null);
        assertThat(opening.countries()).containsExactly("JP");
        assertThat(opening.details()).contains(ProductAdvisor.Detail.DAYS);

        var followUp = parser.parse(duration, List.of(), opening.continuation());
        assertThat(followUp.countries()).containsExactly("JP");
        assertThat(followUp.days()).isEqualTo(7);
    }

    @Test
    void handlesIndianGroupingBudgetsAmbiguityAndCalendarGuards() {
        var opening = parser.parse("मुझे वियतनाम के लिए eSIM प्लान बताएं", List.of(), null);
        assertThat(opening.countries()).containsExactly("VN");

        var range = parser.parse("7-10 दिन", List.of(), opening.continuation());
        assertThat(range.days()).isNull();
        assertThat(range.details()).contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS);

        for (String badDate : List.of(
                "यात्रा वि.सं. 2083",
                "विक्रम संवत 2083",
                "शक संवत 1948",
                "कल से यात्रा",
                "अगले हफ्ते यात्रा",
                "15 फ़रवरी"
        )) {
            var parsedDate = parser.parse(badDate, List.of(), opening.continuation());
            assertThat(parsedDate.details()).as(badDate).contains(ProductAdvisor.Detail.INVALID_DATES);
        }

        var dateRange = parser.parse("प्रस्थान 15 फरवरी 2027 वापसी 22 फरवरी 2027", List.of(), opening.continuation());
        assertThat(dateRange.days()).isEqualTo(7);
        assertThat(dateRange.details()).contains(ProductAdvisor.Detail.DATE_RANGE)
                .doesNotContain(ProductAdvisor.Detail.INVALID_DATES);

        var indianBudget = parser.parse("बजट 1,00,000 INR", List.of(), opening.continuation());
        assertThat(indianBudget.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("100000"), "INR"));

        var lakhBudget = parser.parse("बजट 1 लाख रुपये", List.of(), opening.continuation());
        assertThat(lakhBudget.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("100000"), "INR"));

        var bareDollar = parser.parse("बजट 500 डॉलर", List.of(), opening.continuation());
        assertThat(bareDollar.budget()).isNull();
        assertThat(bareDollar.details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);

        var nepaliRupee = parser.parse("500 नेपाली रुपये", List.of(), opening.continuation());
        assertThat(nepaliRupee.budget()).isNull();
        assertThat(nepaliRupee.details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
    }

    @Test
    void enforcesDevanagariBoundariesLanguageMaskingDataAndSupportSeparation() {
        assertThat(ProductCountryMatcher.countryCodes("हिंदी में जवाब दें जापान 7 दिन")).containsExactly("JP");
        assertThat(ProductCountryMatcher.countryCodes("नेपाली रुपये में 500")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("जापान नहीं वियतनाम जाना है")).containsExactly("VN");
        assertThat(ProductCountryMatcher.countryCodes("जापान नहीं, लेकिन वियतनाम")).containsExactly("VN");

        var dailyData = parser.parse("मुझे वियतनाम का eSIM 7 दिन २ जीबी प्रति दिन चाहिए", List.of(), null);
        assertThat(dailyData.data().minimumMb()).isEqualByComparingTo("2048");
        assertThat(dailyData.data().period()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);

        var dandaNegatedData = ProductDataRequirement.parse("10 GB नहीं चाहिए।");
        assertThat(dandaNegatedData.ambiguous()).isTrue();
        assertThat(dandaNegatedData.requirement()).isNull();

        var dandaClauseSplit = ProductDataRequirement.parse("नहीं चाहिए। 5 GB कुल डेटा चाहिए");
        assertThat(dandaClauseSplit.requirement()).isNotNull();
        assertThat(dandaClauseSplit.requirement().minimumMb()).isEqualByComparingTo("5120");

        var reqs = parser.parse("मुझे जापान के लिए ३ लोगों के लिए eSIM चाहिए, पूरे समूह का बजट 1,00,000 रुपये", List.of(), null);
        assertThat(reqs.continuation().requirements().quantity()).isEqualTo(3);
        assertThat(reqs.continuation().requirements().groupBudget()).isTrue();
        assertThat(reqs.budget().amount()).isEqualByComparingTo("33333.333333333333");

        assertThat(parser.parse("iPhone पर eSIM इंस्टॉल कैसे करें?", List.of(), dailyData.continuation()).intent()).isFalse();
    }

    @Test
    void rendersLabelsAndHandlesOrderSelectionWithFlagGate() {
        var fact = new ProductFacts("HI-JP-7D", "Japan 7D", Set.of("JP"), 7,
                new ProductFacts.DataAllowance(new BigDecimal("3072"), "MB", ProductFacts.DataAllowance.Period.TOTAL),
                new BigDecimal("101000"), "INR",
                new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1", "SANDBOX", "s1", Instant.now()));
        var hi = new ReplyLanguagePolicy.State("hi-IN", true);
        assertThat(ProductLabels.price(new BigDecimal("1183000"), "INR", "hi-IN")).isEqualTo("1,183,000 INR");
        String reply = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.MATCHES, List.of(fact), Set.of())
                .deterministicReply(hi).orElseThrow();
        assertThat(reply).contains("सिंक किए गए कैटलॉग के प्लान", "HI-JP-7D", "101,000 INR", "SANDBOX");
        assertThat(ProductSelection.displayedSkus(reply)).containsExactly("HI-JP-7D");
        assertThat(OutputLanguageAssessment.assess(reply, hi, List.of("HI-JP-7D", "SANDBOX"))).isEqualTo(OutputLanguageAssessment.Result.MATCH);

        assertThat(ProductSelection.isOrderSelection("मुझे पहला प्लान चाहिए")).isTrue();
        assertThat(ProductSelection.ordinal("मैं विकल्प 2 चुनता हूँ")).isEqualTo(2);
        assertThat(ProductSelection.isOrderSelection("पहला प्लान कितने का है?")).isFalse();
        assertThat(ProductSelection.isOrderSelection("पहला या दूसरा प्लान")).isFalse();
        assertThat(ProductSelection.priceChoice("मैं 1,00,000 INR वाला पैकेज खरीदना चाहता हूँ"))
                .isEqualTo(new ProductSelection.PriceChoice(new BigDecimal("100000"), "INR"));

        System.setProperty(FLAG, "false");
        assertThat(ProductSelection.displayedSkus(reply)).isEmpty();
    }
}
