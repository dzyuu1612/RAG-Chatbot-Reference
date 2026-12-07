package com.blueai.rag.chat.locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static com.blueai.rag.chat.locale.OutputLanguageAssessment.Result.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class OutputLanguageAssessmentTest {
    private static final ReplyLanguagePolicy.State CHINESE = new ReplyLanguagePolicy.State("zh-CN", false);

    @Test
    void authorizedProductNamesDoNotOutvoteChineseProse() {
        String name = "Bluecom Japan Unlimited Premium International Travel";
        String answer = "请选择" + name + "。该套餐适合您的旅行。";
        assertThat(OutputLanguageAssessment.assess(answer, CHINESE, List.of(name))).isEqualTo(MATCH);
        assertThat(answer).contains(name);
    }

    @ParameterizedTest
    @ValueSource(strings = {"可以。", "请开启数据漫游。", "请提供您的设备型号。"})
    void recognizesShortChineseWithoutInputSlotRules(String text) {
        assertThat(OutputLanguageAssessment.assess(text, CHINESE, List.of())).isEqualTo(MATCH);
        assertThat(ReplyLanguagePolicy.isChineseAnswer(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "请看 `Please activate your data roaming before travelling.`。",
            "请看 \"Please enable data roaming.\"。",
            "请看 ‘Please contact support.’。",
            "请关闭 `Chế độ máy bay` 后开启数据漫游。",
            "请在 Cài đặt 中选择旅行eSIM。",
            "如果仍无 *** không có mạng ***，请告诉我。",
            "请看 `Hủy yêu cầu`。",
            "请看 `Thông tin thanh toán`。",
            "请看 `data roaming`。"
    })
    void formattingCannotConcealForeignProse(String text) {
        assertThat(OutputLanguageAssessment.assess(text, CHINESE, List.of())).isEqualTo(MISMATCH);
        assertThat(ReplyLanguagePolicy.isChineseAnswer(text)).isFalse();
    }

    @Test
    void modelDeclaredIdentifiersAreNotAnEvidenceRegistry() {
        String text = "请看 {\"identifiers\":[\"Please enable data roaming\"]}。";
        assertThat(OutputLanguageAssessment.assess(text, CHINESE, List.of())).isEqualTo(MISMATCH);
    }

    @Test
    void authorizedChineseNamesCannotMakeEnglishProseChinese() {
        String text = "Please contact 中国移动通信集团北京有限公司 for help.";
        assertThat(OutputLanguageAssessment.assess(text, CHINESE, List.of("中国移动通信集团北京有限公司")))
                .isEqualTo(MISMATCH);
    }

    @Test
    void unclassifiedBrandNamesRemainUncertainAndDoNotThrow() {
        String brand = "Bluecom Japan Unlimited Premium";
        assertThat(OutputLanguageAssessment.assess(brand, CHINESE, List.of())).isEqualTo(UNCERTAIN);
        assertThat(OutputLanguageAssessment.assess(brand, CHINESE, List.of(brand))).isEqualTo(UNCERTAIN);
        assertThatCode(() -> ReplyLanguagePolicy.checkedAnswer("套餐：" + brand + "，30天。", CHINESE))
                .doesNotThrowAnyException();
    }

    @Test
    void verifiedNamesCanRemainInTheirOriginalLanguage() {
        String text = "您好，Nguyễn Văn An！请确认您的目的地是北京。";
        assertThat(OutputLanguageAssessment.assess(text, CHINESE, List.of("Nguyễn Văn An", "北京")))
                .isEqualTo(MATCH);
    }

    @Test
    void englishAndVietnameseAssessmentUsesTheSameOfflineContract() {
        var english = new ReplyLanguagePolicy.State("en", false);
        var vietnamese = new ReplyLanguagePolicy.State("vi", false);
        String en = "Please enable data roaming on your phone.";
        String vi = "Bạn hãy bật chuyển vùng dữ liệu trên điện thoại.";
        assertThat(OutputLanguageAssessment.assess(en, english, List.of())).isEqualTo(MATCH);
        assertThat(OutputLanguageAssessment.assess(vi, vietnamese, List.of())).isEqualTo(MATCH);
        assertThat(OutputLanguageAssessment.assess(en, vietnamese, List.of())).isEqualTo(MISMATCH);
        assertThat(OutputLanguageAssessment.assess(vi, english, List.of())).isEqualTo(MISMATCH);
        // The legacy guard continues to leave VI/EN behavior unchanged.
        assertThat(ReplyLanguagePolicy.checkedAnswer(vi, english)).isEqualTo(vi);
        assertThat(ReplyLanguagePolicy.checkedAnswer(en, vietnamese)).isEqualTo(en);
    }

    @Test
    void checksProseAfterAThousandCharactersInsteadOfOnlyThePrefix() {
        String text = "Please use your phone. ".repeat(60) + "Bạn hãy bật chuyển vùng dữ liệu trên điện thoại.";
        assertThat(OutputLanguageAssessment.assess(text, new ReplyLanguagePolicy.State("en", false), List.of()))
                .isEqualTo(MISMATCH);
    }

    @ParameterizedTest
    @ValueSource(strings = {"東京で利用できます。", "한국어로 답변해 주세요"})
    void otherSupportedDetectorScriptsAreNotChinese(String text) {
        assertThat(OutputLanguageAssessment.assess(text, CHINESE, List.of())).isEqualTo(MISMATCH);
    }

    @Test
    void identifiersOrEmptyOutputDoNotEstablishLanguage() {
        for (String text : List.of("", "...", "12345", "eSIM APN")) {
            assertThat(OutputLanguageAssessment.assess(text, CHINESE, List.of())).isEqualTo(UNCERTAIN);
        }
        assertThat(OutputLanguageAssessment.assess(null, CHINESE, List.of())).isEqualTo(UNCERTAIN);
        assertThatThrownBy(() -> ReplyLanguagePolicy.checkedAnswer("Please enable data roaming.", CHINESE))
                .isInstanceOf(com.blueai.auth.exception.ApiException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "データローミングについて、注意事項確認。",
            "設定（注意事項確認）をご確認ください。",
            "「注意事項確認」も有効にしてください。",
            "注意・確認事項を設定してください。"
    })
    void japanesePunctuationAroundKanjiDoesNotCauseFalseMismatch(String text) {
        var japanese = new ReplyLanguagePolicy.State("ja-JP", false);
        assertThat(OutputLanguageAssessment.assess(text, japanese, List.of())).isEqualTo(MATCH);
    }

    @Test
    void japaneseSentenceBoundaryStillRejectsSubsequentChineseSentence() {
        var japanese = new ReplyLanguagePolicy.State("ja-JP", false);
        assertThat(OutputLanguageAssessment.assess("設定を確認してください。请开启数据漫游。", japanese, List.of()))
                .isEqualTo(MISMATCH);
    }

    @Test
    void rejectsCyrillicAndThaiUnconditionallyWhenDisabledAcrossOtherTargets() {
        String ruFlag = "blueai.chat.russian-enabled";
        String thFlag = "blueai.chat.thai-enabled";
        String prevRu = System.getProperty(ruFlag);
        String prevTh = System.getProperty(thFlag);
        System.setProperty(ruFlag, "false");
        System.setProperty(thFlag, "false");
        try {
            for (String target : List.of("vi", "en", "zh-CN", "ko-KR", "ja-JP", "fr-FR")) {
                var state = new ReplyLanguagePolicy.State(target, false);
                assertThat(OutputLanguageAssessment.assess("Привет, выберите тариф.", state, List.of())).isEqualTo(MISMATCH);
                assertThat(OutputLanguageAssessment.assess("Доброго дня, як підключити eSIM?", state, List.of())).isEqualTo(MISMATCH);
                assertThat(OutputLanguageAssessment.assess("สวัสดีค่ะ กรุณาเลือกแพ็กเกจ", state, List.of())).isEqualTo(MISMATCH);
            }
        } finally {
            if (prevRu == null) System.clearProperty(ruFlag); else System.setProperty(ruFlag, prevRu);
            if (prevTh == null) System.clearProperty(thFlag); else System.setProperty(thFlag, prevTh);
        }
    }

    @Test
    void acceptsShortValidRussianProseAndRejectsOtherCyrillicLanguages() {
        String ruFlag = "blueai.chat.russian-enabled";
        String prevRu = System.getProperty(ruFlag);
        System.setProperty(ruFlag, "true");
        try {
            var ru = new ReplyLanguagePolicy.State("ru-RU", false);
            for (String valid : List.of("Тариф подходит.", "Выберите план.", "Цена 15 USD", "Проверьте eSIM.")) {
                assertThat(OutputLanguageAssessment.assess(valid, ru, List.of())).isEqualTo(MATCH);
            }
            for (String other : List.of("Доброго дня, як підключити eSIM?", "Выберите план. Please enable roaming.")) {
                assertThat(OutputLanguageAssessment.assess(other, ru, List.of())).isEqualTo(MISMATCH);
            }
            assertThat(OutputLanguageAssessment.assess("Как да инсталирам eSIM на телефона си?", ru, List.of()))
                    .isNotEqualTo(MATCH);
        } finally {
            if (prevRu == null) System.clearProperty(ruFlag); else System.setProperty(ruFlag, prevRu);
        }
    }

    @Test
    void technicalTermsCarriersAndAppleRegionCodesDoNotTriggerMismatchWhileMixedProseStillFails() {
        var vi = new ReplyLanguagePolicy.State("vi", false);
        String viReply = "Bản LL/A, CH/A, VN/A, ZA/A, ZP/A, J/A khác nhau ở khay SIM. "
                + "Bạn kiểm tra IMEI, SM-DP+ (smdp), FUP, top-up hoặc topup tương tự Airalo, Holafly, Saily, Nomad. "
                + "Tại Việt Nam có Viettel, VinaPhone, MobiFone; Hàn Quốc dùng SK Telecom, KT; Nhật Bản có NTT Docomo, SoftBank, KDDI; "
                + "Singapore có Singtel; Thái Lan có AIS, DTAC. Các gói eSIMs hỗ trợ roaming và unlimited (dữ liệu SANDBOX).";
        assertThat(OutputLanguageAssessment.assess(viReply, vi, List.of())).isEqualTo(MATCH);

        assertThat(OutputLanguageAssessment.assess(
                "Bản LL/A rất tốt. Please enable your cellular connection now.", vi, List.of()))
                .isEqualTo(MISMATCH);
    }

    @Test
    void isoCurrencyCodesDoNotTriggerMismatchInVietnameseChineseOrJapaneseProse() {
        var vi = new ReplyLanguagePolicy.State("vi", false);
        var zh = new ReplyLanguagePolicy.State("zh-CN", false);
        var ja = new ReplyLanguagePolicy.State("ja-JP", false);

        assertThat(OutputLanguageAssessment.assess(
                "Chi phí tại Thụy Sĩ thường tính bằng CHF, còn sang Anh dùng GBP và Hàn Quốc dùng KRW.", vi, List.of()))
                .isEqualTo(MATCH);
        assertThat(OutputLanguageAssessment.assess(
                "在瑞士消费通常使用 CHF，在英国使用 GBP，在韩国使用 KRW。", zh, List.of()))
                .isEqualTo(MATCH);
        assertThat(OutputLanguageAssessment.assess(
                "スイスでは CHF、イギリスでは GBP、韓国では KRW が使われます。", ja, List.of()))
                .isEqualTo(MATCH);
        assertThat(OutputLanguageAssessment.assess(
                "Chi phí tính bằng CHF. Please enable data roaming now.", vi, List.of()))
                .isEqualTo(MISMATCH);
    }
}
