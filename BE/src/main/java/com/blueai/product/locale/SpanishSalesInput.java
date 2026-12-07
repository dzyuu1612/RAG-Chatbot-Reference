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

/** Converts Spanish (es-ES) quantity, money, data, and language-masking phrases for catalogue filters. */
public final class SpanishSalesInput {
    private static final Map<String, Integer> SMALL_NUMBERS = smallNumbers();
    private static final String SMALL_WORD_PATTERN = SMALL_NUMBERS.keySet().stream()
            .sorted(Comparator.comparingInt(String::length).reversed())
            .map(word -> word.replace("a", "[aá]").replace("e", "[eé]")
                    .replace("i", "[ií]").replace("o", "[oó]").replace("u", "[uú]"))
            .collect(Collectors.joining("|"))
            .replace(" ", "[ -]+");

    private static final Pattern QUANTITY = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(?:(\\d{1,4})|(" + SMALL_WORD_PATTERN + "))\\h*(d[ií]as?|semanas?|mes(?:es)?)\\b");
    private static final Pattern ALTERNATIVE_DURATION_PREFIX = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(?:(\\d{1,4})|(" + SMALL_WORD_PATTERN + "))\\s+(?:[oó]|(a))\\s+(?=\\d+\\s+(?:days?|weeks?|months?)\\b)");
    private static final Pattern UNIT_ALTERNATIVE_PREFIX = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(\\d{1,4})\\s+(?:days?|weeks?|months?)\\s+[oó]\\s+(?=\\d+\\s+(?:days?|weeks?|months?)\\b)");

    private static final Pattern DATA_WORD_QUANTITY = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(" + SMALL_WORD_PATTERN + ")\\h*(?=gigas?\\b|megas?\\b|teras?\\b|gb\\b|mb\\b|tb\\b)");
    private static final Pattern DATA_UNITS = Pattern.compile(
            "(?iu)(?<=\\d)\\h*(gigas?|megas?|teras?)\\b");
    private static final Pattern DAILY_DATA = Pattern.compile(
            "(?iu)(?:\\b(?:al|por|cada)\\s+d[ií]a|/\\s*d[ií]a|\\bdiari[oa]s?)\\b");
    private static final Pattern UNLIMITED_DATA = Pattern.compile(
            "(?iu)(?:\\b(?:datos|internet)\\s+ilimitad[oa]s?|(?<!\\b(?:presupuesto|tiempo|duraci[oó]n)\\s{1,3})\\bilimitad[oa]s?(?!\\s+(?:presupuesto|tiempo|d[ií]as?))|\\bsin\\s+l[ií]mite(?:\\s+de\\s+(?:datos|internet|gigas?|megas?))?(?!\\s+de\\s+(?:presupuesto|precio|d[ií]as?|tiempo)))\\b");

    private static final String CURRENCY_SUFFIX = "(?i)(?:€|eur\\b|euros?\\b|usd\\b|vnd\\b|gbp\\b|jpy\\b|krw\\b|cny\\b|mxn\\b|twd\\b|hkd\\b|rub\\b|thb\\b|dong\\b|d[oó]lar(?:es)?\\b|pesos?\\s+mexicanos?\\b|\\$)";
    private static final String CURRENCY_PREFIX = "(?i)(?:(?<![a-z0-9])(?:eur|usd|vnd|gbp|jpy|krw|cny|mxn|twd|hkd|us\\$|mxn?\\$|\\$us)|[€$¥])";
    private static final String NON_MONEY_UNITS = "(?:go|mo|to|gb|mb|tb|gigas?|megas?|teras?|d[ií]as?|semanas?|mes(?:es)?|horas?|a[nñ]os?|personas?|esims?|sims?|planes?|paquetes?|jours?|semaines?|mois|heures?|ans?|annees?|personnes?|forfaits?|days?|weeks?|months?|ngay|tuan|nguoi|people|persons?|дн|день|недел|месяц|гб|мб|тб|чел|люд|сим|пакет|\\p{IsThai})";

    private static final Pattern GROUPED_SPACE_MONEY = Pattern.compile(
            "(?<![\\d.,])\\d{1,3}(?:\\h\\d{3})+(?:[.,]\\d+)?(?=\\h*" + CURRENCY_SUFFIX + ")");
    private static final Pattern GROUPED_DOT_MONEY = Pattern.compile(
            "(?<![\\d.,])\\d{1,3}(?:\\.\\d{3})+(?:,\\d{1,2})?(?=\\h*" + CURRENCY_SUFFIX + ")");
    private static final Pattern PREFIX_SPACE_MONEY = Pattern.compile(
            "(" + CURRENCY_PREFIX + "\\h*)(\\d{1,3}(?:\\h\\d{3})+(?:[.,]\\d+)?)(?![\\d.,])");
    private static final Pattern PREFIX_DOT_MONEY = Pattern.compile(
            "(" + CURRENCY_PREFIX + "\\h*)(\\d{1,3}(?:\\.\\d{3})+(?:,\\d{1,2})?)(?![\\d.,])");
    private static final Pattern BUDGET_CONTEXT_SPACE_GROUPED = Pattern.compile(
            "(?iu)(?<![\\d.,])\\d{1,3}(?:\\h\\d{3})+(?:[.,]\\d+)?(?!\\h*" + NON_MONEY_UNITS + ")(?![\\d.,])");
    private static final Pattern BUDGET_CONTEXT_DOT_GROUPED = Pattern.compile(
            "(?iu)(?<![\\d.,])\\d{1,3}(?:\\.\\d{3})+(?:,\\d{1,2})?(?!\\h*" + NON_MONEY_UNITS + ")(?![\\d.,])");
    private static final Pattern BUDGET_CONTEXT_HINT = Pattern.compile(
            "(?iu)\\b(?:presupuesto|menos\\s+de|como\\s+m[aá]ximo|m[aá]ximo|no\\s+m[aá]s\\s+de|hasta|budget|under|max|maximum|at\\s+most|no\\s+more\\s+than|up\\s+to|within|below)\\b|ngan sach|бюджет");

    private static final Pattern LANGUAGE_MENTIONS = Pattern.compile(
            "(?iu)(?<!\\p{L})(?:"
                    + "(?:en|al|del|idioma|lengua|hablar(?:me)?(?:\\s+en)?|responde(?:r|me)?(?:\\s+en)?|contesta(?:r|me)?(?:\\s+en)?|escribe(?:me)?(?:\\s+en)?|escribir(?:me)?(?:\\s+en)?|explica(?:r|me)?(?:\\s+en)?|cambia(?:r)?\\s+(?:a|al)|pasa(?:r|te)?\\s+(?:a|al)|traduc(?:ir|e)\\s+(?:a|al)|soy|somos)\\s+(?:espa[nñ]ol(?:a|es|as)?|castellano)"
                    + "|(?:espa[nñ]ol|castellano)"
                    + "|(?:en|au)\\s+espagnol"
                    + "|(?:in|to|speak|answer\\s+in|reply\\s+in)\\s+spanish"
                    + "|ti[eế]ng\\s+t[aâ]y\\s+ban\\s+nha"
                    + ")(?!\\p{L})"
    );

    private SpanishSalesInput() { }

    private static Map<String, Integer> smallNumbers() {
        Map<String, Integer> map = new LinkedHashMap<>();
        List<String> base = List.of(
                "cero", "uno", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve",
                "diez", "once", "doce", "trece", "catorce", "quince", "dieciseis", "diecisiete", "dieciocho", "diecinueve",
                "veinte", "veintiuno", "veintidos", "veintitres", "veinticuatro", "veinticinco",
                "veintiseis", "veintisiete", "veintiocho", "veintinueve", "treinta", "treinta y uno"
        );
        for (int i = 0; i < base.size(); i++) {
            map.put(base.get(i), i);
        }
        map.put("un", 1);
        map.put("una", 1);
        map.put("veintiun", 21);
        map.put("veintiuna", 21);
        map.put("treinta y un", 31);
        map.put("treinta y una", 31);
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
            if (unit.startsWith("seman")) {
                return number.equals("1") ? "1 week" : number + " weeks";
            }
            return number.equals("1") ? "1 day" : number + " days";
        });
        durations = ALTERNATIVE_DURATION_PREFIX.matcher(durations).replaceAll(match ->
                parseNumberToken(match.group(1), match.group(2)) + (match.group(3) != null ? " to " : " or "));
        durations = UNIT_ALTERNATIVE_PREFIX.matcher(durations).replaceAll("$1 or ");
        durations = durations.replaceAll("(?iu)\\b(days?|weeks?|months?)\\s+y\\s+medi[oa]\\b", "$1 and a half");
        return durations.replaceAll("(?iu)\\bmedi[oa]\\s+d[ií]a\\b", "half a day")
                .replaceAll("(?iu)\\bmedi[oa]\\s+semana\\b", "half a week")
                .replaceAll("(?iu)\\bmedi[oa]\\s+mes\\b", "half a month");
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
        collapsed = PREFIX_SPACE_MONEY.matcher(collapsed)
                .replaceAll(match -> Matcher.quoteReplacement(match.group(1) + match.group(2).replaceAll("\\h", "")));
        collapsed = PREFIX_DOT_MONEY.matcher(collapsed)
                .replaceAll(match -> Matcher.quoteReplacement(match.group(1) + collapseDotGrouped(match.group(2))));
        if (BUDGET_CONTEXT_HINT.matcher(collapsed).find()
                || collapsed.strip().matches("\\d{1,3}(?:(?:\\h\\d{3})+|(?:\\.\\d{3})+(?:,\\d{1,2})?)(?:\\h*(?:por\\s+favor|porfa|gracias|please))?[.! ]*")) {
            collapsed = BUDGET_CONTEXT_SPACE_GROUPED.matcher(collapsed)
                    .replaceAll(match -> Matcher.quoteReplacement(match.group().replaceAll("\\h", "")));
            collapsed = BUDGET_CONTEXT_DOT_GROUPED.matcher(collapsed)
                    .replaceAll(match -> Matcher.quoteReplacement(collapseDotGrouped(match.group())));
        }
        return collapsed
                .replaceAll("(?iu)(?<![a-z])(?:us\\$|\\$us)\\h*", " usd ")
                .replaceAll("(?iu)(?<![a-z])mxn?\\$\\h*", " mxn ")
                .replaceAll("(?iu)\\bpesos?\\s+mexicanos?\\b", "mxn")
                .replaceAll("(?iu)\\beuros?\\b", "eur")
                .replaceAll("(?iu)\\bd[oó]lar(?:es)?(?:\\s+(?:estadounidenses?|americanos?|usa))?\\b", "usd")
                .replace("€", " eur ")
                .replaceAll("\\h+", " ")
                .strip();
    }

    private static String collapseDotGrouped(String token) {
        return token.replace(".", "").replace(',', '.');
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
        // Check NFC-lowercased turn so Spanish "o"/"ó" stays distinct from Vietnamese "ở".
        String nfcLower = Normalizer.normalize(originalTurn, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        if (!Pattern.compile("(?iu)(?<!\\p{L})(?:o|ó|u)(?!\\p{L})").matcher(nfcLower).find()) {
            return false;
        }
        return !(normalizedText.contains(" va ") || normalizedText.contains(" dung ") || normalizedText.contains(" xai "));
    }
}
