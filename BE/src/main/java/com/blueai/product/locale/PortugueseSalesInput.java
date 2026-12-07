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

/** Converts Portuguese (pt-PT / pt-BR) quantity, money, data, and language-masking phrases for catalogue filters. */
public final class PortugueseSalesInput {
    private static final Map<String, Integer> SMALL_NUMBERS = smallNumbers();
    private static final String SMALL_WORD_PATTERN = SMALL_NUMBERS.keySet().stream()
            .sorted(Comparator.comparingInt(String::length).reversed())
            .map(word -> word.replace("a", "[aáàâã]").replace("e", "[eéê]")
                    .replace("i", "[ií]").replace("o", "[oóôõ]").replace("u", "[uú]"))
            .collect(Collectors.joining("|"))
            .replace(" ", "[ -]+");

    private static final Pattern QUANTITY = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(?:(\\d{1,4})|(" + SMALL_WORD_PATTERN + "))\\h*(dias?|semanas?|m[eê]s(?:es)?)\\b");
    private static final Pattern ALTERNATIVE_DURATION_PREFIX = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(?:(\\d{1,4})|(" + SMALL_WORD_PATTERN + "))\\s+(?:ou|(a))\\s+(?=\\d+\\s+(?:days?|weeks?|months?)\\b)");
    private static final Pattern UNIT_ALTERNATIVE_PREFIX = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(\\d{1,4})\\s+(?:days?|weeks?|months?)\\s+ou\\s+(?=\\d+\\s+(?:days?|weeks?|months?)\\b)");

    private static final Pattern DATA_WORD_QUANTITY = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(" + SMALL_WORD_PATTERN + ")\\h*(?=gigas?\\b|megas?\\b|teras?\\b|gb\\b|mb\\b|tb\\b)");
    private static final Pattern DATA_UNITS = Pattern.compile(
            "(?iu)(?<=\\d)\\h*(gigas?|megas?|teras?)\\b");
    private static final Pattern DAILY_DATA = Pattern.compile(
            "(?iu)(?:\\b(?:por|ao|cada)\\s+dia|/\\s*dia|\\bdi[aá]ri[oa]s?)\\b");
    private static final Pattern UNLIMITED_DATA = Pattern.compile(
            "(?iu)(?:\\b(?:dados|internet)\\s+ilimitad[oa]s?|(?<!\\b(?:or[cç]amento|presupuesto|tempo|tiempo|dura[cç][aã]o|duraci[oó]n|pre[cç]o|precio)\\s{1,3})\\bilimitad[oa]s?(?!\\s+(?:or[cç]amento|presupuesto|tempo|tiempo|pre[cç]o|precio|d[ií]as?))|\\bsem\\s+limite(?:\\s+de\\s+(?:dados|internet|gigas?|megas?))?(?!\\s+de\\s+(?:or[cç]amento|pre[cç]o|dias?|tempo)))\\b");

    private static final String CURRENCY_SUFFIX = "(?i)(?:€|eur\\b|euros?\\b|brl\\b|reais\\b|real\\b|usd\\b|vnd\\b|gbp\\b|jpy\\b|krw\\b|cny\\b|mxn\\b|twd\\b|hkd\\b|rub\\b|thb\\b|dong\\b|d[oó]lar(?:es)?\\b|\\$)";
    private static final String CURRENCY_PREFIX = "(?i)(?:(?<![a-z0-9])(?:eur|brl|usd|vnd|gbp|jpy|krw|cny|mxn|twd|hkd|r\\$|us\\$|u\\$|\\$us)|[€$¥])";
    private static final String NON_MONEY_UNITS = "(?:go|mo|to|gb|mb|tb|gigas?|megas?|teras?|d[ií]as?|semanas?|m[eê]s(?:es)?|horas?|anos?|a[nñ]os?|pessoas?|personas?|planos?|pacotes?|op[cç][oõ]es|esims?|sims?|planes?|paquetes?|jours?|semaines?|mois|heures?|ans?|annees?|personnes?|forfaits?|days?|weeks?|months?|ngay|tuan|nguoi|people|persons?|дн|день|недел|месяц|гб|мб|тб|чел|люд|сим|пакет|\\p{IsThai})";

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
            "(?iu)\\b(?:or[cç]amento|menos\\s+de|no\\s+m[aá]ximo|como\\s+m[aá]ximo|m[aá]ximo|n[aã]o\\s+mais\\s+(?:de|que)|at[eé]|abaixo\\s+de|dentro\\s+de|budget|under|max|maximum|at\\s+most|no\\s+more\\s+than|up\\s+to|within|below|presupuesto|hasta)\\b|ngan sach|бюджет");

    private static final Pattern LANGUAGE_MENTIONS = Pattern.compile(
            "(?iu)(?<!\\p{L})(?:"
                    + "(?:em|no|do|para|idioma|l[ií]ngua|fal[ao](?:r|me)?(?:\\s+em)?|responde(?:r|me)?(?:\\s+em)?|responda(?:\\s*-?\\s*me)?(?:\\s+em)?|escrev(?:a|e|er)(?:\\s*-?\\s*me)?(?:\\s+em)?|explic(?:a|e|ar)(?:\\s*-?\\s*me)?(?:\\s+em)?|mud(?:a|e|ar)\\s+(?:para|a)|troc(?:a|e|ar)\\s+(?:para|a)|traduz(?:a|ir|e)?\\s+(?:para|em)|continu(?:a|e|ar)\\s+em|sou|somos)\\s+(?:portugu[eê]s(?:a|es|as)?|l[ií]ngua\\s+portuguesa)(?:\\s+(?:de\\s+portugal|do\\s+brasil|europeu|brasileiro))?"
                    + "|(?:l[ií]ngua\\s+portuguesa|idioma\\s+portugu[eê]s|portugu[eê]s(?:\\s+(?:de\\s+portugal|do\\s+brasil|europeu|brasileiro))?|sou\\s+brasileir[oa]s?|somos\\s+brasileir[oa]s?|sou\\s+portugu[eê]s(?:a)?|somos\\s+portugu[eê]s(?:es|as)?)"
                    + "|(?:en|au)\\s+portugais"
                    + "|(?:en|al)\\s+portugu[eé]s"
                    + "|(?:(?:in|to|speak|answer\\s+in|reply\\s+in)\\s+)?portuguese"
                    + "|ti[eế]ng\\s+b[oồ]\\s+[dđ][aà]o\\s+nha"
                    + ")(?!\\p{L})"
    );

    private PortugueseSalesInput() { }

    private static Map<String, Integer> smallNumbers() {
        Map<String, Integer> map = new LinkedHashMap<>();
        List<String> units = List.of(
                "zero", "um", "dois", "tres", "quatro", "cinco", "seis", "sete", "oito", "nove",
                "dez", "onze", "doze", "treze", "catorze", "quinze", "dezasseis", "dezassete", "dezoito", "dezanove"
        );
        for (int i = 0; i < units.size(); i++) {
            map.put(units.get(i), i);
        }
        map.put("uma", 1);
        map.put("duas", 2);
        map.put("quatorze", 14);
        map.put("dezesseis", 16);
        map.put("dezessete", 17);
        map.put("dezenove", 19);
        map.put("vinte", 20);
        for (int i = 1; i <= 9; i++) {
            map.put("vinte e " + units.get(i), 20 + i);
        }
        map.put("vinte e uma", 21);
        map.put("vinte e duas", 22);
        map.put("trinta", 30);
        map.put("trinta e um", 31);
        map.put("trinta e uma", 31);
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
        durations = durations.replaceAll("(?iu)\\b(days?|weeks?|months?)\\s+e\\s+mei[oa]\\b", "$1 and a half");
        return durations.replaceAll("(?iu)\\bmei[oa]\\s+dia\\b", "half a day")
                .replaceAll("(?iu)\\bmei[oa]\\s+semana\\b", "half a week")
                .replaceAll("(?iu)\\bmei[oa]\\s+m[eê]s\\b", "half a month");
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
                || collapsed.strip().matches("\\d{1,3}(?:(?:\\h\\d{3})+|(?:\\.\\d{3})+(?:,\\d{1,2})?)(?:\\h*(?:por\\s+favor|obrigad[oa]|please))?[.! ]*")) {
            collapsed = BUDGET_CONTEXT_SPACE_GROUPED.matcher(collapsed)
                    .replaceAll(match -> Matcher.quoteReplacement(match.group().replaceAll("\\h", "")));
            collapsed = BUDGET_CONTEXT_DOT_GROUPED.matcher(collapsed)
                    .replaceAll(match -> Matcher.quoteReplacement(collapseDotGrouped(match.group())));
        }
        collapsed = collapsed
                .replaceAll("(?iu)(?<![a-z])r\\$\\h*", " brl ")
                .replaceAll("(?iu)(?<![a-z])(?:us\\$|u\\$|\\$us)\\h*", " usd ")
                .replaceAll("(?iu)(?<=\\d)\\h*(?:reais|real)\\b", " brl")
                .replaceAll("(?iu)^(\\s*(?:(?:em|(?:a\\s+)?moeda(?:\\s+(?:e|é))?)\\s+)?)(?:reais|real)((?:\\s*(?:por\\s+favor|obrigad[oa]))?[.! ]*)$", "$1brl$2")
                .replaceAll("(?iu)\\beuros?\\b", "eur")
                .replaceAll("(?iu)\\bd[oó]lar(?:es)?(?:\\s+(?:americanos?|dos\\s+eua|estadunidenses?))?\\b", "usd")
                .replace("€", " eur ");
        return collapsed.replaceAll("\\h+", " ").strip();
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
        String nfcLower = Normalizer.normalize(originalTurn, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        if (!Pattern.compile("(?iu)(?<!\\p{L})ou(?!\\p{L})").matcher(nfcLower).find()) {
            return false;
        }
        String normalized = normalizedText == null ? "" : normalizedText;
        return !(normalized.contains(" va ") || normalized.contains(" dung ") || normalized.contains(" xai "));
    }
}
