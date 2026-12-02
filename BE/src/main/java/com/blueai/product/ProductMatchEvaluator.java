package com.blueai.product;

import com.blueai.auth.exception.ApiException;
import com.blueai.rag.chat.dto.RagSourceResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataAccessException;
import java.util.*;

/**
 * Evaluates parsed product queries against {@link ProductCatalogService}, resolves browse/comparison/
 * shorter-validity/top-up/region-bundle fallbacks, finalizes continuation state, and constructs
 * customer-safe {@link ProductAdvisor.Grounding} payloads.
 */
final class ProductMatchEvaluator {

    private static final Set<ProductAdvisor.Detail> PRE_LOOKUP_ALLOWED_DETAILS = Set.of(
            ProductAdvisor.Detail.SUPPORT_FOLLOWUP,
            ProductAdvisor.Detail.DATE_RANGE,
            ProductAdvisor.Detail.COUNTRY_AVAILABLE,
            ProductAdvisor.Detail.BROWSE
    );

    private final ProductCatalogService catalog;
    private final ObjectMapper mapper;

    ProductMatchEvaluator(ProductCatalogService catalog, ObjectMapper mapper) {
        this.catalog = catalog;
        this.mapper = mapper;
    }

    ProductAdvisor.Grounding evaluate(ProductQueryParser.Query query, boolean publicAccess) {
        if (!query.intent()) return result(ProductAdvisor.Status.NONE, List.of(), Set.of());
        if (query.details().contains(ProductAdvisor.Detail.TRANSACTION)) {
            return result(ProductAdvisor.Status.NEEDS_DETAILS, List.of(), Set.of(ProductAdvisor.Detail.TRANSACTION), query.info());
        }
        if (!catalog.integrationConfigured() || (publicAccess && !catalog.publicAdviceEnabled())) {
            return result(catalog.requiresVerifiedCatalog() ? ProductAdvisor.Status.UNAVAILABLE : ProductAdvisor.Status.NONE, List.of(), Set.of());
        }
        // Missing customer facts are resolved before any product lookup or model call.
        if (query.details().stream().anyMatch(detail -> !PRE_LOOKUP_ALLOWED_DETAILS.contains(detail)
                && (detail != ProductAdvisor.Detail.COMPARISON || query.comparisonSkus().isEmpty()))) {
            return result(ProductAdvisor.Status.NEEDS_DETAILS, List.of(), query.details(), query.info());
        }
        // Installing the optional catalogue must not disable existing approved-KB answers.
        ProductSalesRequirements requirements = query.continuation() == null ? ProductSalesRequirements.empty() : query.continuation().requirements();
        if (requirements == null) requirements = ProductSalesRequirements.empty();
        ProductCatalogService.AdviceSnapshot snapshot;
        try {
            snapshot = fetchAdviceSnapshot(query, requirements);
        } catch (DataAccessException | ApiException unavailable) {
            return result(ProductAdvisor.Status.UNAVAILABLE, List.of(), Set.of());
        }
        if (snapshot == null) {
            snapshot = new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of());
        }
        if (snapshot.availability() == ProductCatalogService.Availability.UNAVAILABLE) {
            return result(ProductAdvisor.Status.UNAVAILABLE, List.of(), Set.of());
        }
        if (snapshot.availability() == ProductCatalogService.Availability.STALE) {
            return result(ProductAdvisor.Status.STALE, List.of(), Set.of());
        }

        final ProductSalesRequirements verifiedRequirements = requirements;
        List<ProductFacts> verified = snapshot.facts().stream().filter(ProductQuality::eligible)
                .filter(verifiedRequirements::matches)
                .filter(fact -> query.comparisonSkus().isEmpty() || query.budget() == null || fact.sellingPrice() != null
                        && query.budget().currencyCode().equals(fact.currencyCode()) && fact.sellingPrice().compareTo(query.budget().amount()) <= 0)
                .filter(fact -> query.data() == null || query.data().matches(fact)).toList();
        List<ProductFacts> shorter = snapshot.shorterPlans().stream().filter(ProductQuality::eligible)
                .filter(verifiedRequirements::matches)
                .filter(fact -> query.data() == null || query.data().matches(fact)).toList();

        if (!query.comparisonSkus().isEmpty() && verified.size() != query.comparisonSkus().size()) {
            return result(ProductAdvisor.Status.NEEDS_DETAILS, List.of(), Set.of(ProductAdvisor.Detail.COMPARISON), query.info());
        }
        if (query.details().contains(ProductAdvisor.Detail.COUNTRY_AVAILABLE) && !verified.isEmpty()) {
            return result(ProductAdvisor.Status.NEEDS_DETAILS, List.of(),
                    Set.of(ProductAdvisor.Detail.COUNTRY_AVAILABLE, ProductAdvisor.Detail.DAYS), query.info());
        }
        if (verified.isEmpty() && !shorter.isEmpty()) {
            Set<ProductAdvisor.Detail> details = new HashSet<>(query.details());
            details.add(ProductAdvisor.Detail.SHORTER_VALIDITY);
            return result(ProductAdvisor.Status.NEEDS_DETAILS, shorter, details, query.info());
        }
        if (verified.isEmpty() && Boolean.TRUE.equals(verifiedRequirements.topUpRequired()) && query.comparisonSkus().isEmpty()) {
            Optional<ProductAdvisor.Grounding> unconfirmed = checkTopUpUnconfirmed(query, verifiedRequirements);
            if (unconfirmed.isPresent()) return unconfirmed.get();
        }
        if (verified.isEmpty() && shorter.isEmpty() && query.sku() == null && query.countries().isEmpty()
                && (query.region() != null || query.bundleQuery() != null)) {
            Optional<ProductAdvisor.Grounding> unknownDestination = checkUnknownRegionOrBundle(query, verifiedRequirements);
            if (unknownDestination.isPresent()) return unknownDestination.get();
        }

        Set<ProductAdvisor.Detail> details = new HashSet<>(query.details());
        if (details.contains(ProductAdvisor.Detail.BROWSE) && verified.size() > 6) {
            details.add(ProductAdvisor.Detail.BROWSE_MORE);
        }
        List<ProductFacts> options = verified.stream()
                .limit(details.contains(ProductAdvisor.Detail.BROWSE) || details.contains(ProductAdvisor.Detail.COMPARISON) || query.sku() != null ? 6 : 3)
                .toList();
        return result(
                details.contains(ProductAdvisor.Detail.DATE_RANGE) ? ProductAdvisor.Status.NEEDS_DETAILS : verified.isEmpty() ? ProductAdvisor.Status.NO_MATCHES : ProductAdvisor.Status.MATCHES,
                options, details, query.info()
        );
    }

    ProductAdvisor.Grounding finalizeGrounding(ProductQueryParser.Query query, ProductAdvisor.Grounding answer) {
        boolean displayed = answer.status() == ProductAdvisor.Status.MATCHES
                || answer.status() == ProductAdvisor.Status.NEEDS_DETAILS
                && answer.details().contains(ProductAdvisor.Detail.DATE_RANGE)
                && !answer.details().contains(ProductAdvisor.Detail.SHORTER_VALIDITY);
        List<String> previousDisplayed = query.continuation() == null ? List.of() : query.continuation().displayedSkus();
        List<String> skus = query.ordinalSelected() && !previousDisplayed.isEmpty()
                ? previousDisplayed
                : displayed
                        ? answer.facts().stream().map(ProductFacts::sku).toList()
                        : answer.status() == ProductAdvisor.Status.NONE && query.continuation() != null ? previousDisplayed : List.of();
        var continuation = query.continuation();
        if (continuation != null) {
            var flow = continuation.flow();
            if (flow != null) {
                if (answer.details().contains(ProductAdvisor.Detail.COUNTRY_AVAILABLE)) {
                    flow = flow.mode(ProductSalesFlow.Mode.ADVICE).awaiting(ProductSalesFlow.Slot.DAYS);
                } else if (answer.details().contains(ProductAdvisor.Detail.COUNTRY)) {
                    flow = flow.awaiting(ProductSalesFlow.Slot.COUNTRY);
                }
                continuation = continuation.withFlow(
                        answer.status() == ProductAdvisor.Status.NONE ? flow : flow.more(answer.details().contains(ProductAdvisor.Detail.BROWSE_MORE)));
            }
            continuation = continuation.withDisplayedSkus(skus);
        }
        return answer.continuing(continuation);
    }

    ProductAdvisor.Grounding result(ProductAdvisor.Status status, List<ProductFacts> facts, Set<ProductAdvisor.Detail> details) {
        return result(status, facts, details, ProductAdvisor.RequestInfo.empty());
    }

    ProductAdvisor.Grounding result(ProductAdvisor.Status status, List<ProductFacts> facts,
                                    Set<ProductAdvisor.Detail> details, ProductAdvisor.RequestInfo request) {
        List<ProductFacts> bounded = List.copyOf(facts.stream().filter(ProductQuality::eligible).limit(6).toList());
        if (status == ProductAdvisor.Status.NONE) return new ProductAdvisor.Grounding("", List.of(), status, bounded, details);
        StringBuilder context = new StringBuilder("PRODUCT CATALOGUE: ").append(status).append(".\n");
        List<RagSourceResponse> sources = new ArrayList<>();
        for (ProductFacts fact : bounded) {
            String excerpt = mapper.valueToTree(fact).toString();
            context.append(excerpt).append('\n');
            sources.add(new RagSourceResponse("product:" + fact.sku(), fact.name(), fact.sku(), null, excerpt, "PRODUCT_CATALOG", "SYNCED"));
        }
        return new ProductAdvisor.Grounding(context.toString(), sources, status, bounded, details, request);
    }

    private Optional<ProductAdvisor.Grounding> checkTopUpUnconfirmed(ProductQueryParser.Query query, ProductSalesRequirements verifiedRequirements) {
        ProductSalesRequirements withoutTopUp = verifiedRequirements.withoutTopUp();
        try {
            ProductCatalogService.AdviceSnapshot unconfirmedSnapshot = fetchAdviceSnapshot(query, withoutTopUp);
            if (unconfirmedSnapshot != null && unconfirmedSnapshot.availability() == ProductCatalogService.Availability.READY) {
                boolean hasUnconfirmedTopUp = unconfirmedSnapshot.facts().stream()
                        .filter(ProductQuality::eligible)
                        .filter(withoutTopUp::matches)
                        .filter(fact -> query.data() == null || query.data().matches(fact))
                        .anyMatch(fact -> fact.conditions() == null || fact.conditions().topUpSupported() == null);
                if (hasUnconfirmedTopUp) {
                    Set<ProductAdvisor.Detail> details = new HashSet<>(query.details());
                    details.add(ProductAdvisor.Detail.TOPUP_UNCONFIRMED);
                    return Optional.of(result(ProductAdvisor.Status.NEEDS_DETAILS, List.of(), details, query.info()));
                }
            }
        } catch (DataAccessException | ApiException ignored) {
        }
        return Optional.empty();
    }

    private Optional<ProductAdvisor.Grounding> checkUnknownRegionOrBundle(ProductQueryParser.Query query, ProductSalesRequirements verifiedRequirements) {
        boolean hasFilters = query.budget() != null || query.data() != null || verifiedRequirements.filtersCatalogue();
        boolean regionOrBundleKnown = false;
        if (hasFilters) {
            try {
                ProductCatalogService.AdviceSnapshot probe = query.bundleQuery() != null
                        ? catalog.adviceSnapshotByBundle(query.bundleQuery(), null, null, null, ProductSalesRequirements.empty())
                        : catalog.adviceSnapshotByRegion(query.region(), null, null, null, ProductSalesRequirements.empty());
                regionOrBundleKnown = probe != null
                        && probe.availability() == ProductCatalogService.Availability.READY
                        && probe.facts().stream().anyMatch(ProductQuality::eligible);
            } catch (DataAccessException | ApiException unavailable) {
                return Optional.of(result(ProductAdvisor.Status.UNAVAILABLE, List.of(), Set.of()));
            }
        }
        if (!regionOrBundleKnown) {
            Set<ProductAdvisor.Detail> fallbackDetails = new HashSet<>(query.details());
            fallbackDetails.remove(ProductAdvisor.Detail.BROWSE);
            fallbackDetails.add(ProductAdvisor.Detail.COUNTRY);
            return Optional.of(result(ProductAdvisor.Status.NEEDS_DETAILS, List.of(), fallbackDetails, query.info()));
        }
        return Optional.empty();
    }

    private ProductCatalogService.AdviceSnapshot fetchAdviceSnapshot(ProductQueryParser.Query query, ProductSalesRequirements requirements) {
        if (!query.comparisonSkus().isEmpty()) {
            return catalog.comparisonSnapshot(query.comparisonSkus());
        }
        if (query.sku() == null && query.countries().isEmpty()) {
            if (query.bundleQuery() != null) {
                return catalog.adviceSnapshotByBundle(query.bundleQuery(), query.days(), query.budget(), query.data(), requirements);
            }
            if (query.region() != null) {
                return catalog.adviceSnapshotByRegion(query.region(), query.days(), query.budget(), query.data(), requirements);
            }
        }
        if (query.details().contains(ProductAdvisor.Detail.BROWSE)) {
            return catalog.browseSnapshot(query.countries(), query.days(), query.budget(), query.data(), requirements, query.continuation().flow().page());
        }
        if (requirements.filtersCatalogue()) {
            return catalog.adviceSnapshot(query.countries(), query.days(), query.budget(), query.sku(), query.data(), requirements);
        }
        return query.data() == null
                ? catalog.adviceSnapshot(query.countries(), query.days(), query.budget(), query.sku())
                : catalog.adviceSnapshot(query.countries(), query.days(), query.budget(), query.sku(), query.data());
    }
}
