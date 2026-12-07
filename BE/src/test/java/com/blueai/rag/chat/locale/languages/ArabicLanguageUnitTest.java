package com.blueai.rag.chat.locale.languages;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;

import static org.assertj.core.api.Assertions.assertThat;

class ArabicLanguageUnitTest {

    @Test
    void detectsArabicLettersWhileRejectingBareDigitsSeparatorsAndTatweel() {
        assertThat(ArabicLanguage.hasScript("مرحبا بكم")).isTrue();
        assertThat(ArabicLanguage.hasScript("أريد باقة eSIM إلى اليابان")).isTrue();
        assertThat(ArabicLanguage.letterCount("مرحبا 10 GB")).isEqualTo(5);
        assertThat(ArabicLanguage.withoutScript("مرحبا 10 GB").trim()).isEqualTo("10 GB");

        for (String nonLetter : List.of("", "   ", "٧", "١٢٣", "۱۲۳", "١٫٥", "١٬٢٥٠", "ـ", "10 GB", "hello")) {
            assertThat(ArabicLanguage.hasScript(nonLetter)).as("input: %s", nonLetter).isFalse();
            assertThat(ArabicLanguage.letterCount(nonLetter)).as("count: %s", nonLetter).isZero();
        }
        assertThat(ArabicLanguage.hasScript(null)).isFalse();
        assertThat(ArabicLanguage.text(null)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "سلام، من یک سیم کارت برای سفر می‌خواهم",
            "گوشی من آیفون است",
            "چرا اینترنت کار نمی‌کند",
            "پکیج ارزان دارید؟",
            "مجھے جاپان کے لیے ای سم چاہیے",
            "پاکستان اور بھارت کے لیے کون سا پیکج بہتر ہے",
            "بەخێربێن بۆ خزمەتگوزاری",
            "زۆر سوپاس بۆ یارمەتیتان"
    })
    void excludesPersianUrduAndKurdishBeforeFolding(String nonArabic) {
        assertThat(ArabicLanguage.hasScript(nonArabic)).isTrue();
        assertThat(ArabicLanguage.isOtherArabicScriptLanguage(nonArabic)).isTrue();
        assertThat(ArabicLanguage.isArabic(nonArabic)).isFalse();
        assertThat(ArabicLanguage.isPureArabicScript(nonArabic)).isFalse();
    }

    @Test
    void keepsVehAllowedForArabicLoanwordsAndDoesNotFailShortGreetingsOrSlots() {
        assertThat(ArabicLanguage.isOtherArabicScriptLanguage("أريد شريحة لـ ڤودافون")).isFalse();
        assertThat(ArabicLanguage.isOtherArabicScriptLanguage("الدفع عبر ڤيزا")).isFalse();
        assertThat(ArabicLanguage.isArabic("أريد شريحة لـ ڤودافون في اليابان")).isTrue();

        for (String greeting : List.of("مرحبا", "مرحباً", "أهلا", "أهلاً", "السلام عليكم", "صباح الخير", "مساء الخير")) {
            assertThat(ArabicLanguage.isGreeting(greeting)).as("greeting: %s", greeting).isTrue();
            assertThat(ArabicLanguage.isOtherArabicScriptLanguage(greeting)).as("not other: %s", greeting).isFalse();
            assertThat(ArabicLanguage.isArabic(greeting)).as("arabic: %s", greeting).isTrue();
        }

        for (String slot : List.of("اليابان", "السعودية", "٧ أيام", "يومان", "10 GB", "٥٠ ريال سعودي", "نعم", "لا")) {
            assertThat(ArabicLanguage.isNeutralSlot(slot)).as("slot: %s", slot).isTrue();
            assertThat(ArabicLanguage.isOtherArabicScriptLanguage(slot)).as("not other slot: %s", slot).isFalse();
        }
    }

    @Test
    void normalizesAtTwoDistinctLevelsPreservingHamzaAndTaMarbutaWhenNeeded() {
        // Level 1: NFKC + Tatweel + Tashkeel stripped, Hamza/Ta-Marbuta/Persian chars preserved
        assertThat(ArabicLanguage.cleanText("مَرْحَـبًا")).isEqualTo("مرحبا");
        assertThat(ArabicLanguage.cleanText("ﻻ أَلْمَانِيَا وَالسُّعُودِيَّة")).isEqualTo("لا ألمانيا والسعودية");
        assertThat(ArabicLanguage.cleanText("گوشی")).isEqualTo("گوشی");

        // Level 2: foldForMatching folds Alef & Ya, keeps Ta-Marbuta distinct
        assertThat(ArabicLanguage.foldForMatching("إلى ألمانيا وإيطاليا وآسيا")).isEqualTo("الي المانيا وايطاليا واسيا");
        assertThat(ArabicLanguage.foldForMatching("سعره")).isEqualTo("سعره");
        assertThat(ArabicLanguage.foldForMatching("باقة")).isEqualTo("باقة");

        // Closed-key folding: folds Ta-Marbuta ة -> ه for closed lookup tables only
        assertThat(ArabicLanguage.foldClosedKey("المملكة العربية السعودية")).isEqualTo("المملكه العربيه السعوديه");
    }

    @Test
    void handlesArabicAndLatinLanguageCommandsWithNegationGuards() {
        assertThat(ArabicLanguage.request("أجب بالعربية", null)).isEqualTo("ar-SA");
        assertThat(ArabicLanguage.request("من فضلك تحدث باللغة العربية", null)).isEqualTo("ar-SA");
        assertThat(ArabicLanguage.request("العربية من فضلك", null)).isEqualTo("ar-SA");
        assertThat(ArabicLanguage.request("أجب بالإنجليزية", null)).isEqualTo("en");
        assertThat(ArabicLanguage.request("please answer in arabic", "please answer in arabic")).isEqualTo("ar-SA");

        assertThat(ArabicLanguage.isLanguageOnlyRequest("تحدث بالعربية من فضلك")).isTrue();
        assertThat(ArabicLanguage.isLanguageOnlyRequest("answer in arabic please")).isTrue();

        String inline = "تحدث بالعربية أريد باقة لليابان 7 أيام";
        assertThat(ArabicLanguage.isLanguageOnlyRequest(inline)).isFalse();
        assertThat(ArabicLanguage.requestedLanguage(inline, null)).isEqualTo("ar-SA");

        for (String negated : List.of("لا أريد العربية", "بدون العربية", "لست أتحدث العربية", "do not answer in arabic")) {
            assertThat(ArabicLanguage.request(negated, negated)).as("negated request: %s", negated).isNull();
            assertThat(ArabicLanguage.requestedLanguage(negated, negated)).as("negated requested: %s", negated).isNull();
            assertThat(ArabicLanguage.isLanguageOnlyRequest(negated)).as("negated only: %s", negated).isFalse();
        }
    }

    @Test
    void verifiesArabicMessageAndUiTermBundlesMatchThaiKeysAndContainNoEmptyValues() {
        var control = ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_DEFAULT);
        ResourceBundle messagesTh = ResourceBundle.getBundle("com.blueai.rag.chat.messages", Locale.forLanguageTag("th-TH"), control);
        ResourceBundle messagesAr = ResourceBundle.getBundle("com.blueai.rag.chat.messages", Locale.forLanguageTag("ar-SA-u-nu-latn"), control);
        assertThat(messagesAr.keySet()).containsExactlyInAnyOrderElementsOf(messagesTh.keySet());
        assertThat(messagesAr.keySet()).hasSize(15);
        for (String key : messagesAr.keySet()) {
            assertThat(messagesAr.getString(key)).as("messages_ar[%s]", key).isNotBlank();
        }

        ResourceBundle uiTh = ResourceBundle.getBundle("com.blueai.rag.chat.ui_terms", Locale.forLanguageTag("th-TH"), control);
        ResourceBundle uiAr = ResourceBundle.getBundle("com.blueai.rag.chat.ui_terms", Locale.forLanguageTag("ar-SA-u-nu-latn"), control);
        assertThat(uiAr.keySet()).containsExactlyInAnyOrderElementsOf(uiTh.keySet());
        assertThat(uiAr.keySet()).hasSize(23);
        assertThat(uiAr.getString("settings")).isEqualTo("الإعدادات");
        assertThat(uiAr.getString("roaming")).isEqualTo("تجوال البيانات");
        assertThat(uiAr.getString("addEsim")).isEqualTo("إضافة eSIM");
    }
}
