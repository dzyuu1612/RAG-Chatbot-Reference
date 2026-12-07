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

/** Converts Italian (it-IT) quantity, money, data, and language-masking phrases for catalogue filters. */
public final class ItalianSalesInput {
    private static final Map<String, Integer> SMALL_NUMBERS = smallNumbers();
    private static final String SMALL_WORD_PATTERN = SMALL_NUMBERS.keySet().stream()
            .sorted(Comparator.comparingInt(String::length).reversed())
            .map(word -> word
                    .replace("a", "[aà]")
                    .replace("e", "[eéè]")
                    .replace("i", "[iì]")
                    .replace("o", "[oò]")
                    .replace("u", "[uù]"))
            .collect(Collectors.joining("|"));

    private static final Pattern QUANTITY = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(?:(\\d{1,4})|(" + SMALL_WORD_PATTERN + "))\\h*(giorn[oi]|settiman[ae]|mes[ei])\\b");
    private static final Pattern ALTERNATIVE_DURATION_PREFIX = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(?:(\\d{1,4})|(" + SMALL_WORD_PATTERN + "))\\s+(?:oppure|o|(fino\\s+a|a))\\s+(?=\\d+\\s+(?:days?|weeks?|months?)\\b)");
    private static final Pattern UNIT_ALTERNATIVE_PREFIX = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(\\d{1,4})\\s+(?:days?|weeks?|months?)\\s+(?:oppure|o|(fino\\s+a|a))\\s+(?=\\d+\\s+(?:days?|weeks?|months?)\\b)");

    private static final Pattern DATA_WORD_QUANTITY = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(" + SMALL_WORD_PATTERN + ")\\h*(?=gigabytes?\\b|megabytes?\\b|terabytes?\\b|gigas?\\b|megas?\\b|teras?\\b|gb\\b|mb\\b|tb\\b)");
    private static final Pattern DATA_UNITS = Pattern.compile(
            "(?iu)(?<=\\d)\\h*(gigabytes?|megabytes?|terabytes?|gigas?|megas?|teras?)\\b");
    private static final Pattern DAILY_DATA = Pattern.compile(
            "(?iu)(?:\\b(?:al|ogni|per)\\s+giorno\\b|/\\s*giorno\\b|\\bgiornalier[oaie]\\b)");
    private static final Pattern UNLIMITED_DATA = Pattern.compile(
            "(?iu)(?:\\b(?:dati|internet|giga)\\s+illimitat[oaie]\\b"
                    + "|\\bsenza\\s+limit[ei](?:\\s+di\\s+(?:dati|internet|giga))?\\b(?!\\s+di\\s+(?:budget|prezzo|giorni|tempo|durata))"
                    + "|(?<!\\b(?:budget|durata|tempo|prezzo)\\s{1,3})\\billimitat[oaie]\\b(?!\\s+(?:budget|durata|tempo|prezzo|giorni?)))");

    private static final String CURRENCY_SUFFIX = "(?i)(?:€|eur\\b|euros?\\b|chf\\b|sfr\\.?|franchi(?:\\s+svizzeri)?\\b|franco(?:\\s+svizzero)?\\b|usd\\b|vnd\\b|gbp\\b|jpy\\b|krw\\b|cny\\b|mxn\\b|brl\\b|twd\\b|hkd\\b|rub\\b|thb\\b|dong\\b|dollar[io](?:\\s+(?:american[io]|usa))?\\b|sterlin[ae]\\b|\\$)";
    private static final String CURRENCY_PREFIX = "(?i)(?:(?<![a-z0-9])(?:eur|chf|sfr\\.?|usd|vnd|gbp|jpy|krw|cny|mxn|brl|twd|hkd|us\\$|sterlin[ae])|[€$¥])";
    private static final String NON_MONEY_UNITS = "(?:go|mo|to|gb|mb|tb|gigabytes?|megabytes?|terabytes?|gigas?|megas?|teras?|giorn[oi]|settiman[ae]|mes[ei]|or[ae]|ann[oi]|person[ae]|tariff[ae]|pacchett[oi]|pian[oi]|opzion[ei]|tage?n?|wochen?|monate?n?|stunden?|jahre?n?|personen?|leute|tarife?n?|pakete?n?|optionen?|esims?|sims?|d[ií]as?|semanas?|mes(?:es)?|horas?|a[nñ]os?|personas?|pessoas?|planos?|pacotes?|jours?|semaines?|mois|heures?|ans?|annees?|personnes?|forfaits?|days?|weeks?|months?|ngay|tuan|nguoi|people|persons?|дн|день|недел|месяц|гб|мб|тб|чел|люд|сим|пакет|\\p{IsThai})";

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
            "(?iu)\\b(?:budget|meno\\s+di|sotto|al\\s+massimo|massimo|max\\.?|non\\s+pi[uù]\\s+di|fino\\s+a|entro|under|maximum|at\\s+most|no\\s+more\\s+than|up\\s+to|within|below)\\b|ngan sach|бюджет");

    private static final Pattern LANGUAGE_MENTIONS = Pattern.compile(
            "(?iu)(?<!\\p{L})(?:"
                    + "(?:sono|siamo)\\s+italian[oaie]"
                    + "|(?:lingua\\s+italiana|in\\s+lingua\\s+italiana|in\\s+italiano|all['’]\\s*italiano|al\\s+italiano)"
                    + "|(?:rispond(?:i|a|imi|ere|ermi)|parl(?:a|i|ami|are)|scriv(?:i|a|imi|ere)|spieg(?:a|hi|ami|are)|continu(?:a|i|are)|pass(?:a|i|are)|cambi(?:a|i|are)|us(?:a|i|are)|utilizz(?:a|i|are))\\s+(?:mi\\s+|ci\\s+|per\\s+favore\\s+|per\\s+cortesia\\s+)*(?:(?:in|a|al|all['’]|allo)\\s+)?(?:italiano|lingua\\s+italiana)"
                    + "|italiano(?:\\s+(?:per\\s+favore|per\\s+cortesia))?"
                    + "|(?:in|to|speak|answer\\s+in|reply\\s+in)\\s+italian"
                    + "|(?:en|a\\s+l['’])\\s*italien"
                    + "|(?:en|al)\\s+italiano"
                    + "|(?:em|para)\\s+italiano"
                    + "|(?:auf|in)\\s+italienisch"
                    + "|ti[eế]ng\\s+[yýỳỷỹỵ]"
                    + ")(?!\\p{L})"
    );

    private ItalianSalesInput() { }

    private static Map<String, Integer> smallNumbers() {
        Map<String, Integer> map = new LinkedHashMap<>();
        List<String> units = List.of(
                "zero", "uno", "due", "tre", "quattro", "cinque", "sei", "sette", "otto", "nove",
                "dieci", "undici", "dodici", "tredici", "quattordici", "quindici", "sedici", "diciassette", "diciotto", "diciannove",
                "venti", "ventuno", "ventidue", "ventitre", "ventiquattro", "venticinque",
                "ventisei", "ventisette", "ventotto", "ventinove", "trenta", "trentuno"
        );
        for (int i = 0; i < units.size(); i++) {
            map.put(units.get(i), i);
        }
        map.put("un", 1);
        map.put("una", 1);
        map.put("ventun", 21);
        map.put("ventuna", 21);
        map.put("trentun", 31);
        map.put("trentuna", 31);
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
            if (unit.startsWith("mes")) {
                return number.equals("1") ? "1 month" : number + " months";
            }
            if (unit.startsWith("settiman")) {
                return number.equals("1") ? "1 week" : number + " weeks";
            }
            return number.equals("1") ? "1 day" : number + " days";
        });
        durations = ALTERNATIVE_DURATION_PREFIX.matcher(durations).replaceAll(match ->
                parseNumberToken(match.group(1), match.group(2)) + (match.group(3) != null ? " to " : " or "));
        durations = UNIT_ALTERNATIVE_PREFIX.matcher(durations).replaceAll(match ->
                match.group(1) + (match.group(2) != null ? " to " : " or "));
        durations = durations.replaceAll("(?iu)\\b(days?|weeks?|months?)\\s+e\\s+mezz[oa]\\b", "$1 and a half");
        return durations.replaceAll("(?iu)\\b(?:un\\s+|una\\s+)?mezz[oa]\\s+(?:giorno|giornata)\\b", "half a day")
                .replaceAll("(?iu)\\b(?:una\\s+)?mezza\\s+settimana\\b", "half a week")
                .replaceAll("(?iu)\\b(?:un\\s+)?mezzo\\s+mese\\b", "half a month");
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
                || collapsed.strip().matches("\\d{1,3}(?:(?:\\h\\d{3})+|(?:\\.\\d{3})+(?:,\\d{1,2})?|(?:['’]\\d{3})+(?:[.,]\\d{1,2})?)(?:\\h*(?:per\\s+favore|per\\s+cortesia|grazie|please))?[.! ]*")) {
            collapsed = BUDGET_CONTEXT_SPACE_GROUPED.matcher(collapsed)
                    .replaceAll(match -> Matcher.quoteReplacement(match.group().replaceAll("\\h", "")));
            collapsed = BUDGET_CONTEXT_DOT_GROUPED.matcher(collapsed)
                    .replaceAll(match -> Matcher.quoteReplacement(collapseDotGrouped(match.group())));
            collapsed = BUDGET_CONTEXT_APOSTROPHE_GROUPED.matcher(collapsed)
                    .replaceAll(match -> Matcher.quoteReplacement(collapseApostropheGrouped(match.group())));
        }
        return collapsed
                .replaceAll("(?iu)(?<![a-z])us\\$\\h*", " usd ")
                .replaceAll("(?iu)(?<=\\d)\\h*sterlin[ae]\\b", " gbp")
                .replaceAll("(?iu)\\bsterlin[ae]\\h*(?=\\d)", "gbp ")
                .replaceAll("(?iu)^(\\s*(?:(?:in|valuta(?:\\s+(?:[eè]))?)\\s*[:：]?\\s*)?)sterlin[ae]((?:\\s*(?:per\\s+favore|per\\s+cortesia|grazie))?[.! ]*)$", "$1gbp$2")
                .replaceAll("(?iu)(?<=\\d)\\h*(?:franchi(?:\\s+svizzeri)?|franco(?:\\s+svizzero)?|sfr\\.?)(?!\\p{L})", " chf")
                .replaceAll("(?iu)(?<!\\p{L})(?:franchi(?:\\s+svizzeri)?|franco(?:\\s+svizzero)?|sfr\\.?)\\h*(?=\\d)", "chf ")
                .replaceAll("(?iu)^(\\s*(?:(?:in|valuta(?:\\s+(?:[eè]))?)\\s*[:：]?\\s*)?)(?:franchi(?:\\s+svizzeri)?|franco(?:\\s+svizzero)?|sfr\\.?)((?:\\s*(?:per\\s+favore|per\\s+cortesia|grazie))?[.! ]*)$", "$1chf$2")
                .replaceAll("(?iu)(?<=\\d)\\h*dollar[io](?:\\s+(?:american[io]|usa))?\\b", " usd")
                .replaceAll("(?iu)\\bdollar[io](?:\\s+(?:american[io]|usa))?\\h*(?=\\d)", "usd ")
                .replaceAll("(?iu)^(\\s*(?:(?:in|valuta(?:\\s+(?:[eè]))?)\\s*[:：]?\\s*)?)dollar[io](?:\\s+(?:american[io]|usa))?((?:\\s*(?:per\\s+favore|per\\s+cortesia|grazie))?[.! ]*)$", "$1usd$2")
                .replaceAll("(?iu)(?<!\\p{L})(?:chf|sfr\\.?|franchi\\s+svizzeri|franco\\s+svizzero)(?!\\p{L})", "chf")
                .replaceAll("(?iu)(?<!\\p{L})(?:eur|euros?)(?!\\p{L})", "eur")
                .replaceAll("(?iu)(?<!\\p{L})gbp(?!\\p{L})", "gbp")
                .replaceAll("(?iu)(?<!\\p{L})usd(?!\\p{L})", "usd")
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
        // Check NFC-lowercased turn so Italian "o" stays distinct from Vietnamese "ở".
        String nfcLower = Normalizer.normalize(originalTurn, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        if (!Pattern.compile("(?iu)(?<!\\p{L})(?:oppure|o)(?!\\p{L})").matcher(nfcLower).find()) {
            return false;
        }
        String normalized = normalizedText == null ? "" : normalizedText;
        return !(normalized.contains(" va ") || normalized.contains(" dung ") || normalized.contains(" xai "));
    }
}
