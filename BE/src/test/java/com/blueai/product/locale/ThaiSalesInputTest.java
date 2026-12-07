package com.blueai.product.locale;

import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.pipeline.tier1.ProductCountryMatcher;
import com.blueai.product.model.ProductDataRequirement;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.pipeline.tier1.ProductQueryParser;
import com.blueai.product.model.ProductSalesFlow;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.product.pipeline.tier1.ProductSelection;
import com.blueai.product.pipeline.tier1.ProductTravelDates;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class ThaiSalesInputTest {
    private static final String FLAG = "blueai.chat.thai-enabled";
    private String previous;
    private final ProductQueryParser parser = new ProductQueryParser();

    @BeforeEach
    void enableThai() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @ParameterizedTest
    @ValueSource(strings = {"7วัน", "๗วันค่ะ", "เจ็ดวัน", "๗ ค่ะ"})
    void remembersTheDestinationAndFindsTheDuration(String duration) {
        var question = parser.parse("อยากซื้อ eSIM 5G สำหรับเที่ยวเวียดนามค่ะ", List.of(), null);
        assertThat(question.countries()).containsExactly("VN");
        assertThat(question.details()).contains(ProductAdvisor.Detail.DAYS);
        var followUp = parser.parse(duration, List.of(), question.continuation());
        assertThat(followUp.countries()).containsExactly("VN");
        assertThat(followUp.days()).isEqualTo(7);
    }

    @Test
    void asksBeforeAssumingDaysOrCurrency() {
        var opening = parser.parse("อยากซื้อ eSIM ไปเวียดนาม", List.of(), null);
        var range = parser.parse("ไป 7-10 วัน", List.of(), opening.continuation());
        assertThat(range.days()).isNull();
        assertThat(range.details()).contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS);
        var countrySlot = parser.parse("I want to buy an eSIM", List.of(), null);
        for (String place : List.of("Thái", "thai")) {
            assertThat(parser.parse(place, List.of(), countrySlot.continuation()).countries()).containsExactly("TH");
        }
        var dates = parser.parse("เดินทางวันที่ 1 มกราคม พ.ศ. 2570", List.of(), opening.continuation());
        assertThat(dates.details()).contains(ProductAdvisor.Detail.INVALID_DATES);
        var budget = parser.parse("งบไม่เกิน ๒๐๐,๐๐๐ ดอง", List.of(), opening.continuation());
        assertThat(budget.budget().currencyCode()).isEqualTo("VND");
        assertThat(budget.budget().amount()).isEqualByComparingTo("200000");
        var baht = parser.parse("งบไม่เกิน 500 บาท", List.of(), opening.continuation());
        assertThat(baht.budget()).isNull();
        assertThat(baht.details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
    }

    @Test
    void recognizesDailyDataAndKeepsSupportOutOfTheSalesPath() {
        var query = parser.parse("อยากซื้อ eSIM ไปเวียดนาม 7 วัน ๒ GB ต่อวัน", List.of(), null);
        assertThat(query.data().minimumMb()).isEqualByComparingTo("2048");
        assertThat(query.data().period()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);
        assertThat(parser.parse("ติดตั้ง eSIM บน iPhone ยังไง", List.of(), query.continuation()).intent()).isFalse();
    }

    @Test
    void limitsCheckoutToExplicitUnambiguousSelection() {
        assertThat(ProductSelection.isOrderSelection("ขอสั่งซื้อแพ็กเกจแรกค่ะ")).isTrue();
        assertThat(ProductSelection.ordinal("ขอเลือกแพ็กเกจที่ ๒ ค่ะ")).isEqualTo(2);
        assertThat(ProductSelection.priceChoice("ขอซื้อแพ็กเกจราคา ๑๒๑,๐๐๐ ดองค่ะ"))
                .isEqualTo(new ProductSelection.PriceChoice(new BigDecimal("121000"), "VND"));
        for (String question : List.of("แพ็กเกจแรกราคาเท่าไหร่", "ขอแพ็กแรกได้ไหม", "ไม่เอาแพ็กเกจแรก",
                "ถ้าจะซื้อแพ็กเกจแรก", "ขอเลือกแพ็กเกจแรกหรือแพ็กเกจที่ 2 ค่ะ", "ขอแพ็กเกจแรกและแพ็กเกจที่ 2",
                "ขอทราบราคาแพ็กเกจแรก", "ขอแพ็กเกจแรก กับแพ็กเกจที่สอง",
                "รับทราบแพ็กเกจนี้ค่ะ", "รับประกันแพ็กเกจแรกไหม", "อย่าเลือกแพ็กเกจแรก",
                "ขอแพ็กแรกได้เปล่า", "แพ็กเกจแรกเหรอ", "แพ็กเกจแรกหรอ", "ขอแพ็กเกจที่ 1 และที่ 2")) {
            assertThat(ProductSelection.isOrderSelection(question)).as(question).isFalse();
        }
        assertThat(ProductSelection.isOrderSelection("ผมขอสั่งซื้อแพ็กเกจแรกครับ")).isTrue();
        assertThat(ProductSelection.isOrderSelection("ดิฉันเลือกแพ็กเกจที่ 2 ค่ะ")).isTrue();
        assertThat(ProductSelection.isOrderSelection("ตกลงสั่งซื้อค่ะ")).isTrue();
        assertThat(ProductSelection.isOrderSelection("โอเคสั่งเลยครับ")).isTrue();
        assertThat(ProductSelection.isBareOrderClose("ตกลงสั่งซื้อค่ะ")).isTrue();
        assertThat(ProductSelection.ordinal("แพ็กเกจที่ 7 วัน")).isNull();
        assertThat(ProductSelection.preference("ขอแพ็กเกจที่ถูกที่สุด")).isEqualTo(ProductSelection.Preference.CHEAPEST);
        assertThat(ProductSelection.preference("ขอแพ็กเกจที่เน็ตเยอะที่สุด")).isEqualTo(ProductSelection.Preference.HIGHEST_DATA);
        assertThat(ProductSelection.isOrderSelection("ขอสั่งซื้อแพ็กเกจที่ถูกที่สุดค่ะ")).isTrue();
        assertThat(ProductSelection.isOrderSelection("ขอซื้อแพ็กเกจที่เน็ตเยอะที่สุดค่ะ")).isTrue();
        assertThat(ProductSelection.isOrderSelection("Take the first option ค่ะ")).isTrue();
        assertThat(ProductSelection.ordinal("Take the first option ค่ะ")).isEqualTo(1);
        assertThat(ProductSelection.isOrderSelection("I'll take it ครับ")).isTrue();
        assertThat(ProductSelection.priceChoice("ขอซื้อแพ็กเกจราคา €12,50 ค่ะ"))
                .isEqualTo(new ProductSelection.PriceChoice(new BigDecimal("12.50"), "EUR"));
        assertThat(ProductSelection.priceChoice("ขอซื้อแพ็กเกจราคา 500 ยูโร ค่ะ"))
                .isEqualTo(new ProductSelection.PriceChoice(new BigDecimal("500"), "EUR"));
        assertThat(ProductSelection.priceChoice("ขอซื้อแพ็กเกจราคา $20 ค่ะ"))
                .isEqualTo(new ProductSelection.PriceChoice(null, null));
        assertThat(ProductSelection.priceChoice("ขอซื้อแพ็กเกจราคา 20 ดอลลาร์ ค่ะ"))
                .isEqualTo(new ProductSelection.PriceChoice(null, null));
    }

    @Test
    void preservesIsoCodesAvoidsPlaceCollisionsAndHandlesThaiCompoundNumbersAndDates() {
        assertThat(parser.parse("อยากซื้อ eSIM ไป US 7 วัน", List.of(), null).countries()).containsExactly("US");
        assertThat(parser.parse("อยากซื้อ eSIM ไป JP 7 วัน", List.of(), null).countries()).containsExactly("JP");
        assertThat(parser.parse("อยากซื้อ eSIM ไป KR 7 วัน", List.of(), null).countries()).containsExactly("KR");
        assertThat(parser.parse("อยากซื้อ eSIM ไป UK 7 วัน", List.of(), null).countries()).containsExactly("GB");

        var sevenDaysInJapan = parser.parse("อยากซื้อ eSIM 7 วันที่ญี่ปุ่น", List.of(), null);
        assertThat(sevenDaysInJapan.countries()).containsExactly("JP");
        assertThat(sevenDaysInJapan.days()).isEqualTo(7);
        assertThat(sevenDaysInJapan.details()).doesNotContain(ProductAdvisor.Detail.INVALID_DATES);

        var departOnly = ProductTravelDates.parse("เดินทางวันที่ 2027-01-01");
        assertThat(departOnly.invalid()).isFalse();
        assertThat(departOnly.endpoint()).isEqualTo(ProductTravelDates.Endpoint.DEPARTURE);
        var returnOnly = ProductTravelDates.parse("เดินทางกลับวันที่ 2027-01-08");
        assertThat(returnOnly.invalid()).isFalse();
        assertThat(returnOnly.endpoint()).isEqualTo(ProductTravelDates.Endpoint.RETURN);
        var dateRange = parser.parse("อยากซื้อ eSIM ไปญี่ปุ่น เดินทางไป 2027-01-01 วันกลับ 2027-01-08", List.of(), null);
        assertThat(dateRange.days())
                .as("intent=%s countries=%s dates=%s details=%s", dateRange.intent(), dateRange.countries(), dateRange.dates(), dateRange.details())
                .isEqualTo(7);
        assertThat(dateRange.details()).contains(ProductAdvisor.Detail.DATE_RANGE).doesNotContain(ProductAdvisor.Detail.INVALID_DATES);

        assertThat(parser.parse("อยากซื้อ eSIM ไปญี่ปุ่น สิบห้าวัน", List.of(), null).days()).isEqualTo(15);
        assertThat(parser.parse("อยากซื้อ eSIM ไปญี่ปุ่น ยี่สิบเอ็ดวัน", List.of(), null).days()).isEqualTo(21);
        assertThat(parser.parse("อยากซื้อ eSIM ไปญี่ปุ่น เก้าสิบเก้าวัน", List.of(), null).days()).isEqualTo(99);
        assertThat(parser.parse("อยากซื้อ eSIM ไปญี่ปุ่น สองสามวัน", List.of(), null).details())
                .contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS);
        assertThat(parser.parse("อยากซื้อ eSIM ไปญี่ปุ่น ไม่กี่วัน", List.of(), null).details())
                .contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS);
        assertThat(parser.parse("อยากซื้อ eSIM ไปญี่ปุ่น 2 เดือน", List.of(), null).details())
                .contains(ProductAdvisor.Detail.CALENDAR_MONTH);

        assertThat(parser.parse("คนไทยไปญี่ปุ่น 7 วัน ซื้อ eSIM", List.of(), null).countries()).containsExactly("JP");
        assertThat(ProductCountryMatcher.countryCodes("ซิมไทย เบอร์ไทย เวลาไทย คลาวด์ ตัวอังกฤษ คนอังกฤษ")).isEmpty();
        assertThat(parser.parse("อยากซื้อ eSIM ไม่ได้ไปญี่ปุ่น แต่ไปเวียดนาม 7 วัน", List.of(), null).countries())
                .containsExactly("VN");
        assertThat(ProductCountryMatcher.countryInput("ไม่เอาญี่ปุ่น ไม่ใช่เกาหลี ไม่รวมจีน แต่ไปเวียดนาม", true, false).included())
                .containsExactly("VN");
        assertThat(ProductCountryMatcher.countryCodes("อยากซื้อ eSIM ไปเนเธอร์แลนด์ บราซิล อียิปต์"))
                .containsExactlyInAnyOrder("NL", "BR", "EG");
        assertThat(ProductCountryMatcher.countryCodes("ตุรกี")).containsExactly("TR");
    }

    @Test
    void guardsThaiShorthandWhenDisabledAndConnectsThaiSalesFlows() {
        System.setProperty(FLAG, "false");
        assertThat(ProductCountryMatcher.countryInput("answer in thai", true, false).included()).isEmpty();
        assertThat(ProductCountryMatcher.countryInput("reply in thai", true, false).included()).isEmpty();
        assertThat(ProductCountryMatcher.countryInput("speak in thai", true, false).included()).isEmpty();

        System.setProperty(FLAG, "true");
        // Bare country on turn 1 without sales context must not hijack non-sales turns
        assertThat(parser.parse("ญี่ปุ่น", List.of(), null).intent()).isFalse();

        // Direct SKU and preference selection on turn 1
        var skuTurn1 = parser.parse("ขอสั่งซื้อ BLU-ESIM-VN-7D", List.of(), null);
        assertThat(skuTurn1.sku()).isEqualTo("BLU-ESIM-VN-7D");
        assertThat(skuTurn1.orderSelection()).isTrue();
        var prefTurn1 = parser.parse("ขอสั่งซื้อแพ็กเกจที่ถูกที่สุดไปญี่ปุ่น 7 วัน", List.of(), null);
        assertThat(prefTurn1.selectionPreference()).isEqualTo(ProductSelection.Preference.CHEAPEST);
        assertThat(prefTurn1.orderSelection()).isTrue();

        // Browse, next, yes/no/acknowledgement
        assertThat(ProductSalesFlow.browse("ดูแพ็กเกจทั้งหมด")).isTrue();
        assertThat(ProductSalesFlow.next("หน้าถัดไป")).isTrue();
        assertThat(ProductSalesFlow.yes("ใช่ค่ะ")).isTrue();
        assertThat(ProductSalesFlow.no("ไม่ใช่ค่ะ")).isTrue();
        assertThat(ProductSalesFlow.acknowledgement("รับทราบค่ะ")).isTrue();
        assertThat(ProductSalesFlow.acknowledgement("ขอบคุณค่ะ")).isTrue();

        // Regions, alternatives, transaction, compare, change destination, mixed support
        var northAmerica = parser.parse("อยากซื้อ eSIM อเมริกาเหนือ 7 วัน", List.of(), null);
        assertThat(northAmerica.region()).isEqualTo("North America");
        assertThat(northAmerica.countries()).isEmpty();
        assertThat(parser.parse("อยากซื้อ eSIM เอเชีย 7 วัน", List.of(), null).region()).isEqualTo("Asia");
        assertThat(parser.parse("อยากซื้อ eSIM ทั่วโลก 7 วัน", List.of(), null).region()).isEqualTo("Global");
        assertThat(parser.parse("อยากซื้อ eSIM ญี่ปุ่นหรือเกาหลี 7 วัน", List.of(), null).details())
                .contains(ProductAdvisor.Detail.ALTERNATIVES);
        assertThat(parser.parse("ชำระเงินคำสั่งซื้อ", List.of(), null).details())
                .contains(ProductAdvisor.Detail.TRANSACTION);
        var mixed = parser.parse("อยากซื้อ eSIM ไปญี่ปุ่น 7 วัน และติดตั้งยังไง?", List.of(), null);
        assertThat(mixed.intent()).isTrue();
        assertThat(mixed.details()).contains(ProductAdvisor.Detail.SUPPORT_FOLLOWUP);

        // Budget, data, and sales requirements
        var budget = parser.parse("อยากซื้อ eSIM ไปเวียดนาม 7 วัน งบไม่เกิน 200,000 ดอง สำหรับ 7 วัน", List.of(), null);
        assertThat(budget.budget().amount()).isEqualByComparingTo("200000");
        assertThat(budget.budget().currencyCode()).isEqualTo("VND");
        var dollarPending = parser.parse("อยากซื้อ eSIM ไปเวียดนาม 7 วัน งบ 20 ดอลลาร์", List.of(), null);
        assertThat(dollarPending.budget()).isNull();
        assertThat(dollarPending.details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
        var resolvedUsd = parser.parse("เป็น USD", List.of(), dollarPending.continuation());
        assertThat(resolvedUsd.budget().currencyCode()).isEqualTo("USD");
        var removedBudget = parser.parse("ไม่จำกัดงบประมาณ", List.of(), resolvedUsd.continuation());
        assertThat(removedBudget.budget()).isNull();
        assertThat(removedBudget.details()).doesNotContain(ProductAdvisor.Detail.BUDGET_CURRENCY);

        assertThat(ProductDataRequirement.parse("เน็ตไม่อั้น").requirement().unlimited()).isTrue();
        assertThat(ProductDataRequirement.parse("ไม่เกิน 5 GB").requirement().relation())
                .isEqualTo(ProductDataRequirement.Relation.MAXIMUM);
        assertThat(ProductDataRequirement.parse("5 GB พอดี").requirement().relation())
                .isEqualTo(ProductDataRequirement.Relation.EXACT);
        assertThat(ProductDataRequirement.parse("ไม่เอา 10 GB").ambiguous()).isTrue();

        var reqs = ProductSalesRequirements.update(ProductSalesRequirements.empty(), "๓ คน เติมเงิน แชร์เน็ตได้ไหม งบรวมทั้งกลุ่ม", true);
        assertThat(reqs.quantity()).isEqualTo(3);
        assertThat(reqs.topUpRequired()).isTrue();
        assertThat(reqs.groupBudget()).isTrue();
        assertThat(reqs.pending()).contains(ProductSalesRequirements.Clarification.CAPABILITIES);
        var perPerson = ProductSalesRequirements.update(reqs, "ต่อคน", true);
        assertThat(perPerson.groupBudget()).isFalse();
    }

    @Test
    void handlesThaiHighestPriceSelectionAndHybridSignalsWithoutQuestionFalsePositives() {
        for (String selection : List.of(
                "เลือกแพ็กเกจที่แพงที่สุดค่ะ",
                "ขอสั่งซื้อแพ็กเกจที่แพงที่สุด",
                "เอาตัวที่ราคาสูงสุด",
                "อยากสั่งซื้อแพ็กเกจที่แพงที่สุดค่ะ",
                "เอาอันที่แพงสุดครับ")) {
            assertThat(ProductSelection.preference(selection)).as(selection)
                    .isEqualTo(ProductSelection.Preference.HIGHEST_PRICE);
            assertThat(ProductSelection.isOrderSelection(selection)).as(selection).isTrue();
        }
        for (String nonOrder : List.of(
                "แพ็กเกจไหนแพงที่สุด?",
                "แพ็กเกจที่แพงที่สุดราคาเท่าไหร่",
                "ขอเลือกแพ็กเกจที่ถูกที่สุดหรือแพงที่สุดค่ะ",
                "ขอซื้อแพ็กเกจที่แพงที่สุดได้ไหม",
                "ไม่เอาแพ็กเกจที่แพงที่สุด")) {
            assertThat(ProductSelection.isOrderSelection(nonOrder)).as(nonOrder).isFalse();
        }
        assertThat(ProductSelection.preference("ขอเลือกแพ็กเกจที่ถูกที่สุดหรือแพงที่สุดค่ะ"))
                .isEqualTo(ProductSelection.Preference.NONE);

        for (String signal : List.of(
                "แนะนำแพ็กเกจท่องเที่ยวต่างประเทศ",
                "มีเน็ต กิกะไบต์เท่าไหร่",
                "ราคาแพงหรือถูก",
                "เลือกสั่งซื้อแพคเกจดาต้า",
                "แพ็คเกจ")) {
            assertThat(ThaiSalesInput.hybridSignal(ProductCatalogService.normalize(signal))).as(signal).isTrue();
        }
        for (String nonSignal : List.of("สวัสดีค่ะ", "ขอบคุณค่ะ", "วันนี้อากาศดีมาก", "hello world")) {
            assertThat(ThaiSalesInput.hybridSignal(ProductCatalogService.normalize(nonSignal))).as(nonSignal).isFalse();
        }
        System.setProperty(FLAG, "false");
        assertThat(ThaiSalesInput.hybridSignal("แนะนำแพ็กเกจท่องเที่ยวต่างประเทศ")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ล็อกซิม", "ล็อกเครื่อง", "เครื่องล็อก", "iPhone ล็อกซิม"})
    void standaloneDeviceAndSimLockPhrasesRouteToSupportWithoutCapabilities(String input) {
        assertThat(ThaiSalesInput.support(ProductCatalogService.normalize(input))).isTrue();
        var query = parser.parse(input, List.of(), null);
        assertThat(query.intent()).isFalse();
        assertThat(query.details()).doesNotContain(ProductAdvisor.Detail.CAPABILITIES);
    }
}
