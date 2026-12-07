package com.blueai.product.pipeline.tier2;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductDataRequirement;
import com.blueai.product.model.ProductFacts;
import com.blueai.auth.exception.ApiException;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Optional LLM-backed query slot extractor used as a validated fallback/enrichment layer.
 * Never returns unvalidated country codes, regions, currencies, or customer text in logs.
 */
@Component
public class ProductHybridExtractor {

    private static final Logger LOG = LoggerFactory.getLogger(ProductHybridExtractor.class);

    private static final int MAX_HISTORY_TURNS = 6;
    private static final int MAX_OUTPUT_TOKENS = 1024;
    private static final double MIN_CONFIDENCE = 0.70;
    private static final int MIN_DAYS = 1;
    private static final int MAX_DAYS = 3650;
    private static final int MIN_OPTION_INDEX = 1;
    private static final int MAX_OPTION_INDEX = 6;
    private static final int MAX_SKU_LENGTH = 160;
    private static final BigDecimal MB_PER_GB = BigDecimal.valueOf(1024);
    private static final BigDecimal MAX_DATA_MB = new BigDecimal("1000000000");

    private static final Set<String> ISO_COUNTRIES = Set.of(Locale.getISOCountries());
    private static final Set<String> VALID_CURRENCIES = Set.of("VND", "USD", "EUR", "CHF", "GBP", "CNY", "JPY", "KRW", "RUB", "THB", "TWD", "HKD", "MXN", "BRL", "INR", "LAK", "KHR", "SAR", "AED", "QAR", "KWD", "EGP", "MAD");
    private static final Set<String> VALID_NETWORKS = Set.of("4G", "5G");
    private static final Pattern VALID_SKU = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9 ._-]{0,159}$");
    private static final Map<String, String> CANONICAL_REGIONS = Map.of(
            "global", "Global",
            "asia", "Asia",
            "europe", "Europe",
            "north america", "North America",
            "south america", "South America",
            "africa", "Africa",
            "oceania", "Oceania"
    );

    private static final Pattern FENCE_OPEN = Pattern.compile("^```[a-zA-Z0-9_-]*\\s*");
    private static final Pattern FENCE_CLOSE = Pattern.compile("\\s*```$");

    private static final String SYSTEM_PROMPT = """
            Extract structured eSIM travel query slots from the user's message and context.
            Output ONLY a single valid JSON object with these exact fields (no prose, no markdown):
            {
              "intent": "SALES_ADVICE" | "AVAILABILITY" | "BROWSE" | "SUPPORT" | "ORDER_SELECTION" | "OTHER",
              "countries": ["JP", ...],
              "region": "Global" | "Asia" | "Europe" | "North America" | "South America" | "Africa" | "Oceania" | null,
              "bundle_name": string | null,
              "days": integer (1..3650) | null,
              "budget_amount": positive number | null,
              "budget_currency": "VND" | "USD" | "EUR" | "CHF" | "GBP" | "CNY" | "JPY" | "KRW" | "RUB" | "THB" | "TWD" | "HKD" | "MXN" | "BRL" | "INR" | "LAK" | "KHR" | "SAR" | "AED" | "QAR" | "KWD" | "EGP" | "MAD" | null,
              "data_gb": positive number | null,
              "data_period": "TOTAL" | "DAILY" | "UNLIMITED" | null,
              "networks": ["4G" | "5G"],
              "top_up_required": boolean | null,
              "selection_preference": "CHEAPEST" | "HIGHEST_DATA" | "HIGHEST_PRICE" | "CURRENT" | null,
              "option_index": integer (1..6) | null,
              "selected_sku": string | null,
              "confidence": number (0.0..1.0)
            }
            Rules:
            - Resolve cities/landmarks/colloquial destinations (e.g. Tokyo->JP, Seoul->KR, Sydney->AU, Singapore->SG) into ISO 3166-1 alpha-2 codes.
            - Resolve colloquial durations (e.g. "a week"->7, "2 weeks"->14, "half a month"->15) to integer days.
            - Use SUPPORT for installation, activation, QR code, troubleshooting, compatibility, eID, SIM lock, signal, or refund questions.
            - Use ORDER_SELECTION when the user is choosing, confirming, or asking to buy/order a specific plan (by option index or SKU), the current plan, the cheapest plan, the highest-data plan, or the highest-price/most expensive plan (never for installation/compatibility/payment/cancel/refund questions).
            - Use AVAILABILITY when asking if coverage/plans exist for a destination.
            - Use BROWSE for general catalog listing without strict trip constraints.
            - Use SALES_ADVICE for plan recommendations, pricing, duration, data, or buying inquiries.
            - Set selection_preference to "CHEAPEST" if selecting the cheapest option, "HIGHEST_DATA" if selecting the highest-data option, "HIGHEST_PRICE" if selecting the most expensive/highest-price option, "CURRENT" if confirming the currently discussed/single plan, otherwise null.
            - Set option_index to the 1-based index (1..6) when selecting an option from displayed_skus, otherwise null.
            - Set selected_sku to the exact SKU identifier when explicitly selecting a specific SKU from displayed_skus or the message, otherwise null.
            - Set budget_amount and budget_currency only when explicitly stated; if currency is unknown set budget_currency to null.
            - When data is unlimited, set data_period="UNLIMITED" and data_gb=null.
            """;

    private final RagCompletionClient completionClient;
    private final ObjectMapper mapper;
    private final boolean enabled;

    @Autowired
    public ProductHybridExtractor(RagCompletionClient completionClient,
                                  ObjectMapper mapper,
                                  @Value("${app.products.hybrid-extractor-enabled:false}") boolean enabled) {
        this.completionClient = completionClient;
        this.mapper = mapper;
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public enum Intent {
        SALES_ADVICE, AVAILABILITY, BROWSE, SUPPORT, ORDER_SELECTION, OTHER
    }

    public enum SelectionPreference {
        CHEAPEST, HIGHEST_DATA, HIGHEST_PRICE, CURRENT
    }

    public record ExtractedQuery(
            Intent intent,
            Set<String> countries,
            String region,
            String bundleQuery,
            Integer days,
            ProductCatalogService.Budget budget,
            ProductDataRequirement data,
            Set<String> networks,
            Boolean topUpRequired,
            double confidence,
            SelectionPreference selectionPreference,
            Integer optionIndex,
            String selectedSku
    ) {
        public ExtractedQuery(
                Intent intent,
                Set<String> countries,
                String region,
                String bundleQuery,
                Integer days,
                ProductCatalogService.Budget budget,
                ProductDataRequirement data,
                Set<String> networks,
                Boolean topUpRequired,
                double confidence
        ) {
            this(intent, countries, region, bundleQuery, days, budget, data, networks, topUpRequired, confidence, null, null, null);
        }

        public ExtractedQuery(
                Intent intent,
                Set<String> countries,
                String region,
                String bundleQuery,
                Integer days,
                ProductCatalogService.Budget budget,
                ProductDataRequirement data,
                Set<String> networks,
                Boolean topUpRequired,
                double confidence,
                SelectionPreference selectionPreference
        ) {
            this(intent, countries, region, bundleQuery, days, budget, data, networks, topUpRequired, confidence, selectionPreference, null, null);
        }

        public ExtractedQuery {
            countries = countries == null ? Set.of() : Collections.unmodifiableSet(new LinkedHashSet<>(countries));
            networks = networks == null ? Set.of() : Collections.unmodifiableSet(new LinkedHashSet<>(networks));
        }
    }

    public Optional<ExtractedQuery> extract(String question,
                                            List<LlmChatMessage> history,
                                            ProductConversationState state) {
        if (!enabled || question == null || question.isBlank() || completionClient == null || mapper == null) {
            return Optional.empty();
        }
        try {
            List<LlmChatMessage> messages = buildMessages(question, history, state);
            String rawResponse = completionClient.completeJson(messages, MAX_OUTPUT_TOKENS);
            return parseAndValidate(rawResponse);
        } catch (ApiException e) {
            int status = e.getStatus() == null ? 0 : e.getStatus().value();
            LOG.warn("Product hybrid extraction failed with API error code={} status={}", e.getCode(), status);
            return Optional.empty();
        } catch (JsonProcessingException e) {
            LOG.warn("Product hybrid extraction failed to parse JSON response: {}", e.getClass().getSimpleName());
            return Optional.empty();
        } catch (RuntimeException e) {
            LOG.warn("Product hybrid extraction failed unexpectedly: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private List<LlmChatMessage> buildMessages(String question,
                                               List<LlmChatMessage> history,
                                               ProductConversationState state) {
        StringBuilder userPrompt = new StringBuilder();
        appendStateHints(userPrompt, state);
        appendRecentHistory(userPrompt, history);
        userPrompt.append("Current question: ").append(question.trim());

        List<LlmChatMessage> messages = new ArrayList<>(2);
        messages.add(new LlmChatMessage("system", SYSTEM_PROMPT));
        messages.add(new LlmChatMessage("user", userPrompt.toString()));
        return messages;
    }

    private void appendStateHints(StringBuilder builder, ProductConversationState state) {
        if (state == null) {
            return;
        }
        boolean hasCountries = state.countries() != null && !state.countries().isEmpty();
        boolean hasDays = state.durations() != null && !state.durations().isEmpty();
        boolean hasSelectedSku = state.selectedSku() != null && !state.selectedSku().isBlank();
        boolean hasDisplayedSkus = state.displayedSkus() != null && !state.displayedSkus().isEmpty();
        if (!hasCountries && !hasDays && !hasSelectedSku && !hasDisplayedSkus) {
            return;
        }
        builder.append("Existing conversation state hints:");
        if (hasCountries) {
            builder.append(" countries=").append(state.countries());
        }
        if (hasDays) {
            builder.append(" days=").append(state.durations());
        }
        if (hasSelectedSku) {
            builder.append(" selected_sku=").append(state.selectedSku());
        }
        if (hasDisplayedSkus) {
            builder.append(" displayed_skus=").append(state.displayedSkus());
        }
        builder.append('\n');
    }

    private void appendRecentHistory(StringBuilder builder, List<LlmChatMessage> history) {
        if (history == null || history.isEmpty()) {
            return;
        }
        List<LlmChatMessage> nonBlank = history.stream()
                .filter(msg -> msg != null && msg.content() != null && !msg.content().isBlank())
                .toList();
        if (nonBlank.isEmpty()) {
            return;
        }
        int start = Math.max(0, nonBlank.size() - MAX_HISTORY_TURNS);
        builder.append("Recent conversation context:\n");
        for (int i = start; i < nonBlank.size(); i++) {
            LlmChatMessage turn = nonBlank.get(i);
            String role = turn.role() == null || turn.role().isBlank() ? "user" : turn.role().trim();
            builder.append(role).append(": ").append(turn.content().trim()).append('\n');
        }
    }

    private Optional<ExtractedQuery> parseAndValidate(String rawResponse) throws JsonProcessingException {
        String cleaned = stripCodeFences(rawResponse);
        if (cleaned.isEmpty()) {
            return Optional.empty();
        }
        JsonNode root = mapper.readTree(cleaned);
        if (root == null || !root.isObject()) {
            return Optional.empty();
        }

        Double confidence = parseConfidence(root.path("confidence"));
        if (confidence == null || confidence < MIN_CONFIDENCE) {
            return Optional.empty();
        }

        Intent intent = parseIntent(root.path("intent"));
        Set<String> countries = parseCountries(root.path("countries"));
        String region = parseRegion(root.path("region"));
        String bundleQuery = parseBundleName(root.path("bundle_name"));
        Integer days = parseDays(root.path("days"));
        ProductCatalogService.Budget budget = parseBudget(root.path("budget_amount"), root.path("budget_currency"));
        ProductDataRequirement data = parseData(root.path("data_gb"), root.path("data_period"));
        Set<String> networks = parseNetworks(root.path("networks"));
        Boolean topUpRequired = parseTopUpRequired(root.path("top_up_required"));
        SelectionPreference selectionPreference = parseSelectionPreference(root.path("selection_preference"));
        Integer optionIndex = parseOptionIndex(root.path("option_index"));
        String selectedSku = parseSelectedSku(root.path("selected_sku"));

        return Optional.of(new ExtractedQuery(
                intent,
                countries,
                region,
                bundleQuery,
                days,
                budget,
                data,
                networks,
                topUpRequired,
                confidence,
                selectionPreference,
                optionIndex,
                selectedSku
        ));
    }

    private String stripCodeFences(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("```")) {
            trimmed = FENCE_OPEN.matcher(trimmed).replaceFirst("");
            trimmed = FENCE_CLOSE.matcher(trimmed).replaceFirst("");
            trimmed = trimmed.trim();
        }
        return trimmed;
    }

    private Double parseConfidence(JsonNode node) {
        if (node == null || !node.isNumber()) {
            return null;
        }
        double value = node.asDouble();
        if (!Double.isFinite(value)) {
            return null;
        }
        return Math.min(1.0, value);
    }

    private Intent parseIntent(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return Intent.OTHER;
        }
        String raw = node.asText().trim().toUpperCase(Locale.ROOT);
        for (Intent candidate : Intent.values()) {
            if (candidate.name().equals(raw)) {
                return candidate;
            }
        }
        return Intent.OTHER;
    }

    private Set<String> parseCountries(JsonNode node) {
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

    private String parseRegion(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        String normalized = node.asText().trim().toLowerCase(Locale.ROOT);
        return CANONICAL_REGIONS.get(normalized);
    }

    private String parseBundleName(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        String trimmed = node.asText().trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private Integer parseDays(JsonNode node) {
        if (node == null || !node.isNumber()) {
            return null;
        }
        BigDecimal value = node.decimalValue();
        if (value.stripTrailingZeros().scale() > 0) {
            return null;
        }
        try {
            long days = value.longValueExact();
            if (days < MIN_DAYS || days > MAX_DAYS) {
                return null;
            }
            return (int) days;
        } catch (ArithmeticException ex) {
            return null;
        }
    }

    private ProductCatalogService.Budget parseBudget(JsonNode amountNode, JsonNode currencyNode) {
        if (amountNode == null || !amountNode.isNumber() || currencyNode == null || !currencyNode.isTextual()) {
            return null;
        }
        BigDecimal amount = amountNode.decimalValue();
        if (amount.signum() <= 0) {
            return null;
        }
        String currency = currencyNode.asText().trim().toUpperCase(Locale.ROOT);
        if (!VALID_CURRENCIES.contains(currency)) {
            return null;
        }
        return new ProductCatalogService.Budget(amount, currency);
    }

    private ProductDataRequirement parseData(JsonNode gbNode, JsonNode periodNode) {
        String periodText = (periodNode != null && periodNode.isTextual())
                ? periodNode.asText().trim().toUpperCase(Locale.ROOT)
                : null;
        if ("UNLIMITED".equals(periodText)) {
            return new ProductDataRequirement(
                    null,
                    ProductFacts.DataAllowance.Period.TOTAL,
                    true,
                    ProductDataRequirement.Relation.MINIMUM
            );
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

    private Set<String> parseNetworks(JsonNode node) {
        if (node == null || !node.isArray()) {
            return Set.of();
        }
        Set<String> result = new LinkedHashSet<>();
        for (JsonNode element : node) {
            if (element != null && element.isTextual()) {
                String network = element.asText().trim().toUpperCase(Locale.ROOT);
                if (VALID_NETWORKS.contains(network)) {
                    result.add(network);
                }
            }
        }
        return result;
    }

    private Boolean parseTopUpRequired(JsonNode node) {
        if (node == null || !node.isBoolean()) {
            return null;
        }
        return node.asBoolean();
    }

    private SelectionPreference parseSelectionPreference(JsonNode node) {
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

    private Integer parseOptionIndex(JsonNode node) {
        if (node == null || !node.isNumber()) {
            return null;
        }
        BigDecimal value = node.decimalValue();
        if (value.stripTrailingZeros().scale() > 0) {
            return null;
        }
        try {
            long index = value.longValueExact();
            if (index < MIN_OPTION_INDEX || index > MAX_OPTION_INDEX) {
                return null;
            }
            return (int) index;
        } catch (ArithmeticException ex) {
            return null;
        }
    }

    private String parseSelectedSku(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        String trimmed = node.asText().trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_SKU_LENGTH || !VALID_SKU.matcher(trimmed).matches()) {
            return null;
        }
        return trimmed;
    }
}
