package com.blueai.rag.chat.service;

import com.github.pemistahl.lingua.api.Language;
import com.github.pemistahl.lingua.api.LanguageDetector;
import com.github.pemistahl.lingua.api.LanguageDetectorBuilder;

/** Offline detector. Candidate languages include Japanese/Korean to avoid forcing them into Chinese. */
final class LocalLanguageDetector {
    private LocalLanguageDetector() { }

    private static final class Holder {
        private static final LanguageDetector DETECTOR = LanguageDetectorBuilder.fromLanguages(
                Language.VIETNAMESE, Language.ENGLISH, Language.CHINESE, Language.JAPANESE, Language.KOREAN)
                .withMinimumRelativeDistance(0.15).build();
    }

    private static final class LatinHolder {
        private static final LanguageDetector DETECTOR = LanguageDetectorBuilder.fromLanguages(
                Language.VIETNAMESE, Language.ENGLISH, Language.FRENCH, Language.SPANISH)
                .withMinimumRelativeDistance(0.18).build();
    }

    static String detectLatin(String text) {
        if (text == null || text.isBlank()) return null;
        String sample = text.length() > 1000 ? text.substring(0, 1000) : text;
        Language language = LatinHolder.DETECTOR.detectLanguageOf(sample);
        return switch (language) {
            case VIETNAMESE -> "vi";
            case ENGLISH -> "en";
            case FRENCH -> ReplyLanguages.frenchEnabled() ? "fr-FR" : null;
            case SPANISH -> ReplyLanguages.spanishEnabled() ? "es-ES" : null;
            default -> null;
        };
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
