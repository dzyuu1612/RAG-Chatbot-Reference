package com.blueai.product.pipeline.tier1;

import com.blueai.product.locale.ArabicSalesInput;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.locale.ProductLabels;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import java.math.BigDecimal;
import java.util.*;

/** Shared deterministic rendering with locale bundles; numeric facts never pass through a model. */
public final class ProductReplyRenderer {
    private ProductReplyRenderer() { }
    private static String tr(String language, String key, Object... arguments) {
        String value = ProductLabels.label(language, key);
        for (int i = 0; i < arguments.length; i++) value = value.replace("{" + i + "}", String.valueOf(arguments[i]));
        return value;
    }
    private static String language(ReplyLanguagePolicy.State state) {
        return state == null || state.code() == null ? "vi" : state.code().toLowerCase(Locale.ROOT);
    }
    public static Optional<String> reply(ProductAdvisor.Grounding grounding, ReplyLanguagePolicy.State state) {
        String language = language(state);
        return switch (grounding.status()) {
            case NONE -> Optional.empty();
            case UNAVAILABLE -> Optional.of(tr(language, "reply.unavailable"));
            case STALE -> Optional.of(tr(language, "reply.stale"));
            case NEEDS_DETAILS -> Optional.of(details(language,grounding));
            case NO_MATCHES -> Optional.of(tr(language, "reply.noMatches")+groupBudget(language,grounding));
            case MATCHES -> {
                if (grounding.isOrderSelection()) {
                    yield Optional.of(orderSelectionFallback(grounding, state));
                }
                yield Optional.of((grounding.details().contains(ProductAdvisor.Detail.COMPARISON)?tr(language,"reply.comparison")+"\n":"")
                        +(grounding.details().contains(ProductAdvisor.Detail.BROWSE)?tr(language,"reply.browse",grounding.continuation().flow().page()+1)+"\n":"")
                        +matches(language, grounding.facts())+groupBudget(language,grounding)+groupSummary(language,grounding)
                        +(grounding.details().contains(ProductAdvisor.Detail.BROWSE)?"\n"+tr(language,grounding.details().contains(ProductAdvisor.Detail.BROWSE_MORE)?"reply.browseMore":"reply.browseEnd"):"")
                        +(grounding.details().contains(ProductAdvisor.Detail.SUPPORT_FOLLOWUP)?"\n" + ProductLabels.label(language,"supportNext") : ""));
            }
        };
    }
    public static String orderSelectionFallback(ProductAdvisor.Grounding grounding, ReplyLanguagePolicy.State state) {
        String language = language(state);
        if (grounding == null || grounding.facts().isEmpty()) {
            return tr(language, "reply.selection");
        }
        ProductFacts fact = grounding.facts().getFirst();
        StringBuilder text = new StringBuilder(tr(language, "reply.orderSelected"));
        appendFactDetails(language, List.of(fact), text);
        text.append(groupBudget(language, grounding)).append(groupSummary(language, grounding));
        text.append('\n').append(tr(language, "reply.orderNextStep", fact.sku()));
        if (grounding.details().contains(ProductAdvisor.Detail.SUPPORT_FOLLOWUP)) {
            text.append('\n').append(ProductLabels.label(language, "supportNext"));
        }
        return text.toString();
    }
    public static Map<String, String> productVariables(ProductFacts fact, ReplyLanguagePolicy.State state) {
        if (fact == null) {
            return Map.of();
        }
        String language = language(state);
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("selected_sku", fact.sku() == null ? "" : fact.sku());
        vars.put("selected_plan_name", ProductLabels.name(fact, language));
        vars.put("selected_price", formatPrice(language, fact));
        vars.put("selected_days", fact.validityDays() == null
                ? tr(language, "reply.unknownValidity")
                : formatValidityDays(language, fact.validityDays()));
        vars.put("selected_data", ProductLabels.data(fact.data(), language));
        vars.put("selected_coverage", formatCoverage(language, fact));
        boolean sandbox = fact.provenance() != null && "SANDBOX".equals(fact.provenance().environment());
        vars.put("selected_sandbox_note", sandbox ? tr(language, "reply.sandbox") : "");
        return Collections.unmodifiableMap(vars);
    }
    private static String details(String language,ProductAdvisor.Grounding grounding) {
        Set<ProductAdvisor.Detail> details=grounding.details();
        List<String> prompts = new ArrayList<>();
        var trip=grounding.request();
        if(details.contains(ProductAdvisor.Detail.TRANSACTION))return tr(language,"reply.transaction");
        if(details.contains(ProductAdvisor.Detail.CONFIRM_COUNTRY)) {
            String code=grounding.continuation().flow().candidateCountry();
            return tr(language,"reply.confirmCountry",ProductLabels.country(code,language));
        }
        if(details.contains(ProductAdvisor.Detail.BROWSE_END))return tr(language,"reply.browseEnd");
        if(details.contains(ProductAdvisor.Detail.COMPARISON))return tr(language,"reply.comparisonSelect");
        if(details.contains(ProductAdvisor.Detail.DESTINATION_CHANGE))return tr(language,"reply.destinationChange");
        if(details.contains(ProductAdvisor.Detail.ITINERARY)) {
            var requirements=grounding.continuation()==null?null:grounding.continuation().requirements();
            int total=requirements==null?0:requirements.legs().stream().mapToInt(ProductSalesRequirements.TravelLeg::days).sum();
            return tr(language,"reply.itinerary",total);
        }
        if(details.contains(ProductAdvisor.Detail.ALTERNATIVES))return tr(language,"reply.alternatives");
        if(details.contains(ProductAdvisor.Detail.TOPUP_UNCONFIRMED))return tr(language,"reply.topUpUnconfirmed");
        if(details.contains(ProductAdvisor.Detail.CAPABILITIES)) {
            String reply=tr(language,"reply.capabilities");
            return details.contains(ProductAdvisor.Detail.BUDGET_CURRENCY)?reply+" "+tr(language,"reply.budget"):reply;
        }
        if(details.contains(ProductAdvisor.Detail.QUANTITY))return tr(language,"reply.quantity");
        if(details.contains(ProductAdvisor.Detail.BUDGET_SCOPE))return tr(language,"reply.budgetScope");
        if(details.contains(ProductAdvisor.Detail.SELECTION))return tr(language, "reply.selection");
        if(details.contains(ProductAdvisor.Detail.COUNTRY))return tr(language,"reply.country");
        if(details.contains(ProductAdvisor.Detail.COUNTRY_AVAILABLE))return tr(language,"reply.countryAvailable",trip.countries().stream().map(code->ProductLabels.country(code,language)).sorted().collect(java.util.stream.Collectors.joining(", ")));
        if(trip.dates()!=null) {
            var dates=trip.dates();
            String start=dates.start().toString(),end=dates.end().toString();
            prompts.add(tr(language, "reply.dateRange", start, end, dates.elapsedDays(), dates.inclusiveDays()));
        }
        if(details.contains(ProductAdvisor.Detail.SHORTER_VALIDITY)) {
            int maximum=grounding.facts().stream().map(ProductFacts::validityDays).filter(Objects::nonNull).max(Integer::compareTo).orElseThrow();
            String countries=trip.countries().stream().map(code->ProductLabels.country(code,language)).sorted().collect(java.util.stream.Collectors.joining(", "));
            prompts.add(tr(language, "reply.shorter", countries, maximum, trip.days()));
            return String.join("\n",prompts)+groupBudget(language,grounding);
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
        if (details.contains(ProductAdvisor.Detail.CALENDAR_MONTH)) prompts.add(tr(language, "reply.month"));
        else if (details.contains(ProductAdvisor.Detail.DAYS) || details.contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS))
            prompts.add(tr(language, "reply.days"));
        if (details.contains(ProductAdvisor.Detail.BUDGET_CURRENCY)) prompts.add(tr(language, "reply.budget"));
        return String.join(" ", prompts);
    }
    private static String matches(String language, List<ProductFacts> facts) {
        String header = tr(language, "reply.list", facts.size());
        if (facts.size() == 1 && language.startsWith("en")) {
            header = header.replace("(1 options)", "(1 option)");
        }
        StringBuilder text = new StringBuilder(header);
        appendFactDetails(language, facts, text);
        return text.toString();
    }
    private static void appendFactDetails(String language, List<ProductFacts> facts, StringBuilder text) {
        for (ProductFacts fact : facts) {
            text.append("\n- ").append(fact.sku()).append(" — ").append(ProductLabels.name(fact,language));
            text.append("; ").append(tr(language, "reply.coverage")).append(formatCoverage(language, fact));
            text.append("; ").append(tr(language, "reply.validity"));
            text.append(fact.validityDays() == null ? tr(language, "reply.unknownValidity")
                    : formatValidityDays(language, fact.validityDays()));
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
            text.append("; ").append(tr(language, "reply.price")).append(formatPrice(language, fact));
            if (fact.conditions() != null) {
                if (!fact.conditions().supportedNetworks().isEmpty())
                    text.append("; ").append(tr(language, "reply.network"))
                            .append(String.join("/",fact.conditions().supportedNetworks()));
                if (Boolean.FALSE.equals(fact.conditions().topUpSupported()))
                    text.append("; ").append(tr(language, "reply.noTopup"));
            }
        }
        boolean sandbox = facts.stream().anyMatch(fact -> fact.provenance() != null && "SANDBOX".equals(fact.provenance().environment()));
        if (sandbox) text.append('\n').append(tr(language, "reply.sandbox"));
        text.append('\n').append(tr(language, "reply.sync"));
    }
    private static String formatValidityDays(String language, int days) {
        return language.startsWith("ar") ? ArabicSalesInput.formatDays(days) : days + tr(language, "reply.daySuffix");
    }
    private static String formatCoverage(String language, ProductFacts fact) {
        return fact.countryCodes().isEmpty()
                ? tr(language, "reply.unknownCoverage")
                : fact.countryCodes().stream().map(country -> ProductLabels.country(country, language)).collect(java.util.stream.Collectors.joining(", "));
    }
    private static String formatPrice(String language, ProductFacts fact) {
        if (fact.sellingPrice() == null) return tr(language, "reply.unknownPrice");
        if (fact.currencyCode() == null) return number(fact.sellingPrice()) + tr(language, "reply.unknownCurrency");
        return ProductLabels.price(fact.sellingPrice(), fact.currencyCode(), language);
    }
    private static String number(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }
    private static String groupSummary(String language,ProductAdvisor.Grounding grounding) {
        var state=grounding.continuation();var requirements=state==null?null:state.requirements();
        if(requirements==null||requirements.quantity()==null||requirements.quantity()<2)return "";
        StringBuilder text=new StringBuilder("\n").append(tr(language,"reply.groupPrices",requirements.quantity()));
        for(var fact:grounding.facts())if(fact.sellingPrice()!=null&&fact.currencyCode()!=null)
            text.append("\n").append(fact.sku()).append(": ").append(ProductLabels.price(fact.sellingPrice().multiply(BigDecimal.valueOf(requirements.quantity())),fact.currencyCode(),language));
        return text.toString();
    }
    private static String groupBudget(String language,ProductAdvisor.Grounding grounding) {
        var state=grounding.continuation();var requirements=state==null?null:state.requirements();
        if(requirements==null||!requirements.groupBudget()||requirements.quantity()==null||state.budgetAmount()==null||state.budgetCurrency()==null||state.budgetPending())return "";
        return "\n"+tr(language,"reply.groupBudget",requirements.quantity(),ProductLabels.price(new BigDecimal(state.budgetAmount()),state.budgetCurrency(),language));
    }
}
