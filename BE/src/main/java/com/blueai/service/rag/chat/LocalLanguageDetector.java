package com.blueai.service.rag.chat;

import com.github.pemistahl.lingua.api.Language;
import com.github.pemistahl.lingua.api.LanguageDetector;
import com.github.pemistahl.lingua.api.LanguageDetectorBuilder;

/** Offline detector. Candidate languages include Japanese/Korean to avoid forcing them into Chinese. */
public final class LocalLanguageDetector {
    private LocalLanguageDetector() { }

    private static final class Holder {
        private static final LanguageDetector DETECTOR = LanguageDetectorBuilder.fromLanguages(
                Language.VIETNAMESE, Language.ENGLISH, Language.CHINESE, Language.JAPANESE, Language.KOREAN)
                .withMinimumRelativeDistance(0.15).build();
    }

    private static final class FrenchHolder {
        private static final LanguageDetector DETECTOR = LanguageDetectorBuilder.fromLanguages(
                Language.FRENCH, Language.VIETNAMESE, Language.ENGLISH).withMinimumRelativeDistance(0.2).build();
    }

    static boolean isFrench(String text) {
        String sample = text.length() > 1000 ? text.substring(0, 1000) : text;
        return FrenchHolder.DETECTOR.detectLanguageOf(sample) == Language.FRENCH;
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
