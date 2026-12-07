package com.blueai.product.catalog;

import com.blueai.product.sync.BluecomProductClient;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.pipeline.tier1.ProductBudgetInput;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.config.ProductProperties;
import com.blueai.product.repository.ProductRepository;
import com.blueai.BlueAiAuthApplication;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@SpringBootTest(
        classes = BlueAiAuthApplication.class,
        properties = {"app.products.api-key=synthetic-key", "app.products.auto-sync-enabled=false"}
)
@ActiveProfiles("test")
@Transactional
class ProductCatalogSingleCountryAndBudgetTest {
    @Autowired ProductCatalogService catalog;
    @Autowired ProductRepository products;
    @Autowired ProductProperties properties;
    @Autowired ObjectMapper mapper;
    @Autowired ProductAdvisor advisor;
    @MockitoBean BluecomProductClient client;

    @BeforeEach
    void setup() {
        properties.setBaseUrl("https://api.sandbox.bluesim.com.vn/api/open/v1");
        properties.setSourceEnvironment("AUTO");
        properties.setApiKey("synthetic-key");
        properties.setProductionApproved(false);
        properties.setMaxAge(Duration.ofMinutes(30));
        properties.setPublicAdviceEnabled(true);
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
        properties.setPublicAdviceEnabled(false);
        properties.setSellingPriceCurrencyConfirmed(false);
    }

    private ObjectNode plan(String sku, String countries, int days, String volumeMb, String price) {
        ObjectNode item = mapper.createObjectNode()
                .put("sku", sku)
                .put("name", "Synthetic " + sku)
                .put("sellingPrice", new BigDecimal(price))
                .put("currencyCode", "VND")
                .put("price", 50000);
        item.putObject("extraData")
                .put("location", countries)
                .put("duration", days)
                .put("dataType", 1)
                .put("volume", volumeMb)
                .put("speed", "4G/5G");
        return item;
    }

    private void syncCatalog() {
        List<JsonNode> incoming = List.of(
                plan("VN-SMALL", "VN", 7, "3072", "150000"),
                plan("VN-MID", "VN", 7, "5120", "250000"),
                plan("VN-BIG", "VN", 15, "20480", "450000"),
                plan("GLOBAL-CHEAP", "VN,US,JP", 7, "1024", "90000"),
                plan("GLOBAL-HUGE", "VN,US,JP,SG", 30, "102400", "900000"),
                plan("ASEAN-7D", "TH,SG,MY", 7, "5120", "200000"),
                plan("GLOBAL-ASEAN-30D", "TH,SG,MY,US,JP", 30, "10240", "500000"),
                plan("KH-REGIONAL-7D", "KH,TH", 7, "3072", "120000")
        );
        when(client.fetchAll()).thenReturn(incoming);
        catalog.sync();
    }

    @Test
    void singleCountryPriorityRanksExclusivePlansAheadOfMultiCountryAndGlobalPlans() {
        syncCatalog();

        var snapshot = catalog.adviceSnapshot(Set.of("VN"), 7, null, null);
        assertThat(snapshot.availability()).isEqualTo(ProductCatalogService.Availability.READY);
        // Exclusive VN plans rank first ahead of cheaper/larger Global plans while filling remaining snapshot slots.
        assertThat(snapshot.facts()).extracting(ProductFacts::sku)
                .containsExactly("VN-SMALL", "VN-MID", "VN-BIG", "GLOBAL-CHEAP", "GLOBAL-HUGE");

        var llmPriceAscCap3 = catalog.searchForLlmTool(
                Set.of("VN"), null, null, 7, null, null, null,
                ProductCatalogService.SortOrder.PRICE_ASC, 3, true);
        assertThat(llmPriceAscCap3.availability()).isEqualTo(ProductCatalogService.Availability.READY);
        assertThat(llmPriceAscCap3.facts()).extracting(ProductFacts::sku)
                .containsExactly("VN-SMALL", "VN-MID", "VN-BIG");

        var llmPriceAscFill = catalog.searchForLlmTool(
                Set.of("VN"), null, null, 7, null, null, null,
                ProductCatalogService.SortOrder.PRICE_ASC, 6, true);
        assertThat(llmPriceAscFill.facts()).extracting(ProductFacts::sku)
                .containsExactly("VN-SMALL", "VN-MID", "VN-BIG", "GLOBAL-CHEAP", "GLOBAL-HUGE");

        var llmDataDesc = catalog.searchForLlmTool(
                Set.of("VN"), null, null, 7, null, null, null,
                ProductCatalogService.SortOrder.DATA_DESC, 2, true);
        assertThat(llmDataDesc.facts()).extracting(ProductFacts::sku)
                .containsExactly("VN-BIG", "VN-MID");

        var llmSpread = catalog.searchForLlmTool(
                Set.of("VN"), null, null, 7, null, null, null,
                ProductCatalogService.SortOrder.PRICE_SPREAD, 2, true);
        assertThat(llmSpread.facts()).extracting(ProductFacts::sku)
                .containsExactly("VN-SMALL", "VN-BIG");

        // Backward compatibility: 9-arg searchForLlmTool delegates with preferSingleCountry=false.
        var llmLegacy = catalog.searchForLlmTool(
                Set.of("VN"), null, null, 7, null, null, null,
                ProductCatalogService.SortOrder.PRICE_ASC, 6);
        assertThat(llmLegacy.facts()).extracting(ProductFacts::sku)
                .containsExactly("GLOBAL-CHEAP", "VN-SMALL", "VN-MID", "VN-BIG", "GLOBAL-HUGE");
    }

    @Test
    void singleCountryFallsBackToMultiCountryAndGlobalWhenZeroSingleCountryPlansMatch() {
        syncCatalog();

        var longAdvice = catalog.adviceSnapshot(Set.of("VN"), 30, null, null);
        assertThat(longAdvice.availability()).isEqualTo(ProductCatalogService.Availability.READY);
        assertThat(longAdvice.facts()).extracting(ProductFacts::sku)
                .containsExactly("GLOBAL-HUGE");

        var longLlm = catalog.searchForLlmTool(
                Set.of("VN"), null, null, 30, null, null, null,
                ProductCatalogService.SortOrder.PRICE_ASC, 6, true);
        assertThat(longLlm.facts()).extracting(ProductFacts::sku)
                .containsExactly("GLOBAL-HUGE");

        var cheapBudgetAdvice = catalog.adviceSnapshot(
                Set.of("VN"), 7, new ProductCatalogService.Budget(new BigDecimal("100000"), "VND"), null);
        assertThat(cheapBudgetAdvice.facts()).extracting(ProductFacts::sku)
                .containsExactly("GLOBAL-CHEAP");

        var shorterFallback = catalog.adviceSnapshot(Set.of("KH"), 30, null, null);
        assertThat(shorterFallback.facts()).isEmpty();
        assertThat(shorterFallback.shorterPlans()).extracting(ProductFacts::sku)
                .containsExactly("KH-REGIONAL-7D");
    }

    @Test
    void multiCountryTripRemainsUnaffected() {
        syncCatalog();

        Set<String> countries = Set.of("TH", "SG", "MY");
        var advice = catalog.adviceSnapshot(countries, 7, null, null);
        assertThat(advice.facts()).extracting(ProductFacts::sku)
                .containsExactly("ASEAN-7D", "GLOBAL-ASEAN-30D");

        var llm = catalog.searchForLlmTool(
                countries, null, null, 7, null, null, null,
                ProductCatalogService.SortOrder.PRICE_ASC, 6, true);
        assertThat(llm.facts()).extracting(ProductFacts::sku)
                .containsExactly("ASEAN-7D", "GLOBAL-ASEAN-30D");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "ngân sách dưới 1 triệu 2|1200000",
            "1tr2|1200000",
            "1 triệu rưỡi|1500000",
            "1,2 triệu|1200000",
            "dưới 2 triệu|2000000"
    })
    void vietnameseColloquialTrieuBudgetsResolveToVndWithoutCurrencyClarification(String budgetPhrase, String expectedAmount) {
        syncCatalog();

        var state = new ProductBudgetInput.State();
        assertThat(state.accepts(budgetPhrase)).isTrue();
        state.apply(budgetPhrase);
        assertThat(state.pending).isFalse();
        assertThat(state.value()).isNotNull();
        assertThat(state.value().currencyCode()).isEqualTo("VND");
        assertThat(state.value().amount()).isEqualByComparingTo(expectedAmount);

        var grounding = advisor.grounding("Tư vấn eSIM Việt Nam 7 ngày " + budgetPhrase, List.of());
        assertThat(grounding.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(grounding.details()).doesNotContain(ProductAdvisor.Detail.BUDGET_CURRENCY);
        assertThat(grounding.continuation().budgetCurrency()).isEqualTo("VND");
        assertThat(new BigDecimal(grounding.continuation().budgetAmount())).isEqualByComparingTo(expectedAmount);
        assertThat(grounding.facts()).isNotEmpty()
                .allSatisfy(f -> assertThat(f.sellingPrice()).isLessThanOrEqualTo(new BigDecimal(expectedAmount)));
    }

    @Test
    void bareNumberBudgetStillRequiresCurrencyClarification() {
        syncCatalog();

        var state = new ProductBudgetInput.State();
        assertThat(state.accepts("dưới 200000")).isTrue();
        state.apply("dưới 200000");
        assertThat(state.pending).isTrue();
        assertThat(state.value()).isNull();

        var grounding = advisor.grounding("Tư vấn eSIM Việt Nam 7 ngày dưới 200000", List.of());
        assertThat(grounding.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(grounding.details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
    }
}
