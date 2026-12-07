package com.blueai.product.pipeline.tier1;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.catalog.ProductQuality;
import com.blueai.product.model.ProductSalesFlow;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.auth.exception.ApiException;
import com.blueai.rag.chat.dto.RagSourceResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataAccessException;
import java.math.BigDecimal;
import java.util.*;

/**
 * Evaluates parsed product queries against {@link ProductCatalogService}, resolves browse/comparison/
 * shorter-validity/top-up/region-bundle fallbacks, finalizes continuation state, and constructs
 * customer-safe {@link ProductAdvisor.Grounding} payloads.
 */
public final class ProductMatchEvaluator {

    private static final Set<ProductAdvisor.Detail> PRE_LOOKUP_ALLOWED_DETAILS = Set.of(
            ProductAdvisor.Detail.SUPPORT_FOLLOWUP,
            ProductAdvisor.Detail.DATE_RANGE,
            ProductAdvisor.Detail.COUNTRY_AVAILABLE,
            ProductAdvisor.Detail.BROWSE,
            ProductAdvisor.Detail.ORDER_SELECTION
    );

    private final ProductCatalogService catalog;
    private final ObjectMapper mapper;

    public ProductMatchEvaluator(ProductCatalogService catalog, ObjectMapper mapper) {
        this.catalog = catalog;
        this.mapper = mapper;
    }

    public ProductAdvisor.Grounding evaluate(ProductQueryParser.Query query, boolean publicAccess) {
        if (!query.intent()) return result(ProductAdvisor.Status.NONE, List.of(), Set.of());
        if (query.details().contains(ProductAdvisor.Detail.TRANSACTION)) {
            return result(ProductAdvisor.Status.NEEDS_DETAILS, List.of(), Set.of(ProductAdvisor.Detail.TRANSACTION), query.info());
        }
        if (!catalog.integrationConfigured() || (publicAccess && !catalog.publicAdviceEnabled())) {
            return result(catalog.requiresVerifiedCatalog() ? ProductAdvisor.Status.UNAVAILABLE : ProductAdvisor.Status.NONE, List.of(), Set.of());
        }
        // Installing the optional catalogue must not disable existing approved-KB answers.
        ProductSalesRequirements requirements = query.continuation() == null ? ProductSalesRequirements.empty() : query.continuation().requirements();
        if (requirements == null) requirements = ProductSalesRequirements.empty();
        boolean hasBlockingDetails = query.details().stream().anyMatch(detail -> !PRE_LOOKUP_ALLOWED_DETAILS.contains(detail)
                && (detail != ProductAdvisor.Detail.COMPARISON || query.comparisonSkus().isEmpty()));
        if (query.sku() != null && hasBlockingDetails) {
            ProductCatalogService.AdviceSnapshot skuProbe;
            try {
                skuProbe = catalog.adviceSnapshot(Set.of(), null, null, query.sku());
            } catch (DataAccessException | ApiException unavailable) {
                return result(ProductAdvisor.Status.UNAVAILABLE, List.of(), Set.of());
            }
            if (skuProbe != null) {
                if (skuProbe.availability() == ProductCatalogService.Availability.UNAVAILABLE) {
                    return result(ProductAdvisor.Status.UNAVAILABLE, List.of(), Set.of());
                }
                if (skuProbe.availability() == ProductCatalogService.Availability.STALE) {
                    return result(ProductAdvisor.Status.STALE, List.of(), Set.of());
                }
                if (skuProbe.facts().stream().noneMatch(ProductQuality::eligible)) {
                    return result(ProductAdvisor.Status.NO_MATCHES, List.of(), Set.of(), query.info());
                }
            }
        }
        if (query.details().contains(ProductAdvisor.Detail.ALTERNATIVES) && !query.countries().isEmpty()) {
            boolean anySnapshot = false;
            boolean anyMatched = false;
            for (String country : query.countries()) {
                ProductCatalogService.AdviceSnapshot candidateSnapshot;
                try {
                    candidateSnapshot = fetchCountryProbeSnapshot(country, query, requirements);
                } catch (DataAccessException | ApiException unavailable) {
                    return result(ProductAdvisor.Status.UNAVAILABLE, List.of(), Set.of());
                }
                if (candidateSnapshot == null) continue;
                anySnapshot = true;
                if (candidateSnapshot.availability() == ProductCatalogService.Availability.UNAVAILABLE) {
                    return result(ProductAdvisor.Status.UNAVAILABLE, List.of(), Set.of());
                }
                if (candidateSnapshot.availability() == ProductCatalogService.Availability.STALE) {
                    return result(ProductAdvisor.Status.STALE, List.of(), Set.of());
                }
                final ProductSalesRequirements verifiedReq = requirements;
                boolean matched = candidateSnapshot.facts().stream()
                        .filter(ProductQuality::eligible)
                        .filter(verifiedReq::matches)
                        .anyMatch(fact -> query.data() == null || query.data().matches(fact));
                if (matched) {
                    anyMatched = true;
                    break;
                }
            }
            if (anySnapshot && !anyMatched) {
                return result(ProductAdvisor.Status.NO_MATCHES, List.of(), Set.of(), query.info());
            }
        }
        // Missing customer facts are resolved before any product lookup or model call.
        if (hasBlockingDetails) {
            return result(ProductAdvisor.Status.NEEDS_DETAILS, List.of(), query.details(), query.info());
        }
        List<String> previousDisplayed = query.continuation() == null ? List.of() : query.continuation().displayedSkus();
        boolean strictPriceSelection = query.priceChoice() != null
                || (query.selectionPreference() == ProductSelection.Preference.HIGHEST_PRICE && !previousDisplayed.isEmpty());
        if (strictPriceSelection && (previousDisplayed.isEmpty()
                || !query.continuation().displayedQuoteSignatures().keySet().containsAll(previousDisplayed))) {
            return result(ProductAdvisor.Status.NEEDS_DETAILS, List.of(), Set.of(ProductAdvisor.Detail.SELECTION), query.info());
        }
        boolean useDisplayedForPreference = strictPriceSelection || query.selectionPreference() != ProductSelection.Preference.NONE
                && query.sku() == null && query.comparisonSkus().isEmpty() && !previousDisplayed.isEmpty();
        ProductCatalogService.AdviceSnapshot snapshot;
        try {
            snapshot = useDisplayedForPreference
                    ? fetchPreferenceSnapshot(query, requirements, previousDisplayed)
                    : fetchAdviceSnapshot(query, requirements);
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
                .filter(fact -> (!useDisplayedForPreference && query.comparisonSkus().isEmpty())
                        || ((query.countries().isEmpty() || fact.countryCodes().containsAll(query.countries()))
                                && (query.days() == null || (fact.validityDays() != null && fact.validityDays() >= query.days()))
                                && (query.budget() == null || (fact.sellingPrice() != null
                                        && query.budget().currencyCode().equals(fact.currencyCode())
                                        && fact.sellingPrice().compareTo(query.budget().amount()) <= 0))))
                .filter(fact -> query.data() == null || query.data().matches(fact))
                .filter(fact -> !strictPriceSelection || previousDisplayed.contains(fact.sku())).toList();
        if (strictPriceSelection) {
            List<ProductFacts> selected = selectDisplayedPrice(query, verified);
            if (selected.isEmpty()) {
                return result(ProductAdvisor.Status.NEEDS_DETAILS, List.of(), Set.of(ProductAdvisor.Detail.SELECTION), query.info());
            }
            verified = selected;
        } else if (query.details().contains(ProductAdvisor.Detail.ORDER_SELECTION) && query.continuation() != null
                && verified.stream().anyMatch(fact -> {
                    String displayed = query.continuation().displayedQuoteSignatures().get(fact.sku());
                    return displayed != null && !displayed.equals(ProductSelection.quoteSignature(fact));
                })) {
            return result(ProductAdvisor.Status.NEEDS_DETAILS, List.of(), Set.of(ProductAdvisor.Detail.SELECTION), query.info());
        }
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
            details.remove(ProductAdvisor.Detail.ORDER_SELECTION);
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

        if (!strictPriceSelection && query.selectionPreference() != ProductSelection.Preference.NONE && !verified.isEmpty()) {
            Optional<ProductFacts> winner = selectPreferenceWinner(verified, query.selectionPreference());
            if (winner.isPresent()) {
                verified = List.of(winner.get());
            } else if (verified.size() > 1 && query.details().contains(ProductAdvisor.Detail.ORDER_SELECTION)) {
                ProductAdvisor.Detail missingDetail = (query.selectionPreference() == ProductSelection.Preference.CHEAPEST
                        || query.selectionPreference() == ProductSelection.Preference.HIGHEST_PRICE)
                        && distinctCurrencies(verified).size() > 1
                        ? ProductAdvisor.Detail.BUDGET_CURRENCY
                        : ProductAdvisor.Detail.SELECTION;
                return result(ProductAdvisor.Status.NEEDS_DETAILS, List.of(), Set.of(missingDetail), query.info());
            }
        }
        if (query.details().contains(ProductAdvisor.Detail.ORDER_SELECTION) && verified.size() > 1
                && query.sku() == null && query.selectionPreference() == ProductSelection.Preference.NONE) {
            return result(ProductAdvisor.Status.NEEDS_DETAILS, List.of(), Set.of(ProductAdvisor.Detail.SELECTION), query.info());
        }

        Set<ProductAdvisor.Detail> details = new HashSet<>(query.details());
        if (verified.isEmpty()) {
            details.remove(ProductAdvisor.Detail.ORDER_SELECTION);
        }
        if (details.contains(ProductAdvisor.Detail.BROWSE) && verified.size() > 6) {
            details.add(ProductAdvisor.Detail.BROWSE_MORE);
        }
        int limit = details.contains(ProductAdvisor.Detail.ORDER_SELECTION) ? 1
                : (details.contains(ProductAdvisor.Detail.BROWSE) || details.contains(ProductAdvisor.Detail.COMPARISON) || query.sku() != null ? 6 : 3);
        List<ProductFacts> options = verified.stream().limit(limit).toList();
        return result(
                details.contains(ProductAdvisor.Detail.DATE_RANGE) ? ProductAdvisor.Status.NEEDS_DETAILS : verified.isEmpty() ? ProductAdvisor.Status.NO_MATCHES : ProductAdvisor.Status.MATCHES,
                options, details, query.info()
        );
    }

    public ProductAdvisor.Grounding finalizeGrounding(ProductQueryParser.Query query, ProductAdvisor.Grounding answer) {
        boolean orderSelected = answer.isOrderSelection();
        boolean displayed = answer.status() == ProductAdvisor.Status.MATCHES
                || answer.status() == ProductAdvisor.Status.NEEDS_DETAILS
                && answer.details().contains(ProductAdvisor.Detail.DATE_RANGE)
                && !answer.details().contains(ProductAdvisor.Detail.SHORTER_VALIDITY);
        List<String> previousDisplayed = query.continuation() == null ? List.of() : query.continuation().displayedSkus();
        List<String> skus;
        if (orderSelected) {
            String selectedSku = answer.facts().getFirst().sku();
            skus = previousDisplayed.isEmpty() ? List.of(selectedSku) : previousDisplayed;
        } else if (query.ordinalSelected() && !previousDisplayed.isEmpty()) {
            skus = previousDisplayed;
        } else if (answer.status() == ProductAdvisor.Status.NEEDS_DETAILS
                && answer.details().contains(ProductAdvisor.Detail.SELECTION)
                && !previousDisplayed.isEmpty()) {
            skus = previousDisplayed;
        } else if (displayed) {
            skus = answer.facts().stream().map(ProductFacts::sku).toList();
        } else if (answer.status() == ProductAdvisor.Status.NONE && query.continuation() != null) {
            skus = previousDisplayed;
        } else {
            skus = List.of();
        }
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
            if (orderSelected) {
                continuation = continuation.withSelectedSku(answer.facts().getFirst().sku());
            }
            continuation = continuation.withDisplayedSkus(skus);
            if (displayed) {
                Map<String, String> signatures = new LinkedHashMap<>(continuation.displayedQuoteSignatures());
                for (ProductFacts fact : answer.facts()) {
                    String signature = ProductSelection.quoteSignature(fact);
                    if (signature != null) signatures.put(fact.sku(), signature);
                    else signatures.remove(fact.sku());
                }
                continuation = continuation.withDisplayedQuoteSignatures(signatures);
            }
        }
        return answer.continuing(continuation);
    }

    public ProductAdvisor.Grounding result(ProductAdvisor.Status status, List<ProductFacts> facts, Set<ProductAdvisor.Detail> details) {
        return result(status, facts, details, ProductAdvisor.RequestInfo.empty());
    }

    public ProductAdvisor.Grounding result(ProductAdvisor.Status status, List<ProductFacts> facts,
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

    private ProductCatalogService.AdviceSnapshot fetchPreferenceSnapshot(ProductQueryParser.Query query,
                                                                       ProductSalesRequirements requirements,
                                                                       List<String> previousDisplayed) {
        if (previousDisplayed.size() == 1) {
            String singleSku = previousDisplayed.getFirst();
            if (requirements.filtersCatalogue()) {
                return catalog.adviceSnapshot(query.countries(), query.days(), query.budget(), singleSku, query.data(), requirements);
            }
            return query.data() == null
                    ? catalog.adviceSnapshot(query.countries(), query.days(), query.budget(), singleSku)
                    : catalog.adviceSnapshot(query.countries(), query.days(), query.budget(), singleSku, query.data());
        }
        if (previousDisplayed.size() <= 6) {
            ProductCatalogService.AdviceSnapshot reverified = catalog.comparisonSnapshot(previousDisplayed);
            if (reverified != null) {
                return reverified;
            }
        }
        return fetchAdviceSnapshot(query, requirements);
    }

    private static Set<String> distinctCurrencies(List<ProductFacts> facts) {
        Set<String> currencies = new LinkedHashSet<>();
        for (ProductFacts fact : facts) {
            if (fact.sellingPrice() != null && fact.currencyCode() != null) {
                currencies.add(fact.currencyCode());
            }
        }
        return currencies;
    }

    private static List<ProductFacts> selectDisplayedPrice(ProductQueryParser.Query query, List<ProductFacts> verified) {
        var previous = query.continuation();
        if (verified.size() != previous.displayedSkus().size()
                || verified.stream().anyMatch(fact -> !Objects.equals(
                    previous.displayedQuoteSignatures().get(fact.sku()), ProductSelection.quoteSignature(fact)))) {
            return List.of();
        }
        List<ProductFacts> matching = verified;
        if (query.selectionPreference() == ProductSelection.Preference.HIGHEST_PRICE) {
            List<ProductFacts> priced = verified.stream()
                    .filter(fact -> fact.sellingPrice() != null && fact.currencyCode() != null)
                    .toList();
            if (priced.isEmpty() || distinctCurrencies(priced).size() != 1) return List.of();
            BigDecimal max = priced.stream().map(ProductFacts::sellingPrice).max(BigDecimal::compareTo).orElseThrow();
            matching = priced.stream().filter(fact -> fact.sellingPrice().compareTo(max) == 0).toList();
        }
        if (query.priceChoice() != null) matching = matching.stream().filter(query.priceChoice()::matches).toList();
        if (query.sku() != null) matching = matching.stream().filter(fact -> fact.sku().equalsIgnoreCase(query.sku())).toList();
        return matching.size() == 1 ? matching : List.of();
    }

    private static Optional<ProductFacts> selectPreferenceWinner(List<ProductFacts> verified, ProductSelection.Preference preference) {
        if (verified.isEmpty()) return Optional.empty();
        if (preference == ProductSelection.Preference.CHEAPEST) {
            List<ProductFacts> priced = verified.stream()
                    .filter(f -> f.sellingPrice() != null && f.currencyCode() != null)
                    .toList();
            if (priced.isEmpty()) return Optional.empty();
            if (distinctCurrencies(priced).size() != 1) return Optional.empty();
            return priced.stream().min(Comparator
                    .comparing(ProductFacts::sellingPrice)
                    .thenComparing(ProductMatchEvaluator::compareDataDescending)
                    .thenComparing(ProductFacts::sku));
        }
        if (preference == ProductSelection.Preference.HIGHEST_DATA) {
            List<ProductFacts> withData = verified.stream()
                    .filter(f -> f.data() != null && (f.data().unlimited() || dataMb(f.data()) != null))
                    .toList();
            if (withData.isEmpty()) return Optional.empty();
            return withData.stream().min((a, b) -> {
                int dataCmp = compareDataDescending(a, b);
                if (dataCmp != 0) return dataCmp;
                int priceCmp = comparePriceAscending(a, b);
                if (priceCmp != 0) return priceCmp;
                return a.sku().compareTo(b.sku());
            });
        }
        if (preference == ProductSelection.Preference.HIGHEST_PRICE) {
            List<ProductFacts> priced = verified.stream()
                    .filter(f -> f.sellingPrice() != null && f.currencyCode() != null)
                    .toList();
            if (priced.isEmpty() || distinctCurrencies(priced).size() != 1) return Optional.empty();
            return priced.stream().min(Comparator
                    .comparing(ProductFacts::sellingPrice, Comparator.reverseOrder())
                    .thenComparing(ProductMatchEvaluator::compareDataDescending)
                    .thenComparing(ProductFacts::sku));
        }
        return Optional.empty();
    }

    private static int compareDataDescending(ProductFacts a, ProductFacts b) {
        boolean aUnlimited = a.data() != null && a.data().unlimited();
        boolean bUnlimited = b.data() != null && b.data().unlimited();
        if (aUnlimited != bUnlimited) return aUnlimited ? -1 : 1;
        BigDecimal aMb = dataMb(a.data());
        BigDecimal bMb = dataMb(b.data());
        if (aMb == null && bMb == null) return 0;
        if (aMb == null) return 1;
        if (bMb == null) return -1;
        return bMb.compareTo(aMb);
    }

    private static int comparePriceAscending(ProductFacts a, ProductFacts b) {
        if (a.sellingPrice() == null && b.sellingPrice() == null) return 0;
        if (a.sellingPrice() == null) return 1;
        if (b.sellingPrice() == null) return -1;
        if (a.currencyCode() != null && b.currencyCode() != null && !a.currencyCode().equals(b.currencyCode())) {
            return 0;
        }
        return a.sellingPrice().compareTo(b.sellingPrice());
    }

    private static BigDecimal dataMb(ProductFacts.DataAllowance data) {
        if (data == null || data.unlimited() || data.amount() == null || data.unit() == null) return null;
        return switch (data.unit().toUpperCase(Locale.ROOT)) {
            case "MB" -> data.amount();
            case "GB" -> data.amount().multiply(BigDecimal.valueOf(1024));
            case "TB" -> data.amount().multiply(BigDecimal.valueOf(1024L * 1024L));
            default -> null;
        };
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

    private ProductCatalogService.AdviceSnapshot fetchCountryProbeSnapshot(String country,
                                                                           ProductQueryParser.Query query,
                                                                           ProductSalesRequirements requirements) {
        Set<String> singleCountry = Set.of(country);
        if (requirements.filtersCatalogue()) {
            return catalog.adviceSnapshot(singleCountry, query.days(), query.budget(), null, query.data(), requirements);
        }
        return query.data() == null
                ? catalog.adviceSnapshot(singleCountry, query.days(), query.budget(), null)
                : catalog.adviceSnapshot(singleCountry, query.days(), query.budget(), null, query.data());
    }
}
