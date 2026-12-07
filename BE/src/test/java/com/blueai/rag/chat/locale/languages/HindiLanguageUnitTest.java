package com.blueai.rag.chat.locale.languages;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.List;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class HindiLanguageUnitTest {
    private static final String FLAG = "blueai.chat.hindi-enabled";
    private String previous;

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

    @Test
    void normalizesNuktaToNfcAndInspectsDevanagariScript() {
        assertThat(HindiLanguage.text(null)).isEmpty();
        // Precomposed Nukta U+095B (ज़) and U+095E (फ़) decompose under NFC to base + U+093C.
        String nfcZ = HindiLanguage.text("\u095B\u094D\u092F\u093E\u0926\u093E");
        assertThat(nfcZ).isEqualTo("\u091C\u093C\u094D\u092F\u093E\u0926\u093E");
        assertThat(Normalizer.isNormalized(nfcZ, Normalizer.Form.NFC)).isTrue();
        assertThat(HindiLanguage.text("\u095E\u094B\u0928")).isEqualTo("\u092B\u093C\u094B\u0928");

        assertThat(HindiLanguage.hasScript("नमस्ते")).isTrue();
        assertThat(HindiLanguage.hasScript("मुझे eSIM चाहिए")).isTrue();
        assertThat(HindiLanguage.hasScript("७")).isFalse();
        assertThat(HindiLanguage.hasScript("१२३।॥")).isFalse();
        assertThat(HindiLanguage.hasScript("eSIM iPhone 16")).isFalse();

        assertThat(HindiLanguage.letterCount("जापान 7 दिन")).isEqualTo(5);
        assertThat(HindiLanguage.withoutScript("जापान eSIM 7 दिन").trim()).contains("eSIM", "7");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "मला जपानसाठी ई-सिम हवा आहे",
            "तुम्ही कसे आहात? किती वेळ लागेल?",
            "मराठीमध्ये माहिती द्या",
            "तुम्हाला डेटा रोमिंग सुरू करावे लागेल",
            "ॲप उघडा आणि पुढे जा"
    })
    void rejectsMarathiWithSisterLanguageGuard(String marathi) {
        assertThat(HindiLanguage.isOtherDevanagariLanguage(marathi)).as("marathi: %s", marathi).isTrue();
        assertThat(HindiLanguage.isHindi(marathi)).as("marathi: %s", marathi).isFalse();
        assertThat(HindiLanguage.isPureHindiDevanagari(marathi)).as("marathi: %s", marathi).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "जापानको लागि eSIM चाहिन्छ",
            "मलाई कति दिनको प्लान चाहिन्छ?",
            "तपाईं कसरी सेटअप गर्नुहुन्छ?",
            "हाम्रो नेटवर्कमा सिग्नल छैन",
            "सेटिङ कहाँ छ?"
    })
    void rejectsNepaliWithSisterLanguageGuard(String nepali) {
        assertThat(HindiLanguage.isOtherDevanagariLanguage(nepali)).as("nepali: %s", nepali).isTrue();
        assertThat(HindiLanguage.isHindi(nepali)).as("nepali: %s", nepali).isFalse();
    }

    @Test
    void acceptsHindiIncludingLoanwordsWithAuVowelAndSharedKahan() {
        for (String hindi : List.of(
                "नमस्ते!",
                "नमस्कार",
                "मुझे जापान के लिए 7 दिन का eSIM चाहिए।",
                "यह ऑफ़र ऑनलाइन उपलब्ध है।",
                "कृपया पहला ऑप्शन चुनें।",
                "सेटिंग्स कहाँ है?",
                "हाँ, ठीक है।"
        )) {
            assertThat(HindiLanguage.isOtherDevanagariLanguage(hindi)).as("hindi: %s", hindi).isFalse();
            assertThat(HindiLanguage.isHindi(hindi)).as("hindi: %s", hindi).isTrue();
        }
        assertThat(HindiLanguage.isGreeting("नमस्ते!")).isTrue();
        assertThat(HindiLanguage.isGreeting("नमस्कार जी")).isTrue();
        assertThat(HindiLanguage.isGreeting("जापान 7 दिन")).isFalse();
        assertThat(HindiLanguage.isPureHindiDevanagari("हाँ")).isTrue();
        assertThat(HindiLanguage.isPureHindiDevanagari("जापान 7 दिन")).isTrue();
    }

    @Test
    void recognizesNeutralAndQuantitySlotsWithDevanagariDigitsAndNukta() {
        for (String slot : List.of("७ दिन", "१० जीबी", "सात दिन", "दो हफ़्ते", "दो हफ्ते", "2 सप्ताह", "10 GB", "जापान", "हाँ", "ठीक है")) {
            assertThat(HindiLanguage.isNeutralSlot(slot)).as("neutral: %s", slot).isTrue();
        }
        for (String qty : List.of("7 दिन", "७ दिन", "10 जीबी", "500 MB", "दो हफ़्ते", "2 सप्ताह", "इकतीस दिन")) {
            assertThat(HindiLanguage.isQuantitySlot(qty)).as("qty: %s", qty).isTrue();
        }
        assertThat(HindiLanguage.isQuantitySlot("दिनांक 15")).isFalse();
        assertThat(HindiLanguage.isQuantitySlot("मुझे जापान जाना है")).isFalse();
    }

    @Test
    void handlesExplicitLanguageSwitchesAndNegationGuards() {
        for (String onlySwitch : List.of(
                "हिंदी में जवाब दें",
                "कृपया हिन्दी में बात करें।",
                "हिंदी में बताइए",
                "हिंदी",
                "Hindi please",
                "answer in hindi",
                "tra loi bang tieng an do"
        )) {
            assertThat(HindiLanguage.requestedLanguage(onlySwitch)).as("switch: %s", onlySwitch).isEqualTo("hi-IN");
            assertThat(HindiLanguage.isLanguageOnlyRequest(onlySwitch)).as("only: %s", onlySwitch).isTrue();
        }
        assertThat(HindiLanguage.requestedLanguage("अंग्रेजी में जवाब दें")).isEqualTo("en");
        assertThat(HindiLanguage.requestedLanguage("वियतनामी में उत्तर दें")).isEqualTo("vi");

        String inline = "हिंदी में जवाब दें। क्या जापान का ई-सिम है?";
        assertThat(HindiLanguage.requestedLanguage(inline)).isEqualTo("hi-IN");
        assertThat(HindiLanguage.isLanguageOnlyRequest(inline)).isFalse();

        for (String blocked : List.of(
                "हिंदी में जवाब मत दें",
                "हिंदी में नहीं",
                "don't reply in hindi",
                "not in hindi",
                "khong tra loi bang tieng an do",
                "pas en hindi",
                "What does «हिंदी में जवाब दें» mean?"
        )) {
            assertThat(HindiLanguage.requestedLanguage(blocked)).as("blocked: %s", blocked).isNull();
            assertThat(HindiLanguage.isLanguageOnlyRequest(blocked)).as("blocked-only: %s", blocked).isFalse();
        }
    }

    @Test
    void verifiesHindiBundlesHaveNoBomExactKeyParityPlaceholdersAndPoliteRegister() throws IOException {
        verifyBundle("com/blueai/rag/chat/messages_th.properties", "com/blueai/rag/chat/messages_hi.properties", 15);
        verifyBundle("com/blueai/rag/chat/ui_terms_th.properties", "com/blueai/rag/chat/ui_terms_hi.properties", 23);
        verifyBundle("com/blueai/product/labels_th.properties", "com/blueai/product/labels_hi.properties", 63);

        Properties labelsHi = loadProperties("com/blueai/product/labels_hi.properties");
        assertThat(labelsHi.getProperty("reply.sandbox")).contains("SANDBOX");
        for (String leadingSpaceKey : List.of("total", "daily", "periodUnknown", "reply.daySuffix", "reply.total", "reply.daily", "reply.unknownPeriod", "reply.unknownCurrency")) {
            assertThat(labelsHi.getProperty(leadingSpaceKey)).as("leading space %s", leadingSpaceKey).startsWith(" ");
        }
        for (String trailingSpaceKey : List.of("reply.coverage", "reply.validity", "reply.data", "reply.price", "reply.network")) {
            assertThat(labelsHi.getProperty(trailingSpaceKey)).as("trailing space %s", trailingSpaceKey).endsWith(" ");
        }
    }

    private static void verifyBundle(String referenceResource, String hindiResource, int expectedSize) throws IOException {
        Path hindiPath = Path.of("src/main/resources", hindiResource);
        byte[] bytes = Files.readAllBytes(hindiPath);
        assertThat(bytes.length).isGreaterThan(3);
        assertThat(bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF)
                .as("UTF-8 BOM forbidden in %s", hindiResource)
                .isFalse();

        Properties ref = loadProperties(referenceResource);
        Properties hi = loadProperties(hindiResource);
        assertThat(hi.stringPropertyNames()).hasSize(expectedSize).containsExactlyInAnyOrderElementsOf(ref.stringPropertyNames());
        for (String key : hi.stringPropertyNames()) {
            String value = hi.getProperty(key);
            assertThat(value).as("key %s", key).isNotBlank();
            assertThat(Normalizer.isNormalized(value, Normalizer.Form.NFC)).as("NFC key %s", key).isTrue();
            assertThat(value).as("polite register key %s", key).doesNotContainPattern("(?<![\\p{L}\\p{M}])(?:तुम|तुम्हें|तुम्हारा|तू)(?![\\p{L}\\p{M}])");
            String refVal = ref.getProperty(key);
            for (String placeholder : List.of("{0}", "{1}", "{2}", "{3}")) {
                assertThat(value.contains(placeholder)).as("placeholder %s in %s", placeholder, key).isEqualTo(refVal.contains(placeholder));
            }
        }
    }

    private static Properties loadProperties(String resource) throws IOException {
        Properties props = new Properties();
        try (var stream = HindiLanguageUnitTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertThat(stream).as("missing resource %s", resource).isNotNull();
            props.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        return props;
    }
}
