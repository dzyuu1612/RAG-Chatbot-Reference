package com.blueai.product.locale;

import com.blueai.product.model.ProductFacts;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.util.*;

/** Localized presentation of verified facts. Supplier names are never translated by a chat model. */
public final class ProductLabels {
    private ProductLabels() { }
    public static Locale locale(String language) {
        if (language == null) return Locale.forLanguageTag("vi-VN");
        String lower = language.toLowerCase(Locale.ROOT);
        if (lower.startsWith("zh-tw") || lower.startsWith("zh-hk") || lower.startsWith("zh-hant")
                || lower.equals("zh_tw") || lower.equals("zh_hk")) {
            return Locale.TRADITIONAL_CHINESE;
        }
        return lower.startsWith("zh") ? Locale.SIMPLIFIED_CHINESE
                : lower.startsWith("en") ? Locale.US : lower.startsWith("ko") ? Locale.KOREAN
                : lower.startsWith("ja") ? Locale.JAPAN : lower.startsWith("fr") ? Locale.FRANCE
                : lower.startsWith("es") ? Locale.forLanguageTag("es-ES")
                : lower.startsWith("pt") ? Locale.forLanguageTag("pt-PT")
                : lower.startsWith("de") ? Locale.GERMANY
                : lower.startsWith("it") ? Locale.ITALY
                : lower.startsWith("th") ? Locale.forLanguageTag("th-TH")
                : lower.startsWith("hi") ? Locale.forLanguageTag("hi-IN-u-nu-latn")
                : lower.startsWith("lo") ? Locale.forLanguageTag("lo-LA")
                : lower.startsWith("km") ? Locale.forLanguageTag("km-KH")
                : lower.startsWith("ar") ? Locale.forLanguageTag("ar-SA-u-nu-latn")
                : lower.startsWith("ru") ? Locale.forLanguageTag("ru-RU") : Locale.forLanguageTag("vi-VN");
    }
    public static String label(String language, String key) {
        return ResourceBundle.getBundle("com.blueai.product.labels", locale(language),
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_DEFAULT)).getString(key);
    }
    public static String country(String code, String language) {
        return new Locale.Builder().setRegion(code).build().getDisplayCountry(locale(language));
    }
    public static String name(ProductFacts fact, String language) {
        String destination = fact.countryCodes().size() == 1 ? country(fact.countryCodes().iterator().next(),language)
                : label(language,fact.countryCodes().isEmpty() ? "travelEsim" : "multiCountry");
        boolean arabic = language != null && language.toLowerCase(Locale.ROOT).startsWith("ar");
        String validity = fact.validityDays() == null ? label(language,"validityUnknown")
                : arabic ? ArabicSalesInput.formatDays(fact.validityDays())
                : fact.validityDays() + " " + label(language,"days");
        return destination + " · " + data(fact.data(),language) + " · " + validity;
    }
    public static String data(ProductFacts.DataAllowance data, String language) {
        if (data == null) return label(language,"dataUnknown");
        String amount;
        if (data.unlimited()) amount = label(language,"unlimited");
        else {
            BigDecimal value = data.amount();
            String unit = data.unit();
            // Bluecom documents MB, with its 10240 MB = Total 10GB example.
            // Only exact integer GB equivalents are shortened; other amounts retain their source unit.
            if ("MB".equals(unit) && value.compareTo(BigDecimal.valueOf(1024)) >= 0
                    && value.remainder(BigDecimal.valueOf(1024)).signum() == 0) {
                value = value.divide(BigDecimal.valueOf(1024)); unit = "GB";
            }
            if (language.startsWith("fr")) {
                unit = Map.of("GB", "Go", "MB", "Mo", "TB", "To").getOrDefault(unit, unit);
                amount = value.stripTrailingZeros().toPlainString().replace('.', ',') + " " + unit;
            } else {
                amount = value.stripTrailingZeros().toPlainString() + " " + unit;
            }
        }
        return amount + label(language,switch (data.period()) {
            case TOTAL -> "total"; case DAILY -> "daily"; case UNKNOWN -> "periodUnknown";
        });
    }
    public static String price(BigDecimal amount, String currency, String language) {
        Locale targetLocale = locale(language);
        NumberFormat format = NumberFormat.getNumberInstance(targetLocale);
        if ("km".equals(targetLocale.getLanguage()) && format instanceof DecimalFormat decimalFormat) {
            // Pin Khmer grouping/decimal separators so JDK 21 (CLDR 42) and JDK 25+ (CLDR 46+)
            // produce consistent modern Cambodian formatting ("200,000 KHR", "12.5 USD").
            DecimalFormatSymbols symbols = decimalFormat.getDecimalFormatSymbols();
            symbols.setGroupingSeparator(',');
            symbols.setDecimalSeparator('.');
            decimalFormat.setDecimalFormatSymbols(symbols);
        }
        format.setMaximumFractionDigits(Math.max(0, amount.scale()));
        format.setMinimumFractionDigits(0);
        return format.format(amount) + " " + currency;
    }
}
