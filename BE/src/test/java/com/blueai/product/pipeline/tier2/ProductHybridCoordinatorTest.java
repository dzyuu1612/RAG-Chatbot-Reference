package com.blueai.product.pipeline.tier2;

import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductDataRequirement;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.pipeline.tier1.ProductMatchEvaluator;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class ProductHybridCoordinatorTest {

    private static final String TH_FLAG = "blueai.chat.thai-enabled";
    private String prevTh;

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private ProductCatalogService catalog;
    private RagCompletionClient completion;
    private ProductAdvisor advisor;
    private List<ProductFacts> plans;

    private static ProductFacts fact(String sku, Set<String> countries, int days, BigDecimal mb,
                                     boolean unlimited, String price, String currency) {
        return new ProductFacts(
                sku,
                "Travel eSIM " + sku,
                countries,
                days,
                new ProductFacts.DataAllowance(mb, "MB", ProductFacts.DataAllowance.Period.TOTAL, unlimited),
                new BigDecimal(price),
                currency,
                new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1", "SANDBOX", "snap-1", Instant.parse("2026-12-01T00:00:00Z")),
                new ProductFacts.Conditions(Set.of("4G", "5G"), true)
        );
    }

    @BeforeEach
    void setUp() {
        prevTh = System.getProperty(TH_FLAG);
        System.setProperty(TH_FLAG, "true");

        catalog = mock(ProductCatalogService.class);
        completion = mock(RagCompletionClient.class);
        ProductHybridExtractor extractor = new ProductHybridExtractor(completion, mapper, true);
        advisor = new ProductAdvisor(catalog, mapper);
        advisor.setHybridExtractor(extractor);

        plans = new ArrayList<>(List.of(
                fact("JP-CHEAP", Set.of("JP"), 7, BigDecimal.valueOf(3072), false, "86000", "VND"),
                fact("JP-MID", Set.of("JP"), 7, BigDecimal.valueOf(10240), false, "150000", "VND"),
                fact("JP-TOP", Set.of("JP"), 7, BigDecimal.valueOf(20480), false, "240000", "VND")
        ));

        when(catalog.integrationConfigured()).thenReturn(true);
        when(catalog.publicAdviceEnabled()).thenReturn(true);
        when(catalog.adviceSnapshot(anySet(), nullable(Integer.class), nullable(ProductCatalogService.Budget.class), nullable(String.class)))
                .thenAnswer(i -> snapshot(i.getArgument(0), i.getArgument(1), i.getArgument(2), i.getArgument(3)));
        when(catalog.adviceSnapshot(anySet(), nullable(Integer.class), nullable(ProductCatalogService.Budget.class), nullable(String.class), nullable(ProductDataRequirement.class)))
                .thenAnswer(i -> snapshot(i.getArgument(0), i.getArgument(1), i.getArgument(2), i.getArgument(3)));
        when(catalog.adviceSnapshot(anySet(), nullable(Integer.class), nullable(ProductCatalogService.Budget.class), nullable(String.class), nullable(ProductDataRequirement.class), any(ProductSalesRequirements.class)))
                .thenAnswer(i -> snapshot(i.getArgument(0), i.getArgument(1), i.getArgument(2), i.getArgument(3)));
        when(catalog.comparisonSnapshot(anyList())).thenAnswer(i -> {
            List<String> skus = i.getArgument(0);
            List<ProductFacts> matched = skus.stream()
                    .flatMap(sku -> plans.stream().filter(f -> f.sku().equalsIgnoreCase(sku)))
                    .toList();
            return new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, matched);
        });
    }

    @AfterEach
    void restoreFlag() {
        if (prevTh == null) System.clearProperty(TH_FLAG);
        else System.setProperty(TH_FLAG, prevTh);
    }

    private ProductCatalogService.AdviceSnapshot snapshot(Set<String> countries, Integer days,
                                                          ProductCatalogService.Budget budget, String sku) {
        List<ProductFacts> filtered = plans.stream()
                .filter(f -> countries == null || countries.isEmpty() || f.countryCodes().containsAll(countries))
                .filter(f -> sku == null || f.sku().equalsIgnoreCase(sku))
                .filter(f -> budget == null || (budget.currencyCode().equals(f.currencyCode())
                        && f.sellingPrice() != null && f.sellingPrice().compareTo(budget.amount()) <= 0))
                .filter(f -> days == null || (f.validityDays() != null && f.validityDays() >= days))
                .toList();
        return new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, filtered);
    }

    @Test
    void mapsHighestPricePreferenceAcrossTurn1AndTurn2WithDisplayedQuoteSignatures() {
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"ORDER_SELECTION","countries":["JP"],"days":7,"selection_preference":"HIGHEST_PRICE","confidence":0.94}
                """);
        var turn1Highest = advisor.grounding("Chốt cho mình phương án cao cấp nhất đi Tokyo 1 tuần", List.of(), true, null);
        assertThat(turn1Highest.isOrderSelection()).isTrue();
        assertThat(turn1Highest.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-TOP");

        clearInvocations(completion);
        var displayed = advisor.grounding("Recommend Japan eSIM 7 days", List.of(), true, null);
        assertThat(displayed.continuation().displayedSkus()).containsExactly("JP-CHEAP", "JP-MID", "JP-TOP");
        assertThat(displayed.continuation().displayedQuoteSignatures()).containsKeys("JP-CHEAP", "JP-MID", "JP-TOP");
        verifyNoInteractions(completion);

        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"ORDER_SELECTION","countries":["JP"],"days":7,"selection_preference":"HIGHEST_PRICE","confidence":0.95}
                """);
        var turn2Highest = advisor.grounding("Ok chốt gói xịn nhất nha", List.of(), true, displayed.continuation());
        assertThat(turn2Highest.isOrderSelection()).isTrue();
        assertThat(turn2Highest.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-TOP");

        // Price drift on a displayed plan must reject strict HIGHEST_PRICE checkout
        plans.removeIf(f -> f.sku().equals("JP-TOP"));
        plans.add(fact("JP-TOP", Set.of("JP"), 7, BigDecimal.valueOf(20480), false, "310000", "VND"));
        var drifted = advisor.grounding("Ok chốt gói xịn nhất nha", List.of(), true, displayed.continuation());
        assertThat(drifted.isOrderSelection()).isFalse();
        assertThat(drifted.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(drifted.details()).contains(ProductAdvisor.Detail.SELECTION);
    }

    @Test
    void resolvesSelectedSkuAndOptionIndexInOrderSelectionAndFlagsOutOfBoundsIndex() {
        var displayed = advisor.grounding("Recommend Japan eSIM 7 days", List.of(), true, null);
        assertThat(displayed.continuation().displayedSkus()).containsExactly("JP-CHEAP", "JP-MID", "JP-TOP");

        // Selected SKU matching displayedSkus (case-insensitive) via Zone B rescue
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"ORDER_SELECTION","selected_sku":"jp-mid","confidence":0.93}
                """);
        var byDisplayedSku = advisor.grounding("Mình lấy gói này nhé (jp-mid)", List.of(), true, displayed.continuation());
        assertThat(byDisplayedSku.isOrderSelection()).isTrue();
        assertThat(byDisplayedSku.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-MID");
        assertThat(byDisplayedSku.continuation().selectedSku()).isEqualTo("JP-MID");

        // Exact SKU on Turn 1 without prior displayedSkus
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"ORDER_SELECTION","selected_sku":"JP-TOP","confidence":0.94}
                """);
        var byExactSku = advisor.grounding("Please confirm the top Tokyo option right away", List.of(), true, null);
        assertThat(byExactSku.isOrderSelection()).isTrue();
        assertThat(byExactSku.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-TOP");

        // Valid option_index (1..displayedSkus.size()) via Zone B rescue (including <= 15 chars)
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"ORDER_SELECTION","option_index":2,"confidence":0.92}
                """);
        var byOptionIndex = advisor.grounding("取中间那个", List.of(), true, displayed.continuation());
        assertThat(byOptionIndex.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(byOptionIndex.isOrderSelection()).isTrue();
        assertThat(byOptionIndex.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-MID");

        // Out-of-bounds option_index (4 > 3 displayed) sets selectionInvalid -> NEEDS_DETAILS(SELECTION)
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"ORDER_SELECTION","option_index":4,"confidence":0.91}
                """);
        var outOfRange = advisor.grounding("Mình lấy gói này nha", List.of(), true, displayed.continuation());
        assertThat(outOfRange.isOrderSelection()).isFalse();
        assertThat(outOfRange.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(outOfRange.details()).contains(ProductAdvisor.Detail.SELECTION);
        assertThat(outOfRange.continuation().displayedSkus()).containsExactly("JP-CHEAP", "JP-MID", "JP-TOP");
    }

    @Test
    void zoneATriggersForThaiHybridSignalAndSkipsGreetingsAndSupport() {
        // Thai greeting and support must not invoke hybrid extractor
        assertThat(advisor.grounding("สวัสดีค่ะ", List.of(), true, null).status()).isEqualTo(ProductAdvisor.Status.NONE);
        assertThat(advisor.grounding("ติดตั้ง eSIM ยังไง", List.of(), true, null).status()).isEqualTo(ProductAdvisor.Status.NONE);
        verifyNoInteractions(completion);

        // Thai message with hybridSignal keywords ("ท่องเที่ยว", "ราคา", "แนะนำ") but no eSIM/ซิม product noun hits Zone A
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"SALES_ADVICE","countries":["JP"],"days":7,"confidence":0.91}
                """);
        var thaiZoneA = advisor.grounding("แนะนำท่องเที่ยวโตเกียว 1 อาทิตย์ ราคาประหยัด", List.of(), true, null);
        assertThat(thaiZoneA.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(thaiZoneA.facts()).extracting(ProductFacts::sku).containsExactly("JP-CHEAP", "JP-MID", "JP-TOP");
        verify(completion).completeJson(anyList(), anyInt());
    }

    @Test
    void zoneBSelectionRescueRequiresNonEmptyDisplayedSkusAndNoOtherExcludedDetails() {
        ProductHybridCoordinator coordinator = new ProductHybridCoordinator(catalog, new ProductMatchEvaluator(catalog, mapper));
        ProductHybridExtractor extractor = new ProductHybridExtractor(completion, mapper, true);

        ProductConversationState withDisplayed = new ProductConversationState(
                1, Set.of("JP"), List.of(7), false, false, false, false,
                null, null, null, null, false, null, false, null, false,
                List.of("JP-CHEAP", "JP-MID", "JP-TOP"));
        ProductConversationState withoutDisplayed = withDisplayed.withDisplayedSkus(List.of());

        var selectionOnly = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.NEEDS_DETAILS,
                List.of(), Set.of(ProductAdvisor.Detail.SELECTION));
        var selectionWithBrowse = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.NEEDS_DETAILS,
                List.of(), Set.of(ProductAdvisor.Detail.SELECTION, ProductAdvisor.Detail.BROWSE));
        var selectionWithOrderSelection = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.NEEDS_DETAILS,
                List.of(), Set.of(ProductAdvisor.Detail.SELECTION, ProductAdvisor.Detail.ORDER_SELECTION));

        assertThat(coordinator.shouldInvokeHybridFallback(extractor, "เอาตัวกลาง", null, selectionOnly, true, withDisplayed))
                .isTrue();
        assertThat(coordinator.shouldInvokeHybridFallback(extractor, "เอาตัวกลาง", null, selectionOnly, true, withoutDisplayed))
                .isFalse();
        assertThat(coordinator.shouldInvokeHybridFallback(extractor, "เอาตัวกลาง", null, selectionOnly, true, null))
                .isFalse();
        assertThat(coordinator.shouldInvokeHybridFallback(extractor, "เอาตัวกลาง", null, selectionWithBrowse, true, withDisplayed))
                .isFalse();
        assertThat(coordinator.shouldInvokeHybridFallback(extractor, "เอาตัวกลาง", null, selectionWithOrderSelection, true, withDisplayed))
                .isFalse();
    }

    @Test
    void conversationalModeSkipsZoneAWhenTier3EnabledButKeepsZoneBAndEnrichesUnfilteredAdvice() {
        ProductHybridCoordinator coordinator = new ProductHybridCoordinator(catalog, new ProductMatchEvaluator(catalog, mapper));
        ProductHybridExtractor extractor = new ProductHybridExtractor(completion, mapper, true);

        var noneGrounding = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.NONE, List.of(), Set.of());
        var missingDaysGrounding = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.NEEDS_DETAILS,
                List.of(), Set.of(ProductAdvisor.Detail.DAYS));

        // Direct coordinator check: skipZoneA=true skips Zone A (NONE), keeps Zone B (NEEDS_DETAILS)
        assertThat(coordinator.shouldInvokeHybridFallback(
                extractor, "Recommend a Tokyo trip plan", null, noneGrounding, true, null, true)).isFalse();
        assertThat(coordinator.shouldInvokeHybridFallback(
                extractor, "Recommend a Tokyo trip plan", null, noneGrounding, true, null, false)).isTrue();
        assertThat(coordinator.shouldInvokeHybridFallback(
                extractor, "แนะนำท่องเที่ยวโตเกียว 1 อาทิตย์", null, missingDaysGrounding, true, null, true)).isTrue();

        // ProductAdvisor.grounding(..., conversationalMode=true) with llmCatalogFallbackEnabled=true skips Zone A
        when(catalog.llmCatalogFallbackEnabled()).thenReturn(true);
        var skippedZoneA = advisor.grounding("แนะนำท่องเที่ยวโตเกียว 1 อาทิตย์ ราคาประหยัด", List.of(), true, null, true);
        assertThat(skippedZoneA.status()).isEqualTo(ProductAdvisor.Status.NONE);
        verifyNoInteractions(completion);

        // Zone B (NEEDS_DETAILS missing DAYS, > 15 chars) still runs when conversationalMode=true
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"SALES_ADVICE","countries":["JP"],"days":7,"confidence":0.92}
                """);
        var zoneBResult = advisor.grounding("Tôi muốn mua eSIM đi Tokyo khoảng một tuần hơn chút", List.of(), true, null, true);
        assertThat(zoneBResult.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        verify(completion).completeJson(anyList(), anyInt());
    }
}
