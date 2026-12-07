package com.blueai.product.catalog;

import com.blueai.product.model.ProductFacts;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

/** Fail closed for explicit test records and contradictions; never guess corrected supplier facts. */
public final class ProductQuality {
    private ProductQuality() { }
    private static final Pattern DEMO = Pattern.compile("(?i)(?:^|[^a-z0-9])(?:demo|test|sample|draft|qa)(?:$|[^a-z0-9])|thu nghiem|du lieu mau|测试|測試|演示");
    private static final Pattern DAYS = Pattern.compile("(?<![\\d.])(\\d{1,4})\\s*(?:ngay\\b|days?\\b|天|日)");
    private static final Pattern AMOUNT = Pattern.compile("(?i)(?<![\\d.])(\\d+(?:\\.\\d+)?)\\s*(GB|MB)\\b");
    private static final Pattern DAILY_MARKER = Pattern.compile("/\\s*(?:ngay|day)|per day|moi ngay|每天|每日");
    private static final Pattern TOTAL_MARKER = Pattern.compile("total|\\btong\\b|总流量|總流量|총\\s*(?:데이터|용량)|合計");
    public static Set<String> issues(ProductFacts fact) {
        Set<String> issues = new LinkedHashSet<>();
        String name = ProductCatalogService.normalize(fact.name() == null ? "" : fact.name());
        if (DEMO.matcher(ProductCatalogService.normalize(fact.sku())+" "+name).find()) issues.add("TEST_RECORD");
        var days = DAYS.matcher(name);
        while (days.find()) if (fact.validityDays() != null && Integer.parseInt(days.group(1)) != fact.validityDays())
            issues.add("VALIDITY_CONFLICT");
        var data = fact.data();
        if (data != null) {
            boolean hasDaily = DAILY_MARKER.matcher(name).find();
            boolean hasTotal = TOTAL_MARKER.matcher(name).find();
            BigDecimal expectedTotal = !data.unlimited() && "MB".equals(data.unit())
                    && data.period() == ProductFacts.DataAllowance.Period.DAILY
                    && fact.validityDays() != null
                    ? data.amount().multiply(BigDecimal.valueOf(fact.validityDays()))
                    : null;
            List<BigDecimal> amounts = new ArrayList<>();
            var amount = AMOUNT.matcher(name);
            while (amount.find()) {
                BigDecimal value = new BigDecimal(amount.group(1));
                if (amount.group(2).equalsIgnoreCase("GB")) value = value.multiply(BigDecimal.valueOf(1024));
                amounts.add(value);
            }
            boolean dailyAndConsistentTotal = hasDaily && hasTotal && expectedTotal != null
                    && amounts.stream().anyMatch(v -> v.compareTo(data.amount()) == 0)
                    && amounts.stream().anyMatch(v -> v.compareTo(expectedTotal) == 0);
            if (name.contains("total") && data.period() == ProductFacts.DataAllowance.Period.DAILY && !dailyAndConsistentTotal)
                issues.add("DATA_PERIOD_CONFLICT");
            if (hasDaily && data.period() == ProductFacts.DataAllowance.Period.TOTAL)
                issues.add("DATA_PERIOD_CONFLICT");
            if (!data.unlimited() && "MB".equals(data.unit())) {
                for (BigDecimal value : amounts) {
                    boolean matchesDaily = value.compareTo(data.amount()) == 0;
                    boolean matchesVerifiedTotal = dailyAndConsistentTotal && value.compareTo(expectedTotal) == 0;
                    if (!matchesDaily && !matchesVerifiedTotal) issues.add("DATA_AMOUNT_CONFLICT");
                }
            }
        }
        return Collections.unmodifiableSet(issues);
    }
    public static boolean eligible(ProductFacts fact) { return issues(fact).isEmpty(); }
}
