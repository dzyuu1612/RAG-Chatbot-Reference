package com.blueai.product.pipeline.tier1;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.pipeline.tier2.ProductHybridCoordinator;
import com.blueai.product.pipeline.tier2.ProductHybridExtractor;
import com.blueai.product.catalog.ProductQuality;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.rag.chat.dto.RagSourceResponse;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import java.util.*;

/** Product intent is resolved once. All customer wording uses this immutable, customer-safe snapshot. */
@Service
public class ProductAdvisor {
    public enum Status { NONE, NEEDS_DETAILS, MATCHES, NO_MATCHES, UNAVAILABLE, STALE }

    public enum Detail { COUNTRY, DAYS, CALENDAR_MONTH, BUDGET_CURRENCY, MULTIPLE_DURATIONS, SUPPORT_FOLLOWUP, DATE_RANGE, INVALID_DATES, SHORTER_VALIDITY, DEPARTURE_DATE, RETURN_DATE, SELECTION, DATA_REQUIREMENT, DESTINATION_CHANGE, ITINERARY, ALTERNATIVES, CAPABILITIES, BUDGET_SCOPE, QUANTITY, TRANSACTION, COMPARISON, CONFIRM_COUNTRY, COUNTRY_AVAILABLE, BROWSE, BROWSE_MORE, BROWSE_END, TOPUP_UNCONFIRMED, ORDER_SELECTION }

    public record RequestInfo(Set<String> countries, Integer days, ProductTravelDates.Range dates) {
        public RequestInfo { countries = Set.copyOf(countries); }
        public static RequestInfo empty() { return new RequestInfo(Set.of(), null, null); }
    }

    public record Grounding(String context, List<RagSourceResponse> sources, Status status,
                            List<ProductFacts> facts, Set<Detail> details, RequestInfo request, ProductConversationState continuation) {
        public Grounding {
            context = context == null ? "" : context;
            sources = List.copyOf(sources);
            facts = List.copyOf(facts);
            details = Set.copyOf(details);
        }

        public Grounding(String context, List<RagSourceResponse> sources, Status status, List<ProductFacts> facts, Set<Detail> details, RequestInfo request) {
            this(context, sources, status, facts, details, request, null);
        }

        public Grounding(String context, List<RagSourceResponse> sources, Status status, List<ProductFacts> facts, Set<Detail> details) {
            this(context, sources, status, facts, details, RequestInfo.empty());
        }

        /** Compatibility for callers which only supply the legacy prompt/evidence pair. */
        public Grounding(String context, List<RagSourceResponse> sources) {
            this(context, sources, Status.NONE, List.of(), Set.of());
        }

        public Optional<String> deterministicReply(ReplyLanguagePolicy.State language) {
            return ProductReplyRenderer.reply(this, language);
        }

        public boolean isOrderSelection() {
            return status == Status.MATCHES && details.contains(Detail.ORDER_SELECTION) && facts.size() == 1;
        }

        public Optional<ProductFacts> selectedProduct() {
            return isOrderSelection() ? Optional.of(facts.getFirst()) : Optional.empty();
        }

        public Map<String, String> selectedProductVariables(ReplyLanguagePolicy.State language) {
            return selectedProduct().map(fact -> ProductReplyRenderer.productVariables(fact, language)).orElse(Map.of());
        }

        public Optional<String> orderSelectionFallbackReply(ReplyLanguagePolicy.State language) {
            return isOrderSelection()
                    ? Optional.of(ProductReplyRenderer.orderSelectionFallback(this, language))
                    : Optional.empty();
        }

        public Grounding continuing(ProductConversationState state) {
            return new Grounding(context, sources, status, facts, details, request, state);
        }

        public Set<String> factNames() {
            Set<String> names = new LinkedHashSet<>();
            facts.forEach(fact -> {
                names.add(fact.sku());
                names.add(fact.name());
            });
            return Collections.unmodifiableSet(names);
        }
    }

    private final ProductCatalogService catalog;
    private final ProductQueryParser queryParser;
    private final ProductMatchEvaluator matchEvaluator;
    private final ProductHybridCoordinator hybridCoordinator;
    private ProductHybridExtractor hybridExtractor;

    public ProductAdvisor(ProductCatalogService catalog, ObjectMapper mapper) {
        this.catalog = catalog;
        this.queryParser = new ProductQueryParser();
        this.matchEvaluator = new ProductMatchEvaluator(catalog, mapper);
        this.hybridCoordinator = new ProductHybridCoordinator(catalog, matchEvaluator);
    }

    @Autowired(required = false)
    public void setHybridExtractor(ProductHybridExtractor hybridExtractor) {
        this.hybridExtractor = hybridExtractor;
    }

    public Grounding recheckCheckoutSelection(ProductConversationState state, boolean publicAccess) {
        var trip = ProductQueryParser.TripContext.load(state);
        Integer days = trip.dates == null ? trip.durations.stream().max(Integer::compareTo).orElse(null)
                : Integer.valueOf(trip.dates.minimumDays());
        var query = new ProductQueryParser.Query(true, trip.countries, days, trip.budget.value(), trip.sku,
                Set.of(Detail.ORDER_SELECTION), null, trip.data, state, List.of(), false, null, null);
        Grounding result = matchEvaluator.evaluate(query, publicAccess);
        if (result.selectedProduct().filter(fact -> fact.sku().equals(state.selectedSku())).isPresent()) {
            return result.continuing(state);
        }
        if (result.status() == Status.STALE || result.status() == Status.UNAVAILABLE) {
            return result.continuing(state);
        }
        return new Grounding("", List.of(), Status.NEEDS_DETAILS, List.of(), Set.of(Detail.SELECTION)).continuing(state);
    }

    public String context(String question, List<LlmChatMessage> history) {
        return grounding(question, history).context();
    }

    public Grounding grounding(String question, List<LlmChatMessage> history) {
        return resolve(question, history, false);
    }

    public Grounding groundingForPublic(String question, List<LlmChatMessage> history) {
        return resolve(question, history, true);
    }

    public Grounding grounding(String question, List<LlmChatMessage> history, boolean publicAccess, ProductConversationState state) {
        return resolve(question, history, publicAccess, state, false);
    }

    public Grounding grounding(String question, List<LlmChatMessage> history, boolean publicAccess, ProductConversationState state, boolean conversationalMode) {
        return resolve(question, history, publicAccess, state, conversationalMode);
    }

    private Grounding resolve(String question, List<LlmChatMessage> history, boolean publicAccess) {
        return resolve(question, history, publicAccess, null, false);
    }

    private Grounding resolve(String question, List<LlmChatMessage> history, boolean publicAccess, ProductConversationState state, boolean conversationalMode) {
        String safeQuestion = question == null ? "" : question;
        List<LlmChatMessage> safeHistory = history == null ? List.of() : history;
        ProductQueryParser.Query query = queryParser.parse(safeQuestion, safeHistory, state);
        Grounding answer = matchEvaluator.finalizeGrounding(query, matchEvaluator.evaluate(query, publicAccess));
        boolean skipZoneA = conversationalMode && catalog.llmCatalogFallbackEnabled();
        ProductHybridCoordinator.HybridResult hybridResult = hybridCoordinator.resolveWithEffectiveQuery(
                hybridExtractor, safeQuestion, safeHistory, query, answer, publicAccess, state, skipZoneA);
        Grounding afterHybrid = hybridResult.grounding();
        if (!conversationalMode) {
            return afterHybrid;
        }
        return enrichUnfilteredAdvice(afterHybrid, hybridResult.effectiveQuery());
    }

    private Grounding enrichUnfilteredAdvice(Grounding finalAnswer, ProductQueryParser.Query effectiveQuery) {
        if (finalAnswer == null || finalAnswer.status() != Status.MATCHES
                || finalAnswer.isOrderSelection()
                || finalAnswer.details().contains(Detail.BROWSE)
                || finalAnswer.details().contains(Detail.COMPARISON)
                || finalAnswer.details().contains(Detail.ORDER_SELECTION)
                || finalAnswer.facts().isEmpty()) {
            return finalAnswer;
        }
        if (effectiveQuery == null
                || effectiveQuery.sku() != null
                || effectiveQuery.budget() != null
                || effectiveQuery.data() != null
                || effectiveQuery.ordinalSelected()
                || effectiveQuery.selectionPreference() != ProductSelection.Preference.NONE
                || effectiveQuery.priceChoice() != null) {
            return finalAnswer;
        }
        ProductConversationState continuation = finalAnswer.continuation();
        if (continuation != null && (continuation.budgetAmount() != null
                || continuation.data() != null
                || continuation.selectedSku() != null)) {
            return finalAnswer;
        }
        boolean hasDestination = !finalAnswer.request().countries().isEmpty()
                || (continuation != null && (continuation.region() != null || continuation.bundleQuery() != null));
        if (!hasDestination) {
            return finalAnswer;
        }

        ProductSalesRequirements effectiveRequirements = continuation != null && continuation.requirements() != null
                ? continuation.requirements()
                : ProductSalesRequirements.empty();
        ProductCatalogService.AdviceSnapshot highDataSnapshot = null;
        try {
            highDataSnapshot = catalog.searchForLlmTool(
                    finalAnswer.request().countries(),
                    continuation == null ? null : continuation.region(),
                    continuation == null ? null : continuation.bundleQuery(),
                    finalAnswer.request().days(),
                    null,
                    null,
                    effectiveRequirements,
                    ProductCatalogService.SortOrder.DATA_DESC,
                    6
            );
        } catch (RuntimeException ignored) {
        }
        if (highDataSnapshot == null
                || highDataSnapshot.availability() != ProductCatalogService.Availability.READY
                || highDataSnapshot.facts().isEmpty()) {
            return finalAnswer;
        }

        List<ProductFacts> highDataFacts = highDataSnapshot.facts().stream()
                .filter(ProductQuality::eligible)
                .filter(effectiveRequirements::matches)
                .toList();
        if (highDataFacts.isEmpty()) {
            return finalAnswer;
        }

        Map<String, ProductFacts> bySku = new LinkedHashMap<>();
        Set<String> seenPrices = new HashSet<>();
        int initialCount = 0;
        for (ProductFacts fact : finalAnswer.facts()) {
            if (initialCount >= 2) break;
            String priceKey = priceDiversityKey(fact);
            if (priceKey != null && seenPrices.contains(priceKey)) continue;
            if (bySku.putIfAbsent(fact.sku(), fact) == null) {
                if (priceKey != null) seenPrices.add(priceKey);
                initialCount++;
            }
        }
        int highDataCount = 0;
        for (ProductFacts fact : highDataFacts) {
            if (highDataCount >= 2 || bySku.size() >= 4) break;
            String priceKey = priceDiversityKey(fact);
            if (priceKey != null && seenPrices.contains(priceKey)) continue;
            if (bySku.putIfAbsent(fact.sku(), fact) == null) {
                if (priceKey != null) seenPrices.add(priceKey);
                highDataCount++;
            }
        }
        for (ProductFacts fact : finalAnswer.facts()) {
            if (bySku.size() >= 4) break;
            String priceKey = priceDiversityKey(fact);
            if (priceKey != null && seenPrices.contains(priceKey)) continue;
            if (bySku.putIfAbsent(fact.sku(), fact) == null && priceKey != null) {
                seenPrices.add(priceKey);
            }
        }
        if (bySku.size() < Math.min(2, finalAnswer.facts().size())) {
            int smallCatalogCap = Math.min(4, finalAnswer.facts().size());
            for (ProductFacts fact : finalAnswer.facts()) {
                if (bySku.size() >= smallCatalogCap) break;
                bySku.putIfAbsent(fact.sku(), fact);
            }
        }

        List<ProductFacts> merged = List.copyOf(bySku.values());
        List<String> originalSkus = finalAnswer.facts().stream().map(ProductFacts::sku).toList();
        List<String> mergedSkus = merged.stream().map(ProductFacts::sku).toList();
        if (mergedSkus.equals(originalSkus)) {
            return finalAnswer;
        }

        Grounding rebuilt = matchEvaluator.result(Status.MATCHES, merged, finalAnswer.details(), finalAnswer.request());
        if (continuation == null) {
            return rebuilt;
        }
        Map<String, String> signatures = new LinkedHashMap<>(continuation.displayedQuoteSignatures());
        for (ProductFacts fact : merged) {
            String signature = ProductSelection.quoteSignature(fact);
            if (signature != null) signatures.put(fact.sku(), signature);
            else signatures.remove(fact.sku());
        }
        ProductConversationState updatedContinuation = continuation
                .withDisplayedSkus(mergedSkus)
                .withDisplayedQuoteSignatures(signatures);
        return rebuilt.continuing(updatedContinuation);
    }

    private static String priceDiversityKey(ProductFacts fact) {
        if (fact == null || fact.sellingPrice() == null || fact.currencyCode() == null) {
            return null;
        }
        return fact.currencyCode().toUpperCase(Locale.ROOT)
                + ":" + fact.sellingPrice().stripTrailingZeros().toPlainString();
    }
}
