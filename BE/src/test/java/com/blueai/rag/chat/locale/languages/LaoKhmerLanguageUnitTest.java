package com.blueai.rag.chat.locale.languages;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class LaoKhmerLanguageUnitTest {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\d+\\}");

    @Test
    void laoScriptDetectionNormalizationAndSlots() {
        assertThat(LaoLanguage.hasScript("ສະບາຍດີ")).isTrue();
        assertThat(LaoLanguage.hasScript("ຂໍຊື້ eSIM ໄປຍີ່ປຸ່ນ")).isTrue();
        assertThat(LaoLanguage.hasScript("໗")).isFalse();
        assertThat(LaoLanguage.hasScript("สวัสดี")).isFalse();
        assertThat(LaoLanguage.hasScript("hello")).isFalse();
        assertThat(LaoLanguage.hasScript(null)).isFalse();

        assertThat(LaoLanguage.letterCount("ສະບາຍດີ eSIM")).isEqualTo(6);
        assertThat(LaoLanguage.withoutScript("ຂໍຊື້ eSIM 7 ມື້").strip()).isEqualTo("eSIM 7");

        assertThat(LaoLanguage.text(null)).isEmpty();
        assertThat(LaoLanguage.text("ກ\u0ecd\u0eb2ປູເຈຍ")).isEqualTo("ກຳປູເຈຍ");
        assertThat(LaoLanguage.text("ຫນຶ່ງ ຫມື່ນ")).isEqualTo("ໜຶ່ງ ໝື່ນ");

        assertThat(LaoLanguage.isGreeting("ສະບາຍດີ")).isTrue();
        assertThat(LaoLanguage.isGreeting("ສະບາຍດີເຈົ້າ!")).isTrue();
        assertThat(LaoLanguage.isGreeting("ຂໍຊື້ eSIM")).isFalse();

        for (String slot : List.of("2 ອາທິດເຈົ້າ", "10 GBເຈົ້າ", "500 MB ເຈົ້າ", "ສິບຫ້າມື້", "ຊາວເອັດມື້", "ສາມສິບເອັດມື້", "ສອງສາມມື້", "໗ມື້ເຈົ້າ")) {
            assertThat(LaoLanguage.isQuantitySlot(slot)).as("lao slot: %s", slot).isTrue();
        }
        assertThat(LaoLanguage.isQuantitySlot("ຂໍຊື້ eSIM")).isFalse();

        assertThat(LaoLanguage.isNeutralSlot("ຍີ່ປຸ່ນ")).isTrue();
        assertThat(LaoLanguage.isNeutralSlot("ໂອເຄ")).isTrue();
        assertThat(LaoLanguage.isNeutralSlot("7 ມື້")).isTrue();
        assertThat(LaoLanguage.isNeutralSlot("ຂໍຊື້ eSIM ໄປຍີ່ປຸ່ນ 7 ມື້")).isFalse();
    }

    @Test
    void laoLanguageRequestsAndNegations() {
        assertThat(LaoLanguage.isLanguageOnlyRequest("ພາສາລາວ")).isTrue();
        assertThat(LaoLanguage.isLanguageOnlyRequest("ພາສາລາວເຈົ້າ.")).isTrue();
        assertThat(LaoLanguage.isLanguageOnlyRequest("ກະລຸນາຕອບເປັນພາສາລາວ")).isTrue();
        assertThat(LaoLanguage.requestedLanguage("ກະລຸນາຕອບເປັນພາສາລາວ", "")).isEqualTo("lo-LA");
        assertThat(LaoLanguage.requestedLanguage("ຕອບເປັນພາສາອັງກິດ", "")).isEqualTo("en");

        String inline = "ຕອບເປັນພາສາລາວ ມີແພັກເກັດໄປຍີ່ປຸ່ນບໍ່";
        assertThat(LaoLanguage.isLanguageOnlyRequest(inline)).isFalse();
        assertThat(LaoLanguage.requestedLanguage(inline, "")).isEqualTo("lo-LA");

        assertThat(LaoLanguage.requestedLanguage("answer in lao", "answer in lao")).isEqualTo("lo-LA");
        assertThat(LaoLanguage.requestedLanguage("tra loi bang tieng lao", "tra loi bang tieng lao")).isEqualTo("lo-LA");
        assertThat(LaoLanguage.requestedLanguage("do not answer in lao", "do not answer in lao")).isNull();

        for (String negated : List.of("ບໍ່ຕ້ອງຕອບເປັນພາສາລາວ", "ຢ່າໃຊ້ພາສາລາວ", "ຫ້າມຕອບເປັນພາສາລາວ")) {
            assertThat(LaoLanguage.requestedLanguage(negated, "")).as(negated).isNull();
            assertThat(LaoLanguage.isLanguageOnlyRequest(negated)).as(negated).isFalse();
        }
    }

    @Test
    void khmerScriptDetectionNormalizationAndSlots() {
        assertThat(KhmerLanguage.hasScript("សួស្តី")).isTrue();
        assertThat(KhmerLanguage.hasScript("ផ្សេងៗ")).isTrue();
        assertThat(KhmerLanguage.hasScript("ៗ")).isFalse();
        assertThat(KhmerLanguage.hasScript("ៗ!")).isFalse();
        assertThat(KhmerLanguage.hasScript("។៕")).isFalse();
        assertThat(KhmerLanguage.hasScript("០១២៣")).isFalse();
        assertThat(KhmerLanguage.hasScript("\u19E0\u19F0")).isFalse();
        assertThat(KhmerLanguage.hasScript(null)).isFalse();

        assertThat(KhmerLanguage.letterCount("សួស្តី")).isEqualTo(3);
        assertThat(KhmerLanguage.letterCount("ៗ")).isZero();
        assertThat(KhmerLanguage.withoutScript("សុំទិញ eSIM 7 ថ្ងៃ").strip()).isEqualTo("eSIM 7");

        assertThat(KhmerLanguage.text(null)).isEmpty();
        assertThat(KhmerLanguage.text("កូរ៉េ\u200Bខាង\u200Cត្បូង\u200D\uFEFF")).isEqualTo("កូរ៉េខាងត្បូង");

        assertThat(KhmerLanguage.isGreeting("សួស្តី")).isTrue();
        assertThat(KhmerLanguage.isGreeting("សួស្ដី!")).isTrue();
        assertThat(KhmerLanguage.isGreeting("ជម្រាបសួរ")).isTrue();
        assertThat(KhmerLanguage.isGreeting("សុំទិញ eSIM")).isFalse();

        for (String slot : List.of("7 ថ្ងៃ", "២ សប្តាហ៍", "២ សប្ដាហ៍", "10 GB", "500 MB", "ដប់ប្រាំពីរថ្ងៃ", "ម្ភៃមួយថ្ងៃ", "សាមសិបមួយថ្ងៃ")) {
            assertThat(KhmerLanguage.isQuantitySlot(slot)).as("khmer slot: %s", slot).isTrue();
        }
        assertThat(KhmerLanguage.isQuantitySlot("សុំទិញ eSIM")).isFalse();

        assertThat(KhmerLanguage.isNeutralSlot("កូរ៉េ\u200Bខាង\u200Bត្បូង")).isTrue();
        assertThat(KhmerLanguage.isNeutralSlot("អរគុណ")).isTrue();
        assertThat(KhmerLanguage.isNeutralSlot("7 ថ្ងៃ")).isTrue();
        assertThat(KhmerLanguage.isNeutralSlot("សុំទិញ eSIM ទៅជប៉ុន 7 ថ្ងៃ")).isFalse();
    }

    @Test
    void khmerLanguageRequestsAndNegations() {
        assertThat(KhmerLanguage.isLanguageOnlyRequest("ភាសាខ្មែរ")).isTrue();
        assertThat(KhmerLanguage.isLanguageOnlyRequest("សូមឆ្លើយជាភាសាខ្មែរ")).isTrue();
        assertThat(KhmerLanguage.requestedLanguage("សូមឆ្លើយជាភាសាខ្មែរ", "")).isEqualTo("km-KH");
        assertThat(KhmerLanguage.requestedLanguage("សូមឆ្លើយជាភាសាអង់គ្លេស", "")).isEqualTo("en");

        String inline = "ឆ្លើយជាភាសាខ្មែរ តើមានកញ្ចប់ទៅជប៉ុនទេ";
        assertThat(KhmerLanguage.isLanguageOnlyRequest(inline)).isFalse();
        assertThat(KhmerLanguage.requestedLanguage(inline, "")).isEqualTo("km-KH");

        assertThat(KhmerLanguage.requestedLanguage("reply in khmer", "reply in khmer")).isEqualTo("km-KH");
        assertThat(KhmerLanguage.requestedLanguage("tra loi bang tieng khmer", "tra loi bang tieng khmer")).isEqualTo("km-KH");
        assertThat(KhmerLanguage.requestedLanguage("do not reply in khmer", "do not reply in khmer")).isNull();

        for (String negated : List.of("មិនបាច់ឆ្លើយជាភាសាខ្មែរ", "កុំប្រើភាសាខ្មែរ", "ហាមឆ្លើយជាភាសាខ្មែរ")) {
            assertThat(KhmerLanguage.requestedLanguage(negated, "")).as(negated).isNull();
            assertThat(KhmerLanguage.isLanguageOnlyRequest(negated)).as(negated).isFalse();
        }
    }

    @Test
    void resourceBundlesMatchThaiKeysPlaceholdersAndScriptPurity() throws IOException {
        assertBundleParity("com.blueai.rag.chat.messages", "th-TH", "lo-LA", 15);
        assertBundleParity("com.blueai.rag.chat.messages", "th-TH", "km-KH", 15);
        assertBundleParity("com.blueai.rag.chat.ui_terms", "th-TH", "lo-LA", 23);
        assertBundleParity("com.blueai.rag.chat.ui_terms", "th-TH", "km-KH", 23);
        assertBundleParity("com.blueai.product.labels", "th-TH", "lo-LA", 63);
        assertBundleParity("com.blueai.product.labels", "th-TH", "km-KH", 63);

        ResourceBundle labelsLo = loadBundle("com.blueai.product.labels", "lo-LA");
        ResourceBundle labelsKm = loadBundle("com.blueai.product.labels", "km-KH");
        assertThat(labelsLo.getString("reply.sandbox")).contains("SANDBOX");
        assertThat(labelsKm.getString("reply.sandbox")).contains("SANDBOX");

        // Zero Thai codepoints anywhere in Lao Java modules or *_lo.properties
        for (Path path : List.of(
                Path.of("src/main/java/com/blueai/rag/chat/locale/languages/LaoLanguage.java"),
                Path.of("src/main/java/com/blueai/product/locale/LaoSalesInput.java"),
                Path.of("src/main/resources/com/blueai/rag/chat/messages_lo.properties"),
                Path.of("src/main/resources/com/blueai/rag/chat/ui_terms_lo.properties"),
                Path.of("src/main/resources/com/blueai/product/labels_lo.properties"))) {
            byte[] bytes = Files.readAllBytes(path);
            assertThat(bytes.length).isGreaterThan(0);
            assertThat(bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF)
                    .as("No BOM in %s", path).isFalse();
            String content = new String(bytes, StandardCharsets.UTF_8);
            assertThat(content.codePoints().anyMatch(cp -> cp >= 0x0E00 && cp <= 0x0E7F))
                    .as("Zero Thai chars in %s", path).isFalse();
        }

        // Gender-neutral Khmer bundles: no gendered particles or zero-width spaces
        for (Path path : List.of(
                Path.of("src/main/resources/com/blueai/rag/chat/messages_km.properties"),
                Path.of("src/main/resources/com/blueai/rag/chat/ui_terms_km.properties"),
                Path.of("src/main/resources/com/blueai/product/labels_km.properties"))) {
            String content = Files.readString(path, StandardCharsets.UTF_8);
            assertThat(content).doesNotContain("បាទ", "ចាស", "ចា៎", "\u200B");
        }
    }

    private static void assertBundleParity(String baseName, String refTag, String targetTag, int expectedSize) {
        ResourceBundle ref = loadBundle(baseName, refTag);
        ResourceBundle target = loadBundle(baseName, targetTag);
        assertThat(ref.keySet()).hasSize(expectedSize);
        assertThat(target.keySet()).containsExactlyInAnyOrderElementsOf(ref.keySet());
        for (String key : ref.keySet()) {
            String targetVal = target.getString(key);
            assertThat(targetVal).as("%s[%s]", baseName, key).isNotBlank();
            assertThat(placeholders(targetVal)).as("placeholders %s[%s]", baseName, key)
                    .containsExactlyInAnyOrderElementsOf(placeholders(ref.getString(key)));
        }
    }

    private static ResourceBundle loadBundle(String baseName, String tag) {
        return ResourceBundle.getBundle(baseName, Locale.forLanguageTag(tag),
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES));
    }

    private static Set<String> placeholders(String text) {
        Matcher m = PLACEHOLDER.matcher(text);
        java.util.Set<String> found = new java.util.HashSet<>();
        while (m.find()) found.add(m.group());
        return found;
    }
}
