package com.blueai.product.catalog;

import com.blueai.product.config.ProductProperties;
import com.blueai.product.model.Product;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.repository.ProductRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.net.URI;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Customer-safe read-only catalog projection tailored for CEP Rich Response card/detail rendering.
 * Reuses the same source provenance, freshness, currency confirmation, and quality gates as
 * {@link ProductCatalogService} and never reads or exposes wholesale {@code costPrice} / {@code price}.
 */
@Service
public class ProductCepCatalogViewService {

    private static final int MAX_IMAGE_URL_LENGTH = 500;
    private static final int MAX_SCAN_PAGES = 64;
    private static final int SCAN_PAGE_SIZE = 256;
    private static final Set<String> ISO_COUNTRIES = Set.of(Locale.getISOCountries());
    private static final Set<String> RASTER_EXTENSIONS = Set.of(".png", ".jpg", ".jpeg", ".webp");
    private static final Pattern NETWORK_PATTERN = Pattern.compile("(?i)(?<![a-z0-9])([2-5]G)(?![a-z0-9])");
    private static final Pattern SUPPLIER_PRICE_KEY_PATTERN = Pattern.compile("(?i)(?:costPrice|wholesalePrice)");

    private final ProductRepository repository;
    private final ProductProperties properties;
    private final ObjectMapper mapper;

    public ProductCepCatalogViewService(ProductRepository repository, ProductProperties properties, ObjectMapper mapper) {
        this.repository = repository;
        this.properties = properties;
        this.mapper = mapper.copy().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    }

    /** Public eSIM package summary safe for CEP cards, quick replies, and customer chat responses. */
    public record CepPackageSummary(
            String sku, String name, String region, Set<String> countryCodes, Integer durationDays,
            String volumeLabel, ProductFacts.DataAllowance.Period dataPeriod, BigDecimal sellingPrice,
            String currencyCode, String speed, List<String> operatorNames, String imageUrl,
            String fupPolicy, String refundPolicySummary, Integer unusedValidTimeDays,
            Boolean topUpSupported, String descriptionVi, String descriptionEn) {
        public CepPackageSummary {
            countryCodes = countryCodes == null ? Set.of() : Collections.unmodifiableSet(new TreeSet<>(countryCodes));
            operatorNames = operatorNames == null ? List.of() : List.copyOf(operatorNames);
        }
    }

    /** Look up eligible, fresh packages by SKU list while preserving caller order and skipping invalid/stale SKUs. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<CepPackageSummary> findBySkus(List<String> skus) {
        if (skus == null || skus.isEmpty() || !properties.adviceConfigured()) return List.of();
        List<String> requested = new ArrayList<>();
        Set<String> seenUpper = new HashSet<>();
        for (String rawSku : skus) {
            if (rawSku == null) continue;
            String trimmed = rawSku.strip();
            if (!trimmed.isEmpty() && seenUpper.add(trimmed.toUpperCase(Locale.ROOT))) requested.add(trimmed);
        }
        if (requested.isEmpty()) return List.of();
        Product latest = currentSourceLatest();
        if (latest == null || latest.getSnapshotId() == null || !fresh(latest)) return List.of();
        String snapshotId = latest.getSnapshotId();
        List<String> upperSkus = requested.stream().map(s -> s.toUpperCase(Locale.ROOT)).toList();
        Specification<Product> spec = currentSourceSpec().and((root, query, cb) -> cb.and(
                cb.equal(root.get("snapshotId"), snapshotId),
                cb.isNotNull(root.get("sellingPrice")),
                cb.upper(root.get("sku")).in(upperSkus)
        ));
        Map<String, CepPackageSummary> byUpperSku = new HashMap<>();
        for (Product product : repository.findAll(spec)) {
            toEligibleSummary(product, snapshotId)
                    .ifPresent(summary -> byUpperSku.put(summary.sku().toUpperCase(Locale.ROOT), summary));
        }
        List<CepPackageSummary> ordered = new ArrayList<>(requested.size());
        for (String req : requested) {
            CepPackageSummary match = byUpperSku.get(req.toUpperCase(Locale.ROOT));
            if (match != null) ordered.add(match);
        }
        return List.copyOf(ordered);
    }

    /** Case-insensitive lookup for a single eligible package on the latest fresh snapshot. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<CepPackageSummary> findBySku(String sku) {
        if (sku == null || sku.isBlank()) return Optional.empty();
        return findBySkus(List.of(sku)).stream().findFirst();
    }

    /**
     * Find top eligible packages for an ISO-2 country (limit clamped to 1..10), prioritizing single-country
     * plans ({@code |CC|}) ahead of multi-country plans ({@code %|CC|%}), each ordered by {@code sellingPrice ASC, sku ASC}.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<CepPackageSummary> findTopByCountry(String iso2Country, int limit) {
        if (iso2Country == null || iso2Country.isBlank() || !properties.adviceConfigured()) return List.of();
        String cc = iso2Country.strip().toUpperCase(Locale.ROOT);
        if (!ISO_COUNTRIES.contains(cc)) return List.of();
        int boundedLimit = Math.max(1, Math.min(10, limit));
        Product latest = currentSourceLatest();
        if (latest == null || latest.getSnapshotId() == null || !fresh(latest)) return List.of();
        String snapshotId = latest.getSnapshotId();
        Sort sort = Sort.by(Sort.Order.asc("sellingPrice"), Sort.Order.asc("sku"));
        Map<String, CepPackageSummary> ordered = new LinkedHashMap<>();

        Specification<Product> singleSpec = currentSourceSpec().and((root, query, cb) -> cb.and(
                cb.equal(root.get("snapshotId"), snapshotId),
                cb.isNotNull(root.get("sellingPrice")),
                cb.equal(root.get("locationCodes"), "|" + cc + "|")
        ));
        collectEligibleSummaries(singleSpec, sort, snapshotId, boundedLimit, ordered);

        if (ordered.size() < boundedLimit) {
            Specification<Product> multiSpec = currentSourceSpec().and((root, query, cb) -> cb.and(
                    cb.equal(root.get("snapshotId"), snapshotId),
                    cb.isNotNull(root.get("sellingPrice")),
                    cb.like(root.get("locationCodes"), "%|" + cc + "|%")
            ));
            collectEligibleSummaries(multiSpec, sort, snapshotId, boundedLimit, ordered);
        }
        return List.copyOf(ordered.values());
    }

    /**
     * Validate raster image URLs strictly for CEP cards/headers: HTTPS only, no whitespace or control chars,
     * max length 500, and path before query/fragment ending with {@code .png}, {@code .jpg}, {@code .jpeg}, or {@code .webp}.
     */
    public static boolean isValidRasterImageUrl(String url) {
        if (url == null || url.isEmpty() || url.length() > MAX_IMAGE_URL_LENGTH) return false;
        for (int i = 0; i < url.length(); i++) {
            char ch = url.charAt(i);
            if (Character.isWhitespace(ch) || Character.isISOControl(ch)) return false;
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || uri.getHost() == null || uri.getHost().isBlank()
                || uri.getRawUserInfo() != null) {
            return false;
        }
        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) return false;
        String lowerPath = path.toLowerCase(Locale.ROOT);
        int lastSlash = lowerPath.lastIndexOf('/');
        String fileName = lastSlash >= 0 ? lowerPath.substring(lastSlash + 1) : lowerPath;
        for (String ext : RASTER_EXTENSIONS) {
            if (fileName.endsWith(ext) && fileName.length() > ext.length()) return true;
        }
        return false;
    }

    private void collectEligibleSummaries(
            Specification<Product> spec, Sort sort, String snapshotId, int limit, Map<String, CepPackageSummary> ordered) {
        for (int page = 0; page < MAX_SCAN_PAGES && ordered.size() < limit; page++) {
            Page<Product> found = repository.findAll(spec, PageRequest.of(page, SCAN_PAGE_SIZE, sort));
            for (Product product : found) {
                if (ordered.size() >= limit) break;
                String key = product.getSku().toUpperCase(Locale.ROOT);
                if (ordered.containsKey(key)) continue;
                toEligibleSummary(product, snapshotId).ifPresent(summary -> ordered.putIfAbsent(key, summary));
            }
            if (!found.hasNext()) break;
        }
    }

    private Optional<CepPackageSummary> toEligibleSummary(Product product, String snapshotId) {
        if (product == null || !product.isAvailable()
                || !Objects.equals(snapshotId, product.getSnapshotId())
                || !sameSource(product) || !fresh(product)
                || product.getSellingPrice() == null) {
            return Optional.empty();
        }
        ObjectNode raw = payload(product);
        ObjectNode projected = ProductPublicProjection.project(mapper, raw);
        ProductFacts facts = buildFacts(product, projected);
        if (!ProductQuality.eligible(facts)) return Optional.empty();
        JsonNode rawExtra = raw.path("extraData");
        JsonNode projectedExtra = projected.path("extraData");
        ProductFacts.DataAllowance data = facts.data();
        ProductFacts.DataAllowance.Period dataPeriod =
                data != null ? data.period() : ProductFacts.DataAllowance.Period.UNKNOWN;

        String[] descriptions = parseDescriptions(raw.path("description"));
        String imageCandidate = ProductPublicProjection.text(projected.path("imageUrl"));

        return Optional.of(new CepPackageSummary(
                product.getSku(), product.getName(), cleanText(product.getRegion()),
                facts.countryCodes(), facts.validityDays(), formatVolumeLabel(data), dataPeriod,
                product.getSellingPrice(), facts.currencyCode(), cleanText(projectedExtra.path("speed")),
                extractOperatorNames(rawExtra, projectedExtra),
                isValidRasterImageUrl(imageCandidate) ? imageCandidate : null,
                cleanPolicyText(rawExtra.path("fupPolicy")),
                parseRefundPolicySummary(rawExtra.path("refundPolicy")),
                parsePositiveDays(rawExtra.path("unusedValidTime")),
                facts.conditions() != null ? facts.conditions().topUpSupported() : null,
                descriptions[0], descriptions[1]));
    }

    private ProductFacts buildFacts(Product product, ObjectNode projected) {
        JsonNode extra = projected.path("extraData");
        ProductFacts.DataAllowance.Period period = extra.path("dataType").isIntegralNumber()
                && extra.path("dataType").canConvertToInt()
                ? switch (extra.path("dataType").intValue()) {
                    case 1 -> ProductFacts.DataAllowance.Period.TOTAL;
                    case 2 -> ProductFacts.DataAllowance.Period.DAILY;
                    default -> ProductFacts.DataAllowance.Period.UNKNOWN;
                } : ProductFacts.DataAllowance.Period.UNKNOWN;

        ProductFacts.DataAllowance data = null;
        String volume = extra.path("volume").asText("");
        if ("unlimited".equalsIgnoreCase(volume)) {
            data = new ProductFacts.DataAllowance(null, "MB", period, true);
        } else if (volume.matches("\\d+(?:\\.\\d{1,6})?")) {
            try {
                BigDecimal amount = new BigDecimal(volume);
                if (amount.signum() >= 0 && amount.precision() <= 30) {
                    data = new ProductFacts.DataAllowance(amount, "MB", period, false);
                }
            } catch (NumberFormatException ignored) {
                // Missing/malformed data stays null so quality checks fail closed if conflicted.
            }
        }

        Set<String> networks = new TreeSet<>();
        var networkMatcher = NETWORK_PATTERN.matcher(extra.path("speed").asText(""));
        while (networkMatcher.find()) networks.add(networkMatcher.group(1).toUpperCase(Locale.ROOT));
        JsonNode topUpNode = extra.path("supportTopUpType");
        Boolean topUp = (topUpNode.isIntegralNumber() && topUpNode.canConvertToInt() && topUpNode.intValue() == 1)
                || (topUpNode.isTextual() && "1".equals(topUpNode.textValue().strip()))
                ? Boolean.FALSE : null;

        return new ProductFacts(
                product.getSku(), product.getName(), ProductPublicProjection.countries(extra),
                product.getDurationDays(), data, product.getSellingPrice(),
                properties.isSellingPriceCurrencyConfirmed() ? product.getCurrencyCode() : null,
                new ProductFacts.Provenance(
                        product.getSourceBaseUrl(), product.getSourceEnvironment(),
                        product.getSnapshotId(), product.getSyncedAt()),
                new ProductFacts.Conditions(networks, topUp)
        );
    }

    private static String formatVolumeLabel(ProductFacts.DataAllowance data) {
        if (data == null) return null;
        if (data.unlimited()) return "Unlimited";
        BigDecimal value = data.amount();
        String unit = data.unit();
        if (value == null || unit == null) return null;
        if ("MB".equals(unit) && value.compareTo(BigDecimal.valueOf(1024)) >= 0
                && value.remainder(BigDecimal.valueOf(1024)).signum() == 0) {
            value = value.divide(BigDecimal.valueOf(1024));
            unit = "GB";
        }
        return value.stripTrailingZeros().toPlainString() + " " + unit;
    }

    private static List<String> extractOperatorNames(JsonNode rawExtra, JsonNode projectedExtra) {
        Set<String> operators = new LinkedHashSet<>();
        collectOperators(projectedExtra.path("operator").path("coverages"), operators);
        if (operators.isEmpty()) collectOperators(rawExtra.path("operator").path("coverages"), operators);
        return List.copyOf(operators);
    }

    private static void collectOperators(JsonNode coverages, Set<String> operators) {
        if (!coverages.isArray()) return;
        for (JsonNode coverage : coverages) {
            String opName = cleanText(coverage.path("operatorName"));
            if (opName != null && opName.length() <= 200) operators.add(opName);
        }
    }

    private static String parseRefundPolicySummary(JsonNode refundNode) {
        if (!refundNode.isObject()) return null;
        String status = cleanText(refundNode.path("status"));
        if (status == null) return null;
        String lowerStatus = status.toLowerCase(Locale.ROOT);
        if ("available".equals(lowerStatus)) {
            JsonNode feeNode = refundNode.path("fee");
            if (feeNode.isObject()) {
                BigDecimal vnd = parseDecimal(feeNode.path("vnd"));
                if (vnd != null && vnd.signum() >= 0) {
                    return vnd.signum() == 0
                            ? "Refund available (no fee)"
                            : "Refund available (fee: " + formatGroupedNumber(vnd) + " VND)";
                }
            }
            return "Refund available";
        }
        if ("unavailable".equals(lowerStatus) || "not_available".equals(lowerStatus)
                || "non_refundable".equals(lowerStatus)) {
            return "Non-refundable";
        }
        return null;
    }

    private static Integer parsePositiveDays(JsonNode node) {
        if (node.isIntegralNumber() && node.canConvertToInt()) {
            int val = node.intValue();
            return val > 0 && val <= 3650 ? val : null;
        }
        String text = cleanText(node);
        if (text != null && text.matches("\\d{1,4}")) {
            int val = Integer.parseInt(text);
            return val > 0 && val <= 3650 ? val : null;
        }
        return null;
    }

    private String[] parseDescriptions(JsonNode descNode) {
        JsonNode objectNode = null;
        if (descNode.isObject()) {
            objectNode = descNode;
        } else if (descNode.isTextual()) {
            String raw = descNode.textValue().strip();
            if (raw.startsWith("{") && raw.endsWith("}")) {
                try {
                    JsonNode parsed = mapper.readTree(raw);
                    if (parsed.isObject()) objectNode = parsed;
                } catch (JsonProcessingException ignored) {
                    return new String[]{null, null};
                }
            }
        }
        if (objectNode == null) return new String[]{null, null};
        return new String[]{
                firstCleanPolicy(objectNode, "vi", "vi_VN", "vi-VN"),
                firstCleanPolicy(objectNode, "en", "en_US", "en-US")
        };
    }

    private static String firstCleanPolicy(JsonNode objectNode, String... keys) {
        for (String key : keys) {
            String cleaned = cleanPolicyText(objectNode.path(key));
            if (cleaned != null) return cleaned;
        }
        return null;
    }

    private static String cleanPolicyText(JsonNode node) {
        String text = cleanText(node);
        return (text == null || SUPPLIER_PRICE_KEY_PATTERN.matcher(text).find()) ? null : text;
    }

    private static String cleanText(JsonNode node) {
        return (node == null || !node.isTextual()) ? null : cleanText(node.textValue());
    }

    private static String cleanText(String raw) {
        if (raw == null) return null;
        String trimmed = raw.strip();
        return (trimmed.isEmpty() || "null".equalsIgnoreCase(trimmed)) ? null : trimmed;
    }

    private static BigDecimal parseDecimal(JsonNode node) {
        if (node.isNumber()) return node.decimalValue();
        String text = cleanText(node);
        if (text != null && text.matches("\\d+(?:\\.\\d{1,6})?")) {
            try { return new BigDecimal(text); } catch (NumberFormatException ignored) { return null; }
        }
        return null;
    }

    private static String formatGroupedNumber(BigDecimal amount) {
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.US);
        return new DecimalFormat("#,##0.####", symbols).format(amount.stripTrailingZeros());
    }

    private ObjectNode payload(Product product) {
        try {
            return (ObjectNode) mapper.readTree(product.getPayload());
        } catch (JsonProcessingException | ClassCastException invalid) {
            throw new IllegalStateException("Invalid stored product", invalid);
        }
    }

    private Product currentSourceLatest() {
        if (properties.sourceBaseUrl() == null) return null;
        return repository.findFirstByAvailableTrueAndSourceBaseUrlAndSourceEnvironmentOrderBySyncedAtDesc(
                properties.sourceBaseUrl(), properties.sourceEnvironment());
    }

    private Specification<Product> currentSourceSpec() {
        Instant now = Instant.now();
        return (root, query, cb) -> cb.and(
                cb.isTrue(root.get("available")),
                cb.equal(root.get("sourceBaseUrl"), properties.sourceBaseUrl()),
                cb.equal(root.get("sourceEnvironment"), properties.sourceEnvironment()),
                cb.isNotNull(root.get("snapshotId")),
                cb.greaterThanOrEqualTo(root.get("syncedAt"), now.minus(properties.getMaxAge())),
                cb.lessThanOrEqualTo(root.get("syncedAt"), now.plusSeconds(60))
        );
    }

    private boolean sameSource(Product product) {
        return product.getSnapshotId() != null
                && Objects.equals(product.getSourceBaseUrl(), properties.sourceBaseUrl())
                && Objects.equals(product.getSourceEnvironment(), properties.sourceEnvironment());
    }

    private boolean fresh(Product product) {
        Instant now = Instant.now();
        return product.getSyncedAt() != null
                && !product.getSyncedAt().isBefore(now.minus(properties.getMaxAge()))
                && !product.getSyncedAt().isAfter(now.plusSeconds(60));
    }
}
