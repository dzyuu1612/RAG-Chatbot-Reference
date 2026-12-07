package com.blueai.product.pipeline.tier1;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.locale.ProductLabels;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProductQaHardeningTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private ProductCatalogService catalog;
    private ProductAdvisor advisor;
    private final ProductQueryParser parser = new ProductQueryParser();

    private static ProductFacts fact(String sku, Set<String> countries, int days, BigDecimal mb, boolean unlimited,
                                     String price, String currency) {
        return new ProductFacts(
                sku,
                "Plan " + sku,
                countries,
                days,
                new ProductFacts.DataAllowance(mb, "MB", ProductFacts.DataAllowance.Period.TOTAL, unlimited),
                new BigDecimal(price),
                currency,
                new ProductFacts.Provenance("https://fixture.invalid", "PRODUCTION", "snap-1",
                        Instant.parse("2026-12-01T00:00:00Z")),
                new ProductFacts.Conditions(Set.of("4G", "5G"), true)
        );
    }

    @BeforeEach
    void setUp() {
        catalog = mock(ProductCatalogService.class);
        advisor = new ProductAdvisor(catalog, mapper);
        when(catalog.integrationConfigured()).thenReturn(true);
        when(catalog.publicAdviceEnabled()).thenReturn(true);
    }

    @Test
    void chineseFiveDayEsimWithoutSpaceParsesDaysAndSingapore() {
        var sg5 = fact("SG-5D", Set.of("SG"), 5, BigDecimal.valueOf(3072), false, "90000", "VND");
        when(catalog.adviceSnapshot(Set.of("SG"), 5, null, null))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of(sg5)));

        var grounding = advisor.grounding("你好，我想买新加坡5天eSIM", List.of(), true, null);
        assertThat(grounding.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(grounding.request().countries()).containsExactly("SG");
        assertThat(grounding.request().days()).isEqualTo(5);
        assertThat(grounding.facts()).extracting(ProductFacts::sku).containsExactly("SG-5D");
        verify(catalog).adviceSnapshot(Set.of("SG"), 5, null, null);
    }

    @Test
    void multiCountryItinerarySumsLegDaysAndKeepsCountriesOnGenericRegionalFollowup() {
        var regionalPlan = fact("SEA-9D", Set.of("TH", "SG", "MY"), 9, BigDecimal.valueOf(5120), false, "220000", "VND");
        when(catalog.adviceSnapshot(Set.of("TH", "SG", "MY"), 9, null, null))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of(regionalPlan)));

        var open = advisor.grounding("Tôi muốn mua eSIM", List.of(), true, null);
        var itinerary = advisor.grounding("TH 4d rồi qua SG 3d và MY 2d", List.of(), true, open.continuation());
        assertThat(itinerary.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(itinerary.details()).contains(ProductAdvisor.Detail.ITINERARY)
                .doesNotContain(ProductAdvisor.Detail.MULTIPLE_DURATIONS);
        assertThat(itinerary.request().countries()).containsExactlyInAnyOrder("TH", "SG", "MY");
        assertThat(itinerary.request().days()).isEqualTo(9);
        assertThat(itinerary.continuation().requirements().legs()).hasSize(3);

        var regionalFollowup = advisor.grounding("gói khu vực", List.of(), true, itinerary.continuation());
        assertThat(regionalFollowup.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(regionalFollowup.request().countries()).containsExactlyInAnyOrder("TH", "SG", "MY");
        assertThat(regionalFollowup.request().days()).isEqualTo(9);
        assertThat(regionalFollowup.facts()).extracting(ProductFacts::sku).containsExactly("SEA-9D");

        var genericGoiChung = advisor.grounding("gói chung", List.of(), true, itinerary.continuation());
        assertThat(genericGoiChung.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(genericGoiChung.request().countries()).containsExactlyInAnyOrder("TH", "SG", "MY");

        var genericRegionalEn = advisor.grounding("regional plan", List.of(), true, itinerary.continuation());
        assertThat(genericRegionalEn.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(genericRegionalEn.request().countries()).containsExactlyInAnyOrder("TH", "SG", "MY");

        var directSingleTurn = parser.parse("eSIM TH 4d rồi qua SG 3d và MY 2d", List.of(), null);
        assertThat(directSingleTurn.countries()).containsExactlyInAnyOrder("TH", "SG", "MY");
        assertThat(directSingleTurn.days()).isEqualTo(9);
        assertThat(directSingleTurn.details()).contains(ProductAdvisor.Detail.ITINERARY)
                .doesNotContain(ProductAdvisor.Detail.MULTIPLE_DURATIONS);

        var germanRange = parser.parse("Ich suche eine eSIM für Japan zwei oder drei Tage", List.of(), null);
        assertThat(germanRange.details()).contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2 vợ chồng", "hai vợ chồng", "2 anh em", "2 chị em", "2 mẹ con", "cặp vợ chồng"})
    void vietnamesePairsParseAsQuantityTwo(String phrase) {
        var req = ProductSalesRequirements.update(
                ProductSalesRequirements.empty(),
                "eSIM Nhật 7 ngày cho " + phrase + " ngân sách 500k VND",
                true
        );
        assertThat(req.quantity()).isEqualTo(2);
        assertThat(req.pending()).contains(ProductSalesRequirements.Clarification.BUDGET_SCOPE);
    }

    @Test
    void comparisonSupportsVietnameseComparativesTwoOrdinalsAndRefreshesFromLatestAssistantMessage() {
        var p1 = fact("7D-1024", Set.of("JP"), 7, BigDecimal.valueOf(1024), false, "30000", "VND");
        var p2 = fact("7D-3072", Set.of("JP"), 7, BigDecimal.valueOf(3072), false, "100000", "VND");
        var p3 = fact("7D-UNL", Set.of("JP"), 7, null, true, "200000", "VND");
        List<ProductFacts> catalogPlans = List.of(p1, p2, p3);
        when(catalog.comparisonSnapshot(anyList())).thenAnswer(inv -> {
            List<String> skus = inv.getArgument(0);
            return new ProductCatalogService.AdviceSnapshot(
                    ProductCatalogService.Availability.READY,
                    skus.stream().flatMap(s -> catalogPlans.stream().filter(f -> f.sku().equalsIgnoreCase(s))).toList()
            );
        });

        var saved = new ProductConversationState(
                1, Set.of("JP"), List.of(7), false, false, false, false,
                null, null, null, null, false, null, false, null, false,
                List.of("7D-1024", "7D-3072", "7D-UNL")
        );

        var twoOrdinals = advisor.grounding("Gói số 2 khác gì gói số 1?", List.of(), true, saved);
        assertThat(twoOrdinals.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(twoOrdinals.details()).contains(ProductAdvisor.Detail.COMPARISON);
        assertThat(twoOrdinals.facts()).extracting(ProductFacts::sku).containsExactly("7D-3072", "7D-1024");

        var oneVsThree = advisor.grounding("Gói số 1 so với gói số 3 hơn gì?", List.of(), true, saved);
        assertThat(oneVsThree.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(oneVsThree.facts()).extracting(ProductFacts::sku).containsExactly("7D-1024", "7D-UNL");

        var conversationalHistory = List.of(
                new LlmChatMessage("user", "Tư vấn eSIM Nhật 7 ngày"),
                new LlmChatMessage("assistant",
                        "Mình gợi ý 2 gói phù hợp nhất cho bạn:\n1. **7D-3072** (3GB/7 ngày)\n2. **7D-UNL** (Unlimited/7 ngày)")
        );
        var compareTwoShown = advisor.grounding("So sánh giúp mình 2 gói phù hợp nhất", conversationalHistory, true, saved);
        assertThat(compareTwoShown.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(compareTwoShown.details()).contains(ProductAdvisor.Detail.COMPARISON);
        assertThat(compareTwoShown.facts()).extracting(ProductFacts::sku).containsExactly("7D-3072", "7D-UNL");

        var khacNhau = parser.parse("Hai gói này khác nhau chỗ nào?", conversationalHistory, saved);
        assertThat(khacNhau.details()).contains(ProductAdvisor.Detail.COMPARISON);
        assertThat(khacNhau.comparisonSkus()).containsExactly("7D-3072", "7D-UNL");
    }

    @Test
    void fakeSkuAndOutOfCatalogAlternativesReturnNoMatchesImmediately() {
        var realPlan = fact("BLU-ESIM-JP-7D", Set.of("JP"), 7, BigDecimal.valueOf(3072), false, "100000", "VND");
        when(catalog.adviceSnapshot(anySet(), nullable(Integer.class), nullable(ProductCatalogService.Budget.class), nullable(String.class)))
                .thenAnswer(inv -> {
                    Set<String> countries = inv.getArgument(0);
                    String sku = inv.getArgument(3);
                    if ("BLU-ESIM-JP-7D".equalsIgnoreCase(sku)) {
                        return new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of(realPlan));
                    }
                    if (countries.contains("JP") && sku == null) {
                        return new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of(realPlan));
                    }
                    return new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of());
                });

        var fakeSkuPendingCurrency = advisor.grounding("Giá gói BLU-ESIM-FAKE-999 dưới 200?", List.of(), true, null);
        assertThat(fakeSkuPendingCurrency.status()).isEqualTo(ProductAdvisor.Status.NO_MATCHES);

        var realSkuPendingCurrency = advisor.grounding("Giá gói BLU-ESIM-JP-7D dưới 200?", List.of(), true, null);
        assertThat(realSkuPendingCurrency.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(realSkuPendingCurrency.details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);

        var outOfCatalogAlternatives = advisor.grounding("Tư vấn eSIM Triều Tiên hoặc Cuba 90 ngày", List.of(), true, null);
        assertThat(outOfCatalogAlternatives.status()).isEqualTo(ProductAdvisor.Status.NO_MATCHES);

        var open = advisor.grounding("Tôi muốn mua eSIM", List.of(), true, null);
        var followupOutOfCatalog = advisor.grounding("Triều Tiên hoặc Cuba 90 ngày", List.of(), true, open.continuation());
        assertThat(followupOutOfCatalog.status()).isEqualTo(ProductAdvisor.Status.NO_MATCHES);

        var partialCatalogAlternatives = advisor.grounding("Tư vấn eSIM Nhật Bản hoặc Cuba 7 ngày", List.of(), true, null);
        assertThat(partialCatalogAlternatives.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(partialCatalogAlternatives.details()).contains(ProductAdvisor.Detail.ALTERNATIVES);
    }

    @Test
    void englishSingularOptionGrammarAndHindiTopUpTerminologyAreClean() {
        var jp1 = fact("JP-1", Set.of("JP"), 7, BigDecimal.valueOf(3072), false, "10", "USD");
        var jp2 = fact("JP-2", Set.of("JP"), 7, BigDecimal.valueOf(5120), false, "15", "USD");
        var en = new ReplyLanguagePolicy.State("en", false);

        var singleReply = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.MATCHES, List.of(jp1), Set.of())
                .deterministicReply(en).orElseThrow();
        assertThat(singleReply).contains("(1 option)").doesNotContain("(1 options)");

        var multiReply = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.MATCHES, List.of(jp1, jp2), Set.of())
                .deterministicReply(en).orElseThrow();
        assertThat(multiReply).contains("(2 options)");

        var hiBundle = ResourceBundle.getBundle("com.blueai.product.labels",
                ProductLabels.locale("hi-IN"),
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_DEFAULT));
        for (String key : hiBundle.keySet()) {
            assertThat(hiBundle.getString(key)).as("labels_hi[%s]", key).doesNotContain("शीर्ष-अप");
        }
        assertThat(hiBundle.getString("reply.noTopup")).contains("टॉप-अप");
    }
}
