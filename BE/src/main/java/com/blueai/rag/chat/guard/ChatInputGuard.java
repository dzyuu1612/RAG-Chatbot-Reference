package com.blueai.rag.chat.guard;

import com.blueai.product.model.ProductConversationState;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.rag.chat.locale.LocalLanguageDetector;
import com.blueai.rag.chat.locale.ReplyLanguages;
import com.blueai.rag.chat.locale.languages.ArabicLanguage;
import com.blueai.rag.chat.locale.languages.GermanLanguage;
import com.blueai.rag.chat.locale.languages.HindiLanguage;
import com.blueai.rag.chat.locale.languages.ItalianLanguage;
import com.blueai.rag.chat.locale.languages.KhmerLanguage;
import com.blueai.rag.chat.locale.languages.LaoLanguage;
import com.blueai.rag.chat.locale.languages.PortugueseLanguage;
import com.blueai.rag.chat.locale.languages.RussianLanguage;
import com.blueai.rag.chat.locale.languages.SpanishLanguage;
import com.blueai.rag.chat.locale.languages.ThaiLanguage;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Deterministic input classification guards evaluated before invoking LLM or RAG retrieval:
 * filters emoji-only / gibberish inputs, identifies slot replies needing locale resolution,
 * and decides when an open comparison qualifies for Tier 3 LLM tool routing.
 */
public final class ChatInputGuard {

    private static final Pattern EXPLICIT_SKU_TOKEN = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_])(?:BLU-ESIM-[A-Za-z0-9._-]+|"
                    + "SKU\\s*(?:[:=]\\s*[A-Za-z0-9._-]+|(?=[A-Za-z0-9_-]*(?:\\d|-|_))[A-Za-z0-9._-]+|(?-i:[A-Z0-9]{2,}))|"
                    + "(?-i:(?=[A-Z0-9-]*[A-Z])(?=[A-Z0-9-]*\\d)[A-Z0-9]+(?:-[A-Z0-9]+)+))(?![A-Za-z0-9_])");

    private static final Pattern KEYBOARD_SMASH = Pattern.compile(
            "(?i)(?:asdf|sdfg|dfgh|fghj|ghjk|hjkl|qwer|wert|erty|rtyu|tyui|yuio|uiop|zxcv|xcvb|cvbn|vbnm|qazw|wsxe)");
    private static final Pattern REPEATED_LETTER = Pattern.compile("(?i)([a-z])\\1{4,}");
    private static final Pattern CONSONANT_RUN = Pattern.compile("(?i)[bcdfghjklmnpqrstvwxz]{6,}");
    private static final Pattern LATIN_WORD = Pattern.compile("[A-Za-z]+");
    private static final Set<String> SHORT_KNOWN_LATIN_TOKENS = Set.of(
            "ok", "okay", "hi", "hey", "hello", "sim", "esim", "apn", "eid", "imei", "qr",
            "ios", "vip", "pro", "max", "usd", "vnd", "gb", "mb", "tb", "sms", "otp", "fup", "yes", "no");

    private ChatInputGuard() {
    }

    public static boolean isOpenComparisonEligibleForTier3(
            ProductAdvisor.Grounding product,
            String question,
            ProductConversationState originalProductState) {
        return product != null
                && product.status() == ProductAdvisor.Status.NEEDS_DETAILS
                && product.details().contains(ProductAdvisor.Detail.COMPARISON)
                && product.facts().isEmpty()
                && (originalProductState == null || originalProductState.displayedSkus().isEmpty())
                && question != null
                && !EXPLICIT_SKU_TOKEN.matcher(question).find();
    }

    public static boolean isPureEmojiOrPunctuation(String text) {
        return text != null && !text.isBlank()
                && text.codePoints().noneMatch(cp -> Character.isLetter(cp) || Character.isDigit(cp));
    }

    public static boolean isGibberish(String text) {
        if (text == null || text.isBlank() || isPureEmojiOrPunctuation(text)) {
            return false;
        }
        if (text.codePoints().anyMatch(cp -> Character.isLetter(cp)
                && Character.UnicodeScript.of(cp) != Character.UnicodeScript.LATIN)) {
            return false;
        }
        if (EXPLICIT_SKU_TOKEN.matcher(text).find() || text.contains("*#06#")) {
            return false;
        }
        if (LocalLanguageDetector.detect(text) != null || LocalLanguageDetector.detectLatin(text) != null) {
            return false;
        }
        var matcher = LATIN_WORD.matcher(text);
        List<String> words = new ArrayList<>();
        while (matcher.find()) {
            words.add(matcher.group().toLowerCase(Locale.ROOT));
        }
        if (words.isEmpty()) {
            return false;
        }
        if (words.stream().anyMatch(SHORT_KNOWN_LATIN_TOKENS::contains)) {
            return false;
        }
        if (KEYBOARD_SMASH.matcher(text).find() || REPEATED_LETTER.matcher(text).find()) {
            return true;
        }
        return words.stream().anyMatch(word ->
                (word.length() >= 7 && word.chars().noneMatch(ch -> "aeiouy".indexOf(ch) >= 0))
                        || CONSONANT_RUN.matcher(word).find());
    }

    public static boolean needsLocaleBeforeQuota(String question) {
        String normalizedSlot = question.toLowerCase(Locale.ROOT).replaceFirst("[.!?]+$", "").trim();
        String foldedSlot = Normalizer.normalize(
                        Normalizer.normalize(normalizedSlot, Normalizer.Form.NFKC)
                                .toLowerCase(Locale.ROOT).replace("ß", "ss"),
                        Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd')
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .trim();
        return ReplyLanguages.russianEnabled() && RussianLanguage.isSlot(normalizedSlot)
                || ReplyLanguages.thaiEnabled() && ThaiLanguage.isQuantitySlot(question)
                || ReplyLanguages.hindiEnabled() && (HindiLanguage.isNeutralSlot(question) || HindiLanguage.isQuantitySlot(question))
                || ReplyLanguages.laoEnabled() && (LaoLanguage.isNeutralSlot(question) || LaoLanguage.isQuantitySlot(question))
                || ReplyLanguages.khmerEnabled() && (KhmerLanguage.isNeutralSlot(question) || KhmerLanguage.isQuantitySlot(question))
                || ReplyLanguages.arabicEnabled() && (ArabicLanguage.isNeutralSlot(question) || ArabicLanguage.isQuantitySlot(question))
                || ReplyLanguages.spanishEnabled() && SpanishLanguage.isNeutralSlot(foldedSlot)
                || ReplyLanguages.portugueseEnabled() && PortugueseLanguage.isNeutralSlot(foldedSlot)
                || ReplyLanguages.germanEnabled() && GermanLanguage.isNeutralSlot(foldedSlot)
                || ReplyLanguages.italianEnabled() && ItalianLanguage.isNeutralSlot(foldedSlot)
                || ReplyLanguages.traditionalChineseEnabled() && normalizedSlot.matches("\\d+\\s*(?:天|日|週|月|人|張|個)")
                || (ReplyLanguages.russianEnabled() || ReplyLanguages.thaiEnabled()
                        || ReplyLanguages.hindiEnabled() || ReplyLanguages.laoEnabled()
                        || ReplyLanguages.khmerEnabled() || ReplyLanguages.arabicEnabled()
                        || ReplyLanguages.spanishEnabled() || ReplyLanguages.portugueseEnabled()
                        || ReplyLanguages.germanEnabled() || ReplyLanguages.italianEnabled()
                        || ReplyLanguages.traditionalChineseEnabled())
                        && normalizedSlot.matches("\\d+(?:[.,]\\d+)?\\s*(?:gb|mb|tb|days?|months?)");
    }
}
