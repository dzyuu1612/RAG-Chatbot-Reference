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
    private static final Set<String> IBERIAN_SPANISH_TOKENS = Set.of(
            "el", "los", "las", "al", "del", "y", "un", "una", "unos", "unas",
            "muy", "pero", "su", "sus", "mi", "mis", "tu", "tus", "hay", "con", "en", "sin"
    );
    private static final Set<String> IBERIAN_PORTUGUESE_TOKENS = Set.of(
            "ao", "aos", "do", "dos", "das", "na", "nas", "um", "uma", "uns", "umas",
            "muito", "muita", "muitos", "muitas", "seu", "sua", "seus", "suas",
            "meu", "minha", "meus", "minhas", "com", "em", "sem", "ou", "nao", "sao",
            "voce", "voces", "isto", "isso"
    );
    private static final Pattern IBERIAN_SPANISH_SPELLING = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:\\p{L}+(?:ci[oó]n|ciones|si[oó]n|siones)|\\p{L}*ll\\p{L}+)(?![\\p{L}\\p{N}])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern IBERIAN_PORTUGUESE_SPELLING = Pattern.compile(
            "(?<![\\p{L}\\p{N}])\\p{L}+(?:lh|nh)\\p{L}+(?![\\p{L}\\p{N}])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );

    private LocalLanguageDetector() { }

    private static final class Holder {
        private static final LanguageDetector DETECTOR = LanguageDetectorBuilder.fromLanguages(
                Language.VIETNAMESE, Language.ENGLISH, Language.CHINESE, Language.JAPANESE, Language.KOREAN)
                .withMinimumRelativeDistance(0.15).build();
    }

    private static final class LatinHolder {
        private static final LanguageDetector DETECTOR = LanguageDetectorBuilder.fromLanguages(
                Language.VIETNAMESE, Language.ENGLISH, Language.FRENCH, Language.SPANISH, Language.PORTUGUESE, Language.GERMAN)
                .withMinimumRelativeDistance(0.18).build();
    }

    static String detectLatin(String text) {
        String raw = detectLatinUnfiltered(text);
        if (raw == null) return null;
        return switch (raw) {
            case "fr-FR" -> ReplyLanguages.frenchEnabled() ? "fr-FR" : null;
            case "es-ES" -> ReplyLanguages.spanishEnabled() ? "es-ES" : null;
            case "pt-PT" -> ReplyLanguages.portugueseEnabled() ? "pt-PT" : null;
            case "de-DE" -> ReplyLanguages.germanEnabled() ? "de-DE" : null;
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
            case GERMAN -> "de-DE";
            case SPANISH, PORTUGUESE -> resolveIberian(sample, language);
            case UNKNOWN -> disambiguateIberian(sample);
            default -> null;
        };
    }

    private static String resolveIberian(String sample, Language detected) {
        boolean esOrtho = SpanishLanguage.hasOrthographicCue(sample);
        boolean ptOrtho = PortugueseLanguage.hasPortugueseOrthographicCue(sample);
        if (esOrtho && !ptOrtho) return "es-ES";
        if (ptOrtho && !esOrtho) return "pt-PT";
        Set<String> tokens = foldedTokens(sample);
        long esScore = iberianSpanishScore(sample, tokens);
        long ptScore = iberianPortugueseScore(sample, tokens);
        if (esScore > ptScore) return "es-ES";
        if (ptScore > esScore) return "pt-PT";
        return detected == Language.SPANISH ? "es-ES" : "pt-PT";
    }

    static long iberianSpanishScore(String sample, Set<String> tokens) {
        long score = SpanishLanguage.countDistinctCues(tokens)
                + tokens.stream().filter(IBERIAN_SPANISH_TOKENS::contains).count();
        if (IBERIAN_SPANISH_SPELLING.matcher(sample).find()) score++;
        return score;
    }

    static long iberianPortugueseScore(String sample, Set<String> tokens) {
        long score = PortugueseLanguage.countCues(tokens)
                + tokens.stream().filter(IBERIAN_PORTUGUESE_TOKENS::contains).count();
        if (IBERIAN_PORTUGUESE_SPELLING.matcher(sample).find()) score++;
        return score;
    }

    static boolean hasIberianCandidate(String text) {
        if (text == null || text.isBlank()) return false;
        String sample = text.length() > 1000 ? text.substring(0, 1000) : text;
        return LatinHolder.DETECTOR.computeLanguageConfidenceValues(sample).entrySet().stream()
                .sorted(Map.Entry.<Language, Double>comparingByValue().reversed())
                .limit(2)
                .anyMatch(e -> e.getKey() == Language.SPANISH || e.getKey() == Language.PORTUGUESE);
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
        long esScore = iberianSpanishScore(sample, tokens);
        long ptScore = iberianPortugueseScore(sample, tokens);
        return switch (targetCode) {
            case "pt-PT" -> winner == Language.PORTUGUESE
                    && !SpanishLanguage.hasOrthographicCue(sample)
                    && esScore <= ptScore
                    ? "pt-PT" : null;
            case "es-ES" -> winner == Language.SPANISH
                    && !PortugueseLanguage.hasPortugueseOrthographicCue(sample)
                    && ptScore <= esScore
                    ? "es-ES" : null;
            case "fr-FR" -> winner == Language.FRENCH ? "fr-FR" : null;
            case "de-DE" -> winner == Language.GERMAN ? "de-DE" : null;
            default -> null;
        };
    }

    static Set<String> foldedTokens(String sample) {
        String folded = Normalizer.normalize(
                LATIN_MARKS.matcher(Normalizer.normalize(
                        Normalizer.normalize(sample, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replace("ß", "ss"), Normalizer.Form.NFD))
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
        long esScore = iberianSpanishScore(sample, tokens);
        long ptScore = iberianPortugueseScore(sample, tokens);
        if (esScore > ptScore) return "es-ES";
        if (ptScore > esScore) return "pt-PT";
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

    static boolean isGerman(String text) {
        return ReplyLanguages.germanEnabled() && "de-DE".equals(detectLatin(text));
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
