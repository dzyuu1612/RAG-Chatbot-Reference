package com.blueai.product.pipeline.tier3;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductDataRequirement;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.product.pipeline.tier1.ProductCueFilter;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectReader;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Strict JSON parser and boundary validator for LLM tool-call plans produced by {@link ProductCatalogToolAgent}.
 */
final class CatalogToolPlanParser {

    static final double MIN_CONFIDENCE = 0.70;
    static final int MIN_DAYS = 1;
    static final int MAX_DAYS = 3650;
    static final int MAX_LIMIT = 6;
    static final int MAX_BUNDLE_QUERY_LEN = 64;
    static final int MAX_SKU_LEN = 160;
    static final BigDecimal MB_PER_GB = BigDecimal.valueOf(1024);
    static final BigDecimal MAX_DATA_MB = new BigDecimal("1000000000");

    static final Set<String> ISO_COUNTRIES = Set.of(Locale.getISOCountries());
    static final Set<String> VALID_CURRENCIES = Set.of(
            "VND", "USD", "EUR", "CHF", "GBP", "CNY", "JPY", "KRW", "RUB", "THB",
            "TWD", "HKD", "MXN", "BRL", "INR", "LAK", "KHR", "SAR", "AED", "QAR", "KWD", "EGP", "MAD"
    );
    static final Set<String> VALID_NETWORKS = Set.of("4G", "5G");
    static final Map<String, String> CANONICAL_REGIONS = Map.of(
            "global", "Global",
            "asia", "Asia",
            "europe", "Europe",
            "north america", "North America",
            "south america", "South America",
            "africa", "Africa",
            "oceania", "Oceania"
    );

    enum Action { KB_ONLY, INSPECT_DISPLAYED, SEARCH_CATALOG, SELECT_FOR_CHECKOUT }

    enum SelectionPreference { CHEAPEST, HIGHEST_DATA, HIGHEST_PRICE }

    record ToolPlan(
            Action action,
            boolean needsKbContext,
            Set<String> countries,
            String region,
            String bundleQuery,
            Integer minDays,
            ProductCatalogService.Budget maxBudget,
            ProductDataRequirement data,
            ProductSalesRequirements requirements,
            ProductCatalogService.SortOrder sortOrder,
            int limit,
            String selectedSku,
            Integer optionIndex,
            SelectionPreference preference
    ) { }

    private CatalogToolPlanParser() {
    }

    static ToolPlan parseAndValidate(ObjectReader strictJsonReader,
                                     String rawResponse,
                                     String question,
                                     ProductConversationState originalState) throws JsonProcessingException {
        String cleaned = stripCodeFences(rawResponse);
        if (cleaned.isEmpty()) {
            return null;
        }
        JsonNode root = strictJsonReader.readTree(cleaned);
        if (root == null || !root.isObject()) {
            return null;
        }
        Double confidence = parseConfidence(root.path("confidence"));
        if (confidence == null || confidence < MIN_CONFIDENCE) {
            return null;
        }
        Action action = parseAction(root.path("action"));
        if (action == null) {
            return null;
        }
        boolean needsKbContext = root.path("needs_kb_context").asBoolean(false);
        Set<String> countries = parseCountries(root.path("countries"));
        String region = countries.isEmpty() ? parseRegion(root.path("region")) : null;
        String bundleQuery = countries.isEmpty() ? parseText(root.path("bundle_query"), MAX_BUNDLE_QUERY_LEN) : null;
        Integer minDays = parseDays(root.path("min_days"));
        ProductCatalogService.Budget maxBudget = parseBudget(root.path("max_budget_amount"), root.path("max_budget_currency"));
        ProductDataRequirement data = parseData(root.path("data_gb"), root.path("data_period"));
        ProductSalesRequirements requirements = parseRequirements(
                root.path("networks"), root.path("top_up_required"), root.path("quantity"), question, originalState);
        ProductCatalogService.SortOrder sortOrder = parseSortOrder(root.path("sort_order"));
        int limit = parseLimit(root.path("limit"));
        String selectedSku = parseText(root.path("selected_sku"), MAX_SKU_LEN);
        Integer optionIndex = parseOptionIndex(root.path("option_index"));
        SelectionPreference preference = parsePreference(root.path("preference"));

        if (action == Action.SEARCH_CATALOG
                && !hasActiveProductContext(originalState)
                && minDays == null
                && maxBudget == null
                && data == null
                && selectedSku == null
                && optionIndex == null
                && preference == null
                && (requirements == null || (requirements.networks().isEmpty()
                        && requirements.topUpRequired() == null
                        && requirements.quantity() == null))
                && !CatalogToolPrompt.hasCatalogOrConnectivityCue(question)) {
            action = Action.KB_ONLY;
        }

        if (action == Action.SEARCH_CATALOG
                && !hasActiveProductContext(originalState)
                && !CatalogToolPrompt.hasExplicitConnectivityCue(question)) {
            boolean noDestinationOrScope = countries.isEmpty()
                    && region == null
                    && bundleQuery == null
                    && selectedSku == null;
            boolean wholeTripBudget = data == null
                    && preference == null
                    && optionIndex == null
                    && isWholeTripBudget(maxBudget, requirements);
            if (noDestinationOrScope || ProductCueFilter.hasTripPlanningCue(question) || wholeTripBudget) {
                action = Action.KB_ONLY;
            }
        }

        return new ToolPlan(action, needsKbContext, countries, region, bundleQuery, minDays,
                maxBudget, data, requirements, sortOrder, limit, selectedSku, optionIndex, preference);
    }

    private static boolean isWholeTripBudget(ProductCatalogService.Budget maxBudget,
                                             ProductSalesRequirements requirements) {
        if (maxBudget == null || maxBudget.amount() == null || maxBudget.currencyCode() == null) {
            return false;
        }
        if (requirements != null && (!requirements.networks().isEmpty()
                || requirements.topUpRequired() != null
                || (requirements.quantity() != null && requirements.quantity() > 1))) {
            return false;
        }
        BigDecimal amount = maxBudget.amount();
        return switch (maxBudget.currencyCode().toUpperCase(Locale.ROOT)) {
            case "VND" -> amount.compareTo(BigDecimal.valueOf(5_000_000L)) >= 0;
            case "USD", "EUR", "GBP", "CHF", "AUD", "SGD", "CAD" -> amount.compareTo(BigDecimal.valueOf(200L)) >= 0;
            case "JPY" -> amount.compareTo(BigDecimal.valueOf(30_000L)) >= 0;
            case "KRW" -> amount.compareTo(BigDecimal.valueOf(250_000L)) >= 0;
            case "THB" -> amount.compareTo(BigDecimal.valueOf(7_000L)) >= 0;
            default -> false;
        };
    }

    private static boolean hasActiveProductContext(ProductConversationState state) {
        if (state == null) {
            return false;
        }
        return (state.countries() != null && !state.countries().isEmpty())
                || (state.region() != null && !state.region().isBlank())
                || (state.bundleQuery() != null && !state.bundleQuery().isBlank())
                || (state.selectedSku() != null && !state.selectedSku().isBlank())
                || (state.displayedSkus() != null && !state.displayedSkus().isEmpty());
    }

    static String truncate(String value, int maxLen) {
        if (value == null) return null;
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }

    private static String stripCodeFences(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.strip();
        if (trimmed.startsWith("```json\n") || trimmed.startsWith("```json\r\n")
                || trimmed.startsWith("```\n") || trimmed.startsWith("```\r\n")) {
            trimmed = trimmed.substring(trimmed.indexOf('\n') + 1).strip();
            if (trimmed.endsWith("```")) {
                trimmed = trimmed.substring(0, trimmed.length() - 3).strip();
            }
        }
        return trimmed;
    }

    private static Double parseConfidence(JsonNode node) {
        if (node == null || !node.isNumber()) {
            return null;
        }
        double value = node.asDouble();
        return Double.isFinite(value) ? Math.min(1.0, value) : null;
    }

    private static Action parseAction(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        String raw = node.asText().trim().toUpperCase(Locale.ROOT);
        for (Action candidate : Action.values()) {
            if (candidate.name().equals(raw)) {
                return candidate;
            }
        }
        return null;
    }

    private static Set<String> parseCountries(JsonNode node) {
        if (node == null || !node.isArray()) {
            return Set.of();
        }
        Set<String> result = new LinkedHashSet<>();
        for (JsonNode element : node) {
            if (element != null && element.isTextual()) {
                String code = element.asText().trim().toUpperCase(Locale.ROOT);
                if (ISO_COUNTRIES.contains(code)) {
                    result.add(code);
                }
            }
        }
        return result;
    }

    private static String parseRegion(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        return CANONICAL_REGIONS.get(node.asText().trim().toLowerCase(Locale.ROOT));
    }

    private static String parseText(JsonNode node, int maxLen) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        String trimmed = node.asText().trim();
        return trimmed.isEmpty() ? null : truncate(trimmed, maxLen);
    }

    private static Integer parseDays(JsonNode node) {
        if (node == null || !node.isNumber()) {
            return null;
        }
        BigDecimal value = node.decimalValue();
        if (value.stripTrailingZeros().scale() > 0) {
            return null;
        }
        try {
            long days = value.longValueExact();
            return (days >= MIN_DAYS && days <= MAX_DAYS) ? (int) days : null;
        } catch (ArithmeticException ex) {
            return null;
        }
    }

    private static ProductCatalogService.Budget parseBudget(JsonNode amountNode, JsonNode currencyNode) {
        if (amountNode == null || !amountNode.isNumber() || currencyNode == null || !currencyNode.isTextual()) {
            return null;
        }
        BigDecimal amount = amountNode.decimalValue();
        if (amount.signum() <= 0 || amount.precision() > 30) {
            return null;
        }
        String currency = currencyNode.asText().trim().toUpperCase(Locale.ROOT);
        return VALID_CURRENCIES.contains(currency) ? new ProductCatalogService.Budget(amount, currency) : null;
    }

    private static ProductDataRequirement parseData(JsonNode gbNode, JsonNode periodNode) {
        String periodText = (periodNode != null && periodNode.isTextual())
                ? periodNode.asText().trim().toUpperCase(Locale.ROOT)
                : null;
        if ("UNLIMITED".equals(periodText)) {
            return new ProductDataRequirement(null, ProductFacts.DataAllowance.Period.TOTAL,
                    true, ProductDataRequirement.Relation.MINIMUM);
        }
        ProductFacts.DataAllowance.Period period;
        if (periodText == null || periodText.isEmpty() || "TOTAL".equals(periodText)) {
            period = ProductFacts.DataAllowance.Period.TOTAL;
        } else if ("DAILY".equals(periodText)) {
            period = ProductFacts.DataAllowance.Period.DAILY;
        } else {
            return null;
        }
        if (gbNode == null || !gbNode.isNumber()) {
            return null;
        }
        BigDecimal gb = gbNode.decimalValue();
        if (gb.signum() <= 0) {
            return null;
        }
        BigDecimal mb = gb.multiply(MB_PER_GB);
        if (mb.signum() <= 0 || mb.precision() > 30 || mb.compareTo(MAX_DATA_MB) > 0) {
            return null;
        }
        return new ProductDataRequirement(mb, period, false, ProductDataRequirement.Relation.MINIMUM);
    }

    private static ProductSalesRequirements parseRequirements(JsonNode networksNode,
                                                            JsonNode topUpNode,
                                                            JsonNode quantityNode,
                                                            String question,
                                                            ProductConversationState originalState) {
        ProductSalesRequirements base = originalState != null && originalState.requirements() != null
                ? originalState.requirements()
                : ProductSalesRequirements.empty();
        Set<String> networks = new LinkedHashSet<>(base.networks());
        if (networksNode != null && networksNode.isArray()) {
            for (JsonNode element : networksNode) {
                if (element != null && element.isTextual()) {
                    String net = element.asText().trim().toUpperCase(Locale.ROOT);
                    if (VALID_NETWORKS.contains(net)) {
                        networks.add(net);
                    }
                }
            }
        }
        Boolean topUp = (topUpNode != null && topUpNode.isBoolean())
                ? Boolean.valueOf(topUpNode.asBoolean())
                : base.topUpRequired();
        Integer deterministicQty = question == null || question.isBlank()
                ? null
                : ProductSalesRequirements.update(ProductSalesRequirements.empty(), question, false).quantity();
        Integer llmQty = parseQuantity(quantityNode);
        Integer quantity = deterministicQty != null
                ? deterministicQty
                : (llmQty != null ? llmQty : base.quantity());
        if (networks.isEmpty() && topUp == null && quantity == null && originalState == null) {
            return ProductSalesRequirements.empty();
        }
        return new ProductSalesRequirements(topUp, networks, quantity, base.groupBudget(),
                base.pending(), base.legs());
    }

    private static Integer parseQuantity(JsonNode node) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToInt()) {
            return null;
        }
        int val = node.intValue();
        return (val >= 1 && val <= 100) ? val : null;
    }

    private static ProductCatalogService.SortOrder parseSortOrder(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return ProductCatalogService.SortOrder.PRICE_ASC;
        }
        String raw = node.asText().trim().toUpperCase(Locale.ROOT);
        for (ProductCatalogService.SortOrder candidate : ProductCatalogService.SortOrder.values()) {
            if (candidate.name().equals(raw)) {
                return candidate;
            }
        }
        return ProductCatalogService.SortOrder.PRICE_ASC;
    }

    private static int parseLimit(JsonNode node) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToInt()) {
            return MAX_LIMIT;
        }
        return Math.max(1, Math.min(MAX_LIMIT, node.intValue()));
    }

    private static Integer parseOptionIndex(JsonNode node) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToInt()) {
            return null;
        }
        int val = node.intValue();
        return (val >= 1 && val <= MAX_LIMIT) ? val : null;
    }

    private static SelectionPreference parsePreference(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        String raw = node.asText().trim().toUpperCase(Locale.ROOT);
        for (SelectionPreference candidate : SelectionPreference.values()) {
            if (candidate.name().equals(raw)) {
                return candidate;
            }
        }
        return null;
    }
}
