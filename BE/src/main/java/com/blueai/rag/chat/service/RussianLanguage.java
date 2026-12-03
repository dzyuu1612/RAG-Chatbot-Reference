package com.blueai.rag.chat.service;

import com.github.pemistahl.lingua.api.Language;
import com.github.pemistahl.lingua.api.LanguageDetector;
import com.github.pemistahl.lingua.api.LanguageDetectorBuilder;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Cyrillic is a signal to check the language, not proof that it is Russian. */
final class RussianLanguage {
    private static final Pattern CYRILLIC = Pattern.compile("\\p{IsCyrillic}+");
    private static final Pattern GREETING = Pattern.compile("(?iu)^(?:привет|здравствуйте|добрый (?:день|вечер)|доброе утро)[\\p{P}\\s]*$");
    private static final Pattern SLOT = Pattern.compile(
            "(?:да|нет|спасибо|хорошо|вьетнам|япония|таиланд|сша|(?:на )?\\d+\\s*(?:день|дня|дней|неделя|недели|недель|гб|мб))");
    private static final Pattern RUSSIAN_COMMAND = Pattern.compile(
            "(?:пожалуйста )?(?:ответь(?:те)?|говори(?:те)?|продолж(?:и|айте)|пиши(?:те)?|объясни(?:те)?) "
                    + "(?:по |на )(русски|русском|английски|английском|вьетнамски|вьетнамском|французски|французском)"
                    + "(?: языке)?(?: пожалуйста)?");
    private static final Pattern REQUEST_IN_LATIN = Pattern.compile(
            "(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|speak|continue|switch)(?: to| in)? russian\\b"
                    + "|(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng nga\\b");
    private static final Set<String> WORDS = Set.of("как", "можно", "нужна", "нужен", "нужно", "хочу", "купить",
            "подскажите", "пакет", "тариф", "поездки", "дней", "какой", "какие", "самый", "беру", "будет",
            "установить", "откройте", "включите", "выберите", "сканируйте", "пожалуйста", "спасибо");
    private static final Pattern EXCLUSIVE_NON_RUSSIAN = Pattern.compile("[іїєґўђћјљњџѓќѕқңұүәөһғ]", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern WORD_SEPARATOR = Pattern.compile("[^\\p{L}]+");

    private RussianLanguage() { }

    private static final class Detector {
        private static final LanguageDetector CYRILLIC_LANGUAGES = LanguageDetectorBuilder.fromLanguages(
                        Language.RUSSIAN, Language.UKRAINIAN, Language.BELARUSIAN, Language.BULGARIAN,
                        Language.SERBIAN, Language.KAZAKH, Language.MACEDONIAN, Language.MONGOLIAN)
                .withMinimumRelativeDistance(0.15).build();
    }

    static boolean hasCyrillic(String text) {
        return CYRILLIC.matcher(text).find();
    }

    static long cyrillicCount(String text) {
        return text.codePoints().filter(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.CYRILLIC).count();
    }

    static String withoutCyrillic(String text) {
        return CYRILLIC.matcher(text).replaceAll(" ");
    }

    static boolean isLanguageName(String text) {
        return text.matches("(?:russian|tieng nga|(?:по )?русски|русский(?: язык)?)(?: please| пожалуйста)?");
    }

    static boolean isSlot(String text) {
        return SLOT.matcher(text).matches();
    }

    static String requestedLanguage(String command) {
        var matcher = RUSSIAN_COMMAND.matcher(command);
        if (!matcher.lookingAt()) return REQUEST_IN_LATIN.matcher(command).lookingAt() ? "ru-RU" : null;
        String language = matcher.group(1);
        if (language.startsWith("рус")) return "ru-RU";
        if (language.startsWith("англ")) return "en";
        if (language.startsWith("вьет")) return "vi";
        return ReplyLanguages.frenchEnabled() ? "fr-FR" : null;
    }

    static boolean isLanguageCommand(String text) {
        return RUSSIAN_COMMAND.matcher(text).matches() || REQUEST_IN_LATIN.matcher(text).matches();
    }

    static boolean isRussian(String text) {
        if (!hasCyrillic(text) || EXCLUSIVE_NON_RUSSIAN.matcher(text).find()) return false;
        if (GREETING.matcher(text.strip()).matches()
                || text.strip().matches("(?iu)(?:мне\\s+)?(?:нужна|нужен|нужны)\\s+e-?sim[.!?]*")) return true;
        Language detected = detect(text);
        if (detected != Language.UNKNOWN) return detected == Language.RUSSIAN;
        long hints = WORD_SEPARATOR.splitAsStream(text.toLowerCase(Locale.ROOT))
                .distinct().filter(WORDS::contains).limit(2).count();
        return hints == 2 || text.strip().matches("(?iu)(?:да|нет|спасибо|пожалуйста|готово|проверено)[.!?]*");
    }

    static boolean isOtherCyrillicLanguage(String text) {
        if (!hasCyrillic(text)) return false;
        if (EXCLUSIVE_NON_RUSSIAN.matcher(text).find()) return true;
        Language detected = detect(text);
        return detected != Language.UNKNOWN && detected != Language.RUSSIAN && !GREETING.matcher(text.strip()).matches();
    }

    private static Language detect(String text) {
        String sample = text.substring(0, Math.min(1000, text.length())).replaceAll("[^\\p{IsCyrillic}\\s]", " ");
        return Detector.CYRILLIC_LANGUAGES.detectLanguageOf(sample);
    }
}
