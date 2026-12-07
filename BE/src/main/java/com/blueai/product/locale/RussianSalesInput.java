package com.blueai.product.locale;

import com.blueai.rag.chat.service.ReplyLanguages;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class RussianSalesInput {
    public static final String UNCONFIRMED_CURRENCY = " blueai_unconfirmed_russian_currency ";
    private static final String START = "(?<![\\p{L}\\d])";
    private static final String END = "(?![\\p{L}\\d])";
    private static final List<String> NUMBERS = List.of("ноль", "один", "два", "три", "четыре", "пять", "шесть",
            "семь", "восемь", "девять", "десять", "одиннадцать", "двенадцать", "тринадцать", "четырнадцать",
            "пятнадцать", "шестнадцать", "семнадцать", "восемнадцать", "девятнадцать", "двадцать");
    private static final Pattern QUANTITY = Pattern.compile(START + "(?<![.,-])"
            + "(\\d{1,4}|" + String.join("|", NUMBERS) + "|одну|одна|две|тридцать(?: один)?)\\h*"
            + "(день|дня|дней|неделя|неделю|недели|недель|месяц|месяца|месяцев)" + END);
    private static final Pattern DATA_UNIT = Pattern.compile("(?<=\\d)\\h*(гб|мб|тб|гигабайт(?:а|ов)?|мегабайт(?:а|ов)?|терабайт(?:а|ов)?)" + END);
    private static final List<String> MONTHS = List.of("января", "февраля", "марта", "апреля", "мая", "июня",
            "июля", "августа", "сентября", "октября", "ноября", "декабря");
    private static final Pattern DATE = Pattern.compile("(?iu)" + START + "(\\d{1,2})\\h+("
            + String.join("|", MONTHS) + ")\\h+(\\d{4})(?:\\h+года)?" + END);
    private static final Pattern GROUPED = Pattern.compile(
            "(?<![\\d.,])\\d{1,3}(?:\\h\\d{3})+(?:[.,]\\d{1,2})?(?!\\h*(?:дн|день|недел|месяц|гб|мб|тб|gb|mb|tb|чел|люд|сим|пакет))(?![\\d.,])");
    private static final Pattern SUPPORT = Pattern.compile(
            START + "(?:установить|установка|настроить|настройка|активировать|активация|роуминг|возврат|ошибка|совместим\\p{L}*|нет (?:сети|сигнала)|не работает|заблокирован\\p{L}*|sim-?лок|сим-?лок|привязан\\p{L}*\\s+к\\s+оператору)" + END);
    private static final Pattern ADVICE = Pattern.compile(
            START + "(?:нужн[аоы]?|купить|подберите|посоветуйте|порекомендуйте|хочу|ищу|тариф(?:ы)?|пакет(?:ы)?|сколько стоит|есть ли)" + END);
    private static final Pattern TRAVEL = Pattern.compile(START + "(?:поездк\\p{L}*|путешеств\\p{L}*|отпуск|командировк\\p{L}*|лечу|еду)" + END);
    private static final List<Map.Entry<String, String>> DESTINATIONS = List.of(
            Map.entry("южн(?:ую|ой|ая)\\h+коре(?:я|ю|е|и|ей)", "южная корея"),
            Map.entry("объедин[её]нн(?:ые|ых|ым|ыми)\\h+арабск(?:ие|их|им|ими)\\h+эмират(?:ы|ов|ах|ам|ами)|эмират(?:ы|ов|ах)|оаэ", "оаэ"),
            Map.entry("соедин[её]нн(?:ые|ых|ым|ыми)\\h+штат(?:ы|ов|ам|ами|ах)(?:\\h+америки)?", "сша"),
            Map.entry("(?<!(?:северн|южн|латинск|центральн)(?:ая|ую|ой)\\h{1,3})америк[ауеи]", "сша"),
            Map.entry("вьетнам[аеу]?|вьетнамом", "вьетнам"),
            Map.entry("япони[юеи]|японией", "япония"),
            Map.entry("таиланд[аеу]?|тайланд[аеу]?", "таиланд"),
            Map.entry("кита[яюе]|китаем", "китай"),
            Map.entry("тайван[яюе]|тайванем", "тайвань"),
            Map.entry("сингапур[аеу]?|сингапуром", "сингапур"),
            Map.entry("коре[яюеи]|кореей", "корея"),
            Map.entry("росси[юеи]|россией", "россия"),
            Map.entry("франци[юеи]|францией", "франция"),
            Map.entry("германи[юеи]|германией", "германия"),
            Map.entry("австрали[юеи]|австралией", "австралия"),
            Map.entry("канад[уеы]|канадой", "канада"),
            Map.entry("испани[юеи]|испанией", "испания"),
            Map.entry("итали[юеи]|италией", "италия"),
            Map.entry("турци[юеий]|турцией", "турция"),
            Map.entry("великобритани[юеи]|англи[яюеи]", "великобритания"),
            Map.entry("индонези[юеий]", "индонезия"),
            Map.entry("малайзи[юеий]", "малайзия"),
            Map.entry("инди[юеий]", "индия"),
            Map.entry("филиппин(?:ы|ах|ам|ами)?", "филиппины"),
            Map.entry("камбодж[уеи]", "камбоджа"),
            Map.entry("швейцари[юеий]", "швейцария"),
            Map.entry("египт[аеу]|египтом", "египет"),
            Map.entry("гонконг[аеу]?|гонконгом", "гонконг"));

    private static final Map<String, Pattern> REGIONS = Map.of(
            "North America", Pattern.compile(START + "северн(?:ая|ую|ой)\\h+америк(?:а|у|е|и)" + END),
            "South America", Pattern.compile(START + "южн(?:ая|ую|ой)\\h+америк(?:а|у|е|и)" + END),
            "Global", Pattern.compile(START + "(?:глобальн\\p{L}*|весь\\h+мир|по\\h+всему\\h+миру|международн\\p{L}*)" + END),
            "Oceania", Pattern.compile(START + "океани(?:я|ю|и)" + END),
            "Europe", Pattern.compile(START + "европ(?:а|у|е|ы)" + END),
            "Asia", Pattern.compile(START + "(?:юго-восточн(?:ая|ую|ой)\\h+ази(?:я|ю|и)|азиатско-тихоокеанск\\p{L}*|ази(?:я|ю|и))" + END),
            "Africa", Pattern.compile(START + "африк(?:а|у|е|и)" + END));
    private static final Pattern LIST_AGAIN = Pattern.compile(
            "^(?:пожалуйста )?(?:снова |ещё раз |еще раз )?покажите.*(?:список|пакеты|варианты|тарифы)");

    private RussianSalesInput() { }

    public static boolean enabled(String text) {
        return ReplyLanguages.russianEnabled() && text.codePoints()
                .anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.CYRILLIC);
    }

    public static String durations(String text) {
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
            if (unit.startsWith("месяц")) return n == 1 ? "1 month" : n + " months";
            return n + " days";
        });
        return converted.replaceAll(START + "(?:на |целый )?месяц" + END, " a month ")
                .replaceAll(START + "на неделю" + END, " a week ")
                .replaceAll(START + "на день" + END, " 1 day ")
                .replaceAll("(\\d)(?:\\h*(?:days|weeks))?\\h*(?:или|–|—|-)\\h*(?=\\d+\\h+(?:days|weeks)\\b)", "$1 or ");
    }

    public static String dates(String text) {
        if (!enabled(text)) return text;
        return DATE.matcher(text).replaceAll(match -> "%s-%02d-%02d".formatted(match.group(3),
                        MONTHS.indexOf(match.group(2).toLowerCase(Locale.ROOT)) + 1, Integer.parseInt(match.group(1))))
                .replaceAll("(?iu)" + START + "(?:вылет(?:аю|а)?|уезжаю|выезжа(?:ю|ем)|выезд(?:а|е)?|отправля(?:юсь|емся)|дата\\h+(?:вылета|выезда|отправления))" + END, "depart")
                .replaceAll("(?iu)" + START + "(?:возвраща(?:юсь|емся)|вернусь|возвращени(?:е|я|и)|обратно|дата\\h+(?:возвращения|возврата))" + END, "return")
                .replaceAll("(?iu)" + START + "(?:завтра|послезавтра|на следующей неделе)" + END, "tomorrow");
    }

    public static String dataUnits(String text) {
        if (!enabled(text)) return text;
        return DATA_UNIT.matcher(text).replaceAll(match -> switch (match.group(1).charAt(0)) {
                    case 'г' -> " gb";
                    case 'м' -> " mb";
                    default -> " tb";
                })
                .replaceAll(START + "(?:в день|за день|ежедневно|в сутки|за сутки)" + END + "|/(?:день|сутки)" + END, " daily ")
                .replaceAll(START + "(?:безлимит\\p{L}*|неограниченн\\p{L}*\\s+(?:интернет|трафик|данны[хе]|объ[её]м\\p{L}*))" + END, " unlimited data ");
    }

    public static String destination(String text) {
        if (!enabled(text)) return text;
        String result = text;
        for (var entry : DESTINATIONS) {
            result = result.replaceAll("(?iu)" + START + "(?:" + entry.getKey() + ")" + END, entry.getValue());
        }
        return result;
    }

    public static String money(String text) {
        if (!enabled(text)) return text;
        if (Pattern.compile(START + "(?:rub|руб(?:ль|ля|лей|лях|лями|ли|л[её]м|\\.)?)" + END + "|₽").matcher(text).find()) {
            return UNCONFIRMED_CURRENCY;
        }
        String value = text.replaceAll(START + "(?:мой\\s+)?бюджет(?:\\s+до)?" + END, "budget")
                .replaceAll(START + "(?:до|не дороже|не более)\\h*(?=\\d)", "under ")
                .replaceAll(START + "(?:доллар(?:а|ов)?(?:\\s+сша)?|долл)" + END, "usd")
                .replaceAll(START + "(?:донг(?:а|ов)?|донгов)" + END, "vnd")
                .replaceAll(START + "евро" + END, "eur");
        return GROUPED.matcher(value).replaceAll(match -> Matcher.quoteReplacement(match.group().replaceAll("\\h", "")));
    }

    public static String region(String text) {
        if (!enabled(text)) return null;
        var matches = REGIONS.entrySet().stream().filter(entry -> entry.getValue().matcher(text).find()).toList();
        return matches.size() == 1 ? matches.getFirst().getKey() : null;
    }

    public static boolean showListAgain(String text) { return enabled(text) && LIST_AGAIN.matcher(text).find(); }
    public static boolean alternatives(String text) { return enabled(text) && text.matches(".*(?<!\\p{L})или(?!\\p{L}).*"); }

    public static boolean wantsAdvice(String text) { return enabled(text) && ADVICE.matcher(text).find(); }
    public static boolean isSupport(String text) { return enabled(text) && SUPPORT.matcher(text).find(); }
    public static boolean hybridSignal(String text) { return enabled(text) && (ADVICE.matcher(text).find() || TRAVEL.matcher(text).find()); }
    public static boolean greeting(String text) { return enabled(text) && text.matches("(?:привет|здравствуйте|добрый (?:день|вечер)|доброе утро)[.!? ]*"); }
    public static boolean yes(String text) { return enabled(text) && text.matches("(?:да|верно|согласен|согласна|подтверждаю)(?:[,.! ]|$).*"); }
    public static boolean no(String text) { return enabled(text) && text.matches("(?:нет|не надо)[.! ]*"); }
    public static boolean acknowledgement(String text) { return enabled(text) && text.matches("(?:спасибо|хорошо|понятно)[.! ]*"); }
}
