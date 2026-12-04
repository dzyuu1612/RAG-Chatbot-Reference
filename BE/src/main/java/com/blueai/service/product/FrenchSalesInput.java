package com.blueai.service.product;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Converts French quantity phrases to the units already understood by the catalogue filters. */
public final class FrenchSalesInput {
    private static final List<String> SMALL_NUMBERS = List.of(
            "zero", "un", "deux", "trois", "quatre", "cinq", "six", "sept", "huit", "neuf",
            "dix", "onze", "douze", "treize", "quatorze", "quinze", "seize", "dix-sept", "dix-huit", "dix-neuf",
            "vingt", "vingt et un", "vingt-deux", "vingt-trois", "vingt-quatre", "vingt-cinq",
            "vingt-six", "vingt-sept", "vingt-huit", "vingt-neuf", "trente", "trente et un");
    private static final String SMALL_WORD_PATTERN = String.join("|", SMALL_NUMBERS).replace("-", "[ -]").replace(" ", "[ -]") + "|une";
    private static final Pattern QUANTITY = Pattern.compile(
            "(?<![a-z0-9])(?:(\\d{1,4})|(" + SMALL_WORD_PATTERN + "))\\h*(jours?|semaines?|mois)\\b");
    private static final Pattern ALTERNATIVE_DURATION_PREFIX = Pattern.compile(
            "(?<![a-z0-9])(?:(\\d{1,4})|(" + SMALL_WORD_PATTERN + "))\\s+ou\\s+(?=\\d+\\s+(?:days|weeks)\\b)");
    private static final String CURRENCY_SUFFIX = "(?:€|eur\\b|euros?\\b|usd\\b|vnd\\b|gbp\\b|jpy\\b|krw\\b|cny\\b|dong\\b|dollars?\\b|\\$)";
    private static final String CURRENCY_PREFIX = "(?:(?<![a-z0-9])(?:eur|usd|vnd|gbp|jpy|krw|cny)\\b|[€$¥])";
    private static final Pattern GROUPED_MONEY = Pattern.compile(
            "(?<![\\d.,])\\d{1,3}(?:\\h\\d{3})+(?:[.,]\\d+)?(?=\\h*" + CURRENCY_SUFFIX + ")");
    private static final Pattern PREFIX_GROUPED_MONEY = Pattern.compile(
            "(" + CURRENCY_PREFIX + "\\h*)(\\d{1,3}(?:\\h\\d{3})+(?:[.,]\\d+)?)(?![\\d.,])");
    private static final Pattern BUDGET_CONTEXT_GROUPED = Pattern.compile(
            "(?<![\\d.,])\\d{1,3}(?:\\h\\d{3})+(?:[.,]\\d+)?(?!\\h*(?:go|mo|to|gb|mb|tb|jours?|semaines?|mois|heures?|ans?|annees?|personnes?|esims?|sims?|forfaits?|days?|weeks?|months?|ngay|tuan|nguoi|people|persons?|дн|день|недел|месяц|гб|мб|тб|чел|люд|сим|пакет|\\p{IsThai}))(?![\\d.,])");
    private static final Pattern BUDGET_CONTEXT_HINT = Pattern.compile(
            "\\b(?:budget|moins de|au maximum|pas plus de|under|max|maximum|at most|no more than|up to|within|below)\\b|ngan sach|бюджет");

    private FrenchSalesInput() { }

    public static Integer number(String token) {
        if (token == null || token.isBlank()) return null;
        String word = token.strip().replace(' ', '-').replace("-et-", " et ");
        if ("une".equals(word)) return 1;
        int index = SMALL_NUMBERS.indexOf(word);
        return index >= 0 ? index : null;
    }

    public static String durations(String text) {
        String durations = QUANTITY.matcher(text).replaceAll(match -> {
            String number = parseNumberToken(match.group(1), match.group(2));
            String unit = match.group(3);
            if (unit.equals("mois")) return number.equals("1") ? "1 month" : number + " months";
            return number + (unit.startsWith("jour") ? " days" : " weeks");
        });
        durations = ALTERNATIVE_DURATION_PREFIX.matcher(durations).replaceAll(match ->
                parseNumberToken(match.group(1), match.group(2)) + " or ");
        return durations.replaceAll("\\b(days|weeks) et demie?\\b", "$1 and a half");
    }

    private static String parseNumberToken(String digits, String wordToken) {
        if (digits != null) return digits;
        String word = wordToken.replace(' ', '-').replace("-et-", " et ");
        return Integer.toString(word.equals("une") ? 1 : SMALL_NUMBERS.indexOf(word));
    }

    public static String money(String text) {
        String collapsed = GROUPED_MONEY.matcher(text)
                .replaceAll(match -> Matcher.quoteReplacement(match.group().replaceAll("\\h", "")));
        collapsed = PREFIX_GROUPED_MONEY.matcher(collapsed)
                .replaceAll(match -> Matcher.quoteReplacement(match.group(1) + match.group(2).replaceAll("\\h", "")));
        if (BUDGET_CONTEXT_HINT.matcher(collapsed).find()
                || collapsed.strip().matches("\\d{1,3}(?:\\h\\d{3})+(?:[.,]\\d+)?(?:\\h*(?:svp|s['’ ]?il vous plait|merci|please))?[.! ]*")) {
            collapsed = BUDGET_CONTEXT_GROUPED.matcher(collapsed)
                    .replaceAll(match -> Matcher.quoteReplacement(match.group().replaceAll("\\h", "")));
        }
        return collapsed.replaceAll("\\beuros?\\b", "eur").replace("€", " eur ");
    }
}
