package com.blueai.product.pipeline.tier1;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class ProductSelectionTest {

    private static final String RU_FLAG = "blueai.chat.russian-enabled";
    private static final String TH_FLAG = "blueai.chat.thai-enabled";
    private String prevRu;
    private String prevTh;

    @AfterEach
    void restoreFlags() {
        if (prevRu == null) System.clearProperty(RU_FLAG);
        else System.setProperty(RU_FLAG, prevRu);
        if (prevTh == null) System.clearProperty(TH_FLAG);
        else System.setProperty(TH_FLAG, prevTh);
    }

    private void enableRuAndTh() {
        prevRu = System.getProperty(RU_FLAG);
        prevTh = System.getProperty(TH_FLAG);
        System.setProperty(RU_FLAG, "true");
        System.setProperty(TH_FLAG, "true");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Chọn gói đắt nhất",
            "Lấy gói mắc nhất",
            "Gói giá cao nhất",
            "Gói nhiều tiền nhất",
            "Chọn gói cao cấp nhất",
            "Take the most expensive plan",
            "Select the highest price option",
            "Give me the priciest one",
            "I want the top price plan",
            "我要最贵的套餐",
            "选价格最高的",
            "價錢最高的套餐",
            "제일 비싼 요금제 주세요",
            "가장 비싼 상품으로 할게요",
            "최고가 요금제 선택",
            "가격이 제일 높은 걸로 주세요",
            "가격이 가장 높은 요금제",
            "一番高いプランにします",
            "最も高いプランをください",
            "最高値のプラン",
            "価格が一番高いプラン",
            "Je prends le plus cher",
            "Choisissez la plus chere",
            "Je veux le prix le plus élevé",
            "Prenez le tarif le plus élevé",
            "Беру самый дорогой",
            "Выбираю самую дорогую",
            "Самая высокая цена",
            "เลือกแพ็กเกจที่แพงที่สุดค่ะ",
            "เอาตัวที่แพงสุด",
            "ขอสั่งซื้อแพ็กเกจราคาแพงที่สุด",
            "เอาตัวที่ราคาสูงสุด",
            "เลือกแพ็กเกจราคาสูงที่สุด"
    })
    void highestPricePreferenceRecognizedAcrossAllEightLanguages(String text) {
        enableRuAndTh();
        assertThat(ProductSelection.preference(text)).isEqualTo(ProductSelection.Preference.HIGHEST_PRICE);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Chọn gói đắt nhất",
            "I'll take the most expensive plan",
            "我要最贵的套餐",
            "가장 비싼 요금제 주세요",
            "一番高いプランにします",
            "Je prends le plus cher",
            "Беру самый дорогой",
            "เลือกแพ็กเกจที่แพงที่สุดค่ะ",
            "ขอสั่งซื้อแพ็กเกจที่แพงที่สุด",
            "เอาตัวที่ราคาสูงสุด"
    })
    void highestPriceOrderSelectionConfirmsAcrossAllEightLanguages(String text) {
        enableRuAndTh();
        assertThat(ProductSelection.isOrderSelection(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Gói nào đắt nhất?",
            "Which is the most expensive plan?",
            "哪个套餐最贵？",
            "가장 비싼 요금제가 뭐예요?",
            "一番高いプランはどれですか？",
            "Quel est le forfait le plus cher ?",
            "Какой самый дорогой?",
            "แพ็กเกจไหนแพงที่สุด?"
    })
    void highestPriceQuestionsNeverTriggerOrderSelection(String text) {
        enableRuAndTh();
        assertThat(ProductSelection.isOrderSelection(text)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Compare the cheapest and most expensive plan",
            "Should I pick the cheapest or highest data plan?",
            "Gói rẻ nhất hay đắt nhất tốt hơn?",
            "最便宜还是最贵的套餐？",
            "제일 싼 거랑 제일 비싼 거 비교해 주세요",
            "一番安いプランと一番高いプラン",
            "Le moins cher ou le plus cher ?",
            "Какой самый дешевый или самый дорогой?",
            "Самый дешевый и с самым большим объёмом данных",
            "ขอเลือกแพ็กเกจที่ถูกที่สุดหรือแพงที่สุดค่ะ",
            "ระหว่างราคาถูกสุดกับเน็ตเยอะที่สุด"
    })
    void conflictingPreferencesReturnNoneInsteadOfAutoSelecting(String text) {
        enableRuAndTh();
        assertThat(ProductSelection.preference(text)).isEqualTo(ProductSelection.Preference.NONE);
    }

    @Test
    void unambiguousCheapestAndHighestDataStillResolveCorrectly() {
        enableRuAndTh();
        assertThat(ProductSelection.preference("Take the cheapest plan")).isEqualTo(ProductSelection.Preference.CHEAPEST);
        assertThat(ProductSelection.preference("I want the highest data plan")).isEqualTo(ProductSelection.Preference.HIGHEST_DATA);
        assertThat(ProductSelection.preference("Беру самый дешёвый")).isEqualTo(ProductSelection.Preference.CHEAPEST);
        assertThat(ProductSelection.preference("с самым большим объёмом данных")).isEqualTo(ProductSelection.Preference.HIGHEST_DATA);
    }

    @Test
    void ordinalAllowsSetMembershipContextWhileBlockingTruePluralChoices() {
        assertThat(ProductSelection.ordinal("Chốt cho mình gói đầu tiên trong các gói vừa tư vấn nhé")).isEqualTo(1);
        assertThat(ProductSelection.ordinal("Lấy gói số 2 trong 3 gói trên")).isEqualTo(2);
        assertThat(ProductSelection.ordinal("Pick the first plan out of those two plans")).isEqualTo(1);
        assertThat(ProductSelection.ordinal("So sánh hai gói đầu cho tôi")).isNull();
        assertThat(ProductSelection.ordinal("Compare the first two options")).isNull();
        assertThat(ProductSelection.ordinal("Lấy hai gói đầu")).isNull();
    }
}
