package com.blueai.product.pipeline.tier1;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.pipeline.tier3.ProductCatalogToolAgent;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductDataRequirement;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.model.ProductSalesFlow;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.studio.service.BotRuntimeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProductSmoothFlowTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private ProductCatalogService catalog;
    private ProductAdvisor advisor;
    private RagCompletionClient completionClient;
    private ProductCatalogToolAgent toolAgent;
    private List<ProductFacts> plans;

    private static ProductFacts fact(String sku, Set<String> countries, int days, int gb, int price) {
        return new ProductFacts(
                sku,
                "Travel eSIM " + sku,
                countries,
                days,
                new ProductFacts.DataAllowance(
                        BigDecimal.valueOf(gb * 1024L), "MB", ProductFacts.DataAllowance.Period.TOTAL),
                BigDecimal.valueOf(price),
                "VND",
                new ProductFacts.Provenance(
                        "https://api.sandbox.bluesim.com.vn/api/open/v1",
                        "SANDBOX",
                        "snap-1",
                        Instant.parse("2026-12-01T00:00:00Z")),
                new ProductFacts.Conditions(Set.of("4G", "5G"), true)
        );
    }

    @BeforeEach
    void setUp() {
        catalog = mock(ProductCatalogService.class);
        advisor = new ProductAdvisor(catalog, mapper);
        completionClient = mock(RagCompletionClient.class);
        toolAgent = new ProductCatalogToolAgent(catalog, completionClient, mapper);

        plans = List.of(
                fact("APAC-10D-CHEAP", Set.of("TH", "SG", "MY"), 10, 5, 150000),
                fact("APAC-10D-PRO", Set.of("TH", "SG", "MY"), 10, 15, 280000),
                fact("APAC-5D-SHORT", Set.of("TH", "SG", "MY"), 5, 3, 90000),
                fact("JP-10D", Set.of("JP"), 10, 10, 190000)
        );

        when(catalog.integrationConfigured()).thenReturn(true);
        when(catalog.publicAdviceEnabled()).thenReturn(true);
        when(catalog.llmCatalogFallbackEnabled()).thenReturn(true);
        when(catalog.adviceSnapshot(
                anySet(), nullable(Integer.class), nullable(ProductCatalogService.Budget.class),
                nullable(String.class)))
                .thenAnswer(i -> snapshot(i.getArgument(0), i.getArgument(1), i.getArgument(2), i.getArgument(3), null, ProductSalesRequirements.empty()));
        when(catalog.adviceSnapshot(
                anySet(), nullable(Integer.class), nullable(ProductCatalogService.Budget.class),
                nullable(String.class), nullable(ProductDataRequirement.class)))
                .thenAnswer(i -> snapshot(i.getArgument(0), i.getArgument(1), i.getArgument(2), i.getArgument(3), i.getArgument(4), ProductSalesRequirements.empty()));
        when(catalog.adviceSnapshot(
                anySet(), nullable(Integer.class), nullable(ProductCatalogService.Budget.class),
                nullable(String.class), nullable(ProductDataRequirement.class), any(ProductSalesRequirements.class)))
                .thenAnswer(i -> snapshot(i.getArgument(0), i.getArgument(1), i.getArgument(2), i.getArgument(3), i.getArgument(4), i.getArgument(5)));
    }

    private ProductCatalogService.AdviceSnapshot snapshot(
            Set<String> countries, Integer days, ProductCatalogService.Budget budget,
            String sku, ProductDataRequirement data, ProductSalesRequirements req) {
        List<ProductFacts> matched = plans.stream()
                .filter(f -> f.countryCodes().containsAll(countries))
                .filter(f -> sku == null || f.sku().equalsIgnoreCase(sku))
                .filter(f -> days == null || (f.validityDays() != null && f.validityDays() >= days))
                .filter(f -> budget == null || (budget.currencyCode().equals(f.currencyCode())
                        && f.sellingPrice().compareTo(budget.amount()) <= 0))
                .filter(f -> data == null || data.matches(f))
                .filter(req::matches)
                .toList();
        return new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, matched);
    }

    @Test
    void hotspotPolicyFollowupOnDisplayedTenDaySkusRoutesToKb() {
        List<ProductSalesRequirements.TravelLeg> legs = List.of(
                new ProductSalesRequirements.TravelLeg(Set.of("TH"), 4),
                new ProductSalesRequirements.TravelLeg(Set.of("SG"), 3),
                new ProductSalesRequirements.TravelLeg(Set.of("MY"), 2)
        );
        ProductSalesRequirements reqs = new ProductSalesRequirements(null, Set.of(), 2, false, Set.of(), legs);
        ProductConversationState nineDayState = new ProductConversationState(
                1, Set.of("TH", "SG", "MY"), List.of(9), false, true, false, false,
                null, null, null, null, false, null, false, null, false,
                List.of("APAC-10D-CHEAP", "APAC-10D-PRO"), reqs, ProductSalesFlow.advice(), null, null, Map.of());

        String question = "Gói khu vực 10 ngày rẻ nhất có phát hotspot Wi-Fi được không bạn?";
        ProductAdvisor.Grounding grounding = advisor.grounding(question, List.of(), true, nineDayState);

        assertThat(grounding.details()).contains(ProductAdvisor.Detail.CAPABILITIES);
        assertThat(grounding.request().days()).isEqualTo(10);
        assertThat(BotRuntimeService.isCapabilitiesPolicyKbFollowup(grounding, question, nineDayState)).isTrue();

        // Without displayed SKUs, a 10-day question on a 9-day state must not trigger the displayed-plan bypass.
        ProductConversationState withoutDisplayed = nineDayState.withDisplayedSkus(List.of());
        assertThat(BotRuntimeService.isCapabilitiesPolicyKbFollowup(grounding, question, withoutDisplayed)).isFalse();

        // Asking about fewer days than origDays must still return false.
        String shorterQuestion = "Gói khu vực 5 ngày rẻ nhất có phát hotspot Wi-Fi được không bạn?";
        ProductAdvisor.Grounding shorterGrounding = advisor.grounding(shorterQuestion, List.of(), true, nineDayState);
        assertThat(BotRuntimeService.isCapabilitiesPolicyKbFollowup(shorterGrounding, shorterQuestion, nineDayState)).isFalse();

        // Switching country must still return false.
        String otherCountryQuestion = "Gói Nhật 10 ngày có phát hotspot Wi-Fi được không bạn?";
        ProductAdvisor.Grounding otherCountryGrounding = advisor.grounding(otherCountryQuestion, List.of(), true, nineDayState);
        assertThat(BotRuntimeService.isCapabilitiesPolicyKbFollowup(otherCountryGrounding, otherCountryQuestion, nineDayState)).isFalse();
    }

    @Test
    void explicitCheckoutTurnClearsStaleCapabilitiesAndPreservesQuantity() {
        ProductFacts cheap = plans.get(0);
        ProductFacts pro = plans.get(1);
        Map<String, String> signatures = Map.of(
                cheap.sku(), ProductSelection.quoteSignature(cheap),
                pro.sku(), ProductSelection.quoteSignature(pro)
        );
        ProductSalesRequirements staleCapabilitiesReqs = new ProductSalesRequirements(
                null, Set.of(), 2, false, Set.of(ProductSalesRequirements.Clarification.CAPABILITIES), List.of());
        ProductConversationState stateWithStaleCapabilities = new ProductConversationState(
                1, Set.of("TH", "SG", "MY"), List.of(9), false, true, false, false,
                null, null, null, null, false, null, false, null, false,
                List.of("APAC-10D-CHEAP", "APAC-10D-PRO"), staleCapabilitiesReqs,
                ProductSalesFlow.advice(), null, null, signatures);

        String checkoutTurn = "Ok vậy chốt cho mình gói khu vực 10 ngày rẻ nhất đó cho 2 vợ chồng nhé";
        ProductAdvisor.Grounding grounding = advisor.grounding(checkoutTurn, List.of(), true, stateWithStaleCapabilities);

        assertThat(grounding.isOrderSelection()).isTrue();
        assertThat(grounding.details()).doesNotContain(ProductAdvisor.Detail.CAPABILITIES);
        assertThat(grounding.selectedProduct()).contains(cheap);
        assertThat(grounding.continuation().requirements().pending())
                .doesNotContain(ProductSalesRequirements.Clarification.CAPABILITIES);
        assertThat(grounding.continuation().requirements().quantity()).isEqualTo(2);

        // If the checkout turn itself asserts a capability, CAPABILITIES must remain enforced.
        String capabilityCheckoutTurn = "Chốt cho mình gói khu vực 10 ngày rẻ nhất có phát hotspot Wi-Fi";
        ProductAdvisor.Grounding blocked = advisor.grounding(
                capabilityCheckoutTurn, List.of(), true, stateWithStaleCapabilities);
        assertThat(blocked.isOrderSelection()).isFalse();
        assertThat(blocked.details()).contains(ProductAdvisor.Detail.CAPABILITIES);
    }

    @Test
    void catalogToolAgentPreservesQuantityAndCarriesStateHints() {
        String turn1 = "Mình đi Thái Lan 4 ngày rồi qua Singapore 3 ngày và Malaysia 2 ngày cho 2 vợ chồng, ngân sách dưới 1 triệu 2, tư vấn giúp mình nhé";
        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {
                  "action": "SEARCH_CATALOG",
                  "confidence": 0.95,
                  "needs_kb_context": false,
                  "countries": ["TH", "SG", "MY"],
                  "min_days": 9,
                  "max_budget_amount": 1200000,
                  "max_budget_currency": "VND",
                  "sort_order": "PRICE_ASC",
                  "limit": 4
                }
                """);
        when(catalog.searchForLlmTool(any(), any(), any(), any(), any(), any(), any(), any(), anyInt()))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(
                        ProductCatalogService.Availability.READY, List.of(plans.get(0), plans.get(1))));

        ProductCatalogToolAgent.Resolution first = toolAgent.resolve(turn1, List.of(), false, null);

        assertThat(first.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.CATALOG_CONSULTATION);
        ProductConversationState savedState = first.grounding().continuation();
        assertThat(savedState.requirements()).isNotNull();
        assertThat(savedState.requirements().quantity()).isEqualTo(2);
        assertThat(validator.validate(savedState)).isEmpty();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<LlmChatMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        when(completionClient.completeJson(messagesCaptor.capture(), eq(1024))).thenReturn("""
                {
                  "action": "SEARCH_CATALOG",
                  "confidence": 0.94,
                  "needs_kb_context": false,
                  "countries": ["TH", "SG", "MY"],
                  "min_days": 10,
                  "sort_order": "PRICE_ASC",
                  "limit": 3
                }
                """);

        ProductCatalogToolAgent.Resolution second = toolAgent.resolve("Gói nào rẻ nhất?", List.of(), false, savedState);

        String userPrompt = messagesCaptor.getValue().get(1).content();
        assertThat(userPrompt).contains("quantity=2");
        assertThat(second.grounding().continuation().requirements().quantity()).isEqualTo(2);
    }

    @Test
    void explicitCheckoutAfterDisplayedMultiCountryCouplePlansDoesNotFalselyTriggerBudgetScope() {
        ProductFacts cheap = plans.get(0);
        ProductFacts pro = plans.get(1);
        Map<String, String> signatures = Map.of(
                cheap.sku(), ProductSelection.quoteSignature(cheap),
                pro.sku(), ProductSelection.quoteSignature(pro)
        );
        ProductSalesRequirements priorReq = new ProductSalesRequirements(
                null,
                Set.of(),
                2,
                false,
                Set.of(),
                List.of(
                        new ProductSalesRequirements.TravelLeg(Set.of("TH"), 4),
                        new ProductSalesRequirements.TravelLeg(Set.of("SG"), 3),
                        new ProductSalesRequirements.TravelLeg(Set.of("MY"), 2)
                ));
        ProductConversationState savedState = new ProductConversationState(
                1,
                Set.of("TH", "SG", "MY"),
                List.of(9),
                false,
                true,
                false,
                false,
                null,
                null,
                "1200000",
                "VND",
                false,
                null,
                false,
                null,
                false,
                List.of("APAC-10D-CHEAP", "APAC-10D-PRO"),
                priorReq,
                ProductSalesFlow.advice(),
                null,
                null,
                signatures);

        String checkoutTurn = "Ok vậy chốt cho mình gói khu vực 10 ngày rẻ nhất đó cho 2 vợ chồng nhé";
        ProductAdvisor.Grounding grounding = advisor.grounding(checkoutTurn, List.of(), true, savedState);

        assertThat(grounding.details()).doesNotContain(ProductAdvisor.Detail.BUDGET_SCOPE);
        assertThat(grounding.isOrderSelection()).isTrue();
        assertThat(grounding.selectedProduct()).contains(cheap);
        assertThat(grounding.facts()).extracting(ProductFacts::sku).containsExactly("APAC-10D-CHEAP");

        ProductAdvisor.Grounding control = advisor.grounding(
                "Recommend USA eSIM 30 days for 4 people, budget 800000 VND", List.of(), true, null);
        assertThat(control.details()).contains(ProductAdvisor.Detail.BUDGET_SCOPE);
    }
}
