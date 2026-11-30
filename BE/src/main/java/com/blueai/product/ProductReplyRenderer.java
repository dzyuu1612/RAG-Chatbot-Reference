package com.blueai.product;

import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import java.math.BigDecimal;
import java.util.*;

/** Shared deterministic rendering with locale bundles; numeric facts never pass through a model. */
final class ProductReplyRenderer {
    private ProductReplyRenderer() { }
    private static String tr(String language, String key, Object... arguments) {
        String value = ProductLabels.label(language, key);
        for (int i = 0; i < arguments.length; i++) value = value.replace("{" + i + "}", String.valueOf(arguments[i]));
        return value;
    }
    static Optional<String> reply(ProductAdvisor.Grounding grounding, ReplyLanguagePolicy.State state) {
        String code = state == null ? "vi" : state.code().toLowerCase(Locale.ROOT);
        String language = code.startsWith("zh") ? "zh" : code.startsWith("en") ? "en" : code.startsWith("ko") ? "ko" : "vi";
        return switch (grounding.status()) {
            case NONE -> Optional.empty();
            case UNAVAILABLE -> Optional.of(tr(language, "reply.unavailable"));
            case STALE -> Optional.of(tr(language, "reply.stale"));
            case NEEDS_DETAILS -> Optional.of(details(language,grounding));
            case NO_MATCHES -> Optional.of(tr(language, "reply.noMatches"));
            case MATCHES -> Optional.of(matches(language, grounding.facts()) + (grounding.details().contains(ProductAdvisor.Detail.SUPPORT_FOLLOWUP)
                    ? "\n" + ProductLabels.label(language,"supportNext") : ""));
        };
    }
    private static String details(String language,ProductAdvisor.Grounding grounding) {
        Set<ProductAdvisor.Detail> details=grounding.details();
        List<String> prompts = new ArrayList<>();
        var trip=grounding.request();
        if(details.contains(ProductAdvisor.Detail.SELECTION))return tr(language, "reply.selection");
        if(trip.dates()!=null) {
            var dates=trip.dates();
            String start=dates.start().toString(),end=dates.end().toString();
            prompts.add(tr(language, "reply.dateRange", start, end, dates.elapsedDays(), dates.inclusiveDays()));
        }
        if(details.contains(ProductAdvisor.Detail.SHORTER_VALIDITY)) {
            int maximum=grounding.facts().stream().map(ProductFacts::validityDays).filter(Objects::nonNull).max(Integer::compareTo).orElseThrow();
            String countries=trip.countries().stream().map(code->ProductLabels.country(code,language)).sorted().collect(java.util.stream.Collectors.joining(", "));
            prompts.add(tr(language, "reply.shorter", countries, maximum, trip.days()));
            return String.join("\n",prompts);
        }
        if(details.contains(ProductAdvisor.Detail.DATE_RANGE) && !grounding.facts().isEmpty()) {
            prompts.add(tr(language, "reply.dateOptions", trip.days()));
            prompts.add(matches(language,grounding.facts()));
            return String.join("\n",prompts);
        }
        if(details.contains(ProductAdvisor.Detail.INVALID_DATES)) prompts.add(tr(language, "reply.invalidDates"));
        if(details.contains(ProductAdvisor.Detail.RETURN_DATE))prompts.add(tr(language, "reply.returnDate"));
        if(details.contains(ProductAdvisor.Detail.DEPARTURE_DATE))prompts.add(tr(language, "reply.departureDate"));
        if(details.contains(ProductAdvisor.Detail.DATA_REQUIREMENT))prompts.add(tr(language, "reply.dataRequirement"));
        if (details.contains(ProductAdvisor.Detail.COUNTRY)) prompts.add(tr(language, "reply.country"));
        if (details.contains(ProductAdvisor.Detail.CALENDAR_MONTH)) prompts.add(tr(language, "reply.month"));
        else if (details.contains(ProductAdvisor.Detail.DAYS) || details.contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS))
            prompts.add(tr(language, "reply.days"));
        if (details.contains(ProductAdvisor.Detail.BUDGET_CURRENCY)) prompts.add(tr(language, "reply.budget"));
        return String.join(" ", prompts);
    }
    private static String matches(String language, List<ProductFacts> facts) {
        StringBuilder text = new StringBuilder(tr(language, "reply.list"));
        for (ProductFacts fact : facts) {
            text.append("\n- ").append(fact.sku()).append(" — ").append(ProductLabels.name(fact,language));
            text.append("; ").append(tr(language, "reply.coverage"));
            text.append(fact.countryCodes().isEmpty() ? tr(language, "reply.unknownCoverage") : fact.countryCodes().stream().map(country -> ProductLabels.country(country,language)).collect(java.util.stream.Collectors.joining(", ")));
            text.append("; ").append(tr(language, "reply.validity"));
            text.append(fact.validityDays() == null ? tr(language, "reply.unknownValidity")
                    : fact.validityDays() + tr(language, "reply.daySuffix"));
            text.append("; ").append(tr(language, "reply.data"));
            ProductFacts.DataAllowance data = fact.data();
            if (data == null) text.append(tr(language, "reply.unknownData"));
            else {
                if (data.unlimited()) text.append(tr(language, "reply.unlimited"));
                else text.append(number(data.amount())).append(' ').append(data.unit());
                text.append(switch (data.period()) {
                    case TOTAL -> tr(language, "reply.total");
                    case DAILY -> tr(language, "reply.daily");
                    case UNKNOWN -> tr(language, "reply.unknownPeriod");
                });
            }
            text.append("; ").append(tr(language, "reply.price"));
            if (fact.sellingPrice() == null)
                text.append(tr(language, "reply.unknownPrice"));
            else if (fact.currencyCode() == null)
                text.append(number(fact.sellingPrice())).append(tr(language, "reply.unknownCurrency"));
            else text.append(ProductLabels.price(fact.sellingPrice(),fact.currencyCode(),language));
            if (fact.conditions() != null) {
                if (!fact.conditions().supportedNetworks().isEmpty())
                    text.append("; ").append(tr(language, "reply.network"))
                            .append(String.join("/",fact.conditions().supportedNetworks()));
                if (Boolean.FALSE.equals(fact.conditions().topUpSupported()))
                    text.append("; ").append(tr(language, "reply.noTopup"));
            }
        }
        boolean sandbox = facts.stream().anyMatch(fact -> "SANDBOX".equals(fact.provenance().environment()));
        if (sandbox) text.append('\n').append(tr(language, "reply.sandbox"));
        text.append('\n').append(tr(language, "reply.sync"));
        return text.toString();
    }
    private static String number(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }
}
