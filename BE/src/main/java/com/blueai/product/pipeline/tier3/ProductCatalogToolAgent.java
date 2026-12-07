package com.blueai.product.pipeline.tier3;

import com.blueai.auth.exception.ApiException;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.catalog.ProductQuality;
import com.blueai.product.locale.ProductLabels;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.model.ProductSalesFlow;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.pipeline.tier1.ProductSelection;
import com.blueai.product.pipeline.tier3.CatalogToolPlanParser.Action;
import com.blueai.product.pipeline.tier3.CatalogToolPlanParser.SelectionPreference;
import com.blueai.product.pipeline.tier3.CatalogToolPlanParser.ToolPlan;
import com.blueai.rag.chat.dto.RagSourceResponse;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

/**
 * Tier 3 bounded LLM tool-calling agent for product catalog lookup, displayed-option inspection,
 * and checkout selection when Tier 1/Tier 2 do not deterministically resolve the customer's turn.
 * Prompt construction lives in {@link CatalogToolPrompt} and JSON validation in {@link CatalogToolPlanParser}.
 */
@Service
public class ProductCatalogToolAgent {

    private static final Logger LOG = LoggerFactory.getLogger(ProductCatalogToolAgent.class);
    private static final int MAX_OUTPUT_TOKENS = 1024;

    public enum Outcome { PASS_TO_KB, ORDER_SELECTION, CATALOG_CONSULTATION, DETERMINISTIC }

    public record Resolution(Outcome outcome, ProductAdvisor.Grounding grounding, boolean needsKbContext, String toolSummary) {
        public static Resolution passToKb() {
            return new Resolution(Outcome.PASS_TO_KB, null, false, null);
        }

        public static Resolution orderSelection(ProductAdvisor.Grounding grounding) {
            return new Resolution(Outcome.ORDER_SELECTION, grounding, false, null);
        }

        public static Resolution catalogConsultation(ProductAdvisor.Grounding grounding, boolean needsKbContext) {
            return new Resolution(Outcome.CATALOG_CONSULTATION, grounding, needsKbContext, null);
        }

        public static Resolution deterministic(ProductAdvisor.Grounding grounding) {
            return new Resolution(Outcome.DETERMINISTIC, grounding, false, null);
        }
    }

    private final ProductCatalogService catalog;
    private final RagCompletionClient completionClient;
    private final ObjectMapper mapper;
    private final ObjectReader strictJsonReader;

    @Autowired
    public ProductCatalogToolAgent(ProductCatalogService catalog, RagCompletionClient completionClient, ObjectMapper mapper) {
        this.catalog = catalog;
        this.completionClient = completionClient;
        this.mapper = mapper;
        this.strictJsonReader = mapper == null ? null : mapper.reader()
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
    }

    public static String sandboxNotice(ReplyLanguagePolicy.State language) {
        String code = language == null || language.code() == null
                ? "vi"
                : language.code().toLowerCase(Locale.ROOT);
        return ProductLabels.label(code, "reply.sandbox");
    }

    public Resolution resolve(String question, List<LlmChatMessage> history, boolean publicAccess,
                              ProductConversationState originalState) {
        if (!catalog.llmCatalogFallbackEnabled() || !catalog.integrationConfigured()
                || (publicAccess && !catalog.publicAdviceEnabled())) {
            return Resolution.passToKb();
        }
        if (question == null || question.isBlank() || completionClient == null || strictJsonReader == null) {
            return Resolution.passToKb();
        }
        String trimmed = question.trim();
        if (CatalogToolPrompt.isLanguageOnlySwitch(trimmed) || CatalogToolPrompt.isTrivialGreeting(trimmed)) {
            return Resolution.passToKb();
        }

        ToolPlan plan;
        try {
            List<LlmChatMessage> messages = CatalogToolPrompt.buildMessages(trimmed, history, originalState);
            String rawResponse = completionClient.completeJson(messages, MAX_OUTPUT_TOKENS);
            plan = CatalogToolPlanParser.parseAndValidate(strictJsonReader, rawResponse, trimmed, originalState);
        } catch (ApiException error) {
            if (error.getStatus() == HttpStatus.TOO_MANY_REQUESTS
                    || (error.getCode() != null && error.getCode().startsWith("AI_"))) {
                throw error;
            }
            LOG.warn("ProductCatalogToolAgent API error code={} status={}",
                    error.getCode(), error.getStatus() == null ? 0 : error.getStatus().value());
            return Resolution.passToKb();
        } catch (JsonProcessingException error) {
            LOG.warn("ProductCatalogToolAgent JSON parse error: {}", error.getClass().getSimpleName());
            return Resolution.passToKb();
        } catch (RuntimeException error) {
            LOG.warn("ProductCatalogToolAgent unexpected error: {}", error.getClass().getSimpleName());
            return Resolution.passToKb();
        }

        if (plan == null || plan.action() == Action.KB_ONLY) {
            return Resolution.passToKb();
        }

        try {
            return switch (plan.action()) {
                case INSPECT_DISPLAYED -> executeInspectDisplayed(plan, originalState);
                case SEARCH_CATALOG -> executeSearchCatalog(plan, originalState);
                case SELECT_FOR_CHECKOUT -> executeSelectForCheckout(plan, originalState);
                case KB_ONLY -> Resolution.passToKb();
            };
        } catch (ApiException error) {
            if (error.getStatus() == HttpStatus.TOO_MANY_REQUESTS
                    || (error.getCode() != null && error.getCode().startsWith("AI_"))) {
                throw error;
            }
            LOG.warn("ProductCatalogToolAgent catalog lookup failed code={} status={}",
                    error.getCode(), error.getStatus() == null ? 0 : error.getStatus().value());
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.UNAVAILABLE, originalState));
        } catch (DataAccessException error) {
            LOG.warn("ProductCatalogToolAgent database lookup error: {}", error.getClass().getSimpleName());
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.UNAVAILABLE, originalState));
        }
    }

    private Resolution executeInspectDisplayed(ToolPlan plan, ProductConversationState originalState) {
        List<String> targetSkus = new ArrayList<>();
        if (originalState != null && !originalState.displayedSkus().isEmpty()) {
            targetSkus.addAll(originalState.displayedSkus());
        } else if (plan.selectedSku() != null) {
            targetSkus.add(plan.selectedSku());
        }
        if (targetSkus.isEmpty()) {
            return Resolution.passToKb();
        }
        List<String> boundedSkus = targetSkus.stream().limit(CatalogToolPlanParser.MAX_LIMIT).toList();
        ProductCatalogService.AdviceSnapshot snapshot = catalog.snapshotBySkus(boundedSkus);
        Resolution unavailable = checkAvailability(snapshot, originalState);
        if (unavailable != null) {
            return unavailable;
        }
        List<ProductFacts> facts = eligibleFacts(snapshot);
        if (facts.isEmpty()) {
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.NO_MATCHES, originalState));
        }
        ProductConversationState nextState = buildContinuationState(
                originalState, null, facts, null, null, null, null, null, plan.maxBudget());
        ProductAdvisor.Grounding grounding = factsGrounding(
                ProductAdvisor.Status.MATCHES, facts, Set.of(), requestInfo(nextState), nextState);
        return new Resolution(Outcome.CATALOG_CONSULTATION, grounding, plan.needsKbContext(),
                "INSPECT_DISPLAYED:" + facts.size());
    }

    private Resolution executeSearchCatalog(ToolPlan plan, ProductConversationState originalState) {
        ProductCatalogService.AdviceSnapshot snapshot = catalog.searchForLlmTool(
                plan.countries(), plan.region(), plan.bundleQuery(), plan.minDays(),
                plan.maxBudget(), plan.data(), plan.requirements(), plan.sortOrder(), plan.limit());
        Resolution unavailable = checkAvailability(snapshot, originalState);
        if (unavailable != null) {
            return unavailable;
        }
        List<ProductFacts> facts = eligibleFacts(snapshot);
        if (facts.isEmpty()) {
            ProductConversationState nextState = buildContinuationState(
                    originalState, null, List.of(), plan.countries(), plan.minDays(),
                    plan.region(), plan.bundleQuery(), plan.requirements(), plan.maxBudget());
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.NO_MATCHES, nextState));
        }
        ProductConversationState nextState = buildContinuationState(
                originalState, null, facts, plan.countries(), plan.minDays(),
                plan.region(), plan.bundleQuery(), plan.requirements(), plan.maxBudget());
        ProductAdvisor.Grounding grounding = factsGrounding(
                ProductAdvisor.Status.MATCHES, facts, Set.of(), requestInfo(nextState), nextState);
        return new Resolution(Outcome.CATALOG_CONSULTATION, grounding, plan.needsKbContext(),
                "SEARCH_CATALOG:" + facts.size());
    }

    private Resolution executeSelectForCheckout(ToolPlan plan, ProductConversationState originalState) {
        List<String> previousDisplayed = originalState == null ? List.of() : originalState.displayedSkus();
        if (!previousDisplayed.isEmpty()) {
            return selectFromDisplayed(plan, originalState, previousDisplayed);
        }
        if (plan.selectedSku() != null) {
            ProductCatalogService.AdviceSnapshot snapshot = catalog.snapshotBySkus(List.of(plan.selectedSku()));
            Resolution unavailable = checkAvailability(snapshot, originalState);
            if (unavailable != null) {
                return unavailable;
            }
            List<ProductFacts> facts = eligibleFacts(snapshot);
            if (facts.size() == 1) {
                return buildOrderSelectionResolution(facts.getFirst(), facts, originalState, plan);
            }
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.NO_MATCHES, originalState));
        }

        ProductCatalogService.SortOrder searchSort = plan.preference() == null
                ? plan.sortOrder()
                : switch (plan.preference()) {
                    case CHEAPEST -> ProductCatalogService.SortOrder.PRICE_ASC;
                    case HIGHEST_PRICE -> ProductCatalogService.SortOrder.PRICE_DESC;
                    case HIGHEST_DATA -> ProductCatalogService.SortOrder.DATA_DESC;
                };
        ProductCatalogService.AdviceSnapshot snapshot = catalog.searchForLlmTool(
                plan.countries(), plan.region(), plan.bundleQuery(), plan.minDays(),
                plan.maxBudget(), plan.data(), plan.requirements(), searchSort, CatalogToolPlanParser.MAX_LIMIT);
        Resolution unavailable = checkAvailability(snapshot, originalState);
        if (unavailable != null) {
            return unavailable;
        }
        List<ProductFacts> facts = eligibleFacts(snapshot);
        if (facts.isEmpty()) {
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.NO_MATCHES, originalState));
        }
        Optional<ProductFacts> winner = resolveWinnerFromFacts(facts, plan.preference(), null, null);
        if (winner.isPresent()) {
            return buildOrderSelectionResolution(winner.get(), facts, originalState, plan);
        }
        return refreshedConsultation(facts, originalState, plan);
    }

    private Resolution selectFromDisplayed(ToolPlan plan, ProductConversationState originalState,
                                           List<String> previousDisplayed) {
        List<String> boundedDisplayed = previousDisplayed.stream().limit(CatalogToolPlanParser.MAX_LIMIT).toList();
        ProductCatalogService.AdviceSnapshot snapshot = catalog.snapshotBySkus(boundedDisplayed);
        Resolution unavailable = checkAvailability(snapshot, originalState);
        if (unavailable != null) {
            return unavailable;
        }
        List<ProductFacts> displayedFacts = eligibleFacts(snapshot);

        // If user explicitly named a SKU not in displayed options, look it up directly.
        if (plan.selectedSku() != null
                && displayedFacts.stream().noneMatch(f -> f.sku().equalsIgnoreCase(plan.selectedSku()))) {
            ProductCatalogService.AdviceSnapshot directSnapshot = catalog.snapshotBySkus(List.of(plan.selectedSku()));
            Resolution directUnavailable = checkAvailability(directSnapshot, originalState);
            if (directUnavailable != null) {
                return directUnavailable;
            }
            List<ProductFacts> directFacts = eligibleFacts(directSnapshot);
            if (directFacts.size() == 1) {
                return buildOrderSelectionResolution(directFacts.getFirst(), directFacts, originalState, plan);
            }
            return displayedFacts.isEmpty()
                    ? Resolution.deterministic(statusGrounding(ProductAdvisor.Status.NO_MATCHES, originalState))
                    : refreshedConsultation(displayedFacts, originalState, plan);
        }

        if (displayedFacts.isEmpty()) {
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.NO_MATCHES, originalState));
        }
        if (hasQuoteSignatureMismatch(originalState, displayedFacts)
                || (plan.preference() != null && displayedFacts.size() != boundedDisplayed.size())) {
            return refreshedConsultation(displayedFacts, originalState, plan);
        }

        String indexSku = null;
        if (plan.optionIndex() != null) {
            int idx = plan.optionIndex() - 1;
            if (idx < 0 || idx >= boundedDisplayed.size()) {
                return refreshedConsultation(displayedFacts, originalState, plan);
            }
            indexSku = boundedDisplayed.get(idx);
        }

        Optional<ProductFacts> winner = resolveWinnerFromFacts(
                displayedFacts, plan.preference(), plan.selectedSku(), indexSku);
        if (winner.isPresent()) {
            return buildOrderSelectionResolution(winner.get(), displayedFacts, originalState, plan);
        }
        return refreshedConsultation(displayedFacts, originalState, plan);
    }

    private Resolution refreshedConsultation(List<ProductFacts> refreshedFacts,
                                             ProductConversationState originalState,
                                             ToolPlan plan) {
        ProductConversationState nextState = buildContinuationState(
                originalState, null, refreshedFacts, plan.countries(), plan.minDays(),
                plan.region(), plan.bundleQuery(), plan.requirements(), plan.maxBudget());
        ProductAdvisor.Grounding grounding = factsGrounding(
                ProductAdvisor.Status.MATCHES, refreshedFacts, Set.of(ProductAdvisor.Detail.SELECTION),
                requestInfo(nextState), nextState);
        return new Resolution(Outcome.CATALOG_CONSULTATION, grounding, false,
                "SELECT_REFRESH:" + refreshedFacts.size());
    }

    private Resolution buildOrderSelectionResolution(ProductFacts winner, List<ProductFacts> displayedFacts,
                                                     ProductConversationState originalState, ToolPlan plan) {
        List<ProductFacts> stateFacts = displayedFacts.stream().anyMatch(f -> f.sku().equals(winner.sku()))
                ? displayedFacts
                : List.of(winner);
        ProductConversationState nextState = buildContinuationState(
                originalState, winner.sku(), stateFacts, plan.countries(), plan.minDays(),
                plan.region(), plan.bundleQuery(), plan.requirements(), plan.maxBudget());
        ProductAdvisor.Grounding grounding = factsGrounding(
                ProductAdvisor.Status.MATCHES, List.of(winner),
                Set.of(ProductAdvisor.Detail.ORDER_SELECTION), requestInfo(nextState), nextState);
        return new Resolution(Outcome.ORDER_SELECTION, grounding, false,
                "ORDER_SELECTION:" + winner.sku());
    }

    private static boolean hasQuoteSignatureMismatch(ProductConversationState state, List<ProductFacts> facts) {
        if (state == null || state.displayedQuoteSignatures().isEmpty()) {
            return false;
        }
        for (ProductFacts fact : facts) {
            String previousSig = state.displayedQuoteSignatures().get(fact.sku());
            if (previousSig != null && !previousSig.equals(ProductSelection.quoteSignature(fact))) {
                return true;
            }
        }
        return false;
    }

    private static Optional<ProductFacts> resolveWinnerFromFacts(List<ProductFacts> facts,
                                                                 SelectionPreference preference,
                                                                 String selectedSku,
                                                                 String indexSku) {
        if (facts.isEmpty()) {
            return Optional.empty();
        }
        if (selectedSku != null) {
            List<ProductFacts> matching = facts.stream()
                    .filter(f -> f.sku().equalsIgnoreCase(selectedSku))
                    .toList();
            return matching.size() == 1 ? Optional.of(matching.getFirst()) : Optional.empty();
        }
        if (indexSku != null) {
            List<ProductFacts> matching = facts.stream()
                    .filter(f -> f.sku().equalsIgnoreCase(indexSku))
                    .toList();
            return matching.size() == 1 ? Optional.of(matching.getFirst()) : Optional.empty();
        }
        if (preference != null) {
            return resolveUniquePreferenceWinner(facts, preference);
        }
        return facts.size() == 1 ? Optional.of(facts.getFirst()) : Optional.empty();
    }

    private static Optional<ProductFacts> resolveUniquePreferenceWinner(List<ProductFacts> facts,
                                                                        SelectionPreference preference) {
        if (preference == SelectionPreference.CHEAPEST || preference == SelectionPreference.HIGHEST_PRICE) {
            List<ProductFacts> priced = facts.stream()
                    .filter(f -> f.sellingPrice() != null && f.currencyCode() != null)
                    .toList();
            if (priced.isEmpty() || distinctCurrencies(priced).size() != 1) {
                return Optional.empty();
            }
            BigDecimal extreme = preference == SelectionPreference.CHEAPEST
                    ? priced.stream().map(ProductFacts::sellingPrice).min(BigDecimal::compareTo).orElseThrow()
                    : priced.stream().map(ProductFacts::sellingPrice).max(BigDecimal::compareTo).orElseThrow();
            List<ProductFacts> winners = priced.stream()
                    .filter(f -> f.sellingPrice().compareTo(extreme) == 0)
                    .toList();
            return winners.size() == 1 ? Optional.of(winners.getFirst()) : Optional.empty();
        }
        if (preference == SelectionPreference.HIGHEST_DATA) {
            List<ProductFacts> unlimited = facts.stream()
                    .filter(f -> f.data() != null && f.data().unlimited())
                    .toList();
            if (!unlimited.isEmpty()) {
                return unlimited.size() == 1 ? Optional.of(unlimited.getFirst()) : Optional.empty();
            }
            List<ProductFacts> measured = facts.stream()
                    .filter(f -> normalizedMb(f.data()) != null)
                    .toList();
            if (measured.isEmpty()) {
                return Optional.empty();
            }
            BigDecimal maxMb = measured.stream()
                    .map(f -> normalizedMb(f.data()))
                    .max(BigDecimal::compareTo)
                    .orElseThrow();
            List<ProductFacts> winners = measured.stream()
                    .filter(f -> normalizedMb(f.data()).compareTo(maxMb) == 0)
                    .toList();
            return winners.size() == 1 ? Optional.of(winners.getFirst()) : Optional.empty();
        }
        return Optional.empty();
    }

    private static Set<String> distinctCurrencies(List<ProductFacts> facts) {
        Set<String> currencies = new LinkedHashSet<>();
        for (ProductFacts fact : facts) {
            if (fact.currencyCode() != null) {
                currencies.add(fact.currencyCode());
            }
        }
        return currencies;
    }

    private static BigDecimal normalizedMb(ProductFacts.DataAllowance data) {
        if (data == null || data.unlimited() || data.amount() == null || data.unit() == null) {
            return null;
        }
        return switch (data.unit().toUpperCase(Locale.ROOT)) {
            case "MB" -> data.amount();
            case "GB" -> data.amount().multiply(CatalogToolPlanParser.MB_PER_GB);
            case "TB" -> data.amount().multiply(BigDecimal.valueOf(1024L * 1024L));
            default -> null;
        };
    }

    private Resolution checkAvailability(ProductCatalogService.AdviceSnapshot snapshot,
                                         ProductConversationState originalState) {
        if (snapshot == null || snapshot.availability() == ProductCatalogService.Availability.UNAVAILABLE) {
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.UNAVAILABLE, originalState));
        }
        if (snapshot.availability() == ProductCatalogService.Availability.STALE) {
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.STALE, originalState));
        }
        return null;
    }

    private static List<ProductFacts> eligibleFacts(ProductCatalogService.AdviceSnapshot snapshot) {
        return snapshot.facts().stream()
                .filter(ProductQuality::eligible)
                .limit(CatalogToolPlanParser.MAX_LIMIT)
                .toList();
    }

    private ProductAdvisor.Grounding statusGrounding(ProductAdvisor.Status status, ProductConversationState state) {
        String context = status == ProductAdvisor.Status.NONE ? "" : "PRODUCT CATALOGUE: " + status + ".\n";
        return new ProductAdvisor.Grounding(context, List.of(), status, List.of(), Set.of(), requestInfo(state), state);
    }

    private ProductAdvisor.Grounding factsGrounding(ProductAdvisor.Status status,
                                                    List<ProductFacts> facts,
                                                    Set<ProductAdvisor.Detail> details,
                                                    ProductAdvisor.RequestInfo request,
                                                    ProductConversationState continuation) {
        List<ProductFacts> bounded = facts.stream()
                .filter(ProductQuality::eligible)
                .limit(CatalogToolPlanParser.MAX_LIMIT)
                .toList();
        StringBuilder context = new StringBuilder("PRODUCT CATALOGUE: ").append(status).append(".\n");
        List<RagSourceResponse> sources = new ArrayList<>(bounded.size());
        for (ProductFacts fact : bounded) {
            String excerpt = mapper.valueToTree(fact).toString();
            context.append(excerpt).append('\n');
            sources.add(new RagSourceResponse("product:" + fact.sku(), fact.name(), fact.sku(), null,
                    excerpt, "PRODUCT_CATALOG", "SYNCED"));
        }
        return new ProductAdvisor.Grounding(context.toString(), sources, status, bounded, details, request, continuation);
    }

    private static ProductAdvisor.RequestInfo requestInfo(ProductConversationState state) {
        if (state == null) {
            return ProductAdvisor.RequestInfo.empty();
        }
        Integer days = state.durations() == null || state.durations().isEmpty() ? null : state.durations().getFirst();
        return new ProductAdvisor.RequestInfo(state.countries(), days, null);
    }

    private static ProductConversationState buildContinuationState(ProductConversationState original,
                                                                   String selectedSku,
                                                                   List<ProductFacts> displayedFacts,
                                                                   Set<String> planCountries,
                                                                   Integer planMinDays,
                                                                   String planRegion,
                                                                   String planBundleQuery,
                                                                   ProductSalesRequirements planRequirements,
                                                                   ProductCatalogService.Budget planMaxBudget) {
        Set<String> countries = sanitizeCountries(planCountries, original);
        List<Integer> durations = sanitizeDurations(planMinDays, original);
        List<String> displayedSkus = displayedFacts.stream()
                .map(ProductFacts::sku)
                .filter(Objects::nonNull)
                .map(s -> s.length() > CatalogToolPlanParser.MAX_SKU_LEN
                        ? s.substring(0, CatalogToolPlanParser.MAX_SKU_LEN)
                        : s)
                .distinct()
                .limit(CatalogToolPlanParser.MAX_LIMIT)
                .toList();
        Map<String, String> signatures = new LinkedHashMap<>();
        for (ProductFacts fact : displayedFacts) {
            String sig = ProductSelection.quoteSignature(fact);
            if (sig != null && fact.sku() != null) {
                signatures.put(fact.sku(), sig);
            }
        }
        boolean hasPlanCountries = planCountries != null && !planCountries.isEmpty();
        String region = hasPlanCountries ? null : (planRegion != null
                ? CatalogToolPlanParser.truncate(planRegion, CatalogToolPlanParser.MAX_BUNDLE_QUERY_LEN)
                : (original == null ? null : original.region()));
        String bundleQuery = hasPlanCountries ? null : (planBundleQuery != null
                ? CatalogToolPlanParser.truncate(planBundleQuery, CatalogToolPlanParser.MAX_BUNDLE_QUERY_LEN)
                : (original == null ? null : original.bundleQuery()));
        ProductSalesRequirements requirements = planRequirements != null ? planRequirements
                : (original == null ? null : original.requirements());
        ProductSalesFlow flow = original == null || original.flow() == null
                ? ProductSalesFlow.advice()
                : original.flow();
        String safeSelectedSku = selectedSku == null ? null
                : CatalogToolPlanParser.truncate(selectedSku, CatalogToolPlanParser.MAX_SKU_LEN);

        // Persist validated ToolPlan budget (or preserve originalState budget) so follow-up turns retain it.
        String budgetAmount = original == null ? null : original.budgetAmount();
        String budgetCurrency = original == null ? null : original.budgetCurrency();
        boolean budgetPending = original != null && original.budgetPending();
        if (planMaxBudget != null && planMaxBudget.amount() != null && planMaxBudget.currencyCode() != null) {
            String formatted = planMaxBudget.amount().stripTrailingZeros().toPlainString();
            if (formatted.matches("\\d+(?:\\.\\d+)?") && formatted.length() <= 40
                    && CatalogToolPlanParser.VALID_CURRENCIES.contains(planMaxBudget.currencyCode())) {
                budgetAmount = formatted;
                budgetCurrency = planMaxBudget.currencyCode();
                budgetPending = false;
            }
        }

        return new ProductConversationState(
                1,
                countries,
                durations,
                original != null && original.calendarMonth(),
                original != null && original.requiresDuration(),
                original != null && original.durationAmbiguous(),
                original != null && original.invalidDates(),
                original == null ? null : original.departureDate(),
                original == null ? null : original.returnDate(),
                budgetAmount,
                budgetCurrency,
                budgetPending,
                original == null ? null : original.data(),
                original != null && original.dataPending(),
                safeSelectedSku,
                false,
                displayedSkus,
                requirements,
                flow,
                region,
                bundleQuery,
                signatures
        );
    }

    private static Set<String> sanitizeCountries(Set<String> planCountries, ProductConversationState original) {
        if (planCountries != null && !planCountries.isEmpty()) {
            Set<String> valid = new LinkedHashSet<>();
            for (String code : planCountries) {
                if (code != null && code.matches("[A-Z]{2}") && valid.size() < 249) {
                    valid.add(code);
                }
            }
            return valid;
        }
        return original == null ? Set.of() : original.countries();
    }

    private static List<Integer> sanitizeDurations(Integer planMinDays, ProductConversationState original) {
        if (planMinDays != null
                && planMinDays >= CatalogToolPlanParser.MIN_DAYS
                && planMinDays <= CatalogToolPlanParser.MAX_DAYS) {
            return List.of(planMinDays);
        }
        return original == null ? List.of() : original.durations();
    }
}
