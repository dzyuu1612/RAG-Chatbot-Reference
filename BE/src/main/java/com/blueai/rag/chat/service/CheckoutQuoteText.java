package com.blueai.rag.chat.service;

import com.blueai.product.ProductFacts;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Accepts a checkout reply only when its monetary amounts agree with the verified catalogue quote. */
final class CheckoutQuoteText {
    private static final String CURRENCY = "(?:VND|USD|EUR|GBP|CNY|JPY|KRW|[€$£¥₫])";
    private static final Pattern PRICE = Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{N}.,])(?:(?<prefix>" + CURRENCY + ")\\h*)?"
                    + "(?<amount>\\d+(?:[.,]\\d+|\\h+\\d+)*)(?:\\h*(?<suffix>" + CURRENCY + "))?"
                    + "(?![\\p{L}\\p{N}])");

    private CheckoutQuoteText() { }

    static boolean hasSku(String text, String sku) {
        return text != null && Pattern.compile("(?<![\\p{L}\\p{N}_-])" + Pattern.quote(sku)
                + "(?![\\p{L}\\p{N}_-])").matcher(text).find();
    }

    static Optional<String> verified(String text, ProductFacts fact, String canonicalPrice) {
        if (text == null || fact.sellingPrice() == null || fact.currencyCode() == null || canonicalPrice == null) {
            return Optional.empty();
        }
        String currency = fact.currencyCode();
        if (!canonicalPrice.endsWith(currency)) return Optional.empty();
        String canonicalNumber = compact(canonicalPrice.substring(0, canonicalPrice.length() - currency.length()));
        String rawNumber = fact.sellingPrice().stripTrailingZeros().toPlainString();
        var quotes = PRICE.matcher(text);
        StringBuilder customerText = new StringBuilder();
        boolean found = false;
        while (quotes.find()) {
            String prefix = quotes.group("prefix");
            String suffix = quotes.group("suffix");
            if (prefix == null && suffix == null) continue;
            String amount = compact(quotes.group("amount"));
            if (!currencyMatches(prefix, currency) || !currencyMatches(suffix, currency)
                    || !(amount.equals(canonicalNumber) || amount.equals(rawNumber))) {
                return Optional.empty();
            }
            found = true;
            quotes.appendReplacement(customerText, Matcher.quoteReplacement(canonicalPrice));
        }
        return found ? Optional.of(quotes.appendTail(customerText).toString()) : Optional.empty();
    }

    private static String compact(String text) {
        return text.replaceAll("\\h", "");
    }

    private static boolean currencyMatches(String token, String currency) {
        if (token == null) return true;
        return switch (token) {
            case "€" -> currency.equals("EUR");
            case "£" -> currency.equals("GBP");
            case "₫" -> currency.equals("VND");
            default -> token.toUpperCase(Locale.ROOT).equals(currency);
        };
    }
}
