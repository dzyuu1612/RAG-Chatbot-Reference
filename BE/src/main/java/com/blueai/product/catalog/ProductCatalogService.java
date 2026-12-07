package com.blueai.product.catalog;

import com.blueai.product.sync.BluecomProductClient;
import com.blueai.product.model.Product;
import com.blueai.product.model.ProductDataRequirement;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.config.ProductProperties;
import com.blueai.product.repository.ProductRepository;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.auth.exception.ApiException;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;

@Service
public class ProductCatalogService {
    private final ProductRepository repository;
    private final BluecomProductClient client;
    private final ProductProperties properties;
    private final ObjectMapper mapper;
    private final TransactionTemplate transaction;
    private final ReentrantLock syncLock = new ReentrantLock();
    public ProductCatalogService(ProductRepository repository, BluecomProductClient client, ProductProperties properties,
                                 ObjectMapper mapper, org.springframework.transaction.PlatformTransactionManager manager) {
        this.repository = repository; this.client = client; this.properties = properties;
        this.mapper = mapper.copy().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        transaction = new TransactionTemplate(manager);
    }
    public record Summary(long available, Instant lastSyncedAt, boolean configured, String source, boolean syncing) { }
    public record PageResult(List<JsonNode> items, long total, int page, int size, int totalPages) {
        public PageResult { items = List.copyOf(items); }
    }
    public enum Availability { READY, UNAVAILABLE, STALE }
    public enum SortOrder { PRICE_ASC, PRICE_DESC, PRICE_SPREAD, DATA_DESC, VALIDITY_ASC }
    public record AdviceSnapshot(Availability availability, List<ProductFacts> facts, List<ProductFacts> shorterPlans) {
        public AdviceSnapshot { facts = List.copyOf(facts); shorterPlans=List.copyOf(shorterPlans); }
        public AdviceSnapshot(Availability availability,List<ProductFacts> facts) { this(availability,facts,List.of()); }
    }
    public record Budget(BigDecimal amount, String currencyCode) { }

    public Summary summary() {
        Product latest = currentSourceLatest();
        long count = latest == null ? 0 : repository.count((root, query, cb) -> cb.and(
                cb.isTrue(root.get("available")), cb.equal(root.get("snapshotId"), latest.getSnapshotId())));
        return new Summary(count, latest == null ? null : latest.getSyncedAt(), properties.configured(),
                latest == null ? null : latest.getSourceBaseUrl(), syncLock.isLocked());
    }
    public Summary sync() {
        if (!syncLock.tryLock()) throw new ApiException(HttpStatus.CONFLICT, "PRODUCT_SYNC_RUNNING", "Đang đồng bộ danh mục sản phẩm.");
        try {
            String source = properties.sourceBaseUrl(), environment = properties.sourceEnvironment();
            List<JsonNode> incoming = client.fetchAll();
            BluecomProductClient.validateRecords(incoming);
            if (incoming.isEmpty()) throw new ApiException(HttpStatus.BAD_GATEWAY, "PRODUCT_CATALOG_EMPTY",
                    "Danh mục đối tác đang trống; giữ nguyên bản đồng bộ trước để kiểm tra.");
            if (source == null || !Objects.equals(source, properties.sourceBaseUrl())
                    || !Objects.equals(environment, properties.sourceEnvironment()))
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PRODUCT_SOURCE_CHANGED", "Nguồn sản phẩm đã thay đổi trong lúc đồng bộ.");
            Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            String snapshotId = UUID.randomUUID().toString();
            transaction.executeWithoutResult(status -> {
                Map<String, Product> existing = new HashMap<>();
                repository.findAll().forEach(product -> existing.put(product.getSku(), product));
                List<Product> products = new ArrayList<>();
                for (JsonNode item : incoming) {
                    JsonNode extra = item.path("extraData");
                    Set<String> countries = ProductPublicProjection.countries(extra);
                    StringBuilder search = new StringBuilder(item.path("sku").textValue()).append(' ')
                            .append(item.path("name").textValue()).append(' ').append(item.path("regional").asText(""));
                    for (String code : countries) {
                        Locale country = new Locale.Builder().setRegion(code).build();
                        for (Locale language : List.of(Locale.ENGLISH, Locale.forLanguageTag("vi"), Locale.SIMPLIFIED_CHINESE, Locale.TRADITIONAL_CHINESE, Locale.JAPANESE, Locale.KOREAN, Locale.FRENCH, Locale.GERMAN, Locale.ITALIAN, Locale.forLanguageTag("es-ES"), Locale.forLanguageTag("pt-PT"), Locale.forLanguageTag("hi-IN"), Locale.forLanguageTag("lo-LA"), Locale.forLanguageTag("km-KH"), Locale.forLanguageTag("ar-SA")))
                            search.append(' ').append(country.getDisplayCountry(language));
                    }
                    String sku = item.path("sku").textValue();
                    Product product = existing.getOrDefault(sku, new Product(sku));
                    product.update(item.path("name").textValue(), item.path("regional").asText(null),
                            decimal(item,"price"), decimal(item,"sellingPrice"), ProductPublicProjection.currency(item.path("currencyCode")),
                            validityDays(extra), extra.path("volume").isValueNode() ? extra.path("volume").asText(null) : null,
                            item.toString(), normalize(search.toString()), "|" + String.join("|", countries) + "|", now);
                    product.setProvenance(source, environment, snapshotId);
                    products.add(product);
                }
                repository.saveAllAndFlush(products);
                repository.deactivateOtherSnapshots(snapshotId);
            });
        } finally { syncLock.unlock(); }
        return summary();
    }

    public boolean publicAdviceEnabled() { return properties.isPublicAdviceEnabled(); }
    public boolean integrationConfigured() { return properties.configured(); }
    public boolean requiresVerifiedCatalog() { return properties.isRequireVerifiedCatalog(); }
    public boolean llmCatalogFallbackEnabled() { return properties.isLlmCatalogFallbackEnabled(); }

    /** One bounded database snapshot supplies the immutable facts, renderer and evidence for a turn. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdviceSnapshot adviceSnapshot(Set<String> countries, Integer days, Budget budget, String exactSku) {
        return adviceSnapshot(countries,days,budget,exactSku,null);
    }
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdviceSnapshot adviceSnapshot(Set<String> countries,Integer days,Budget budget,String exactSku,ProductDataRequirement data) {
        return adviceSnapshot(countries,days,budget,exactSku,data,ProductSalesRequirements.empty());
    }
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdviceSnapshot adviceSnapshot(Set<String> countries,Integer days,Budget budget,String exactSku,ProductDataRequirement data,ProductSalesRequirements requirements) {
        String singleCountry = null;
        if (exactSku == null && countries != null && countries.size() == 1) {
            String candidate = countries.iterator().next();
            if (candidate != null && !candidate.isBlank()) {
                singleCountry = candidate.strip().toUpperCase(Locale.ROOT);
            }
        }
        return filteredAdviceSnapshot(days, budget, data, requirements, exactSku == null, singleCountry, (root, cb) -> {
            var predicates = new ArrayList<jakarta.persistence.criteria.Predicate>();
            if (countries != null) {
                for (String country : countries) predicates.add(cb.like(root.get("locationCodes"), "%|" + country + "|%"));
            }
            if (exactSku != null) predicates.add(cb.equal(cb.upper(root.get("sku")), exactSku.toUpperCase(Locale.ROOT)));
            return predicates;
        });
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdviceSnapshot adviceSnapshotByRegion(String region, Integer days, Budget budget, ProductDataRequirement data, ProductSalesRequirements requirements) {
        if (region == null || region.isBlank()) {
            return filteredAdviceSnapshot(days, budget, data, requirements, false, null, null);
        }
        String normalizedRegion = region.strip().toLowerCase(Locale.ROOT);
        return filteredAdviceSnapshot(days, budget, data, requirements, true, null,
                (root, cb) -> List.of(cb.equal(cb.lower(root.get("region")), normalizedRegion)));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdviceSnapshot adviceSnapshotByBundle(String bundleQuery, Integer days, Budget budget, ProductDataRequirement data, ProductSalesRequirements requirements) {
        String normalized = bundleQuery == null ? "" : normalize(bundleQuery).strip();
        if (normalized.isEmpty()) {
            return filteredAdviceSnapshot(days, budget, data, requirements, false, null, null);
        }
        String escaped = escapeLike(normalized);
        return filteredAdviceSnapshot(days, budget, data, requirements, true, null,
                (root, cb) -> List.of(cb.like(root.get("searchText"), "%" + escaped + "%", '\\')));
    }

    @FunctionalInterface
    private interface ExtraPredicates {
        public List<jakarta.persistence.criteria.Predicate> build(
                jakarta.persistence.criteria.Root<Product> root,
                jakarta.persistence.criteria.CriteriaBuilder cb);
    }

    private AdviceSnapshot filteredAdviceSnapshot(
            Integer days,
            Budget budget,
            ProductDataRequirement data,
            ProductSalesRequirements requirements,
            boolean allowShorter,
            String singleCountry,
            ExtraPredicates extraPredicates) {
        if (!properties.adviceConfigured()) return new AdviceSnapshot(Availability.UNAVAILABLE, List.of());
        if (budget != null && !properties.isSellingPriceCurrencyConfirmed())
            return new AdviceSnapshot(Availability.UNAVAILABLE, List.of());
        Product latest = currentSourceLatest();
        if (latest == null || latest.getSnapshotId() == null) return new AdviceSnapshot(Availability.UNAVAILABLE, List.of());
        if (!fresh(latest)) return new AdviceSnapshot(Availability.STALE, List.of());
        if (extraPredicates == null) return new AdviceSnapshot(Availability.READY, List.of());
        ProductSalesRequirements effectiveRequirements = requirements == null ? ProductSalesRequirements.empty() : requirements;
        Sort priceAscSort = Sort.by("currencyCode", "sellingPrice", "sku");
        if (singleCountry != null) {
            Specification<Product> singleBase = adviceSnapshotBaseSpec(
                    latest, budget, (root, cb) -> List.of(cb.equal(root.get("locationCodes"), "|" + singleCountry + "|")));
            Specification<Product> singleSpec = days == null ? singleBase
                    : singleBase.and((root, query, cb) -> cb.greaterThanOrEqualTo(root.get("durationDays"), days));
            List<ProductFacts> singleFacts = eligible(singleSpec, priceAscSort, data, effectiveRequirements);
            if (singleFacts.size() >= 6) {
                return new AdviceSnapshot(Availability.READY, singleFacts);
            }
            if (!singleFacts.isEmpty()) {
                Specification<Product> base = adviceSnapshotBaseSpec(latest, budget, extraPredicates);
                Specification<Product> spec = days == null ? base
                        : base.and((root, query, cb) -> cb.greaterThanOrEqualTo(root.get("durationDays"), days));
                List<ProductFacts> allMatches = eligible(spec, priceAscSort, data, effectiveRequirements);
                return new AdviceSnapshot(Availability.READY, mergeSingleCountryFirst(singleFacts, allMatches, 6));
            }
        }
        Specification<Product> base = adviceSnapshotBaseSpec(latest, budget, extraPredicates);
        Specification<Product> spec = days == null ? base : base.and((root, query, cb) -> cb.greaterThanOrEqualTo(root.get("durationDays"), days));
        List<ProductFacts> eligible = eligible(spec, priceAscSort, data, effectiveRequirements);
        List<ProductFacts> shorter = List.of();
        if (eligible.isEmpty() && days != null && days > 0 && allowShorter) {
            var shorterSpec = base.and((root, query, cb) -> cb.and(cb.greaterThan(root.get("durationDays"), 0), cb.lessThan(root.get("durationDays"), days)));
            shorter = eligible(shorterSpec, Sort.by(Sort.Order.desc("durationDays"), Sort.Order.asc("currencyCode"), Sort.Order.asc("sellingPrice"), Sort.Order.asc("sku")), data, effectiveRequirements);
        }
        return new AdviceSnapshot(Availability.READY, eligible, shorter);
    }

    private static List<ProductFacts> mergeSingleCountryFirst(
            List<ProductFacts> singleFacts, List<ProductFacts> allMatches, int limit) {
        Map<String, ProductFacts> ordered = new LinkedHashMap<>();
        for (ProductFacts fact : singleFacts) {
            if (ordered.size() >= limit) break;
            ordered.putIfAbsent(fact.sku(), fact);
        }
        for (ProductFacts fact : allMatches) {
            if (ordered.size() >= limit) break;
            ordered.putIfAbsent(fact.sku(), fact);
        }
        return List.copyOf(ordered.values());
    }

    private Specification<Product> adviceSnapshotBaseSpec(Product latest, Budget budget, ExtraPredicates extraPredicates) {
        return currentSourceSpec().and((root, query, cb) -> {
            var predicates = new ArrayList<jakarta.persistence.criteria.Predicate>();
            predicates.add(cb.equal(root.get("snapshotId"), latest.getSnapshotId()));
            predicates.addAll(extraPredicates.build(root, cb));
            if (budget != null) {
                predicates.add(cb.equal(root.get("currencyCode"), budget.currencyCode()));
                predicates.add(cb.lessThanOrEqualTo(root.get("sellingPrice"), budget.amount()));
            }
            return cb.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
        });
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdviceSnapshot browseSnapshot(Set<String> countries,Integer days,Budget budget,ProductDataRequirement data,ProductSalesRequirements requirements,int page) {
        if(page<0||page>100||!properties.adviceConfigured()||budget!=null&&!properties.isSellingPriceCurrencyConfirmed())
            return new AdviceSnapshot(Availability.UNAVAILABLE,List.of());
        Product latest=currentSourceLatest();
        if(latest==null||latest.getSnapshotId()==null)return new AdviceSnapshot(Availability.UNAVAILABLE,List.of());
        if(!fresh(latest))return new AdviceSnapshot(Availability.STALE,List.of());
        Specification<Product> spec=currentSourceSpec().and((root,q,cb)->{
            var conditions=new ArrayList<jakarta.persistence.criteria.Predicate>();
            conditions.add(cb.equal(root.get("snapshotId"),latest.getSnapshotId()));
            for(String country:countries)conditions.add(cb.like(root.get("locationCodes"),"%|"+country+"|%"));
            if(days!=null)conditions.add(cb.greaterThanOrEqualTo(root.get("durationDays"),days));
            if(budget!=null){conditions.add(cb.equal(root.get("currencyCode"),budget.currencyCode()));conditions.add(cb.lessThanOrEqualTo(root.get("sellingPrice"),budget.amount()));}
            return cb.and(conditions.toArray(jakarta.persistence.criteria.Predicate[]::new));
        });
        // Seven verified rows provide six visible items and a truthful next-page indicator.
        return new AdviceSnapshot(Availability.READY,eligible(spec,Sort.by("currencyCode","sellingPrice","sku"),data,requirements,page*6,7));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdviceSnapshot comparisonSnapshot(List<String> skus) {
        if(!properties.adviceConfigured()||skus.size()<2||skus.size()>6)return new AdviceSnapshot(Availability.UNAVAILABLE,List.of());
        Product latest=currentSourceLatest();
        if(latest==null||latest.getSnapshotId()==null)return new AdviceSnapshot(Availability.UNAVAILABLE,List.of());
        if(!fresh(latest))return new AdviceSnapshot(Availability.STALE,List.of());
        Specification<Product> spec=currentSourceSpec().and((root,q,cb)->cb.and(cb.equal(root.get("snapshotId"),latest.getSnapshotId()),cb.upper(root.get("sku")).in(skus.stream().map(s->s.toUpperCase(Locale.ROOT)).toList())));
        List<ProductFacts> facts=eligible(spec,Sort.by("currencyCode","sellingPrice","sku"),null,ProductSalesRequirements.empty());
        return new AdviceSnapshot(Availability.READY,skus.stream().flatMap(sku->facts.stream().filter(f->f.sku().equalsIgnoreCase(sku))).toList());
    }

    /** Bounded read-only SKU lookup (1..6 SKUs) preserving requested order; never exposes wholesale price. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdviceSnapshot snapshotBySkus(List<String> skus) {
        if (!properties.adviceConfigured() || skus == null || skus.isEmpty() || skus.size() > 6) {
            return new AdviceSnapshot(Availability.UNAVAILABLE, List.of());
        }
        List<String> requested = skus.stream()
                .filter(Objects::nonNull)
                .map(String::strip)
                .filter(s -> !s.isEmpty())
                .toList();
        if (requested.isEmpty()) {
            return new AdviceSnapshot(Availability.UNAVAILABLE, List.of());
        }
        Product latest = currentSourceLatest();
        if (latest == null || latest.getSnapshotId() == null) {
            return new AdviceSnapshot(Availability.UNAVAILABLE, List.of());
        }
        if (!fresh(latest)) {
            return new AdviceSnapshot(Availability.STALE, List.of());
        }
        Specification<Product> spec = currentSourceSpec().and((root, q, cb) -> cb.and(
                cb.equal(root.get("snapshotId"), latest.getSnapshotId()),
                cb.upper(root.get("sku")).in(requested.stream().map(s -> s.toUpperCase(Locale.ROOT)).toList())));
        List<ProductFacts> facts = eligible(spec, Sort.by("currencyCode", "sellingPrice", "sku"), null, ProductSalesRequirements.empty());
        return new AdviceSnapshot(Availability.READY,
                requested.stream().flatMap(sku -> facts.stream().filter(f -> f.sku().equalsIgnoreCase(sku))).toList());
    }

    /** Bounded read-only catalog search for LLM tool resolution; never exposes wholesale price. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdviceSnapshot searchForLlmTool(
            Set<String> countries,
            String region,
            String bundleQuery,
            Integer minDays,
            Budget maxBudget,
            ProductDataRequirement data,
            ProductSalesRequirements requirements,
            SortOrder sortOrder,
            int limit) {
        return searchForLlmTool(countries, region, bundleQuery, minDays, maxBudget, data, requirements, sortOrder, limit, false);
    }

    /** Bounded read-only catalog search for LLM tool resolution with optional single-country priority. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdviceSnapshot searchForLlmTool(
            Set<String> countries,
            String region,
            String bundleQuery,
            Integer minDays,
            Budget maxBudget,
            ProductDataRequirement data,
            ProductSalesRequirements requirements,
            SortOrder sortOrder,
            int limit,
            boolean preferSingleCountry) {
        if (!properties.adviceConfigured()) {
            return new AdviceSnapshot(Availability.UNAVAILABLE, List.of());
        }
        if (maxBudget != null && !properties.isSellingPriceCurrencyConfirmed()) {
            return new AdviceSnapshot(Availability.UNAVAILABLE, List.of());
        }
        Product latest = currentSourceLatest();
        if (latest == null || latest.getSnapshotId() == null) {
            return new AdviceSnapshot(Availability.UNAVAILABLE, List.of());
        }
        if (!fresh(latest)) {
            return new AdviceSnapshot(Availability.STALE, List.of());
        }
        int boundedLimit = Math.max(1, Math.min(6, limit));
        ProductSalesRequirements effectiveRequirements = requirements == null ? ProductSalesRequirements.empty() : requirements;
        SortOrder effectiveSort = sortOrder == null ? SortOrder.PRICE_ASC : sortOrder;
        String normalizedBundle = bundleQuery == null ? "" : normalize(bundleQuery).strip();
        String singleCountry = null;
        if (preferSingleCountry && countries != null && countries.size() == 1
                && (region == null || region.isBlank())
                && normalizedBundle.isEmpty()) {
            String candidate = countries.iterator().next();
            if (candidate != null && !candidate.isBlank()) {
                singleCountry = candidate.strip().toUpperCase(Locale.ROOT);
            }
        }
        if (singleCountry != null) {
            Specification<Product> singleSpec = buildSearchForLlmToolSpec(
                    latest.getSnapshotId(), null, singleCountry, region, normalizedBundle, minDays, maxBudget);
            List<ProductFacts> singleFacts = executeSearchForLlmTool(
                    singleSpec, boundedLimit, data, effectiveRequirements, effectiveSort);
            if (singleFacts.size() >= boundedLimit) {
                return new AdviceSnapshot(Availability.READY, singleFacts);
            }
            if (!singleFacts.isEmpty()) {
                Specification<Product> allSpec = buildSearchForLlmToolSpec(
                        latest.getSnapshotId(), countries, null, region, normalizedBundle, minDays, maxBudget);
                List<ProductFacts> allMatches = executeSearchForLlmTool(
                        allSpec, boundedLimit, data, effectiveRequirements, effectiveSort);
                return new AdviceSnapshot(Availability.READY, mergeSingleCountryFirst(singleFacts, allMatches, boundedLimit));
            }
        }
        Specification<Product> spec = buildSearchForLlmToolSpec(
                latest.getSnapshotId(), countries, null, region, normalizedBundle, minDays, maxBudget);
        return new AdviceSnapshot(Availability.READY,
                executeSearchForLlmTool(spec, boundedLimit, data, effectiveRequirements, effectiveSort));
    }

    private Specification<Product> buildSearchForLlmToolSpec(
            String snapshotId,
            Set<String> countries,
            String singleCountry,
            String region,
            String normalizedBundle,
            Integer minDays,
            Budget maxBudget) {
        return currentSourceSpec().and((root, query, cb) -> {
            var predicates = new ArrayList<jakarta.persistence.criteria.Predicate>();
            predicates.add(cb.equal(root.get("snapshotId"), snapshotId));
            if (singleCountry != null) {
                predicates.add(cb.equal(root.get("locationCodes"), "|" + singleCountry + "|"));
            } else if (countries != null) {
                for (String country : countries) {
                    if (country != null && !country.isBlank()) {
                        predicates.add(cb.like(root.get("locationCodes"), "%|" + country.strip().toUpperCase(Locale.ROOT) + "|%"));
                    }
                }
            }
            if (region != null && !region.isBlank()) {
                predicates.add(cb.equal(cb.lower(root.get("region")), region.strip().toLowerCase(Locale.ROOT)));
            }
            if (!normalizedBundle.isEmpty()) {
                predicates.add(cb.like(root.get("searchText"), "%" + escapeLike(normalizedBundle) + "%", '\\'));
            }
            if (minDays != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("durationDays"), minDays));
            }
            if (maxBudget != null) {
                predicates.add(cb.equal(root.get("currencyCode"), maxBudget.currencyCode()));
                predicates.add(cb.lessThanOrEqualTo(root.get("sellingPrice"), maxBudget.amount()));
            }
            return cb.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
        });
    }

    private List<ProductFacts> executeSearchForLlmTool(
            Specification<Product> spec,
            int boundedLimit,
            ProductDataRequirement data,
            ProductSalesRequirements effectiveRequirements,
            SortOrder effectiveSort) {
        if (effectiveSort == SortOrder.PRICE_SPREAD) {
            int cheapestCount = Math.max(1, boundedLimit / 2);
            int expensiveCount = Math.max(1, boundedLimit - cheapestCount);
            List<ProductFacts> cheapest = eligible(
                    spec, Sort.by("currencyCode", "sellingPrice", "sku"), data, effectiveRequirements, 0, cheapestCount);
            List<ProductFacts> expensive = eligible(
                    spec,
                    Sort.by(Sort.Order.asc("currencyCode"), Sort.Order.desc("sellingPrice"), Sort.Order.asc("sku")),
                    data, effectiveRequirements, 0, Math.max(expensiveCount, boundedLimit));
            Map<String, ProductFacts> merged = new LinkedHashMap<>();
            for (ProductFacts fact : cheapest) {
                merged.putIfAbsent(fact.sku(), fact);
            }
            for (ProductFacts fact : expensive) {
                if (merged.size() >= boundedLimit) break;
                merged.putIfAbsent(fact.sku(), fact);
            }
            return List.copyOf(merged.values());
        }
        if (effectiveSort == SortOrder.DATA_DESC) {
            List<ProductFacts> pool = new ArrayList<>(
                    eligible(spec, Sort.by("currencyCode", "sellingPrice", "sku"), data, effectiveRequirements, 0, 128));
            pool.sort(((Comparator<ProductFacts>) ProductCatalogService::compareDataDescending)
                    .thenComparing(ProductFacts::sellingPrice, Comparator.nullsLast(BigDecimal::compareTo))
                    .thenComparing(ProductFacts::sku, Comparator.nullsLast(String::compareTo)));
            return pool.stream().limit(boundedLimit).toList();
        }

        Sort sort = switch (effectiveSort) {
            case PRICE_ASC -> Sort.by("currencyCode", "sellingPrice", "sku");
            case PRICE_DESC -> Sort.by(Sort.Order.asc("currencyCode"), Sort.Order.desc("sellingPrice"), Sort.Order.asc("sku"));
            case VALIDITY_ASC -> Sort.by(
                    Sort.Order.asc("durationDays"),
                    Sort.Order.asc("currencyCode"),
                    Sort.Order.asc("sellingPrice"),
                    Sort.Order.asc("sku"));
            case PRICE_SPREAD, DATA_DESC -> throw new IllegalStateException("Handled above");
        };
        return eligible(spec, sort, data, effectiveRequirements, 0, boundedLimit);
    }

    private static int compareDataDescending(ProductFacts a, ProductFacts b) {
        boolean aUnlimited = a.data() != null && a.data().unlimited();
        boolean bUnlimited = b.data() != null && b.data().unlimited();
        if (aUnlimited != bUnlimited) return aUnlimited ? -1 : 1;
        BigDecimal aMb = normalizedMb(a.data());
        BigDecimal bMb = normalizedMb(b.data());
        if (aMb == null && bMb == null) return 0;
        if (aMb == null) return 1;
        if (bMb == null) return -1;
        return bMb.compareTo(aMb);
    }

    private static BigDecimal normalizedMb(ProductFacts.DataAllowance data) {
        if (data == null || data.unlimited() || data.amount() == null || data.unit() == null) return null;
        return switch (data.unit().toUpperCase(Locale.ROOT)) {
            case "MB" -> data.amount();
            case "GB" -> data.amount().multiply(BigDecimal.valueOf(1024));
            case "TB" -> data.amount().multiply(BigDecimal.valueOf(1024L * 1024L));
            default -> null;
        };
    }
    private List<ProductFacts> eligible(Specification<Product> spec,Sort sort,ProductDataRequirement data,ProductSalesRequirements requirements) {
        return eligible(spec,sort,data,requirements,0,6);
    }
    private List<ProductFacts> eligible(Specification<Product> spec,Sort sort,ProductDataRequirement data,ProductSalesRequirements requirements,int offset,int limit) {
        List<ProductFacts> eligible = new ArrayList<>();
        int skipped=0;
        // Scan beyond rejected cheapest rows, but bound work per chat request.
        for (int page = 0; page < 64 && eligible.size() < limit; page++) {
            Page<Product> found = repository.findAll(spec, PageRequest.of(page,256,sort));
            for(Product item:found) {
                var fact=facts(item);
                if(!ProductQuality.eligible(fact)||data!=null&&!data.matches(fact)||!requirements.matches(fact))continue;
                if(skipped++<offset)continue;
                eligible.add(fact);if(eligible.size()==limit)break;
            }
            if (!found.hasNext()) break;
        }
        return List.copyOf(eligible);
    }

    public PageResult search(String query, String country, Integer days, BigDecimal budget, int page, int size, boolean admin) {
        return search(query, country, days, budget, null, page, size, admin);
    }
    public PageResult search(String query, String country, Integer days, BigDecimal budget, String currency, int page, int size, boolean admin) {
        int limit = Math.max(1, Math.min(100, size));
        if ((budget != null || currency != null && !currency.isBlank()) && !properties.isSellingPriceCurrencyConfirmed())
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"PRODUCT_CURRENCY_UNVERIFIED","Chưa xác minh tiền tệ áp dụng cho giá bán lẻ của đối tác.");
        if (!admin && !properties.adviceConfigured()) return new PageResult(List.of(),0,Math.max(0,page),limit,0);
        Specification<Product> spec = (root, criteria, cb) -> {
            var predicates = new ArrayList<jakarta.persistence.criteria.Predicate>();
            predicates.add(cb.isTrue(root.get("available")));
            if (country != null && !country.isBlank()) predicates.add(cb.like(root.get("locationCodes"), "%|" + country.toUpperCase(Locale.ROOT) + "|%"));
            if (days != null) predicates.add(cb.greaterThanOrEqualTo(root.get("durationDays"), days));
            if (currency != null && !currency.isBlank()) predicates.add(cb.equal(root.get("currencyCode"), currency.strip().toUpperCase(Locale.ROOT)));
            if (budget != null) predicates.add(cb.lessThanOrEqualTo(root.get("sellingPrice"), budget));
            if (query != null && !query.isBlank()) {
                String term = escapeLike(normalize(query));
                predicates.add(cb.like(root.get("searchText"), "%" + term + "%", '\\'));
            }
            return cb.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
        };
        if (!admin) spec = spec.and(currentSourceSpec());
        Page<Product> found = repository.findAll(spec, PageRequest.of(Math.max(0,page),limit,Sort.by("currencyCode","sellingPrice","sku")));
        return new PageResult(found.stream().map(product -> view(product,admin)).toList(),found.getTotalElements(),found.getNumber(),limit,found.getTotalPages());
    }
    public JsonNode detail(String sku, boolean admin) {
        Product product = repository.findById(sku).filter(Product::isAvailable).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND,"PRODUCT_NOT_FOUND","Không tìm thấy sản phẩm trong danh mục hiện tại."));
        if (!admin && (!properties.adviceConfigured() || !sameSource(product) || !fresh(product)))
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"PRODUCT_CATALOG_UNAVAILABLE","Chưa thể xác minh dữ liệu sản phẩm hiện tại.");
        return view(product,admin);
    }
    private JsonNode view(Product product, boolean admin) {
        ObjectNode raw = payload(product);
        ObjectNode data = admin ? raw : ProductPublicProjection.project(mapper,raw);
        if (admin) {
            Set<String> issues = ProductQuality.issues(facts(product));
            data.put("adviceEligible",issues.isEmpty());
            var reasons = data.putArray("adviceExclusionReasons");
            issues.forEach(reasons::add);
        }
        if (!admin && !properties.isSellingPriceCurrencyConfirmed()) data.remove("currencyCode");
        data.put("syncedAt",product.getSyncedAt().toString());
        data.put("available",product.isAvailable());
        data.put("sourceBaseUrl",product.getSourceBaseUrl());
        data.put("sourceEnvironment",product.getSourceEnvironment());
        data.put("snapshotId",product.getSnapshotId());
        return data;
    }
    private ObjectNode payload(Product product) {
        try { return (ObjectNode)mapper.readTree(product.getPayload()); }
        catch (com.fasterxml.jackson.core.JsonProcessingException | ClassCastException invalid) {
            throw new IllegalStateException("Invalid stored product",invalid);
        }
    }
    private ProductFacts facts(Product product) {
        JsonNode extra = ProductPublicProjection.project(mapper,payload(product)).path("extraData");
        ProductFacts.DataAllowance data = null;
        // Bluecom package documentation: volume is a numeric MB string or "unlimited"; dataType 1=TOTAL, 2=DAILY.
        ProductFacts.DataAllowance.Period period = extra.path("dataType").isIntegralNumber() && extra.path("dataType").canConvertToInt() ? switch (extra.path("dataType").intValue()) {
            case 1 -> ProductFacts.DataAllowance.Period.TOTAL;
            case 2 -> ProductFacts.DataAllowance.Period.DAILY;
            default -> ProductFacts.DataAllowance.Period.UNKNOWN;
        } : ProductFacts.DataAllowance.Period.UNKNOWN;
        String volume = extra.path("volume").asText("");
        if ("unlimited".equalsIgnoreCase(volume))
            data = new ProductFacts.DataAllowance(null,"MB",period,true);
        else if (volume.matches("\\d+(?:\\.\\d{1,6})?")) try {
            BigDecimal amount = new BigDecimal(volume);
            if (amount.signum() >= 0 && amount.precision() <= 30)
                data = new ProductFacts.DataAllowance(amount,"MB",period,false);
        } catch (NumberFormatException unknown) { /* Missing/malformed data is not unlimited or zero. */ }
        Set<String> networks = new TreeSet<>();
        String speed = extra.path("speed").asText("");
        var networkMatcher = java.util.regex.Pattern.compile("(?i)(?<![a-z0-9])([2-5]G)(?![a-z0-9])").matcher(speed);
        while (networkMatcher.find()) networks.add(networkMatcher.group(1).toUpperCase(Locale.ROOT));
        Boolean topUp = extra.path("supportTopUpType").isIntegralNumber() && extra.path("supportTopUpType").canConvertToInt()
                && extra.path("supportTopUpType").intValue()==1 ? false : null;
        return new ProductFacts(product.getSku(),product.getName(),ProductPublicProjection.countries(extra),
                product.getDurationDays(),data,product.getSellingPrice(),properties.isSellingPriceCurrencyConfirmed() ? product.getCurrencyCode() : null,
                new ProductFacts.Provenance(product.getSourceBaseUrl(),product.getSourceEnvironment(),product.getSnapshotId(),product.getSyncedAt()),
                new ProductFacts.Conditions(networks,topUp));
    }
    private Product currentSourceLatest() {
        if (properties.sourceBaseUrl() == null) return null;
        return repository.findFirstByAvailableTrueAndSourceBaseUrlAndSourceEnvironmentOrderBySyncedAtDesc(
                properties.sourceBaseUrl(),properties.sourceEnvironment());
    }
    private Specification<Product> currentSourceSpec() {
        Instant now = Instant.now();
        return (root,query,cb) -> cb.and(cb.isTrue(root.get("available")),
                cb.equal(root.get("sourceBaseUrl"),properties.sourceBaseUrl()),
                cb.equal(root.get("sourceEnvironment"),properties.sourceEnvironment()),
                cb.isNotNull(root.get("snapshotId")),cb.greaterThanOrEqualTo(root.get("syncedAt"),now.minus(properties.getMaxAge())),
                cb.lessThanOrEqualTo(root.get("syncedAt"),now.plusSeconds(60)));
    }
    private boolean sameSource(Product product) {
        return product.getSnapshotId() != null && Objects.equals(product.getSourceBaseUrl(),properties.sourceBaseUrl())
                && Objects.equals(product.getSourceEnvironment(),properties.sourceEnvironment());
    }
    private boolean fresh(Product product) {
        Instant now = Instant.now();
        return product.getSyncedAt() != null && !product.getSyncedAt().isBefore(now.minus(properties.getMaxAge()))
                && !product.getSyncedAt().isAfter(now.plusSeconds(60));
    }
    private static Integer validityDays(JsonNode extra) {
        JsonNode value = extra.path("duration");
        String unit = extra.path("durationUnit").asText("DAY");
        return value.isIntegralNumber() && value.canConvertToInt() && value.intValue()>0 && value.intValue()<=3650
                && Set.of("DAY","DAYS").contains(unit.toUpperCase(Locale.ROOT)) ? value.intValue() : null;
    }
    private BigDecimal decimal(JsonNode item,String field) { return item.path(field).isNumber() ? item.path(field).decimalValue() : null; }
    private static String escapeLike(String normalized) {
        return normalized.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    public static String normalize(String value) {
        return Normalizer.normalize(Normalizer.normalize(Normalizer.normalize(value,Normalizer.Form.NFKC),Normalizer.Form.NFD)
                .replaceAll("(?<=\\p{IsLatin})\\p{M}+", "")
                .replace('đ','d').replace('Đ','D').toLowerCase(Locale.ROOT).replace("ß", "ss"),Normalizer.Form.NFC)
                .replace("\u0e4d\u0e32", "ำ")
                .replace("\u0ecd\u0eb2", "\u0eb3")
                .replaceAll("[\\u200B\\u200C\\u200D\\uFEFF]", "")
                .replaceAll("[\\u0640\\u0610-\\u061A\\u064B-\\u065F\\u0670\\u06D6-\\u06ED]", "")
                .replaceAll("[أإآٱ]", "ا")
                .replace('ى', 'ي');
    }
}
