package com.blueai.product;

import com.blueai.rag.chat.service.ReplyLanguages;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class RussianSalesInput {
    static final String UNCONFIRMED_CURRENCY = " blueai_unconfirmed_russian_currency ";
    private static final String START = "(?<![\\p{L}\\d])";
    private static final String END = "(?![\\p{L}\\d])";
    private static final List<String> NUMBERS = List.of("ноль", "один", "два", "три", "четыре", "пять", "шесть",
            "семь", "восемь", "девять", "десять", "одиннадцать", "двенадцать", "тринадцать", "четырнадцать",
            "пятнадцать", "шестнадцать", "семнадцать", "восемнадцать", "девятнадцать", "двадцать");
    private static final Pattern QUANTITY = Pattern.compile(START + "(?<![.,-])"
            + "(\\d{1,4}|" + String.join("|", NUMBERS) + "|одну|одна|две|тридцать(?: один)?)\\h*"
            + "(день|дня|дней|неделя|неделю|недели|недель|месяц|месяца|месяцев)" + END);
    private static final Pattern DATA_UNIT = Pattern.compile("(?<=\\d)\\h*(гб|мб|тб|гигабайт(?:а|ов)?|мегабайт(?:а|ов)?)" + END);
    private static final List<String> MONTHS = List.of("января", "февраля", "марта", "апреля", "мая", "июня",
            "июля", "августа", "сентября", "октября", "ноября", "декабря");
    private static final Pattern DATE = Pattern.compile("(?iu)" + START + "(\\d{1,2})\\h+("
            + String.join("|", MONTHS) + ")\\h+(\\d{4})(?:\\h+года)?" + END);
    private static final Pattern GROUPED = Pattern.compile(
            "(?<![\\d.,])\\d{1,3}(?:\\h\\d{3})+(?:[.,]\\d{1,2})?(?=\\h*(?:vnd|usd|eur|gbp|cny|jpy|krw|[€$])" + END + ")");
    private static final Pattern SUPPORT = Pattern.compile(
            START + "(?:установить|установка|настроить|настройка|активировать|активация|роуминг|возврат|ошибка|совместим\\p{L}*|нет (?:сети|сигнала)|не работает)" + END);
    private static final Pattern ADVICE = Pattern.compile(
            START + "(?:нужн[аоы]?|купить|подберите|посоветуйте|порекомендуйте|хочу|ищу|тариф(?:ы)?|пакет(?:ы)?|сколько стоит|есть ли)" + END);
    private static final Pattern TRAVEL = Pattern.compile(START + "(?:поездк\\p{L}*|путешеств\\p{L}*|отпуск|командировк\\p{L}*|лечу|еду)" + END);
    private static final Map<String, String> DESTINATIONS = Map.ofEntries(
            Map.entry("вьетнаме|вьетнама", "вьетнам"), Map.entry("японию|японии", "япония"),
            Map.entry("таиланде|таиланда|тайланд(?:е|а)?", "таиланд"), Map.entry("китае|китая", "китай"),
            Map.entry("тайване|тайваня", "тайвань"), Map.entry("сингапуре|сингапура", "сингапур"),
            Map.entry("корею|корее|кореи", "корея"), Map.entry("россию|россии", "россия"),
            Map.entry("францию|франции", "франция"), Map.entry("германию|германии", "германия"),
            Map.entry("австралию|австралии", "австралия"), Map.entry("канады|канаде|канаду", "канада"),
            Map.entry("америка|америку|америке|америки|соединенные штаты", "сша"),
            Map.entry("испанию|испании", "испания"), Map.entry("италию|италии", "италия"));

    private static final Map<String, Pattern> REGIONS = Map.of(
            "Europe", Pattern.compile(START + "европ(?:а|у|е|ы)" + END),
            "Asia", Pattern.compile(START + "ази(?:я|ю|и)" + END),
            "Africa", Pattern.compile(START + "африк(?:а|у|е|и)" + END));
    private static final Pattern LIST_AGAIN = Pattern.compile(
            "^(?:пожалуйста )?(?:снова |ещё раз |еще раз )?покажите.*(?:список|пакеты|варианты|тарифы)");

    private RussianSalesInput() { }

    static boolean enabled(String text) {
        return ReplyLanguages.russianEnabled() && text.codePoints()
                .anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.CYRILLIC);
    }

    static String durations(String text) {
        if (!enabled(text)) return text;
        String converted = QUANTITY.matcher(text).replaceAll(match -> {
            String token = match.group(1);
            int n = switch (token) {
                case "одну", "одна" -> 1;
                case "две" -> 2;
                case "тридцать" -> 30;
                case "тридцать один" -> 31;
                default -> Character.isDigit(token.charAt(0)) ? Integer.parseInt(token) : NUMBERS.indexOf(token);
            };
            String unit = match.group(2);
            if (unit.startsWith("недел")) return n + " weeks";
            if (unit.startsWith("месяц")) return n + " months";
            return n + " days";
        });
        return converted.replaceAll(START + "(?:на |целый )?месяц" + END, " a month ")
                .replaceAll(START + "на неделю" + END, " a week ")
                .replaceAll(START + "на день" + END, " 1 day ")
                .replaceAll("(\\d)(?:\\h*(?:days|weeks))?\\h*(?:или|–|—|-)\\h*(?=\\d+\\h+(?:days|weeks)\\b)", "$1 or ");
    }

    static String dates(String text) {
        if (!enabled(text)) return text;
        return DATE.matcher(text).replaceAll(match -> "%s-%02d-%02d".formatted(match.group(3),
                        MONTHS.indexOf(match.group(2).toLowerCase(Locale.ROOT)) + 1, Integer.parseInt(match.group(1))))
                .replaceAll("(?iu)" + START + "(?:вылет(?:аю)?|уезжаю|выезжаю|отправляюсь)" + END, "depart")
                .replaceAll("(?iu)" + START + "(?:возвращаюсь|вернусь|обратно)" + END, "return")
                .replaceAll("(?iu)" + START + "(?:завтра|послезавтра|на следующей неделе)" + END, "tomorrow");
    }

    static String dataUnits(String text) {
        if (!enabled(text)) return text;
        return DATA_UNIT.matcher(text).replaceAll(match -> switch (match.group(1).charAt(0)) {
                    case 'г' -> " gb";
                    case 'м' -> " mb";
                    default -> " tb";
                })
                .replaceAll(START + "(?:в день|за день|ежедневно)" + END + "|/день" + END, " daily ")
                .replaceAll(START + "(?:безлимит\\p{L}*|неограниченн\\p{L}*\\s+интернет)" + END, " unlimited data ");
    }

    static String destination(String text) {
        if (!enabled(text)) return text;
        String result = text;
        for (var entry : DESTINATIONS.entrySet()) {
            result = result.replaceAll("(?iu)" + START + "(?:" + entry.getKey() + ")" + END, entry.getValue());
        }
        return result;
    }

    static String money(String text) {
        if (!enabled(text)) return text;
        if (Pattern.compile(START + "(?:rub|руб(?:ль|ля|лей)?)" + END + "|₽").matcher(text).find()) {
            return UNCONFIRMED_CURRENCY;
        }
        String value = text.replaceAll(START + "(?:мой\\s+)?бюджет(?:\\s+до)?" + END, "budget")
                .replaceAll(START + "(?:до|не дороже|не более)\\h*(?=\\d)", "under ")
                .replaceAll(START + "(?:доллар(?:а|ов)?(?:\\s+сша)?|долл)" + END, "usd")
                .replaceAll(START + "(?:донг(?:а|ов)?|донгов)" + END, "vnd")
                .replaceAll(START + "евро" + END, "eur");
        return GROUPED.matcher(value).replaceAll(match -> Matcher.quoteReplacement(match.group().replaceAll("\\h", "")));
    }

    static String region(String text) {
        if (!enabled(text)) return null;
        var matches = REGIONS.entrySet().stream().filter(entry -> entry.getValue().matcher(text).find()).toList();
        return matches.size() == 1 ? matches.getFirst().getKey() : null;
    }

    static boolean showListAgain(String text) { return enabled(text) && LIST_AGAIN.matcher(text).find(); }
    static boolean alternatives(String text) { return enabled(text) && text.matches(".*(?<!\\p{L})или(?!\\p{L}).*"); }

    static boolean wantsAdvice(String text) { return enabled(text) && ADVICE.matcher(text).find(); }
    static boolean isSupport(String text) { return enabled(text) && SUPPORT.matcher(text).find(); }
    static boolean hybridSignal(String text) { return enabled(text) && (ADVICE.matcher(text).find() || TRAVEL.matcher(text).find()); }
    static boolean greeting(String text) { return enabled(text) && text.matches("(?:привет|здравствуйте|добрый (?:день|вечер)|доброе утро)[.!? ]*"); }
    static boolean yes(String text) { return enabled(text) && text.matches("(?:да|верно|согласен|согласна|подтверждаю)(?:[,.! ]|$).*"); }
    static boolean no(String text) { return enabled(text) && text.matches("(?:нет|не надо)[.! ]*"); }
    static boolean acknowledgement(String text) { return enabled(text) && text.matches("(?:спасибо|хорошо|понятно)[.! ]*"); }
}
