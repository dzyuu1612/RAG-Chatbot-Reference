package com.blueai.rag.chat.locale.languages;

import com.blueai.rag.chat.locale.ReplyLanguages;
import com.github.pemistahl.lingua.api.Language;
import com.github.pemistahl.lingua.api.LanguageDetector;
import com.github.pemistahl.lingua.api.LanguageDetectorBuilder;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Cyrillic is a signal to check the language, not proof that it is Russian. */
public final class RussianLanguage {
    private static final Pattern CYRILLIC = Pattern.compile("\\p{IsCyrillic}+");
    private static final Pattern GREETING = Pattern.compile("(?iu)^(?:привет|здравствуйте|добрый (?:день|вечер)|доброе утро)[\\p{P}\\s]*$");
    private static final Pattern SLOT = Pattern.compile(
            "(?:да|нет|ок|окей|ладно|понятно|спасибо|хорошо|далее|дальше|следующая страница"
                    + "|(?:(?:в|во|на) )?(?:вьетнам(?:е)?|япони[яюи]|таиланд(?:е)?|коре[яюи]|южн(?:ая|ую|ой) коре[яюи]"
                    + "|кита[йяе]|сша|америк[ауе]|тайван[ььяе]|сингапур(?:е)?|малайзи[яюи]|индонези[яюи]"
                    + "|турци[яюи]|франци[яюи]|германи[яюи]|испани[яюи]|итали[яюи]|великобритани[яюи]|оаэ"
                    + "|европ[ауе]|ази[яюи]|австрали[яюи]|канад[ауе])"
                    + "|(?:на )?\\d+(?:[.,]\\d+)?\\s*(?:день|дня|дней|недел[яюиь]|месяц(?:а|ев)?|гб|мб|тб|gb|mb|tb)"
                    + "|\\d+(?:[\\s.,]\\d+)*\\s*(?:usd|eur|vnd|rub|jpy|cny|krw|gbp|thb|руб(?:лей|ля)?|долларов|евро)"
                    + "|(?:первый|второй|третий|четвертый|четвёртый|пятый|1-й|2-й|3-й))");
    private static final Pattern NEGATED_COMMAND = Pattern.compile(
            "(?:^| )(?:не|не надо|не нужно|без|хватит|перестаньте|перестань|dont|don t|do not|not|never|khong|dung|pas)(?: |$)");
    private static final Pattern RUSSIAN_COMMAND = Pattern.compile(
            "(?:пожалуйста )?(?:(?:ответь(?:те)?|отвечай(?:те)?|говори(?:те)?|продолж(?:и(?:те)?|ай(?:те)?)|пиши(?:те)?|напиши(?:те)?|объясни(?:те)?|объясняй(?:те)?|перейд(?:и(?:те)?)|переключ(?:и|ай)(?:сь|тесь)?|используй(?:те)?) (?:по |на )?|(?:по |на ))"
                    + "(русски|русском|русский|английски|английском|английский|вьетнамски|вьетнамском|вьетнамский|французски|французском|французский"
                    + "|испански|испанском|испанский|португальски|португальском|португальский|немецки|немецком|немецкий|итальянски|итальянском|итальянский"
                    + "|китайски|китайском|китайский|корейски|корейском|корейский|японски|японском|японский|тайски|тайском|тайский"
                    + "|хинди|лаосски|лаосском|лаосский|кхмерски|кхмерском|кхмерский|арабски|арабском|арабский)"
                    + "(?: язык[еа]?)?(?: пожалуйста)?");
    private static final Pattern REQUEST_IN_LATIN = Pattern.compile(
            "(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|speak|continue|write|switch)(?: to me| me)?(?: back)?(?: to| in| using)? russian\\b"
                    + "|(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng nga\\b"
                    + "|(?:(?:pouvez vous|pourriez vous|merci de) )?(?:(?:reponds|repondez|repondre|parle|parlez|parler|ecris|ecrivez|ecrire|continue|continuez|continuer|passez) )?en russe\\b");
    private static final Set<String> WORDS = Set.of("как", "можно", "нужна", "нужен", "нужно", "хочу", "купить",
            "подскажите", "пакет", "тариф", "поездки", "дней", "какой", "какие", "самый", "беру", "будет",
            "установить", "откройте", "включите", "выберите", "сканируйте", "пожалуйста", "спасибо",
            "цена", "сколько", "стоит", "подойдет", "подойдёт", "работает", "работать", "роуминг", "данных",
            "интернет", "настройки", "проверьте", "укажите", "следующая", "страница", "дешевый", "дешёвый",
            "выгодный", "лучший", "другой", "другие", "вариант", "варианты", "поездка", "поездку",
            "день", "дня", "неделя", "недели", "недель", "месяц", "месяца", "бюджет", "оплата", "заказ",
            "поддержка", "помогите", "можете", "подключить", "активировать", "сотовый", "мобильные",
            "данные", "сигнала", "сети", "ошибка", "модель", "телефон", "устройство", "выбрали",
            "подходит", "страна", "страну", "страны", "готово", "проверено", "план", "плана", "планы", "тарифы",
            "стоимость", "валюта", "подтвердите", "отмена");
    private static final Pattern EXCLUSIVE_NON_RUSSIAN = Pattern.compile("[іїєґўђћјљњџѓќѕқңұүәөһғ]", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern WORD_SEPARATOR = Pattern.compile("[^\\p{L}]+");

    private RussianLanguage() { }

    private static final class Detector {
        private static final LanguageDetector CYRILLIC_LANGUAGES = LanguageDetectorBuilder.fromLanguages(
                        Language.RUSSIAN, Language.UKRAINIAN, Language.BELARUSIAN, Language.BULGARIAN,
                        Language.SERBIAN, Language.KAZAKH, Language.MACEDONIAN, Language.MONGOLIAN)
                .withMinimumRelativeDistance(0.15).build();
    }

    public static boolean hasCyrillic(String text) {
        return text != null && CYRILLIC.matcher(text).find();
    }

    public static long cyrillicCount(String text) {
        return text.codePoints().filter(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.CYRILLIC).count();
    }

    public static String withoutCyrillic(String text) {
        return CYRILLIC.matcher(text).replaceAll(" ");
    }

    public static boolean isLanguageName(String text) {
        return text.matches("(?:russian|tieng nga|(?:по )?русски|русский(?: язык)?)(?: please| пожалуйста)?");
    }

    public static boolean isSlot(String text) {
        return text != null && SLOT.matcher(text).matches();
    }

    public static boolean isPureRussianCyrillic(String text) {
        if (!hasCyrillic(text) || isOtherCyrillicLanguage(text)) return false;
        long cyrillicWords = WORD_SEPARATOR.splitAsStream(text)
                .filter(word -> !word.isBlank() && hasCyrillic(word))
                .count();
        return cyrillicWords >= 1 && cyrillicWords <= 2;
    }

    public static String requestedLanguage(String command) {
        if (command == null || NEGATED_COMMAND.matcher(command).find()) return null;
        var matcher = RUSSIAN_COMMAND.matcher(command);
        if (!matcher.lookingAt()) return REQUEST_IN_LATIN.matcher(command).lookingAt() ? "ru-RU" : null;
        String language = matcher.group(1);
        String target;
        if (language.startsWith("рус")) target = "ru-RU";
        else if (language.startsWith("англ")) target = "en";
        else if (language.startsWith("вьет")) target = "vi";
        else if (language.startsWith("франц")) target = "fr-FR";
        else if (language.startsWith("испан")) target = "es-ES";
        else if (language.startsWith("португ")) target = "pt-PT";
        else if (language.startsWith("немец")) target = "de-DE";
        else if (language.startsWith("итал")) target = "it-IT";
        else if (language.startsWith("кит")) target = "zh-CN";
        else if (language.startsWith("коре")) target = "ko-KR";
        else if (language.startsWith("япон")) target = "ja-JP";
        else if (language.startsWith("тай")) target = "th-TH";
        else if (language.equals("хинди")) target = "hi-IN";
        else if (language.startsWith("лаос")) target = "lo-LA";
        else if (language.startsWith("кхмер")) target = "km-KH";
        else if (language.startsWith("араб")) target = "ar-SA";
        else return null;
        return target.equals(ReplyLanguages.canonical(target)) ? target : null;
    }

    public static boolean isLanguageCommand(String text) {
        return text != null && !NEGATED_COMMAND.matcher(text).find()
                && (RUSSIAN_COMMAND.matcher(text).matches() || REQUEST_IN_LATIN.matcher(text).matches());
    }

    public static boolean isRussian(String text) {
        if (!hasCyrillic(text) || EXCLUSIVE_NON_RUSSIAN.matcher(text).find()) return false;
        if (GREETING.matcher(text.strip()).matches()
                || text.strip().matches("(?iu)(?:мне\\s+)?(?:нужна|нужен|нужны)\\s+e-?sim[.!?]*")) return true;
        Language detected = detect(text);
        if (detected != Language.UNKNOWN) return detected == Language.RUSSIAN;
        List<String> cyrillicWords = WORD_SEPARATOR.splitAsStream(text.toLowerCase(Locale.ROOT))
                .filter(word -> !word.isBlank() && hasCyrillic(word))
                .toList();
        long hints = cyrillicWords.stream().distinct().filter(WORDS::contains).limit(2).count();
        return hints >= 2 || (cyrillicWords.size() == 1 && hints == 1)
                || text.strip().matches("(?iu)(?:да|нет|спасибо|пожалуйста|готово|проверено)[.!?]*");
    }

    public static boolean isOtherCyrillicLanguage(String text) {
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
