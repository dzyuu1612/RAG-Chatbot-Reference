package com.blueai.rag.chat.service;

import com.github.pemistahl.lingua.api.Language;
import com.github.pemistahl.lingua.api.LanguageDetector;
import com.github.pemistahl.lingua.api.LanguageDetectorBuilder;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Offline detector. Candidate languages include Japanese/Korean to avoid forcing them into Chinese. */
final class LocalLanguageDetector {
    private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern LATIN_MARKS = Pattern.compile("(?<=\\p{IsLatin})\\p{M}+");

    private LocalLanguageDetector() { }

    private static final class Holder {
        private static final LanguageDetector DETECTOR = LanguageDetectorBuilder.fromLanguages(
                Language.VIETNAMESE, Language.ENGLISH, Language.CHINESE, Language.JAPANESE, Language.KOREAN)
                .withMinimumRelativeDistance(0.15).build();
    }

    private static final class LatinHolder {
        private static final LanguageDetector DETECTOR = LanguageDetectorBuilder.fromLanguages(
                Language.VIETNAMESE, Language.ENGLISH, Language.FRENCH, Language.SPANISH, Language.PORTUGUESE)
                .withMinimumRelativeDistance(0.18).build();
    }

    static String detectLatin(String text) {
        String raw = detectLatinUnfiltered(text);
        if (raw == null) return null;
        return switch (raw) {
            case "fr-FR" -> ReplyLanguages.frenchEnabled() ? "fr-FR" : null;
            case "es-ES" -> ReplyLanguages.spanishEnabled() ? "es-ES" : null;
            case "pt-PT" -> ReplyLanguages.portugueseEnabled() ? "pt-PT" : null;
            default -> raw;
        };
    }

    static String detectLatinUnfiltered(String text) {
        if (text == null || text.isBlank()) return null;
        String sample = text.length() > 1000 ? text.substring(0, 1000) : text;
        Language language = LatinHolder.DETECTOR.detectLanguageOf(sample);
        return switch (language) {
            case VIETNAMESE -> "vi";
            case ENGLISH -> "en";
            case FRENCH -> "fr-FR";
            case SPANISH -> "es-ES";
            case PORTUGUESE -> "pt-PT";
            case UNKNOWN -> disambiguateIberian(sample);
            default -> null;
        };
    }

    static String confirmTargetLatin(String text, String targetCode) {
        if (text == null || text.isBlank() || targetCode == null) return null;
        String sample = text.length() > 1000 ? text.substring(0, 1000) : text;
        var top = LatinHolder.DETECTOR.computeLanguageConfidenceValues(sample).entrySet().stream()
                .sorted(Map.Entry.<Language, Double>comparingByValue().reversed())
                .limit(2)
                .toList();
        if (top.isEmpty()) return null;
        Language winner = top.get(0).getKey();
        Set<String> tokens = foldedTokens(sample);
        return switch (targetCode) {
            case "pt-PT" -> winner == Language.PORTUGUESE
                    && !SpanishLanguage.hasOrthographicCue(sample)
                    && SpanishLanguage.countDistinctCues(tokens) <= PortugueseLanguage.countCues(tokens)
                    ? "pt-PT" : null;
            case "es-ES" -> winner == Language.SPANISH
                    && !PortugueseLanguage.hasPortugueseOrthographicCue(sample)
                    && PortugueseLanguage.countCues(tokens) <= SpanishLanguage.countDistinctCues(tokens)
                    ? "es-ES" : null;
            case "fr-FR" -> winner == Language.FRENCH ? "fr-FR" : null;
            default -> null;
        };
    }

    static Set<String> foldedTokens(String sample) {
        String folded = Normalizer.normalize(
                LATIN_MARKS.matcher(Normalizer.normalize(
                        Normalizer.normalize(sample, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT), Normalizer.Form.NFD))
                        .replaceAll("").replace('đ', 'd'),
                Normalizer.Form.NFC);
        String cleaned = NON_WORD.matcher(folded).replaceAll(" ").trim();
        return cleaned.isEmpty() ? Set.of() : Set.copyOf(List.of(cleaned.split(" +")));
    }

    private static String disambiguateIberian(String sample) {
        var top = LatinHolder.DETECTOR.computeLanguageConfidenceValues(sample).entrySet().stream()
                .sorted(Map.Entry.<Language, Double>comparingByValue().reversed())
                .limit(3)
                .toList();
        if (top.size() < 2) return null;
        Language first = top.get(0).getKey();
        Language second = top.get(1).getKey();
        boolean iberianPair = (first == Language.SPANISH && second == Language.PORTUGUESE)
                || (first == Language.PORTUGUESE && second == Language.SPANISH);
        if (!iberianPair) return null;
        if (top.get(0).getValue() + top.get(1).getValue() < 0.50) return null;
        boolean esOrtho = SpanishLanguage.hasOrthographicCue(sample);
        boolean ptOrtho = PortugueseLanguage.hasPortugueseOrthographicCue(sample);
        if (esOrtho && !ptOrtho) return "es-ES";
        if (ptOrtho && !esOrtho) return "pt-PT";
        Set<String> tokens = foldedTokens(sample);
        long esDistinct = SpanishLanguage.countDistinctCues(tokens);
        long ptCues = PortugueseLanguage.countCues(tokens);
        if (esDistinct > ptCues) return "es-ES";
        if (ptCues > esDistinct) return "pt-PT";
        return null;
    }

    static String detectLatinForInput(String text) {
        String strict = detectLatin(text);
        if (strict != null) return strict;
        if (text == null || text.isBlank()) return null;
        String sample = text.length() > 1000 ? text.substring(0, 1000) : text;
        if (LatinHolder.DETECTOR.detectLanguageOf(sample) != Language.UNKNOWN) return null;
        var confidences = LatinHolder.DETECTOR.computeLanguageConfidenceValues(sample);
        boolean coreLatinInTopTwo = confidences.entrySet().stream()
                .sorted(java.util.Map.Entry.<Language, Double>comparingByValue().reversed())
                .limit(2)
                .anyMatch(e -> e.getKey() == Language.ENGLISH || e.getKey() == Language.VIETNAMESE);
        return coreLatinInTopTwo ? detect(sample) : null;
    }

    static boolean isFrench(String text) {
        return ReplyLanguages.frenchEnabled() && "fr-FR".equals(detectLatin(text));
    }

    static boolean isSpanish(String text) {
        return ReplyLanguages.spanishEnabled() && "es-ES".equals(detectLatin(text));
    }

    static boolean isPortuguese(String text) {
        return ReplyLanguages.portugueseEnabled() && "pt-PT".equals(detectLatin(text));
    }

    static String detect(String text) {
        // Bound CPU/memory for pasted content; don't persist/log message text here.
        String sample = text.length() > 1000 ? text.substring(0, 1000) : text;
        Language language = Holder.DETECTOR.detectLanguageOf(sample);
        return switch (language) {
            case VIETNAMESE -> "vi";
            case ENGLISH -> "en";
            case CHINESE -> "zh-CN";
            case KOREAN -> ReplyLanguages.koreanEnabled() ? "ko-KR" : null;
            case JAPANESE -> ReplyLanguages.japaneseEnabled() ? "ja-JP" : null;
            default -> null;
        };
    }
}
