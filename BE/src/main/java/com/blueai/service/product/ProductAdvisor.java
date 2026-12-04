package com.blueai.service.product;

import com.blueai.view.rag.chat.RagSourceResponse;
import com.blueai.model.rag.chat.LlmChatMessage;
import com.blueai.service.rag.chat.ReplyLanguagePolicy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import java.util.*;
import com.blueai.model.product.ProductConversationState;
import com.blueai.model.product.ProductFacts;
import com.blueai.view.product.ProductReplyRenderer;

/** Product intent is resolved once. All customer wording uses this immutable, customer-safe snapshot. */
@Service
public class ProductAdvisor {
    public enum Status { NONE, NEEDS_DETAILS, MATCHES, NO_MATCHES, UNAVAILABLE, STALE }

    public enum Detail { COUNTRY, DAYS, CALENDAR_MONTH, BUDGET_CURRENCY, MULTIPLE_DURATIONS, SUPPORT_FOLLOWUP, DATE_RANGE, INVALID_DATES, SHORTER_VALIDITY, DEPARTURE_DATE, RETURN_DATE, SELECTION, DATA_REQUIREMENT, DESTINATION_CHANGE, ITINERARY, ALTERNATIVES, CAPABILITIES, BUDGET_SCOPE, QUANTITY, TRANSACTION, COMPARISON, CONFIRM_COUNTRY, COUNTRY_AVAILABLE, BROWSE, BROWSE_MORE, BROWSE_END, TOPUP_UNCONFIRMED, ORDER_SELECTION }

    public record RequestInfo(Set<String> countries, Integer days, ProductTravelDates.Range dates) {
        public RequestInfo { countries = Set.copyOf(countries); }
        static RequestInfo empty() { return new RequestInfo(Set.of(), null, null); }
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

        Grounding continuing(ProductConversationState state) {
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

    private final ProductQueryParser queryParser;
    private final ProductMatchEvaluator matchEvaluator;
    private final ProductHybridCoordinator hybridCoordinator;
    private ProductHybridExtractor hybridExtractor;

    public ProductAdvisor(ProductCatalogService catalog, ObjectMapper mapper) {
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
        return resolve(question, history, publicAccess, state);
    }

    private Grounding resolve(String question, List<LlmChatMessage> history, boolean publicAccess) {
        return resolve(question, history, publicAccess, null);
    }

    private Grounding resolve(String question, List<LlmChatMessage> history, boolean publicAccess, ProductConversationState state) {
        String safeQuestion = question == null ? "" : question;
        List<LlmChatMessage> safeHistory = history == null ? List.of() : history;
        ProductQueryParser.Query query = queryParser.parse(safeQuestion, safeHistory, state);
        Grounding answer = matchEvaluator.finalizeGrounding(query, matchEvaluator.evaluate(query, publicAccess));
        return hybridCoordinator.applyIfNeeded(hybridExtractor, safeQuestion, safeHistory, query, answer, publicAccess, state);
    }
}
