package com.blueai.product.locale;

import com.blueai.product.catalog.ProductCatalogService;
import java.text.Normalizer;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Converts German (de-DE / de-AT / de-CH) quantity, money, data, and language-masking phrases for catalogue filters. */
public final class GermanSalesInput {
    private static final Map<String, Integer> SMALL_NUMBERS = smallNumbers();
    private static final String SMALL_WORD_PATTERN = SMALL_NUMBERS.keySet().stream()
            .sorted(Comparator.comparingInt(String::length).reversed())
            .map(word -> word
                    .replace("funf", "f[uü]nf")
                    .replace("zwolf", "zw[oö]lf")
                    .replace("dreissig", "drei(?:ss|ß)ig"))
            .collect(Collectors.joining("|"));

    private static final Pattern QUANTITY = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(?:(\\d{1,4})|(" + SMALL_WORD_PATTERN + "))\\h*(tage?n?|wochen?|monate?n?)\\b");
    private static final Pattern ALTERNATIVE_DURATION_PREFIX = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(?:(\\d{1,4})|(" + SMALL_WORD_PATTERN + "))\\s+(?:oder|(bis))\\s+(?=\\d+\\s+(?:days?|weeks?|months?)\\b)");
    private static final Pattern UNIT_ALTERNATIVE_PREFIX = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(\\d{1,4})\\s+(?:days?|weeks?|months?)\\s+(?:oder|(bis))\\s+(?=\\d+\\s+(?:days?|weeks?|months?)\\b)");

    private static final Pattern DATA_WORD_QUANTITY = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(" + SMALL_WORD_PATTERN + ")\\h*(?=gigabytes?\\b|megabytes?\\b|terabytes?\\b|gb\\b|mb\\b|tb\\b)");
    private static final Pattern DATA_UNITS = Pattern.compile(
            "(?iu)(?<=\\d)\\h*(gigabytes?|megabytes?|terabytes?)\\b");
    private static final Pattern DAILY_DATA = Pattern.compile(
            "(?iu)(?:\\b(?:pro|je)\\s+tag\\b|/\\s*tag\\b|\\bt(?:ä|ae|a)glich(?:e[nsr]?)?\\b)");
    private static final Pattern UNLIMITED_DATA = Pattern.compile(
            "(?iu)(?:\\b(?:unbegrenzte[ns]?|unlimitierte[ns]?)\\s+(?:daten(?:volumen)?|internet)\\b"
                    + "|\\bohne\\s+(?:datenlimit|limit\\s+(?:bei|f(?:ü|ue|u)r)\\s+daten)\\b"
                    + "|(?<!\\b(?:budget|dauer|zeit|preis)\\s{1,3})\\b(?:unbegrenzt(?:e|es|en)?|unlimitiert(?:e|es|en)?)\\b"
                    + "(?!\\s+(?:budget|dauer|zeit|preis|tage?)))");

    private static final String CURRENCY_SUFFIX = "(?i)(?:€|eur\\b|euros?\\b|chf\\b|sfr\\.?|schweizer\\s+franken\\b|franken\\b|usd\\b|vnd\\b|gbp\\b|jpy\\b|krw\\b|cny\\b|mxn\\b|brl\\b|twd\\b|hkd\\b|rub\\b|thb\\b|dong\\b|(?:us-?)?dollars?\\b|pfund\\b|\\$)";
    private static final String CURRENCY_PREFIX = "(?i)(?:(?<![a-z0-9])(?:eur|chf|sfr\\.?|usd|vnd|gbp|jpy|krw|cny|mxn|brl|twd|hkd|us\\$|pfund)|[€$¥])";
    private static final String NON_MONEY_UNITS = "(?:go|mo|to|gb|mb|tb|gigabytes?|megabytes?|terabytes?|gigas?|megas?|teras?|tage?n?|wochen?|monate?n?|stunden?|jahre?n?|personen?|leute|tarife?n?|pakete?n?|optionen?|esims?|sims?|d[ií]as?|semanas?|mes(?:es)?|horas?|a[nñ]os?|personas?|pessoas?|planos?|pacotes?|jours?|semaines?|mois|heures?|ans?|annees?|personnes?|forfaits?|days?|weeks?|months?|ngay|tuan|nguoi|people|persons?|дн|день|недел|месяц|гб|мб|тб|чел|люд|сим|пакет|\\p{IsThai})";

    private static final Pattern GROUPED_SPACE_MONEY = Pattern.compile(
            "(?<![\\d.,'’])\\d{1,3}(?:\\h\\d{3})+(?:[.,]\\d+)?(?=\\h*" + CURRENCY_SUFFIX + ")");
    private static final Pattern GROUPED_DOT_MONEY = Pattern.compile(
            "(?<![\\d.,'’])\\d{1,3}(?:\\.\\d{3})+(?:,\\d{1,2})?(?=\\h*" + CURRENCY_SUFFIX + ")");
    private static final Pattern GROUPED_APOSTROPHE_MONEY = Pattern.compile(
            "(?<![\\d.,'’])\\d{1,3}(?:['’]\\d{3})+(?:[.,]\\d{1,2})?(?=\\h*" + CURRENCY_SUFFIX + ")");
    private static final Pattern PREFIX_SPACE_MONEY = Pattern.compile(
            "(" + CURRENCY_PREFIX + "\\h*)(\\d{1,3}(?:\\h\\d{3})+(?:[.,]\\d+)?)(?![\\d.,'’])");
    private static final Pattern PREFIX_DOT_MONEY = Pattern.compile(
            "(" + CURRENCY_PREFIX + "\\h*)(\\d{1,3}(?:\\.\\d{3})+(?:,\\d{1,2})?)(?![\\d.,'’])");
    private static final Pattern PREFIX_APOSTROPHE_MONEY = Pattern.compile(
            "(" + CURRENCY_PREFIX + "\\h*)(\\d{1,3}(?:['’]\\d{3})+(?:[.,]\\d{1,2})?)(?![\\d.,'’])");
    private static final Pattern BUDGET_CONTEXT_SPACE_GROUPED = Pattern.compile(
            "(?iu)(?<![\\d.,'’])\\d{1,3}(?:\\h\\d{3})+(?:[.,]\\d+)?(?!\\h*" + NON_MONEY_UNITS + ")(?![\\d.,'’])");
    private static final Pattern BUDGET_CONTEXT_DOT_GROUPED = Pattern.compile(
            "(?iu)(?<![\\d.,'’])\\d{1,3}(?:\\.\\d{3})+(?:,\\d{1,2})?(?!\\h*" + NON_MONEY_UNITS + ")(?![\\d.,'’])");
    private static final Pattern BUDGET_CONTEXT_APOSTROPHE_GROUPED = Pattern.compile(
            "(?iu)(?<![\\d.,'’])\\d{1,3}(?:['’]\\d{3})+(?:[.,]\\d{1,2})?(?!\\h*" + NON_MONEY_UNITS + ")(?![\\d.,'’])");
    private static final Pattern BUDGET_CONTEXT_HINT = Pattern.compile(
            "(?iu)\\b(?:budget|weniger\\s+als|unter|h(?:ö|oe|o)chstens|maximal|max\\.?|nicht\\s+mehr\\s+als|bis(?:\\s+zu)?|im\\s+rahmen\\s+von|under|maximum|at\\s+most|no\\s+more\\s+than|up\\s+to|within|below)\\b|ngan sach|бюджет");

    private static final Pattern LANGUAGE_MENTIONS = Pattern.compile(
            "(?iu)(?<!\\p{L})(?:"
                    + "(?:ich\\s+bin|wir\\s+sind)\\s+(?:deutscher|deutsche|deutsches|(?:ö|oe|o)sterreicher(?:in)?|schweizer(?:in)?)"
                    + "|(?:deutsche\\s+sprache|auf\\s+deutsch|in\\s+deutsch|ins\\s+deutsche|sprache\\s+deutsch)"
                    + "|(?:antworte(?:n\\s+sie)?|beantworte(?:n\\s+sie)?|sprich|sprechen\\s+sie|rede(?:n\\s+sie)?|schreib(?:e|en\\s+sie)?|erkl(?:ä|ae|a)r(?:e|en\\s+sie)?|wechsel(?:n\\s+sie)?|fahre(?:n\\s+sie)?|mach(?:e|en\\s+sie)?|nutze(?:n\\s+sie)?|verwende(?:n\\s+sie)?)\\s+(?:mir\\s+|uns\\s+|bitte\\s+)*(?:(?:auf|in|ins|zu|zur|zum)\\s+)?deutsch"
                    + "|deutsch(?:\\s+bitte)?"
                    + "|(?:in|to|speak|answer\\s+in|reply\\s+in)\\s+german"
                    + "|(?:en|a\\s+l['’])\\s*allemand"
                    + "|(?:en|al)\\s+alem[aá]n"
                    + "|(?:em|para)\\s+alem[aã]o"
                    + "|ti[eế]ng\\s+[dđ][uứ]c"
                    + ")(?!\\p{L})"
    );

    private GermanSalesInput() { }

    private static Map<String, Integer> smallNumbers() {
        Map<String, Integer> map = new LinkedHashMap<>();
        List<String> units = List.of(
                "null", "eins", "zwei", "drei", "vier", "funf", "sechs", "sieben", "acht", "neun",
                "zehn", "elf", "zwolf", "dreizehn", "vierzehn", "funfzehn", "sechzehn", "siebzehn", "achtzehn", "neunzehn"
        );
        for (int i = 0; i < units.size(); i++) {
            map.put(units.get(i), i);
        }
        map.put("ein", 1);
        map.put("eine", 1);
        map.put("einen", 1);
        map.put("einem", 1);
        map.put("einer", 1);
        map.put("zwo", 2);
        map.put("fuenf", 5);
        map.put("zwoelf", 12);
        map.put("fuenfzehn", 15);
        map.put("zwanzig", 20);
        List<String> compounds = List.of("", "ein", "zwei", "drei", "vier", "funf", "sechs", "sieben", "acht", "neun");
        for (int i = 1; i <= 9; i++) {
            map.put(compounds.get(i) + "undzwanzig", 20 + i);
        }
        map.put("zwoundzwanzig", 22);
        map.put("fuenfundzwanzig", 25);
        map.put("dreissig", 30);
        map.put("einunddreissig", 31);
        return Map.copyOf(map);
    }

    public static Integer number(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String normalized = ProductCatalogService.normalize(token)
                .strip()
                .replace('-', ' ')
                .replaceAll("\\s+", " ");
        return SMALL_NUMBERS.get(normalized);
    }

    public static String durations(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        String durations = QUANTITY.matcher(text).replaceAll(match -> {
            String number = parseNumberToken(match.group(1), match.group(2));
            String unit = ProductCatalogService.normalize(match.group(3));
            if (unit.startsWith("monat")) {
                return number.equals("1") ? "1 month" : number + " months";
            }
            if (unit.startsWith("woch")) {
                return number.equals("1") ? "1 week" : number + " weeks";
            }
            return number.equals("1") ? "1 day" : number + " days";
        });
        durations = ALTERNATIVE_DURATION_PREFIX.matcher(durations).replaceAll(match ->
                parseNumberToken(match.group(1), match.group(2)) + (match.group(3) != null ? " to " : " or "));
        durations = UNIT_ALTERNATIVE_PREFIX.matcher(durations).replaceAll(match ->
                match.group(1) + (match.group(2) != null ? " to " : " or "));
        durations = durations
                .replaceAll("(?iu)\\b(?:anderthalb|eineinhalb)\\s+(?:tage?n?|days?)\\b", "1 day and a half")
                .replaceAll("(?iu)\\b(?:anderthalb|eineinhalb)\\s+(?:wochen?|weeks?)\\b", "1 week and a half")
                .replaceAll("(?iu)\\b(?:anderthalb|eineinhalb)\\s+(?:monate?n?|months?)\\b", "1 month and a half")
                .replaceAll("(?iu)\\b(days?|weeks?|months?)\\s+und\\s+(?:ein\\s+)?halb\\b", "$1 and a half");
        return durations.replaceAll("(?iu)\\b(?:ein\\s+)?halbe[rn]?\\s+tag(?:en?)?\\b", "half a day")
                .replaceAll("(?iu)\\b(?:eine\\s+)?halbe\\s+woche\\b", "half a week")
                .replaceAll("(?iu)\\b(?:ein\\s+)?halbe[rn]?\\s+monat\\b", "half a month");
    }

    private static String parseNumberToken(String digits, String wordToken) {
        if (digits != null) {
            return digits;
        }
        Integer parsed = number(wordToken);
        return parsed == null ? wordToken : Integer.toString(parsed);
    }

    public static String money(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        String collapsed = GROUPED_SPACE_MONEY.matcher(text)
                .replaceAll(match -> Matcher.quoteReplacement(match.group().replaceAll("\\h", "")));
        collapsed = GROUPED_DOT_MONEY.matcher(collapsed)
                .replaceAll(match -> Matcher.quoteReplacement(collapseDotGrouped(match.group())));
        collapsed = GROUPED_APOSTROPHE_MONEY.matcher(collapsed)
                .replaceAll(match -> Matcher.quoteReplacement(collapseApostropheGrouped(match.group())));
        collapsed = PREFIX_SPACE_MONEY.matcher(collapsed)
                .replaceAll(match -> Matcher.quoteReplacement(match.group(1) + match.group(2).replaceAll("\\h", "")));
        collapsed = PREFIX_DOT_MONEY.matcher(collapsed)
                .replaceAll(match -> Matcher.quoteReplacement(match.group(1) + collapseDotGrouped(match.group(2))));
        collapsed = PREFIX_APOSTROPHE_MONEY.matcher(collapsed)
                .replaceAll(match -> Matcher.quoteReplacement(match.group(1) + collapseApostropheGrouped(match.group(2))));
        if (BUDGET_CONTEXT_HINT.matcher(collapsed).find()
                || collapsed.strip().matches("\\d{1,3}(?:(?:\\h\\d{3})+|(?:\\.\\d{3})+(?:,\\d{1,2})?|(?:['’]\\d{3})+(?:[.,]\\d{1,2})?)(?:\\h*(?:bitte|danke|please))?[.! ]*")) {
            collapsed = BUDGET_CONTEXT_SPACE_GROUPED.matcher(collapsed)
                    .replaceAll(match -> Matcher.quoteReplacement(match.group().replaceAll("\\h", "")));
            collapsed = BUDGET_CONTEXT_DOT_GROUPED.matcher(collapsed)
                    .replaceAll(match -> Matcher.quoteReplacement(collapseDotGrouped(match.group())));
            collapsed = BUDGET_CONTEXT_APOSTROPHE_GROUPED.matcher(collapsed)
                    .replaceAll(match -> Matcher.quoteReplacement(collapseApostropheGrouped(match.group())));
        }
        return collapsed
                .replaceAll("(?iu)(?<![a-z])us\\$\\h*", " usd ")
                .replaceAll("(?iu)(?<=\\d)\\h*pfund\\b", " gbp")
                .replaceAll("(?iu)\\bpfund\\h*(?=\\d)", "gbp ")
                .replaceAll("(?iu)^(\\s*(?:(?:in|w(?:ä|ae|a)hrung(?:\\s+ist)?)\\s*[:：]?\\s*)?)pfund((?:\\s*(?:bitte|danke))?[.! ]*)$", "$1gbp$2")
                .replaceAll("(?iu)(?<!\\p{L})(?:chf|sfr\\.?|schweizer\\s+franken|franken)(?!\\p{L})", "chf")
                .replaceAll("(?iu)(?<!\\p{L})(?:eur|euros?)(?!\\p{L})", "eur")
                .replaceAll("(?iu)(?<!\\p{L})gbp(?!\\p{L})", "gbp")
                .replaceAll("(?iu)(?<!\\p{L})(?:us-?dollars?|dollar(?!s)|usd)(?!\\p{L})", "usd")
                .replace("€", " eur ")
                .replaceAll("\\h+", " ")
                .strip();
    }

    private static String collapseDotGrouped(String token) {
        return token.replace(".", "").replace(',', '.');
    }

    private static String collapseApostropheGrouped(String token) {
        return token.replace("'", "").replace("’", "").replace(',', '.');
    }

    public static String maskLanguageMentions(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        // Mask language/nationality phrases with equal-length spaces so exclusion offsets stay aligned.
        return LANGUAGE_MENTIONS.matcher(text).replaceAll(m -> " ".repeat(m.group().length()));
    }

    public static String dataUnits(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        String result = DATA_WORD_QUANTITY.matcher(text).replaceAll(match -> {
            Integer n = number(match.group(1));
            return n == null ? match.group() : n + " ";
        });
        result = DATA_UNITS.matcher(result).replaceAll(match -> {
            String unit = match.group(1).toLowerCase(Locale.ROOT);
            if (unit.startsWith("giga")) return " gb";
            if (unit.startsWith("mega")) return " mb";
            return " tb";
        });
        result = DAILY_DATA.matcher(result).replaceAll(" daily ");
        return UNLIMITED_DATA.matcher(result).replaceAll(" unlimited data ");
    }

    public static boolean alternatives(String originalTurn, String normalizedText) {
        if (originalTurn == null || originalTurn.isBlank()) {
            return false;
        }
        String nfcLower = Normalizer.normalize(originalTurn, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        if (!Pattern.compile("(?iu)(?<!\\p{L})oder(?!\\p{L})").matcher(nfcLower).find()) {
            return false;
        }
        String normalized = normalizedText == null ? "" : normalizedText;
        return !(normalized.contains(" va ") || normalized.contains(" dung ") || normalized.contains(" xai "));
    }
}
