package com.blueai.product.locale;

import com.blueai.product.pipeline.tier1.ProductBudgetInput;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.pipeline.tier1.ProductSelection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class LaoKhmerSalesInputUnitTest {
    private static final String LAO_FLAG = "blueai.chat.lao-enabled";
    private static final String KHMER_FLAG = "blueai.chat.khmer-enabled";
    private String prevLao;
    private String prevKhmer;

    @BeforeEach
    void enableFlags() {
        prevLao = System.getProperty(LAO_FLAG);
        prevKhmer = System.getProperty(KHMER_FLAG);
        System.setProperty(LAO_FLAG, "true");
        System.setProperty(KHMER_FLAG, "true");
    }

    @AfterEach
    void restoreFlags() {
        if (prevLao == null) System.clearProperty(LAO_FLAG);
        else System.setProperty(LAO_FLAG, prevLao);
        if (prevKhmer == null) System.clearProperty(KHMER_FLAG);
        else System.setProperty(KHMER_FLAG, prevKhmer);
    }

    @Test
    void laoDigitsNumbersDurationsAndDates() {
        assertThat(LaoSalesInput.normalizeDigits("໗ ມື້ ກ\u0ecd\u0eb2ປູເຈຍ ຫນຶ່ງ")).isEqualTo("7 ມື້ ກຳປູເຈຍ ໜຶ່ງ");
        assertThat(LaoSalesInput.durations("໗ ມື້")).contains("7 days");
        assertThat(LaoSalesInput.durations("ຫນຶ່ງ ມື້")).contains("1 days");
        assertThat(LaoSalesInput.durations("ຊາວມື້")).contains("20 days");
        assertThat(LaoSalesInput.durations("ຊາວເອັດມື້")).contains("21 days");
        assertThat(LaoSalesInput.durations("ສາມສິບເອັດມື້")).contains("31 days");
        assertThat(LaoSalesInput.durations("2 ອາທິດ")).contains("2 weeks");
        assertThat(LaoSalesInput.durations("1 ເດືອນ")).contains("1 month");
        assertThat(LaoSalesInput.durations("2 ເດືອນ")).contains("2 months");
        assertThat(LaoSalesInput.bareDays("໗ ມື້")).isNull();
        assertThat(LaoSalesInput.bareDays("໗")).isEqualTo(7);
        assertThat(LaoSalesInput.bareDays("ຊາວເອັດ")).isEqualTo(21);

        assertThat(LaoSalesInput.ambiguousDuration("7-10 ມື້")).isTrue();
        assertThat(LaoSalesInput.ambiguousDuration("ສອງສາມມື້")).isTrue();
        assertThat(LaoSalesInput.ambiguousDuration("ປະມານ 7 ມື້")).isTrue();
        assertThat(LaoSalesInput.ambiguousDuration("ມື້ເຄິ່ງ")).isTrue();

        assertThat(LaoSalesInput.mentionsDate("ເດີນທາງ ວັນທີ 15 ພ.ສ. 2569")).isTrue();
        assertThat(LaoSalesInput.hasNonGregorianCalendar("ເດີນທາງ ພ.ສ. 2569")).isTrue();
        assertThat(LaoSalesInput.hasNonGregorianCalendar("7 ມື້")).isFalse();
    }

    @Test
    void laoMoneyDataDestinationsAndSelections() {
        assertThat(LaoSalesInput.money("ງົບ 500 ພັນ ກີບ")).isEqualTo("budget 500000 lak");
        assertThat(LaoSalesInput.money("ງົບ 5 ແສນ ກີບ")).isEqualTo("budget 500000 lak");
        assertThat(LaoSalesInput.money("ງົບ 1.5 ລ້ານ ກີບ")).isEqualTo("budget 1500000 lak");
        assertThat(LaoSalesInput.money("₭ 50000")).isEqualTo("lak 50000");
        assertThat(LaoSalesInput.money("ງົບ 20 ໂດລາສະຫະລັດ")).isEqualTo("budget 20 usd");
        assertThat(LaoSalesInput.money("ງົບ 20 ໂດລາ")).isEqualTo("budget 20 dollars");
        assertThat(LaoSalesInput.money("ງົບ $20")).isEqualTo("budget $20");
        assertThat(LaoSalesInput.money("ງົບ 500 ບາດ")).isEqualTo(LaoSalesInput.UNCONFIRMED_CURRENCY);
        assertThat(LaoSalesInput.money("ງົບ 500 THB")).isEqualTo(LaoSalesInput.UNCONFIRMED_CURRENCY);

        var dollarState = new ProductBudgetInput.State();
        dollarState.apply(LaoSalesInput.money("ງົບ 20 ໂດລາ"));
        assertThat(dollarState.value()).isNull();
        assertThat(dollarState.pending).isTrue();

        var usdState = new ProductBudgetInput.State();
        usdState.apply(LaoSalesInput.money("ງົບ 20 ໂດລາສະຫະລັດ"));
        assertThat(usdState.value()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("20"), "USD"));

        assertThat(LaoSalesInput.dataUnits("2 ກິກ ຕໍ່ມື້")).contains("2 gb", "daily");
        assertThat(LaoSalesInput.dataUnits("ເນັດບໍ່ຈຳກັດ")).contains("unlimited data");

        assertThat(LaoSalesInput.maskLanguageMentions("ຕອບເປັນພາສາລາວ")).doesNotContain("ລາວ");
        assertThat(LaoSalesInput.destinations("ພາສາລາວ")).doesNotContain("laos");
        assertThat(LaoSalesInput.destinations("ຄົນລາວໄປຍີ່ປຸ່ນ")).contains("japan").doesNotContain("laos");
        assertThat(LaoSalesInput.destinations("ລາວໆ 7 ມື້")).doesNotContain("laos");
        assertThat(LaoSalesInput.destinations("ບໍ່ໄປຍີ່ປຸ່ນ ໄປຫວຽດນາມ")).contains("not japan", "vietnam");
        assertThat(LaoSalesInput.destinationOnly("ຍີ່ປຸ່ນເຈົ້າ")).isTrue();
        assertThat(LaoSalesInput.destinationOnly("ພາສາລາວ")).isFalse();

        assertThat(LaoSalesInput.isProduct("ຂໍຊື້ eSIM")).isTrue();
        assertThat(LaoSalesInput.wantsAdvice("ຢາກຊື້ eSIM ໄປຍີ່ປຸ່ນ")).isTrue();
        assertThat(LaoSalesInput.hybridSignal("ແນະນຳແພັກເກັດ")).isTrue();
        assertThat(LaoSalesInput.availability("ມີ eSIM ໄປຍີ່ປຸ່ນບໍ່")).isTrue();
        assertThat(LaoSalesInput.support("ຕິດຕັ້ງ eSIM ແນວໃດ")).isTrue();
        assertThat(LaoSalesInput.asksToListAgain("ຂໍເບິ່ງລາຍການອີກຄັ້ງ")).isTrue();
        assertThat(LaoSalesInput.greeting("ສະບາຍດີເຈົ້າ")).isTrue();
        assertThat(LaoSalesInput.yes("ເຈົ້າ")).isTrue();
        assertThat(LaoSalesInput.yes("ໂດຍ")).isTrue();
        assertThat(LaoSalesInput.yes("ແມ່ນແລ້ວ")).isTrue();
        assertThat(LaoSalesInput.no("ບໍ່ເອົາ")).isTrue();
        assertThat(LaoSalesInput.acknowledgement("ຂອບໃຈຫຼາຍໆ")).isTrue();

        assertThat(LaoSalesInput.ordinal("ຂໍເລືອກແພັກເກັດທຳອິດ")).isEqualTo(1);
        assertThat(LaoSalesInput.ordinal("ຂໍເລືອກແພັກເກັດທີ 2")).isEqualTo(2);
        assertThat(LaoSalesInput.confirmedChoice("ຂໍສັ່ງຊື້ແພັກເກັດເນັດບໍ່ຈຳກັດ")).isTrue();
        assertThat(LaoSalesInput.confirmedChoice("ຂໍແພັກເກັດທຳອິດໄດ້ບໍ່")).isFalse();
        assertThat(LaoSalesInput.bareOrder("ຕົກລົງສັ່ງຊື້ເລີຍເຈົ້າ")).isTrue();
        assertThat(LaoSalesInput.thisPlan("ເອົາແພັກເກັດນີ້")).isTrue();
        assertThat(LaoSalesInput.priceChoice("ຂໍຊື້ແພັກເກັດລາຄາ 121,000 ດົງ"))
                .isEqualTo(new ProductSelection.PriceChoice(new BigDecimal("121000"), "VND"));
        assertThat(LaoSalesInput.priceChoice("ຂໍຊື້ແພັກເກັດລາຄາ 20 ໂດລາ"))
                .isEqualTo(new ProductSelection.PriceChoice(null, null));

        System.setProperty(LAO_FLAG, "false");
        assertThat(LaoSalesInput.enabled("ສະບາຍດີ")).isFalse();
    }

    @Test
    void khmerDigitsNumbersDurationsAndDates() {
        assertThat(KhmerSalesInput.normalizeDigits("៧ ថ្ងៃ កូរ៉េ\u200Bខាង\u200Bត្បូង")).isEqualTo("7 ថ្ងៃ កូរ៉េខាងត្បូង");
        assertThat(KhmerSalesInput.durations("៧ ថ្ងៃ")).contains("7 days");
        assertThat(KhmerSalesInput.durations("ប្រាំមួយ ថ្ងៃ")).contains("6 days");
        assertThat(KhmerSalesInput.durations("ដប់ប្រាំពីរ ថ្ងៃ")).contains("17 days");
        assertThat(KhmerSalesInput.durations("ម្ភៃថ្ងៃ")).contains("20 days");
        assertThat(KhmerSalesInput.durations("សាមសិបមួយថ្ងៃ")).contains("31 days");
        assertThat(KhmerSalesInput.durations("2 សប្តាហ៍")).contains("2 weeks");
        assertThat(KhmerSalesInput.durations("2 សប្ដាហ៍")).contains("2 weeks");
        assertThat(KhmerSalesInput.durations("1 ខែ")).contains("1 month");
        assertThat(KhmerSalesInput.durations("2 ខែ")).contains("2 months");
        assertThat(KhmerSalesInput.bareDays("៧ ថ្ងៃ")).isNull();
        assertThat(KhmerSalesInput.bareDays("៧")).isEqualTo(7);
        assertThat(KhmerSalesInput.bareDays("ម្ភៃមួយ")).isEqualTo(21);

        assertThat(KhmerSalesInput.ambiguousDuration("7-10 ថ្ងៃ")).isTrue();
        assertThat(KhmerSalesInput.ambiguousDuration("ពីរបីថ្ងៃ")).isTrue();
        assertThat(KhmerSalesInput.ambiguousDuration("ប្រហែល 7 ថ្ងៃ")).isTrue();
        assertThat(KhmerSalesInput.ambiguousDuration("មួយថ្ងៃកន្លះ")).isTrue();

        assertThat(KhmerSalesInput.mentionsDate("ថ្ងៃទី ១៥ ព.ស. ២៥៦៩")).isTrue();
        assertThat(KhmerSalesInput.hasNonGregorianCalendar("ព.ស. ២៥៦៩")).isTrue();
        assertThat(KhmerSalesInput.hasNonGregorianCalendar("៧ ថ្ងៃ")).isFalse();
    }

    @Test
    void khmerMoneyDataDestinationsAndSelections() {
        assertThat(KhmerSalesInput.money("ថវិកា 5 ពាន់ រៀល")).isEqualTo("budget 5000 khr");
        assertThat(KhmerSalesInput.money("ថវិកា 5 ម៉ឺន រៀល")).isEqualTo("budget 50000 khr");
        assertThat(KhmerSalesInput.money("ថវិកា 2 សែន រៀល")).isEqualTo("budget 200000 khr");
        assertThat(KhmerSalesInput.money("ថវិកា 1.5 លាន រៀល")).isEqualTo("budget 1500000 khr");
        assertThat(KhmerSalesInput.money("៛ 20000")).isEqualTo("khr 20000");
        assertThat(KhmerSalesInput.money("ថវិកា 20 ដុល្លារអាមេរិក")).isEqualTo("budget 20 usd");
        assertThat(KhmerSalesInput.money("ថវិកា 20 ដុល្លារ")).isEqualTo("budget 20 dollars");
        assertThat(KhmerSalesInput.money("ថវិកា $20")).isEqualTo("budget $20");
        assertThat(KhmerSalesInput.money("ថវិកា 500 បាត")).isEqualTo(KhmerSalesInput.UNCONFIRMED_CURRENCY);
        assertThat(KhmerSalesInput.money("ថវិកា 500 THB")).isEqualTo(KhmerSalesInput.UNCONFIRMED_CURRENCY);
        assertThat(KhmerSalesInput.money("បាទ 20 ដុល្លារអាមេរិក")).isNotEqualTo(KhmerSalesInput.UNCONFIRMED_CURRENCY);

        var dollarState = new ProductBudgetInput.State();
        dollarState.apply(KhmerSalesInput.money("ថវិកា 20 ដុល្លារ"));
        assertThat(dollarState.value()).isNull();
        assertThat(dollarState.pending).isTrue();

        var usdState = new ProductBudgetInput.State();
        usdState.apply(KhmerSalesInput.money("ថវិកា 20 ដុល្លារអាមេរិក"));
        assertThat(usdState.value()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("20"), "USD"));

        assertThat(KhmerSalesInput.dataUnits("2 ជីហ្គាបៃ ក្នុងមួយថ្ងៃ")).contains("2 gb", "daily");
        assertThat(KhmerSalesInput.dataUnits("ទិន្នន័យគ្មានដែនកំណត់")).contains("unlimited data");

        assertThat(KhmerSalesInput.maskLanguageMentions("ឆ្លើយជាភាសាខ្មែរ")).doesNotContain("ខ្មែរ");
        assertThat(KhmerSalesInput.destinations("ភាសាខ្មែរ")).doesNotContain("cambodia");
        assertThat(KhmerSalesInput.destinations("កូរ៉េ\u200Bខាង\u200Bត្បូង")).contains("south korea");
        assertThat(KhmerSalesInput.destinations("មិនទៅជប៉ុន ទៅវៀតណាម")).contains("not japan", "vietnam");
        assertThat(KhmerSalesInput.destinationOnly("ជប៉ុនបាទ")).isTrue();
        assertThat(KhmerSalesInput.destinationOnly("ភាសាខ្មែរ")).isFalse();

        assertThat(KhmerSalesInput.isProduct("សុំទិញ eSIM")).isTrue();
        assertThat(KhmerSalesInput.wantsAdvice("ចង់ទិញ eSIM ទៅជប៉ុន")).isTrue();
        assertThat(KhmerSalesInput.hybridSignal("ណែនាំកញ្ចប់")).isTrue();
        assertThat(KhmerSalesInput.availability("តើមាន eSIM ទៅជប៉ុនទេ")).isTrue();
        assertThat(KhmerSalesInput.support("ដំឡើង eSIM យ៉ាងម៉េច")).isTrue();
        assertThat(KhmerSalesInput.asksToListAgain("សុំមើលបញ្ជីម្តងទៀត")).isTrue();
        assertThat(KhmerSalesInput.greeting("សួស្តី")).isTrue();
        assertThat(KhmerSalesInput.yes("បាទ")).isTrue();
        assertThat(KhmerSalesInput.yes("ចាស")).isTrue();
        assertThat(KhmerSalesInput.yes("ចា៎")).isTrue();
        assertThat(KhmerSalesInput.no("មិនយកទេ")).isTrue();
        assertThat(KhmerSalesInput.acknowledgement("អរគុណច្រើន")).isTrue();

        assertThat(KhmerSalesInput.ordinal("សុំជ្រើសរើសកញ្ចប់ដំបូង")).isEqualTo(1);
        assertThat(KhmerSalesInput.ordinal("សុំជ្រើសរើសកញ្ចប់ទី ២")).isEqualTo(2);
        assertThat(KhmerSalesInput.confirmedChoice("សុំបញ្ជាទិញកញ្ចប់ទិន្នន័យគ្មានដែនកំណត់")).isTrue();
        assertThat(KhmerSalesInput.confirmedChoice("សុំកញ្ចប់ដំបូងបានទេ")).isFalse();
        assertThat(KhmerSalesInput.bareOrder("យល់ព្រមបញ្ជាទិញតែម្ដង")).isTrue();
        assertThat(KhmerSalesInput.thisPlan("យកកញ្ចប់នេះ")).isTrue();
        assertThat(KhmerSalesInput.priceChoice("សុំទិញកញ្ចប់តម្លៃ 121,000 ដុង"))
                .isEqualTo(new ProductSelection.PriceChoice(new BigDecimal("121000"), "VND"));
        assertThat(KhmerSalesInput.priceChoice("សុំទិញកញ្ចប់តម្លៃ 20 ដុល្លារ"))
                .isEqualTo(new ProductSelection.PriceChoice(null, null));

        System.setProperty(KHMER_FLAG, "false");
        assertThat(KhmerSalesInput.enabled("សួស្តី")).isFalse();
    }
}
