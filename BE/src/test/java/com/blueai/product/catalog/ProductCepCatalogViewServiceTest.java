package com.blueai.product.catalog;

import com.blueai.BlueAiAuthApplication;
import com.blueai.product.config.ProductProperties;
import com.blueai.product.model.Product;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.repository.ProductRepository;
import com.blueai.product.sync.BluecomProductClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@SpringBootTest(
        classes = BlueAiAuthApplication.class,
        properties = {"app.products.api-key=synthetic-key", "app.products.auto-sync-enabled=false"}
)
@ActiveProfiles("test")
@Transactional
class ProductCepCatalogViewServiceTest {

    @Autowired ProductCepCatalogViewService viewService;
    @Autowired ProductCatalogService catalogService;
    @Autowired ProductRepository products;
    @Autowired ProductProperties properties;
    @Autowired ObjectMapper mapper;
    @MockitoBean BluecomProductClient client;

    @BeforeEach
    void setup() {
        properties.setBaseUrl("https://api.sandbox.bluesim.com.vn/api/open/v1");
        properties.setSourceEnvironment("AUTO");
        properties.setApiKey("synthetic-key");
        properties.setProductionApproved(false);
        properties.setMaxAge(Duration.ofMinutes(30));
        properties.setSellingPriceCurrencyConfirmed(true);
        products.deleteAll();
    }

    @AfterEach
    void resetProperties() {
        properties.setBaseUrl("https://api.sandbox.bluesim.com.vn/api/open/v1");
        properties.setSourceEnvironment("AUTO");
        properties.setApiKey("synthetic-key");
        properties.setProductionApproved(false);
        properties.setMaxAge(Duration.ofMinutes(30));
        properties.setSellingPriceCurrencyConfirmed(false);
    }

    private ObjectNode basePlan(String sku, String name, String countries, int days, String volume, int dataType, String price) {
        ObjectNode item = mapper.createObjectNode()
                .put("sku", sku)
                .put("name", name)
                .put("regional", countries.contains(",") ? "Asia" : "Japan")
                .put("currencyCode", "VND")
                .put("price", 12345);
        if (price != null) {
            item.put("sellingPrice", new BigDecimal(price));
        }
        ObjectNode extra = item.putObject("extraData")
                .put("location", countries)
                .put("duration", days)
                .put("dataType", dataType)
                .put("volume", volume)
                .put("speed", "4G/5G");
        ArrayNode coverages = extra.putObject("operator").putArray("coverages");
        for (String cc : countries.split(",")) {
            coverages.addObject()
                    .put("locationCode", cc)
                    .put("locationName", cc)
                    .put("operatorName", "Carrier-" + cc);
        }
        return item;
    }

    private void sync(JsonNode... items) {
        when(client.fetchAll()).thenReturn(List.of(items));
        catalogService.sync();
    }

    @Test
    void isValidRasterImageUrlAcceptsOnlySafeHttpsRasterUrlsAndRejectsSvgHttpWhitespaceAndOverlong() {
        assertThat(ProductCepCatalogViewService.isValidRasterImageUrl("https://cdn.example.com/img/jp.png")).isTrue();
        assertThat(ProductCepCatalogViewService.isValidRasterImageUrl("https://cdn.example.com/img/jp.JPG?w=400#hero")).isTrue();
        assertThat(ProductCepCatalogViewService.isValidRasterImageUrl("https://cdn.example.com/img/jp.jpeg")).isTrue();
        assertThat(ProductCepCatalogViewService.isValidRasterImageUrl("https://cdn.example.com/img/jp.WebP?v=2")).isTrue();

        assertThat(ProductCepCatalogViewService.isValidRasterImageUrl(null)).isFalse();
        assertThat(ProductCepCatalogViewService.isValidRasterImageUrl("")).isFalse();
        assertThat(ProductCepCatalogViewService.isValidRasterImageUrl("   ")).isFalse();
        assertThat(ProductCepCatalogViewService.isValidRasterImageUrl("http://cdn.example.com/img/jp.png")).isFalse();
        assertThat(ProductCepCatalogViewService.isValidRasterImageUrl("https://cdn.example.com/img/jp.svg")).isFalse();
        assertThat(ProductCepCatalogViewService.isValidRasterImageUrl("https://cdn.example.com/img/jp.SVG?format=png")).isFalse();
        assertThat(ProductCepCatalogViewService.isValidRasterImageUrl("https://cdn.example.com/img/jp 1.png")).isFalse();
        assertThat(ProductCepCatalogViewService.isValidRasterImageUrl(" https://cdn.example.com/img/jp.png")).isFalse();
        assertThat(ProductCepCatalogViewService.isValidRasterImageUrl("https://user:pass@cdn.example.com/img/jp.png")).isFalse();
        assertThat(ProductCepCatalogViewService.isValidRasterImageUrl("https://cdn.example.com/.png")).isFalse();
        String over500 = "https://cdn.example.com/" + "a".repeat(480) + ".png";
        assertThat(over500.length()).isGreaterThan(500);
        assertThat(ProductCepCatalogViewService.isValidRasterImageUrl(over500)).isFalse();
    }

    @Test
    void findBySkusAndFindBySkuPreserveOrderCheckFreshnessEligibilityAndSellingPrice() {
        var expensive = basePlan("JP-30D", "Japan 30 days", "JP", 30, "10240", 1, "450000");
        var cheap = basePlan("JP-7D", "Japan 7 days", "JP", 7, "1024", 2, "120000");
        var noPrice = basePlan("JP-NOPRICE", "Japan no price", "JP", 7, "1024", 1, null);
        var demo = basePlan("DEMO-JP-7D", "Demo Japan 7 days", "JP", 7, "1024", 1, "50000");
        var conflict = basePlan("JP-CONFLICT", "Japan 30 days", "JP", 7, "1024", 1, "60000");
        sync(expensive, cheap, noPrice, demo, conflict);

        var found = viewService.findBySkus(Arrays.asList(" ", null, "jp-30d", "JP-NOPRICE", "DEMO-JP-7D", "JP-CONFLICT", "MISSING", "JP-7D", "JP-30D"));
        assertThat(found).extracting(ProductCepCatalogViewService.CepPackageSummary::sku)
                .containsExactly("JP-30D", "JP-7D");

        assertThat(viewService.findBySku("jp-7d")).isPresent()
                .get()
                .extracting(ProductCepCatalogViewService.CepPackageSummary::sku)
                .isEqualTo("JP-7D");
        assertThat(viewService.findBySku("JP-NOPRICE")).isEmpty();
        assertThat(viewService.findBySku("DEMO-JP-7D")).isEmpty();
        assertThat(viewService.findBySku("  ")).isEmpty();

        // Stale snapshot must return empty
        Instant staleAt = Instant.now().minus(Duration.ofHours(2));
        products.findAll().forEach(p -> ReflectionTestUtils.setField(p, "syncedAt", staleAt));
        products.flush();
        assertThat(viewService.findBySkus(List.of("JP-30D", "JP-7D"))).isEmpty();
        assertThat(viewService.findBySku("JP-7D")).isEmpty();
    }

    @Test
    void findTopByCountryPrioritizesSingleCountrySortsByPriceThenSkuAndClampsLimit() {
        List<JsonNode> incoming = new ArrayList<>();
        // Multi-country cheaper than single-country must still rank AFTER single-country
        incoming.add(basePlan("ASIA-CHEAP", "Asia 7 days", "JP,KR,SG", 7, "1024", 1, "50000"));
        incoming.add(basePlan("ASIA-MID", "Asia 10 days", "JP,TH", 10, "3072", 1, "150000"));
        incoming.add(basePlan("DEMO-JP", "Demo Japan", "JP", 7, "1024", 1, "1000"));
        incoming.add(basePlan("JP-NOPRICE", "Japan no price", "JP", 7, "1024", 1, null));
        for (int i = 1; i <= 10; i++) {
            incoming.add(basePlan(String.format("JP-%02d", i), "Japan " + i, "JP", 7, "1024", 1, String.valueOf(100000 + (i % 3) * 10000)));
        }
        sync(incoming.toArray(JsonNode[]::new));

        // Limit clamped to max 10 -> 10 single-country JP plans first, none of ASIA-* needed
        var top20 = viewService.findTopByCountry(" jp ", 20);
        assertThat(top20).hasSize(10);
        assertThat(top20.get(0).sku()).isEqualTo("JP-03"); // 100000, smallest sku
        assertThat(top20.get(1).sku()).isEqualTo("JP-06");
        assertThat(top20.get(2).sku()).isEqualTo("JP-09");
        assertThat(top20).noneMatch(s -> s.sku().startsWith("ASIA-"));

        // Limit clamped to min 1
        var topZero = viewService.findTopByCountry("JP", 0);
        assertThat(topZero).hasSize(1);
        assertThat(topZero.getFirst().sku()).isEqualTo("JP-03");

        // Multi-country fills after single-country when single-country count < limit
        sync(
                basePlan("ASIA-CHEAP", "Asia 7 days", "JP,KR,SG", 7, "1024", 1, "50000"),
                basePlan("ASIA-SECOND", "Asia 15 days", "JP,TH", 15, "5120", 1, "90000"),
                basePlan("JP-B", "Japan 7 days B", "JP", 7, "2048", 1, "120000"),
                basePlan("JP-A", "Japan 7 days A", "JP", 7, "2048", 1, "120000")
        );
        var mixed = viewService.findTopByCountry("JP", 5);
        assertThat(mixed).extracting(ProductCepCatalogViewService.CepPackageSummary::sku)
                .containsExactly("JP-A", "JP-B", "ASIA-CHEAP", "ASIA-SECOND");

        assertThat(viewService.findTopByCountry("XX", 5)).isEmpty();
        assertThat(viewService.findTopByCountry("", 5)).isEmpty();
    }

    @Test
    void extractsAllCepFieldsSafelyAndNeverLeaksSupplierCostPrice() throws Exception {
        var jp = basePlan("JP-RICH", "Japan Unlimited 7 Days", "JP", 7, "unlimited", 2, "290000");
        jp.put("imageUrl", "https://cdn.example.com/banners/japan.webp?size=lg");
        jp.put("description", mapper.writeValueAsString(mapper.createObjectNode()
                .put("vi", "Gói eSIM Nhật Bản tốc độ cao")
                .put("en", "High-speed Japan eSIM")
                .put("costPrice", 12345)));
        ObjectNode extra = (ObjectNode) jp.get("extraData");
        extra.put("fupPolicy", "1GB/day high speed then 512kbps")
                .put("unusedValidTime", 90)
                .put("supportTopUpType", 1);
        extra.putObject("refundPolicy")
                .put("status", "available")
                .putObject("fee").put("vnd", 25000).put("price", 12345);
        ArrayNode coverages = (ArrayNode) extra.path("operator").path("coverages");
        coverages.removeAll();
        coverages.addObject().put("locationCode", "JP").put("operatorName", "NTT Docomo").put("costPrice", 12345);
        coverages.addObject().put("locationCode", "JP").put("operatorName", "NTT Docomo");
        coverages.addObject().put("locationCode", "JP").put("operatorName", "SoftBank");

        var svgNoTopUp = basePlan("JP-SVG", "Japan 5 days", "JP", 5, "5120", 1, "180000");
        svgNoTopUp.put("imageUrl", "https://cdn.example.com/banners/japan.svg");
        svgNoTopUp.put("description", "Plain text description");
        ObjectNode svgExtra = (ObjectNode) svgNoTopUp.get("extraData");
        svgExtra.put("fupPolicy", "null")
                .put("unusedValidTime", 0)
                .put("supportTopUpType", 2);
        svgExtra.putObject("refundPolicy").put("price", 12345);

        var nonRefundable = basePlan("JP-NOREFUND", "Japan 3 days", "JP", 3, "500", 1, "90000");
        ((ObjectNode) nonRefundable.get("extraData"))
                .put("fupPolicy", "{\"costPrice\":12345}")
                .putObject("refundPolicy").put("status", "unavailable");

        sync(jp, svgNoTopUp, nonRefundable);

        var rich = viewService.findBySku("JP-RICH").orElseThrow();
        assertThat(rich.sku()).isEqualTo("JP-RICH");
        assertThat(rich.name()).isEqualTo("Japan Unlimited 7 Days");
        assertThat(rich.region()).isEqualTo("Japan");
        assertThat(rich.countryCodes()).containsExactly("JP");
        assertThat(rich.durationDays()).isEqualTo(7);
        assertThat(rich.volumeLabel()).isEqualTo("Unlimited");
        assertThat(rich.dataPeriod()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);
        assertThat(rich.sellingPrice()).isEqualByComparingTo("290000");
        assertThat(rich.currencyCode()).isEqualTo("VND");
        assertThat(rich.speed()).isEqualTo("4G/5G");
        assertThat(rich.operatorNames()).containsExactly("NTT Docomo", "SoftBank");
        assertThat(rich.imageUrl()).isEqualTo("https://cdn.example.com/banners/japan.webp?size=lg");
        assertThat(rich.fupPolicy()).isEqualTo("1GB/day high speed then 512kbps");
        assertThat(rich.refundPolicySummary()).isEqualTo("Refund available (fee: 25,000 VND)");
        assertThat(rich.unusedValidTimeDays()).isEqualTo(90);
        assertThat(rich.topUpSupported()).isFalse();
        assertThat(rich.descriptionVi()).isEqualTo("Gói eSIM Nhật Bản tốc độ cao");
        assertThat(rich.descriptionEn()).isEqualTo("High-speed Japan eSIM");
        assertThat(rich.toString()).doesNotContain("12345", "costPrice", "wholesalePrice");

        var svgSummary = viewService.findBySku("JP-SVG").orElseThrow();
        assertThat(svgSummary.volumeLabel()).isEqualTo("5 GB");
        assertThat(svgSummary.dataPeriod()).isEqualTo(ProductFacts.DataAllowance.Period.TOTAL);
        assertThat(svgSummary.imageUrl()).isNull();
        assertThat(svgSummary.fupPolicy()).isNull();
        assertThat(svgSummary.refundPolicySummary()).isNull();
        assertThat(svgSummary.unusedValidTimeDays()).isNull();
        assertThat(svgSummary.topUpSupported()).isNull();
        assertThat(svgSummary.descriptionVi()).isNull();
        assertThat(svgSummary.descriptionEn()).isNull();

        var noRefundSummary = viewService.findBySku("JP-NOREFUND").orElseThrow();
        assertThat(noRefundSummary.volumeLabel()).isEqualTo("500 MB");
        assertThat(noRefundSummary.fupPolicy()).isNull();
        assertThat(noRefundSummary.refundPolicySummary()).isEqualTo("Non-refundable");

        // Unconfirmed retail currency must hide currencyCode while keeping sellingPrice
        properties.setSellingPriceCurrencyConfirmed(false);
        var unconfirmed = viewService.findBySku("JP-RICH").orElseThrow();
        assertThat(unconfirmed.sellingPrice()).isEqualByComparingTo("290000");
        assertThat(unconfirmed.currencyCode()).isNull();

        // Deactivated or wrong-source product must not be returned
        Product product = products.findById("JP-NOREFUND").orElseThrow();
        product.setProvenance("https://other.example.com", "SANDBOX", product.getSnapshotId());
        products.saveAndFlush(product);
        assertThat(viewService.findBySku("JP-NOREFUND")).isEmpty();

        // Unconfigured advice disables catalog view
        properties.setApiKey("");
        assertThat(viewService.findBySkus(List.of("JP-RICH"))).isEmpty();
        assertThat(viewService.findTopByCountry("JP", 5)).isEmpty();
    }
}
