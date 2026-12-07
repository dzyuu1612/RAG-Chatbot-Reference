package com.blueai.rag.chat.guard;

import com.blueai.product.model.ProductFacts;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Accepts a checkout reply only when its monetary amounts agree with the verified catalogue quote. */
public final class CheckoutQuoteText {
    private static final String CURRENCY = "(?:VND|USD|EUR|GBP|CNY|JPY|KRW|RUB|THB|TWD|HKD|MXN|BRL|CHF|INR|LAK|KHR|SAR|AED|QAR|KWD|EGP|MAD|NT\\$|HK\\$|R\\$|euros?|d[oó]lares?|dollars?|dollar[io]|reais|real|schweizer\\s+franken|franken|franchi(?:\\s+svizzeri)?|franco(?:\\s+svizzero)?|sfr\\.?|रुपये|रुपए|रुपया|ກີບ|រៀល|ريال\\h+سعودي|درهم\\h+إماراتي|درهم\\h+اماراتي|ريال\\h+قطري|دينار\\h+كويتي|جنيه\\h+مصري|درهم\\h+مغربي|ر\\.س|د\\.إ|ر\\.ق|د\\.ك|ج\\.م|د\\.م|[€$£¥₫₽฿₹₭៛])";
    public static final Pattern PRICE = Pattern.compile(
            "(?iu)(?<![A-Za-z0-9_.,])(?:(?<prefix>" + CURRENCY + ")\\h*)?"
                    + "(?<amount>(?:\\d{1,3}(?:\\h+\\d{3})+(?:[.,]\\d+)?|\\d+(?:[.,]\\d+)*))(?:\\h*(?<suffix>" + CURRENCY + "))?"
                    + "(?![A-Za-z0-9_])");

    private CheckoutQuoteText() { }

    public static boolean hasSku(String text, String sku) {
        return text != null && Pattern.compile("(?<![A-Za-z0-9_-])" + Pattern.quote(sku)
                + "(?![A-Za-z0-9_-])").matcher(text).find();
    }

    public static Optional<String> verified(String text, ProductFacts fact, String canonicalPrice) {
        if (text == null || fact.sellingPrice() == null || fact.currencyCode() == null || canonicalPrice == null) {
            return Optional.empty();
        }
        String currency = fact.currencyCode();
        if (!canonicalPrice.endsWith(currency)) return Optional.empty();
        var quotes = PRICE.matcher(text);
        StringBuilder customerText = new StringBuilder();
        boolean found = false;
        while (quotes.find()) {
            String prefix = quotes.group("prefix");
            String suffix = quotes.group("suffix");
            if (prefix == null && suffix == null) continue;
            BigDecimal amount = parseAmount(quotes.group("amount"));
            if (!currencyMatches(prefix, currency) || !currencyMatches(suffix, currency)
                    || amount == null || amount.compareTo(fact.sellingPrice()) != 0) {
                return Optional.empty();
            }
            found = true;
            quotes.appendReplacement(customerText, Matcher.quoteReplacement(canonicalPrice));
        }
        return found ? Optional.of(quotes.appendTail(customerText).toString()) : Optional.empty();
    }

    public static BigDecimal parseAmount(String raw) {
        String s = compact(raw);
        if (s.isEmpty()) return null;
        int lastDot = s.lastIndexOf('.');
        int lastComma = s.lastIndexOf(',');
        if (lastDot < 0 && lastComma < 0) {
            return new BigDecimal(s);
        }
        if (lastDot >= 0 && lastComma >= 0) {
            char decSep = lastDot > lastComma ? '.' : ',';
            char thouSep = decSep == '.' ? ',' : '.';
            int decIdx = Math.max(lastDot, lastComma);
            String intPart = s.substring(0, decIdx);
            String fracPart = s.substring(decIdx + 1);
            if (fracPart.isEmpty() || fracPart.indexOf(thouSep) >= 0) return null;
            if (intPart.indexOf(thouSep) >= 0 && !isGroupedThousands(intPart, thouSep)) return null;
            return new BigDecimal(intPart.replace(String.valueOf(thouSep), "") + "." + fracPart);
        }
        char sep = lastDot >= 0 ? '.' : ',';
        int firstIdx = s.indexOf(sep);
        int lastIdx = Math.max(lastDot, lastComma);
        if (firstIdx != lastIdx) {
            return isGroupedThousands(s, sep) ? new BigDecimal(s.replace(String.valueOf(sep), "")) : null;
        }
        String left = s.substring(0, lastIdx);
        String right = s.substring(lastIdx + 1);
        if (left.isEmpty() || right.isEmpty()) return null;
        if (right.length() == 3 && !"0".equals(left) && left.length() <= 3) {
            return new BigDecimal(left + right);
        }
        return new BigDecimal(left + "." + right);
    }

    private static boolean isGroupedThousands(String text, char sep) {
        if (sep == ',' && text.matches("[1-9]\\d?(?:,\\d{2})*,\\d{3}")) {
            return true;
        }
        String[] parts = text.split(Pattern.quote(String.valueOf(sep)), -1);
        if (parts.length < 2 || parts[0].isEmpty() || parts[0].length() > 3 || "0".equals(parts[0])) return false;
        for (int i = 1; i < parts.length; i++) {
            if (parts[i].length() != 3) return false;
        }
        return true;
    }

    private static String compact(String text) {
        return text.replaceAll("\\h", "");
    }

    public static boolean currencyMatches(String token, String currency) {
        if (token == null) return true;
        return switch (token.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ")) {
            case "€", "euro", "euros" -> "EUR".equals(currency);
            case "£" -> "GBP".equals(currency);
            case "₫" -> "VND".equals(currency);
            case "$" , "dolar", "dolares", "dólar", "dólares", "dollar", "dollars", "dollaro", "dollari" -> "USD".equals(currency);
            case "¥" -> "JPY".equals(currency) || "CNY".equals(currency);
            case "₽" -> "RUB".equals(currency);
            case "฿" -> "THB".equals(currency);
            case "nt$" -> "TWD".equals(currency);
            case "hk$" -> "HKD".equals(currency);
            case "r$", "real", "reais" -> "BRL".equals(currency);
            case "chf", "franken", "schweizer franken", "franchi", "franco", "franchi svizzeri", "franco svizzero", "sfr", "sfr." -> "CHF".equals(currency);
            case "₹", "रुपये", "रुपए", "रुपया" -> "INR".equals(currency);
            case "₭", "ກີບ" -> "LAK".equals(currency);
            case "៛", "រៀល" -> "KHR".equals(currency);
            case "ر.س", "ريال سعودي" -> "SAR".equals(currency);
            case "د.إ", "درهم إماراتي", "درهم اماراتي" -> "AED".equals(currency);
            case "ر.ق", "ريال قطري" -> "QAR".equals(currency);
            case "د.ك", "دينار كويتي" -> "KWD".equals(currency);
            case "ج.م", "جنيه مصري" -> "EGP".equals(currency);
            case "د.م", "درهم مغربي" -> "MAD".equals(currency);
            default -> token.toUpperCase(Locale.ROOT).equals(currency);
        };
    }
}
