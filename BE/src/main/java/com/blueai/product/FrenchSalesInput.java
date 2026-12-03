package com.blueai.product;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Converts French quantity phrases to the units already understood by the catalogue filters. */
final class FrenchSalesInput {
    private static final List<String> SMALL_NUMBERS = List.of(
            "zero", "un", "deux", "trois", "quatre", "cinq", "six", "sept", "huit", "neuf",
            "dix", "onze", "douze", "treize", "quatorze", "quinze", "seize", "dix-sept", "dix-huit", "dix-neuf",
            "vingt", "vingt et un", "vingt-deux", "vingt-trois", "vingt-quatre", "vingt-cinq",
            "vingt-six", "vingt-sept", "vingt-huit", "vingt-neuf", "trente", "trente et un");
    private static final Pattern QUANTITY = Pattern.compile(
            "(?<![a-z0-9])(?:(\\d{1,4})|(" + String.join("|", SMALL_NUMBERS).replace("-", "[ -]")
                    + "|une))\\h*(jours?|semaines?|mois)\\b");
    private static final Pattern GROUPED_MONEY = Pattern.compile(
            "(?<![\\d.,])\\d{1,3}(?:\\h\\d{3})+(?:,\\d+)?(?=\\h*(?:€|eur\\b|euros?\\b|usd\\b|vnd\\b|gbp\\b|jpy\\b|krw\\b|cny\\b))");
    private static final Pattern FRENCH_MONEY = Pattern.compile(
            "€|\\beuros?\\b|\\bbudget\\s+(?:de|d['’])|\\b(?:moins de|au maximum|pas plus de)\\b"
                    + "|\\d{1,3}\\h\\d{3},\\d+\\h*(?:eur|vnd|usd|gbp|jpy|cny|krw)\\b");

    private FrenchSalesInput() { }

    static String durations(String text) {
        String durations = QUANTITY.matcher(text).replaceAll(match -> {
            String number = match.group(1);
            if (number == null) {
                String word = match.group(2).replace(' ', '-').replace("-et-", " et ");
                number = Integer.toString(word.equals("une") ? 1 : SMALL_NUMBERS.indexOf(word));
            }
            String unit = match.group(3);
            if (unit.equals("mois")) return number.equals("1") ? "1 month" : number + " months";
            return number + (unit.startsWith("jour") ? " days" : " weeks");
        });
        return durations.replaceAll("(\\d)\\s+ou\\s+(?=\\d+\\s+(?:days|weeks)\\b)", "$1 or ")
                .replaceAll("\\b(days|weeks) et demie?\\b", "$1 and a half");
    }

    static String money(String text) {
        var grouped = GROUPED_MONEY.matcher(text);
        return grouped.replaceAll(match -> Matcher.quoteReplacement(match.group().replaceAll("\\h", "")))
                .replaceAll("\\beuros?\\b", "eur").replace("€", " eur ");
    }

    static boolean decimalMoney(String text) {
        return FRENCH_MONEY.matcher(ProductCatalogService.normalize(text)).find();
    }
}
