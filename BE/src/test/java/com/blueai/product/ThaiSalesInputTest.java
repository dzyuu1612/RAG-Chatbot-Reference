package com.blueai.product;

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
                "ขอทราบราคาแพ็กเกจแรก", "ขอแพ็กเกจแรก กับแพ็กเกจที่สอง")) {
            assertThat(ProductSelection.isOrderSelection(question)).as(question).isFalse();
        }
    }
}
