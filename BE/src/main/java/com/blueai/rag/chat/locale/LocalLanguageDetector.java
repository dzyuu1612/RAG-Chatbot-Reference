package com.blueai.rag.chat.locale;

import com.blueai.rag.chat.locale.languages.ItalianLanguage;
import com.blueai.rag.chat.locale.languages.PortugueseLanguage;
import com.blueai.rag.chat.locale.languages.SpanishLanguage;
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
public final class LocalLanguageDetector {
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
    private static final Set<String> ITALIAN_ROMANCE_TOKENS = Set.of(
            "il", "gli", "dello", "della", "degli", "delle", "allo", "alla", "agli", "alle",
            "dal", "dallo", "dalla", "dai", "dagli", "dalle", "nel", "nello", "nella", "nei", "negli", "nelle",
            "sul", "sullo", "sulla", "sui", "sugli", "sulle", "anche",
            "questo", "questa", "questi", "queste", "quello", "quella", "quelli", "quelle",
            "molto", "molti", "molte", "tutto", "tutti", "tutte", "oppure", "invece", "senza", "dopo",
            "sono", "abbiamo", "avete", "hanno"
    );
    private static final Set<String> FRENCH_ROMANCE_TOKENS = Set.of(
            "le", "les", "des", "du", "au", "aux", "et", "est", "sont", "avec", "sans", "pour", "dans",
            "vous", "nous", "je", "votre", "notre", "mon", "mes", "vos", "nos",
            "ce", "cette", "ces", "qui", "quoi", "comment", "pourquoi", "combien",
            "quel", "quelle", "quels", "quelles", "oui", "merci", "bonjour", "bonsoir", "salut",
            "forfait", "forfaits", "donnees", "reglages"
    );
    private static final Pattern IBERIAN_SPANISH_SPELLING = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:\\p{L}+(?:ci[oó]n|ciones|si[oó]n|siones)|\\p{L}*ll\\p{L}+)(?![\\p{L}\\p{N}])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern IBERIAN_PORTUGUESE_SPELLING = Pattern.compile(
            "(?<![\\p{L}\\p{N}])\\p{L}+(?:lh|nh)\\p{L}+(?![\\p{L}\\p{N}])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern ITALIAN_SPELLING = Pattern.compile(
            "(?<![\\p{L}\\p{N}])\\p{L}+(?:zione|zioni|aggio|aggi|ezza|ezze)(?![\\p{L}\\p{N}])",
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
                Language.VIETNAMESE, Language.ENGLISH, Language.FRENCH, Language.SPANISH,
                Language.PORTUGUESE, Language.GERMAN, Language.ITALIAN)
                .withMinimumRelativeDistance(0.18).build();
    }

    public static String detectLatin(String text) {
        String raw = detectLatinUnfiltered(text);
        if (raw == null) return null;
        return switch (raw) {
            case "fr-FR" -> ReplyLanguages.frenchEnabled() ? "fr-FR" : null;
            case "es-ES" -> ReplyLanguages.spanishEnabled() ? "es-ES" : null;
            case "pt-PT" -> ReplyLanguages.portugueseEnabled() ? "pt-PT" : null;
            case "de-DE" -> ReplyLanguages.germanEnabled() ? "de-DE" : null;
            case "it-IT" -> ReplyLanguages.italianEnabled() ? "it-IT" : null;
            default -> raw;
        };
    }

    public static String detectLatinUnfiltered(String text) {
        if (text == null || text.isBlank()) return null;
        String sample = text.length() > 1000 ? text.substring(0, 1000) : text;
        Language language = LatinHolder.DETECTOR.detectLanguageOf(sample);
        return switch (language) {
            case VIETNAMESE -> "vi";
            case ENGLISH -> "en";
            case FRENCH -> resolveFrenchOrItalian(sample);
            case GERMAN -> "de-DE";
            case SPANISH, PORTUGUESE, ITALIAN -> resolveRomance(sample, language);
            case UNKNOWN -> disambiguateRomance(sample);
            default -> null;
        };
    }

    private static String resolveFrenchOrItalian(String sample) {
        Set<String> tokens = foldedTokens(sample);
        long frScore = tokens.stream().filter(FRENCH_ROMANCE_TOKENS::contains).count();
        long itScore = italianScore(sample, tokens);
        boolean itOrtho = ItalianLanguage.hasItalianOrthographicCue(sample);
        if ((itOrtho && frScore == 0) || (itScore >= 2 && frScore == 0)) {
            return "it-IT";
        }
        return "fr-FR";
    }

    private static String resolveRomance(String sample, Language detected) {
        boolean esOrtho = SpanishLanguage.hasOrthographicCue(sample);
        boolean ptOrtho = PortugueseLanguage.hasPortugueseOrthographicCue(sample);
        boolean itOrtho = ItalianLanguage.hasItalianOrthographicCue(sample);
        if (esOrtho && !ptOrtho && !itOrtho) return "es-ES";
        if (ptOrtho && !esOrtho && !itOrtho) return "pt-PT";
        if (itOrtho && !esOrtho && !ptOrtho) return "it-IT";
        Set<String> tokens = foldedTokens(sample);
        long esScore = iberianSpanishScore(sample, tokens);
        long ptScore = iberianPortugueseScore(sample, tokens);
        long itScore = italianScore(sample, tokens);
        if (itScore > esScore && itScore > ptScore) return "it-IT";
        if (esScore > ptScore && esScore > itScore) return "es-ES";
        if (ptScore > esScore && ptScore > itScore) return "pt-PT";
        return switch (detected) {
            case SPANISH -> "es-ES";
            case PORTUGUESE -> "pt-PT";
            case ITALIAN -> "it-IT";
            default -> null;
        };
    }

    public static long iberianSpanishScore(String sample, Set<String> tokens) {
        long score = SpanishLanguage.countDistinctCues(tokens)
                + tokens.stream().filter(IBERIAN_SPANISH_TOKENS::contains).count();
        if (IBERIAN_SPANISH_SPELLING.matcher(sample).find()) score++;
        return score;
    }

    public static long iberianPortugueseScore(String sample, Set<String> tokens) {
        long score = PortugueseLanguage.countCues(tokens)
                + tokens.stream().filter(IBERIAN_PORTUGUESE_TOKENS::contains).count();
        if (IBERIAN_PORTUGUESE_SPELLING.matcher(sample).find()) score++;
        return score;
    }

    public static long italianScore(String sample, Set<String> tokens) {
        long score = ItalianLanguage.countCues(tokens)
                + tokens.stream().filter(ITALIAN_ROMANCE_TOKENS::contains).count();
        if (ITALIAN_SPELLING.matcher(sample).find()) score++;
        return score;
    }

    public static boolean hasIberianCandidate(String text) {
        if (text == null || text.isBlank()) return false;
        String sample = text.length() > 1000 ? text.substring(0, 1000) : text;
        return LatinHolder.DETECTOR.computeLanguageConfidenceValues(sample).entrySet().stream()
                .sorted(Map.Entry.<Language, Double>comparingByValue().reversed())
                .limit(2)
                .anyMatch(e -> e.getKey() == Language.SPANISH || e.getKey() == Language.PORTUGUESE
                        || e.getKey() == Language.ITALIAN);
    }

    public static String confirmTargetLatin(String text, String targetCode) {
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
        long itScore = italianScore(sample, tokens);
        return switch (targetCode) {
            case "pt-PT" -> winner == Language.PORTUGUESE
                    && !SpanishLanguage.hasOrthographicCue(sample)
                    && !ItalianLanguage.hasItalianOrthographicCue(sample)
                    && esScore <= ptScore && itScore <= ptScore
                    ? "pt-PT" : null;
            case "es-ES" -> winner == Language.SPANISH
                    && !PortugueseLanguage.hasPortugueseOrthographicCue(sample)
                    && !ItalianLanguage.hasItalianOrthographicCue(sample)
                    && ptScore <= esScore && itScore <= esScore
                    ? "es-ES" : null;
            case "it-IT" -> winner == Language.ITALIAN
                    && !SpanishLanguage.hasOrthographicCue(sample)
                    && !PortugueseLanguage.hasPortugueseOrthographicCue(sample)
                    && esScore <= itScore && ptScore <= itScore
                    ? "it-IT" : null;
            case "fr-FR" -> winner == Language.FRENCH && !ItalianLanguage.hasItalianOrthographicCue(sample) ? "fr-FR" : null;
            case "de-DE" -> winner == Language.GERMAN ? "de-DE" : null;
            default -> null;
        };
    }

    public static Set<String> foldedTokens(String sample) {
        String folded = Normalizer.normalize(
                LATIN_MARKS.matcher(Normalizer.normalize(
                        Normalizer.normalize(sample, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replace("ß", "ss"), Normalizer.Form.NFD))
                        .replaceAll("").replace('đ', 'd'),
                Normalizer.Form.NFC);
        String cleaned = NON_WORD.matcher(folded).replaceAll(" ").trim();
        return cleaned.isEmpty() ? Set.of() : Set.copyOf(List.of(cleaned.split(" +")));
    }

    private static String disambiguateRomance(String sample) {
        var top = LatinHolder.DETECTOR.computeLanguageConfidenceValues(sample).entrySet().stream()
                .sorted(Map.Entry.<Language, Double>comparingByValue().reversed())
                .limit(3)
                .toList();
        if (top.size() < 2) return null;
        Language first = top.get(0).getKey();
        Language second = top.get(1).getKey();
        if (top.get(0).getValue() + top.get(1).getValue() < 0.50) return null;
        boolean frenchItalianPair = (first == Language.FRENCH && second == Language.ITALIAN)
                || (first == Language.ITALIAN && second == Language.FRENCH);
        if (frenchItalianPair) {
            Set<String> tokens = foldedTokens(sample);
            long frScore = tokens.stream().filter(FRENCH_ROMANCE_TOKENS::contains).count();
            long itScore = italianScore(sample, tokens);
            boolean itOrtho = ItalianLanguage.hasItalianOrthographicCue(sample);
            if ((itOrtho && frScore == 0) || itScore > frScore) return "it-IT";
            if (!itOrtho && frScore > itScore) return "fr-FR";
            return null;
        }
        boolean romanceTriple = isIberianOrItalian(first) && isIberianOrItalian(second);
        if (!romanceTriple) return null;
        boolean esOrtho = SpanishLanguage.hasOrthographicCue(sample);
        boolean ptOrtho = PortugueseLanguage.hasPortugueseOrthographicCue(sample);
        boolean itOrtho = ItalianLanguage.hasItalianOrthographicCue(sample);
        if (esOrtho && !ptOrtho && !itOrtho) return "es-ES";
        if (ptOrtho && !esOrtho && !itOrtho) return "pt-PT";
        if (itOrtho && !esOrtho && !ptOrtho) return "it-IT";
        Set<String> tokens = foldedTokens(sample);
        long esScore = iberianSpanishScore(sample, tokens);
        long ptScore = iberianPortugueseScore(sample, tokens);
        long itScore = italianScore(sample, tokens);
        if (itScore > esScore && itScore > ptScore) return "it-IT";
        if (esScore > ptScore && esScore > itScore) return "es-ES";
        if (ptScore > esScore && ptScore > itScore) return "pt-PT";
        return null;
    }

    private static boolean isIberianOrItalian(Language language) {
        return language == Language.SPANISH || language == Language.PORTUGUESE || language == Language.ITALIAN;
    }

    public static String detectLatinForInput(String text) {
        String strict = detectLatin(text);
        if (strict != null) return strict;
        if (text == null || text.isBlank()) return null;
        String sample = text.length() > 1000 ? text.substring(0, 1000) : text;
        if (LatinHolder.DETECTOR.detectLanguageOf(sample) != Language.UNKNOWN) return null;
        var top = LatinHolder.DETECTOR.computeLanguageConfidenceValues(sample).entrySet().stream()
                .sorted(java.util.Map.Entry.<Language, Double>comparingByValue().reversed())
                .limit(2)
                .toList();
        if (top.isEmpty()) return null;
        Language first = top.get(0).getKey();
        if (first != Language.ENGLISH && first != Language.VIETNAMESE) {
            return null;
        }
        return detect(sample);
    }

    public static boolean isFrench(String text) {
        return ReplyLanguages.frenchEnabled() && "fr-FR".equals(detectLatin(text));
    }

    public static boolean isSpanish(String text) {
        return ReplyLanguages.spanishEnabled() && "es-ES".equals(detectLatin(text));
    }

    public static boolean isPortuguese(String text) {
        return ReplyLanguages.portugueseEnabled() && "pt-PT".equals(detectLatin(text));
    }

    public static boolean isGerman(String text) {
        return ReplyLanguages.germanEnabled() && "de-DE".equals(detectLatin(text));
    }

    public static boolean isItalian(String text) {
        return ReplyLanguages.italianEnabled() && "it-IT".equals(detectLatin(text));
    }

    public static String detect(String text) {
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
