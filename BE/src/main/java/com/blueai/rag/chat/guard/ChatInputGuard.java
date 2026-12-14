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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Deterministic input classification guards evaluated before invoking LLM or RAG retrieval:
 * filters emoji-only / gibberish inputs, identifies slot replies needing locale resolution,
 * and decides when an open comparison qualifies for Tier 3 LLM tool routing.
 */
public final class ChatInputGuard {

    private static final Pattern STRIP_FORMAT_AND_CONTROL = Pattern.compile("[\\p{Cf}\\p{Cc}&&[^\\n\\t]]");
    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern EXPLICIT_SKU_TOKEN = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_])(?:BLU-ESIM-[A-Za-z0-9._-]+|"
                    + "SKU\\s*(?:[:=]\\s*[A-Za-z0-9._-]+|(?=[A-Za-z0-9_-]*(?:\\d|-|_))[A-Za-z0-9._-]+|(?-i:[A-Z0-9]{2,}))|"
                    + "(?-i:(?=[A-Z0-9-]*[A-Z])(?=[A-Z0-9-]*\\d)[A-Z0-9]+(?:-[A-Z0-9]+)+))(?![A-Za-z0-9_])");

    private static final Pattern KEYBOARD_SMASH = Pattern.compile(
            "(?i)(?:asdf|sdfg|dfgh|fghj|ghjk|hjkl|qwer|wert|erty|rtyu|tyui|yuio|uiop|zxcv|xcvb|cvbn|vbnm|qazw|wsxe)");
    private static final Pattern STRONG_KEYBOARD_SMASH = Pattern.compile(
            "(?i)(?:asdf|sdfg|dfgh|fghj|ghjk|hjkl|qwer|rtyu|tyui|yuio|uiop|zxcv|xcvb|cvbn|vbnm|qazw|wsxe)");
    private static final Pattern REPEATED_LETTER = Pattern.compile("(?i)([a-z])\\1{4,}");
    private static final Pattern CONSONANT_RUN = Pattern.compile("(?i)[bcdfghjklmnpqrstvwxz]{6,}");
    private static final Pattern LATIN_WORD = Pattern.compile("[A-Za-z]+");
    private static final Pattern UNICODE_WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final int REPETITIVE_CONSECUTIVE_THRESHOLD = 8;
    private static final int REPETITIVE_TOTAL_WORD_THRESHOLD = 12;
    private static final int REPETITIVE_FREQUENCY_PERCENT = 70;
    private static final Set<String> SHORT_KNOWN_LATIN_TOKENS = Set.of(
            "ok", "okay", "hi", "hey", "hello", "sim", "esim", "apn", "eid", "imei", "qr",
            "ios", "vip", "pro", "max", "usd", "vnd", "gb", "mb", "tb", "sms", "otp", "fup", "yes", "no");

    private ChatInputGuard() {
    }

    /**
     * Applies NFKC normalization and strips invisible format ({@code \p{Cf}}) and control ({@code \p{Cc}})
     * characters while preserving spaces, tabs, and newlines.
     */
    public static String sanitize(String text) {
        if (text == null) {
            return null;
        }
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
        return STRIP_FORMAT_AND_CONTROL.matcher(normalized).replaceAll("").trim();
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
        if (text == null || text.isBlank()) {
            return false;
        }
        String cleaned = sanitize(text);
        return cleaned.isBlank()
                || cleaned.codePoints().noneMatch(cp -> Character.isLetter(cp) || Character.isDigit(cp));
    }

    public static boolean isGibberish(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String cleaned = sanitize(text);
        if (cleaned.isBlank() || isPureEmojiOrPunctuation(cleaned)) {
            return false;
        }
        if (isRepetitiveWordSpam(cleaned)) {
            return true;
        }
        int totalLetters = 0;
        int nonLatinLetters = 0;
        int offset = 0;
        while (offset < cleaned.length()) {
            int cp = cleaned.codePointAt(offset);
            offset += Character.charCount(cp);
            if (Character.isLetter(cp)) {
                totalLetters++;
                if (Character.UnicodeScript.of(cp) != Character.UnicodeScript.LATIN) {
                    nonLatinLetters++;
                }
            }
        }
        if (totalLetters == 0 || nonLatinLetters * 5 >= totalLetters) {
            return false;
        }
        boolean hasExplicitSkuOrCode = EXPLICIT_SKU_TOKEN.matcher(cleaned).find() || cleaned.contains("*#06#");
        String candidateText = hasExplicitSkuOrCode
                ? EXPLICIT_SKU_TOKEN.matcher(cleaned).replaceAll(" ").replace("*#06#", " ")
                : cleaned;
        List<String> words = extractLatinWords(candidateText);
        if (words.isEmpty()) {
            return false;
        }
        String detected = LocalLanguageDetector.detect(cleaned);
        String detectedLatin = LocalLanguageDetector.detectLatin(cleaned);
        boolean languageDetected = detected != null || detectedLatin != null;

        int gibberishTokens = 0;
        int knownShortTokens = 0;
        for (String word : words) {
            if (SHORT_KNOWN_LATIN_TOKENS.contains(word)) {
                knownShortTokens++;
                continue;
            }
            if (isGibberishLatinToken(word, languageDetected)) {
                gibberishTokens++;
            }
        }
        if (words.size() >= 3) {
            // Require >= 50% gibberish tokens; ignore isolated homoglyph chars (< 20% non-Latin)
            // even if a short known token like "hi" biased language detection or short-token check.
            return gibberishTokens * 2 >= words.size() && (detected == null || nonLatinLetters * 5 < totalLetters);
        }
        if (hasExplicitSkuOrCode) {
            return false;
        }
        if (knownShortTokens == words.size()) {
            return false;
        }
        return gibberishTokens * 2 >= words.size();
    }

    private static boolean isGibberishLatinToken(String word, boolean languageDetected) {
        if (REPEATED_LETTER.matcher(word).find()
                || CONSONANT_RUN.matcher(word).find()
                || (word.length() >= 7 && word.chars().noneMatch(ch -> "aeiouy".indexOf(ch) >= 0))) {
            return true;
        }
        return languageDetected
                ? STRONG_KEYBOARD_SMASH.matcher(word).find()
                : KEYBOARD_SMASH.matcher(word).find();
    }

    private static List<String> extractLatinWords(String text) {
        String folded = COMBINING_MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD))
                .replaceAll("")
                .replace('đ', 'd')
                .replace('Đ', 'D');
        var matcher = LATIN_WORD.matcher(folded);
        List<String> words = new ArrayList<>();
        while (matcher.find()) {
            words.add(matcher.group().toLowerCase(Locale.ROOT));
        }
        return words;
    }

    private static boolean isRepetitiveWordSpam(String cleaned) {
        var matcher = UNICODE_WORD.matcher(cleaned.toLowerCase(Locale.ROOT));
        Map<String, Integer> counts = new HashMap<>();
        int totalWords = 0;
        String previous = null;
        int consecutive = 0;
        int maxConsecutive = 0;
        int maxFrequency = 0;
        while (matcher.find()) {
            String word = matcher.group();
            totalWords++;
            int freq = counts.merge(word, 1, Integer::sum);
            if (freq > maxFrequency) {
                maxFrequency = freq;
            }
            if (word.equals(previous)) {
                consecutive++;
            } else {
                previous = word;
                consecutive = 1;
            }
            if (consecutive > maxConsecutive) {
                maxConsecutive = consecutive;
            }
        }
        if (maxConsecutive >= REPETITIVE_CONSECUTIVE_THRESHOLD) {
            return true;
        }
        return totalWords >= REPETITIVE_TOTAL_WORD_THRESHOLD
                && maxFrequency * 100 >= totalWords * REPETITIVE_FREQUENCY_PERCENT;
    }

    public static boolean needsLocaleBeforeQuota(String question) {
        String cleaned = sanitize(question);
        if (cleaned == null || cleaned.isEmpty()) {
            return false;
        }
        String normalizedSlot = cleaned.toLowerCase(Locale.ROOT).replaceFirst("[.!?]+$", "").trim();
        String foldedSlot = COMBINING_MARKS.matcher(
                        Normalizer.normalize(normalizedSlot, Normalizer.Form.NFKC)
                                .toLowerCase(Locale.ROOT).replace("ß", "ss"))
                .replaceAll("")
                .replace('đ', 'd')
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .trim();
        foldedSlot = Normalizer.normalize(foldedSlot, Normalizer.Form.NFC);
        return ReplyLanguages.russianEnabled() && RussianLanguage.isSlot(normalizedSlot)
                || ReplyLanguages.thaiEnabled() && ThaiLanguage.isQuantitySlot(cleaned)
                || ReplyLanguages.hindiEnabled() && (HindiLanguage.isNeutralSlot(cleaned) || HindiLanguage.isQuantitySlot(cleaned))
                || ReplyLanguages.laoEnabled() && (LaoLanguage.isNeutralSlot(cleaned) || LaoLanguage.isQuantitySlot(cleaned))
                || ReplyLanguages.khmerEnabled() && (KhmerLanguage.isNeutralSlot(cleaned) || KhmerLanguage.isQuantitySlot(cleaned))
                || ReplyLanguages.arabicEnabled() && (ArabicLanguage.isNeutralSlot(cleaned) || ArabicLanguage.isQuantitySlot(cleaned))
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
