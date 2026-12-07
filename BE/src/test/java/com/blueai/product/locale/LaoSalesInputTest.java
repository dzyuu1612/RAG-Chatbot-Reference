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
class LaoSalesInputTest {
    private static final String FLAG = "blueai.chat.lao-enabled";
    private String previous;
    private final ProductQueryParser parser = new ProductQueryParser();

    @BeforeEach
    void enableLao() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @ParameterizedTest
    @ValueSource(strings = {"7 ມື້", "໗ ມື້", "ເຈັດມື້", "໗"})
    void remembersDestinationAndFindsDuration(String duration) {
        var opening = parser.parse("ຢາກຊື້ eSIM ໄປຍີ່ປຸ່ນ", List.of(), null);
        assertThat(opening.countries()).containsExactly("JP");
        assertThat(opening.details()).contains(ProductAdvisor.Detail.DAYS);

        var followUp = parser.parse(duration, List.of(), opening.continuation());
        assertThat(followUp.countries()).containsExactly("JP");
        assertThat(followUp.days()).isEqualTo(7);
    }

    @Test
    void preservesLaoVowelAmGuardsBuddhistEraAndHandlesLakBudgets() {
        assertThat(ProductCatalogService.normalize("ກ\u0ecd\u0eb2ປູເຈຍ")).isEqualTo("ກຳປູເຈຍ");
        assertThat(ProductCountryMatcher.countryCodes("ກ\u0ecd\u0eb2ປູເຈຍ")).containsExactly("KH");
        assertThat(ProductCountryMatcher.countryCodes("ພາສາລາວ")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("ຄົນລາວໄປຍີ່ປຸ່ນ")).containsExactly("JP");
        assertThat(ProductCountryMatcher.countryCodes("ບໍ່ໄປຍີ່ປຸ່ນ ໄປຫວຽດນາມ")).containsExactly("VN");
        assertThat(ProductCountryMatcher.countryCodes("ບໍ່ໄປຍີ່ປຸ່ນ ແຕ່ໄປຫວຽດນາມ")).containsExactly("VN");

        var opening = parser.parse("ຢາກຊື້ eSIM ໄປຫວຽດນາມ", List.of(), null);
        for (String badDate : List.of(
                "ເດີນທາງ ວັນທີ 15 ພ.ສ. 2569",
                "15/01/2569",
                "2569-01-15",
                "ມື້ອື່ນ",
                "ອາທິດໜ້າ",
                "ວັນທີ 15"
        )) {
            var parsed = parser.parse(badDate, List.of(), opening.continuation());
            assertThat(parsed.details()).as(badDate).contains(ProductAdvisor.Detail.INVALID_DATES);
        }

        var dateRange = parser.parse("ເດີນທາງໄປ 15 ມັງກອນ 2027 ວັນກັບ 22 ມັງກອນ 2027", List.of(), opening.continuation());
        assertThat(dateRange.days()).isEqualTo(7);
        assertThat(dateRange.details()).contains(ProductAdvisor.Detail.DATE_RANGE)
                .doesNotContain(ProductAdvisor.Detail.INVALID_DATES);

        var lak = parser.parse("ງົບ 1.5 ລ້ານ ກີບ", List.of(), opening.continuation());
        assertThat(lak.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("1500000"), "LAK"));

        var decimalLak = parser.parse("ງົບ 50.5 ກີບ", List.of(), opening.continuation());
        assertThat(decimalLak.budget()).isNull();
        assertThat(decimalLak.details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);

        var thb = parser.parse("ງົບ 500 ບາດ", List.of(), opening.continuation());
        assertThat(thb.budget()).isNull();
        assertThat(thb.details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
    }

    @Test
    void handlesDataUnitsOrdersAndFlagGatedDisplayedSkus() {
        var daily = parser.parse("ຢາກຊື້ eSIM ໄປຍີ່ປຸ່ນ 7 ມື້ 2 ກິກ ຕໍ່ມື້", List.of(), null);
        assertThat(daily.data().minimumMb()).isEqualByComparingTo("2048");
        assertThat(daily.data().period()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);
        assertThat(parser.parse("ຕິດຕັ້ງ eSIM ແນວໃດ", List.of(), daily.continuation()).intent()).isFalse();

        var fact = new ProductFacts("LO-JP-7D", "Japan 7D", Set.of("JP"), 7,
                new ProductFacts.DataAllowance(new BigDecimal("3072"), "MB", ProductFacts.DataAllowance.Period.TOTAL),
                new BigDecimal("500000"), "LAK",
                new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1", "SANDBOX", "s1", Instant.now()));
        var lo = new ReplyLanguagePolicy.State("lo-LA", true);
        String reply = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.MATCHES, List.of(fact), Set.of())
                .deterministicReply(lo).orElseThrow();
        assertThat(reply).contains("ແພັກເກັດຈາກແຄັດຕາລັອກທີ່ຊິງຄ໌ແລ້ວ", "LO-JP-7D", "500.000 LAK", "SANDBOX");
        assertThat(ProductSelection.displayedSkus(reply)).containsExactly("LO-JP-7D");
        assertThat(OutputLanguageAssessment.assess(reply, lo, List.of("LO-JP-7D", "SANDBOX"))).isEqualTo(OutputLanguageAssessment.Result.MATCH);

        assertThat(ProductSelection.isOrderSelection("ຂໍສັ່ງຊື້ແພັກເກັດທຳອິດ")).isTrue();
        assertThat(ProductSelection.ordinal("ຂໍເລືອກແພັກເກັດທີ 2")).isEqualTo(2);
        assertThat(ProductSelection.isOrderSelection("ຂໍແພັກເກັດທຳອິດໄດ້ບໍ່")).isFalse();

        System.setProperty(FLAG, "false");
        assertThat(ProductSelection.displayedSkus(reply)).isEmpty();
    }
}
