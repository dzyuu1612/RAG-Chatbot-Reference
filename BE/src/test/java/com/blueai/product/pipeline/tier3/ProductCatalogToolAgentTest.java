package com.blueai.product.pipeline.tier3;

import com.blueai.product.sync.BluecomProductClient;
import com.blueai.product.model.Product;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.config.ProductProperties;
import com.blueai.product.repository.ProductRepository;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.product.pipeline.tier1.ProductSelection;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.blueai.BlueAiAuthApplication;
import com.blueai.auth.exception.ApiException;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ProductCatalogToolAgentTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private ProductCatalogService catalog;
    private RagCompletionClient completionClient;
    private ProductCatalogToolAgent agent;

    private static ProductFacts fact(String sku, Set<String> countries, int days, BigDecimal mb,
                                     boolean unlimited, String price, String currency, String env) {
        return new ProductFacts(
                sku,
                "Travel eSIM " + sku,
                countries,
                days,
                new ProductFacts.DataAllowance(mb, "MB", ProductFacts.DataAllowance.Period.TOTAL, unlimited),
                new BigDecimal(price),
                currency,
                new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1", env,
                        "snap-1", Instant.parse("2026-12-01T00:00:00Z")),
                new ProductFacts.Conditions(Set.of("4G", "5G"), true)
        );
    }

    @BeforeEach
    void setUp() {
        catalog = mock(ProductCatalogService.class);
        completionClient = mock(RagCompletionClient.class);
        agent = new ProductCatalogToolAgent(catalog, completionClient, mapper);

        when(catalog.llmCatalogFallbackEnabled()).thenReturn(true);
        when(catalog.integrationConfigured()).thenReturn(true);
        when(catalog.publicAdviceEnabled()).thenReturn(true);
    }

    @Test
    void gatesPassToKbWithoutInvokingLlm() {
        when(catalog.llmCatalogFallbackEnabled()).thenReturn(false);
        assertThat(agent.resolve("Find me a Japan eSIM", List.of(), false, null).outcome())
                .isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);

        when(catalog.llmCatalogFallbackEnabled()).thenReturn(true);
        when(catalog.integrationConfigured()).thenReturn(false);
        assertThat(agent.resolve("Find me a Japan eSIM", List.of(), false, null).outcome())
                .isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);

        when(catalog.integrationConfigured()).thenReturn(true);
        when(catalog.publicAdviceEnabled()).thenReturn(false);
        assertThat(agent.resolve("Find me a Japan eSIM", List.of(), true, null).outcome())
                .isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);

        when(catalog.publicAdviceEnabled()).thenReturn(true);
        assertThat(agent.resolve("   ", List.of(), false, null).outcome())
                .isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);
        assertThat(agent.resolve("hello", List.of(), false, null).outcome())
                .isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);
        assertThat(agent.resolve("Xin chào", List.of(), false, null).outcome())
                .isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);
        assertThat(agent.resolve("Please answer in English", List.of(), false, null).outcome())
                .isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);
        String flag = "blueai.chat.traditional-chinese-enabled";
        String previous = System.getProperty(flag);
        System.setProperty(flag, "true");
        try {
            assertThat(agent.resolve("早安", List.of(), false, null).outcome())
                    .isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);
            assertThat(agent.resolve("哈囉", List.of(), false, null).outcome())
                    .isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);
            assertThat(agent.resolve("請用繁體中文回答", List.of(), false, null).outcome())
                    .isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);
            assertThat(agent.resolve("繁體中文", List.of(), false, null).outcome())
                    .isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);
        } finally {
            if (previous == null) System.clearProperty(flag); else System.setProperty(flag, previous);
        }
        String esFlag = "blueai.chat.spanish-enabled";
        String prevEs = System.getProperty(esFlag);
        System.setProperty(esFlag, "true");
        try {
            for (String gate : List.of("Hola", "¡Hola!", "Buenos días", "Buenas tardes", "Buenas noches",
                    "Responde en español", "En castellano por favor")) {
                assertThat(agent.resolve(gate, List.of(), false, null).outcome())
                        .as(gate).isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);
            }
        } finally {
            if (prevEs == null) System.clearProperty(esFlag); else System.setProperty(esFlag, prevEs);
        }
        String ptFlag = "blueai.chat.portuguese-enabled";
        String prevPt = System.getProperty(ptFlag);
        System.setProperty(ptFlag, "true");
        try {
            for (String gate : List.of("Olá", "Oi", "Bom dia", "Boa tarde", "Boa noite", "Tudo bem",
                    "Responde em português", "Em português por favor")) {
                assertThat(agent.resolve(gate, List.of(), false, null).outcome())
                        .as(gate).isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);
            }
        } finally {
            if (prevPt == null) System.clearProperty(ptFlag); else System.setProperty(ptFlag, prevPt);
        }
        String deFlag = "blueai.chat.german-enabled";
        String prevDe = System.getProperty(deFlag);
        System.setProperty(deFlag, "true");
        try {
            for (String gate : List.of("Hallo", "Guten Morgen", "Guten Tag", "Guten Abend", "Servus",
                    "Antworten Sie auf Deutsch", "Auf Deutsch bitte", "Deutsch bitte")) {
                assertThat(agent.resolve(gate, List.of(), false, null).outcome())
                        .as(gate).isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);
            }
        } finally {
            if (prevDe == null) System.clearProperty(deFlag); else System.setProperty(deFlag, prevDe);
        }
        String itFlag = "blueai.chat.italian-enabled";
        String prevIt = System.getProperty(itFlag);
        System.setProperty(itFlag, "true");
        try {
            for (String gate : List.of("Ciao", "Buongiorno", "Buonasera", "Salve",
                    "Risponda in italiano", "In italiano per favore", "Italiano per favore")) {
                assertThat(agent.resolve(gate, List.of(), false, null).outcome())
                        .as(gate).isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);
            }
        } finally {
            if (prevIt == null) System.clearProperty(itFlag); else System.setProperty(itFlag, prevIt);
        }

        verifyNoInteractions(completionClient);
    }

    @Test
    void rejectsLowConfidenceTrailingTokensDuplicateKeysAndLogsNoRawCustomerText() {
        Logger logger = (Logger) LoggerFactory.getLogger(ProductCatalogToolAgent.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                    {"action":"SEARCH_CATALOG","confidence":0.69,"countries":["JP"]}
                    """);
            assertThat(agent.resolve("SECRET_CUSTOMER_TOKEN_1", List.of(), false, null).outcome())
                    .isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);

            when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                    {"action":"KB_ONLY","confidence":0.95,"needs_kb_context":true}
                    """);
            assertThat(agent.resolve("How do I scan the QR code?", List.of(), false, null).outcome())
                    .isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);

            when(completionClient.completeJson(anyList(), eq(1024))).thenReturn(
                    "{\"action\":\"SEARCH_CATALOG\",\"confidence\":0.95}{\"extra\":1}");
            assertThat(agent.resolve("SECRET_CUSTOMER_TOKEN_2", List.of(), false, null).outcome())
                    .isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);

            when(completionClient.completeJson(anyList(), eq(1024))).thenReturn(
                    "{\"action\":\"SEARCH_CATALOG\",\"action\":\"KB_ONLY\",\"confidence\":0.95}");
            assertThat(agent.resolve("SECRET_CUSTOMER_TOKEN_3", List.of(), false, null).outcome())
                    .isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);

            assertThat(appender.list)
                    .noneMatch(event -> event.getFormattedMessage().contains("SECRET_CUSTOMER_TOKEN"));
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void rethrowsRateLimitAndAiApiExceptionsAndFallsBackOnOtherErrors() {
        when(completionClient.completeJson(anyList(), eq(1024)))
                .thenThrow(new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMIT", "limit"));
        assertThatThrownBy(() -> agent.resolve("Japan eSIM", List.of(), false, null))
                .isInstanceOf(ApiException.class);

        when(completionClient.completeJson(anyList(), eq(1024)))
                .thenThrow(new ApiException(HttpStatus.BAD_GATEWAY, "AI_QUOTA_EXCEEDED", "quota"));
        assertThatThrownBy(() -> agent.resolve("Japan eSIM", List.of(), false, null))
                .isInstanceOf(ApiException.class);

        when(completionClient.completeJson(anyList(), eq(1024)))
                .thenThrow(new ApiException(HttpStatus.BAD_GATEWAY, "LLM_REQUEST_FAILED", "down"));
        assertThat(agent.resolve("Japan eSIM", List.of(), false, null).outcome())
                .isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);
    }

    @Test
    void searchCatalogReturnsGroundingWithProductSourcesAndValidatedContinuation() {
        var jp1 = fact("BLU-ESIM-JP-7D", Set.of("JP"), 7, BigDecimal.valueOf(10240), false, "150000", "VND", "SANDBOX");
        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                ```json
                {
                  "action": "SEARCH_CATALOG",
                  "confidence": 0.92,
                  "needs_kb_context": true,
                  "countries": ["JP"],
                  "region": null,
                  "bundle_query": null,
                  "min_days": 7,
                  "max_budget_amount": 200000,
                  "max_budget_currency": "VND",
                  "data_gb": 10,
                  "data_period": "TOTAL",
                  "networks": ["5G"],
                  "top_up_required": true,
                  "sort_order": "DATA_DESC",
                  "limit": 4
                }
                ```
                """);
        when(catalog.searchForLlmTool(any(), any(), any(), any(), any(), any(), any(),
                eq(ProductCatalogService.SortOrder.DATA_DESC), eq(4)))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of(jp1)));

        var original = new ProductConversationState(1, Set.of(), List.of(), false, false, false, false,
                null, null, "200000", "VND", false, null, false, null, false, List.of());

        var resolution = agent.resolve("Tokyo 7 days 10GB under 200k VND and how to install?", List.of(), false, original);

        assertThat(resolution.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.CATALOG_CONSULTATION);
        assertThat(resolution.needsKbContext()).isTrue();
        assertThat(resolution.grounding().status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(resolution.grounding().facts()).containsExactly(jp1);
        assertThat(resolution.grounding().sources()).singleElement().satisfies(src -> {
            assertThat(src.sourceType()).isEqualTo("PRODUCT_CATALOG");
            assertThat(src.chunkId()).isEqualTo("BLU-ESIM-JP-7D");
        });
        ProductConversationState cont = resolution.grounding().continuation();
        assertThat(cont.displayedSkus()).containsExactly("BLU-ESIM-JP-7D");
        assertThat(cont.displayedQuoteSignatures()).containsEntry("BLU-ESIM-JP-7D", ProductSelection.quoteSignature(jp1));
        assertThat(cont.countries()).containsExactly("JP");
        assertThat(cont.durations()).containsExactly(7);
        assertThat(cont.budgetAmount()).isEqualTo("200000");
        assertThat(cont.budgetCurrency()).isEqualTo("VND");
        assertThat(validator.validate(cont)).isEmpty();
    }

    @Test
    void searchCatalogPersistsPlanMaxBudgetAcrossFollowupTurns() {
        var jp1 = fact("BLU-ESIM-JP-7D", Set.of("JP"), 7, BigDecimal.valueOf(5120), false, "150000", "VND", "SANDBOX");
        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {
                  "action": "SEARCH_CATALOG",
                  "confidence": 0.93,
                  "needs_kb_context": false,
                  "countries": ["JP"],
                  "min_days": 7,
                  "max_budget_amount": 200000,
                  "max_budget_currency": "VND",
                  "sort_order": "PRICE_ASC",
                  "limit": 4
                }
                """);
        when(catalog.searchForLlmTool(any(), any(), any(), any(), any(), any(), any(), any(), anyInt()))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of(jp1)));

        var first = agent.resolve("Tìm gói Nhật 7 ngày tầm dưới 200k VND", List.of(), false, null);
        ProductConversationState saved = first.grounding().continuation();
        assertThat(saved.budgetAmount()).isEqualTo("200000");
        assertThat(saved.budgetCurrency()).isEqualTo("VND");
        assertThat(saved.budgetPending()).isFalse();
        assertThat(validator.validate(saved)).isEmpty();

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<LlmChatMessage>> messagesCaptor = org.mockito.ArgumentCaptor.forClass(List.class);
        when(completionClient.completeJson(messagesCaptor.capture(), eq(1024))).thenReturn("""
                {
                  "action": "SEARCH_CATALOG",
                  "confidence": 0.91,
                  "needs_kb_context": false,
                  "countries": ["JP"],
                  "min_days": 7,
                  "max_budget_amount": 200000,
                  "max_budget_currency": "VND",
                  "networks": ["5G"],
                  "sort_order": "DATA_DESC",
                  "limit": 4
                }
                """);

        var second = agent.resolve("Có gói 5G nào không?", List.of(), false, saved);
        assertThat(second.grounding().continuation().budgetAmount()).isEqualTo("200000");
        assertThat(second.grounding().continuation().budgetCurrency()).isEqualTo("VND");
        String userPrompt = messagesCaptor.getValue().get(1).content();
        assertThat(userPrompt).contains("max_budget=200000 VND");
    }

    @Test
    void searchCatalogClearsRegionAndBundleWhenCountriesArePresent() {
        var jp1 = fact("BLU-ESIM-JP-7D", Set.of("JP"), 7, BigDecimal.valueOf(3072), false, "86000", "VND", "SANDBOX");
        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {
                  "action": "SEARCH_CATALOG",
                  "confidence": 0.94,
                  "needs_kb_context": false,
                  "countries": ["JP"],
                  "region": "Asia",
                  "bundle_query": "Asia bundle",
                  "min_days": 7,
                  "sort_order": "PRICE_SPREAD",
                  "limit": 6
                }
                """);
        when(catalog.searchForLlmTool(
                eq(Set.of("JP")),
                org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull(),
                eq(7),
                org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull(),
                any(),
                eq(ProductCatalogService.SortOrder.PRICE_SPREAD),
                eq(6)))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of(jp1)));

        var originalWithRegion = new ProductConversationState(1, Set.of(), List.of(), false, false, false, false,
                null, null, null, null, false, null, false, null, false, List.of(),
                ProductSalesRequirements.empty(), null, "Asia", "Asia bundle");
        var resolution = agent.resolve("So sánh gói Nhật 7 ngày", List.of(), false, originalWithRegion);

        assertThat(resolution.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.CATALOG_CONSULTATION);
        assertThat(resolution.grounding().continuation().countries()).containsExactly("JP");
        assertThat(resolution.grounding().continuation().region()).isNull();
        assertThat(resolution.grounding().continuation().bundleQuery()).isNull();
    }

    @Test
    void searchCatalogEmptyOrStaleOrUnavailableReturnsDeterministic() {
        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {"action":"SEARCH_CATALOG","confidence":0.90,"countries":["JP"],"min_days":7}
                """);

        when(catalog.searchForLlmTool(any(), any(), any(), any(), any(), any(), any(), any(), anyInt()))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of()));
        var noMatch = agent.resolve("Japan 7 days", List.of(), false, null);
        assertThat(noMatch.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.DETERMINISTIC);
        assertThat(noMatch.grounding().status()).isEqualTo(ProductAdvisor.Status.NO_MATCHES);

        when(catalog.searchForLlmTool(any(), any(), any(), any(), any(), any(), any(), any(), anyInt()))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.STALE, List.of()));
        var stale = agent.resolve("Japan 7 days", List.of(), false, null);
        assertThat(stale.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.DETERMINISTIC);
        assertThat(stale.grounding().status()).isEqualTo(ProductAdvisor.Status.STALE);

        when(catalog.searchForLlmTool(any(), any(), any(), any(), any(), any(), any(), any(), anyInt()))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.UNAVAILABLE, List.of()));
        var unavailable = agent.resolve("Japan 7 days", List.of(), false, null);
        assertThat(unavailable.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.DETERMINISTIC);
        assertThat(unavailable.grounding().status()).isEqualTo(ProductAdvisor.Status.UNAVAILABLE);
    }

    @Test
    void inspectDisplayedUsesSnapshotBySkusAndRefreshesSignatures() {
        var jp1 = fact("JP-1", Set.of("JP"), 7, BigDecimal.valueOf(5120), false, "100000", "VND", "SANDBOX");
        var jp2 = fact("JP-2", Set.of("JP"), 7, BigDecimal.valueOf(10240), false, "180000", "VND", "SANDBOX");
        var state = new ProductConversationState(1, Set.of("JP"), List.of(7), false, false, false, false,
                null, null, null, null, false, null, false, null, false, List.of("JP-1", "JP-2"));

        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {"action":"INSPECT_DISPLAYED","confidence":0.89,"needs_kb_context":false}
                """);
        when(catalog.snapshotBySkus(List.of("JP-1", "JP-2")))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of(jp1, jp2)));

        var resolution = agent.resolve("Tell me more about those two plans", List.of(), false, state);
        assertThat(resolution.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.CATALOG_CONSULTATION);
        assertThat(resolution.grounding().facts()).containsExactly(jp1, jp2);
        assertThat(resolution.grounding().continuation().displayedQuoteSignatures())
                .containsKeys("JP-1", "JP-2");
    }

    @Test
    void selectForCheckoutResolvesBySkuOptionIndexAndPreferenceAndGuardsPriceChangeTiesAndMultiCurrency() {
        var jpCheap = fact("JP-CHEAP", Set.of("JP"), 7, BigDecimal.valueOf(3072), false, "100000", "VND", "PRODUCTION");
        var jpExp = fact("JP-EXP", Set.of("JP"), 7, BigDecimal.valueOf(20480), false, "300000", "VND", "PRODUCTION");
        Map<String, String> sigs = Map.of(
                "JP-CHEAP", ProductSelection.quoteSignature(jpCheap),
                "JP-EXP", ProductSelection.quoteSignature(jpExp));
        var state = new ProductConversationState(1, Set.of("JP"), List.of(7), false, false, false, false,
                null, null, null, null, false, null, false, null, false,
                List.of("JP-CHEAP", "JP-EXP"), null, null, null, null, sigs);

        when(catalog.snapshotBySkus(List.of("JP-CHEAP", "JP-EXP")))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of(jpCheap, jpExp)));

        // 1. Select by option_index = 2
        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {"action":"SELECT_FOR_CHECKOUT","confidence":0.95,"option_index":2}
                """);
        var byIndex = agent.resolve("I'll take option 2", List.of(), false, state);
        assertThat(byIndex.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.ORDER_SELECTION);
        assertThat(byIndex.grounding().isOrderSelection()).isTrue();
        assertThat(byIndex.grounding().selectedProduct()).contains(jpExp);
        assertThat(byIndex.grounding().continuation().selectedSku()).isEqualTo("JP-EXP");
        assertThat(byIndex.grounding().continuation().displayedQuoteSignatures())
                .containsEntry("JP-EXP", ProductSelection.quoteSignature(jpExp));

        // 2. Select by CHEAPEST preference
        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {"action":"SELECT_FOR_CHECKOUT","confidence":0.95,"preference":"CHEAPEST"}
                """);
        var byCheapest = agent.resolve("Buy the cheapest one", List.of(), false, state);
        assertThat(byCheapest.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.ORDER_SELECTION);
        assertThat(byCheapest.grounding().selectedProduct()).contains(jpCheap);

        // 3. quoteSignature mismatch -> must NOT auto-checkout, returns CATALOG_CONSULTATION with refreshed facts
        var jpCheapRepriced = fact("JP-CHEAP", Set.of("JP"), 7, BigDecimal.valueOf(3072), false, "120000", "VND", "PRODUCTION");
        when(catalog.snapshotBySkus(List.of("JP-CHEAP", "JP-EXP")))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of(jpCheapRepriced, jpExp)));
        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {"action":"SELECT_FOR_CHECKOUT","confidence":0.95,"selected_sku":"JP-CHEAP"}
                """);
        var repriced = agent.resolve("Buy JP-CHEAP", List.of(), false, state);
        assertThat(repriced.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.CATALOG_CONSULTATION);
        assertThat(repriced.grounding().isOrderSelection()).isFalse();
        assertThat(repriced.grounding().facts()).containsExactly(jpCheapRepriced, jpExp);
        assertThat(repriced.grounding().continuation().displayedQuoteSignatures())
                .containsEntry("JP-CHEAP", ProductSelection.quoteSignature(jpCheapRepriced));

        // 4. Tied CHEAPEST -> must NOT auto-checkout
        var tieA = fact("JP-A", Set.of("JP"), 7, BigDecimal.valueOf(3072), false, "100000", "VND", "PRODUCTION");
        var tieB = fact("JP-B", Set.of("JP"), 7, BigDecimal.valueOf(5120), false, "100000", "VND", "PRODUCTION");
        var tieState = new ProductConversationState(1, Set.of("JP"), List.of(7), false, false, false, false,
                null, null, null, null, false, null, false, null, false,
                List.of("JP-A", "JP-B"), null, null, null, null,
                Map.of("JP-A", ProductSelection.quoteSignature(tieA), "JP-B", ProductSelection.quoteSignature(tieB)));
        when(catalog.snapshotBySkus(List.of("JP-A", "JP-B")))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of(tieA, tieB)));
        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {"action":"SELECT_FOR_CHECKOUT","confidence":0.95,"preference":"CHEAPEST"}
                """);
        var tied = agent.resolve("Buy cheapest", List.of(), false, tieState);
        assertThat(tied.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.CATALOG_CONSULTATION);
        assertThat(tied.grounding().isOrderSelection()).isFalse();

        // 5. Multi-currency CHEAPEST / HIGHEST_PRICE -> must NOT auto-checkout
        var vndPlan = fact("JP-VND", Set.of("JP"), 7, BigDecimal.valueOf(3072), false, "100000", "VND", "PRODUCTION");
        var usdPlan = fact("JP-USD", Set.of("JP"), 7, BigDecimal.valueOf(3072), false, "5", "USD", "PRODUCTION");
        var multiCurrencyState = new ProductConversationState(1, Set.of("JP"), List.of(7), false, false, false, false,
                null, null, null, null, false, null, false, null, false,
                List.of("JP-VND", "JP-USD"), null, null, null, null,
                Map.of("JP-VND", ProductSelection.quoteSignature(vndPlan), "JP-USD", ProductSelection.quoteSignature(usdPlan)));
        when(catalog.snapshotBySkus(List.of("JP-VND", "JP-USD")))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of(vndPlan, usdPlan)));
        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {"action":"SELECT_FOR_CHECKOUT","confidence":0.95,"preference":"HIGHEST_PRICE"}
                """);
        var multiCurrency = agent.resolve("Buy highest price", List.of(), false, multiCurrencyState);
        assertThat(multiCurrency.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.CATALOG_CONSULTATION);
        assertThat(multiCurrency.grounding().isOrderSelection()).isFalse();
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void sandboxNoticeIsLocalized() {
        assertThat(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("en", true)))
                .contains("SANDBOX");
        assertThat(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("vi", true)))
                .contains("SANDBOX");
        assertThat(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("ja-JP", true)))
                .contains("SANDBOX");
        String flag = "blueai.chat.traditional-chinese-enabled";
        String previous = System.getProperty(flag);
        System.setProperty(flag, "true");
        try {
            assertThat(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("zh-TW", true)))
                    .isEqualTo("以上為 SANDBOX 測試資料，並非已核實的正式報價。");
            assertThat(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("zh-HK", true)))
                    .isEqualTo("以上為 SANDBOX 測試資料，並非已核實的正式報價。");
        } finally {
            if (previous == null) System.clearProperty(flag); else System.setProperty(flag, previous);
        }
        assertThat(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("es", true)))
                .contains("SANDBOX")
                .isEqualTo(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("es-ES", true)));
        assertThat(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("pt", true)))
                .contains("SANDBOX")
                .isEqualTo(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("pt-PT", true)))
                .isEqualTo(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("pt-BR", true)));
        assertThat(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("de", true)))
                .contains("SANDBOX")
                .isEqualTo(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("de-DE", true)))
                .isEqualTo(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("de-AT", true)))
                .isEqualTo(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("de-CH", true)));
        assertThat(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("it", true)))
                .contains("SANDBOX")
                .isEqualTo(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("it-IT", true)))
                .isEqualTo(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("it-CH", true)));
    }

    @Test
    void routesLowDataObjectionToSearchCatalogDataDescAndIncludesPromptGuidance() {
        var jpHigh = fact("JP-UNL", Set.of("JP"), 7, null, true, "300000", "VND", "SANDBOX");
        var state = new ProductConversationState(1, Set.of("JP"), List.of(7), false, false, false, false,
                null, null, null, null, false, null, false, null, false, List.of("JP-SMALL"));

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<LlmChatMessage>> messagesCaptor = org.mockito.ArgumentCaptor.forClass(List.class);
        when(completionClient.completeJson(messagesCaptor.capture(), eq(1024))).thenReturn("""
                {
                  "action": "SEARCH_CATALOG",
                  "confidence": 0.94,
                  "needs_kb_context": false,
                  "countries": ["JP"],
                  "min_days": 7,
                  "sort_order": "DATA_DESC",
                  "limit": 6
                }
                """);
        when(catalog.searchForLlmTool(
                eq(Set.of("JP")),
                org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull(),
                eq(7),
                org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull(),
                any(),
                eq(ProductCatalogService.SortOrder.DATA_DESC),
                eq(6)))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(
                        ProductCatalogService.Availability.READY, List.of(jpHigh)));

        var resolution = agent.resolve("ít dung lượng quá, có gói nhiều data hơn không?", List.of(), false, state);
        assertThat(resolution.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.CATALOG_CONSULTATION);
        assertThat(resolution.grounding().facts()).containsExactly(jpHigh);

        String systemPrompt = messagesCaptor.getValue().getFirst().content();
        assertThat(systemPrompt)
                .contains("DATA_DESC")
                .contains("PRICE_ASC")
                .contains("INSPECT_DISPLAYED")
                .contains("KB_ONLY")
                .contains("INR")
                .contains("LAK")
                .contains("KHR")
                .contains("SAR")
                .contains("AED")
                .contains("QAR")
                .contains("KWD")
                .contains("EGP")
                .contains("MAD")
                .contains("carrier/SIM lock")
                .contains("weather/airport/transport");
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void passesIndicMekongArabicLanguageSwitchesAndGreetingsToKbWithoutToolCall() {
        String[] flags = {
                "blueai.chat.hindi-enabled",
                "blueai.chat.lao-enabled",
                "blueai.chat.khmer-enabled",
                "blueai.chat.arabic-enabled"
        };
        String[] prev = new String[flags.length];
        for (int i = 0; i < flags.length; i++) {
            prev[i] = System.getProperty(flags[i]);
            System.setProperty(flags[i], "true");
        }
        try {
            for (String turn : List.of(
                    "हिंदी में जवाब दें",
                    "नमस्ते",
                    "ຕອບເປັນພາສາລາວ",
                    "ສະບາຍດີ",
                    "សូមឆ្លើយជាភាសាខ្មែរ",
                    "សួស្តី",
                    "تحدث بالعربية",
                    "مرحباً"
            )) {
                var resolution = agent.resolve(turn, List.of(), false, null);
                assertThat(resolution.outcome()).as(turn).isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);
            }
            verifyNoInteractions(completionClient);
        } finally {
            for (int i = 0; i < flags.length; i++) {
                if (prev[i] == null) System.clearProperty(flags[i]);
                else System.setProperty(flags[i], prev[i]);
            }
        }
    }

    @Test
    void downgradesPureDestinationAndLocalLawSearchCatalogToPassToKb() {
        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {"action":"SEARCH_CATALOG","confidence":0.94,"countries":["CH"]}
                """);

        var viTravelTurn = agent.resolve(
                "tư vấn cho mình về Nước Thụy Sĩ đi , mình chưa đi bao giờ , ở đó có được hút thuốc không ?",
                List.of(new LlmChatMessage("assistant", "Bạn cần tư vấn eSIM cho chuyến đi nào?")),
                false,
                null);
        assertThat(viTravelTurn.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);

        var enTravelTurn = agent.resolve(
                "Tell me about Switzerland, I have never been there, is smoking allowed?",
                List.of(new LlmChatMessage("assistant", "Would you like help choosing an eSIM plan?")),
                false,
                null);
        assertThat(enTravelTurn.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);

        assertThat(CatalogToolPrompt.SYSTEM_PROMPT)
                .contains("smoking rules")
                .contains("first-time visitor")
                .contains("even if the previous assistant message offered eSIM help");
        verify(catalog, never()).searchForLlmTool(any(), any(), any(), any(), any(), any(), any(), any(), anyInt());
        verify(catalog, never()).snapshotBySkus(any());
    }

    @Test
    void preservesSearchCatalogForGenuineProductDurationOrActiveStateTurns() {
        var chPlan = fact("BLU-ESIM-CH-7D", Set.of("CH"), 7, BigDecimal.valueOf(5120), false, "180000", "VND", "SANDBOX");
        when(catalog.searchForLlmTool(any(), any(), any(), any(), any(), any(), any(), any(), anyInt()))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of(chPlan)));

        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {"action":"SEARCH_CATALOG","confidence":0.94,"countries":["CH"]}
                """);
        var explicitProduct = agent.resolve("tư vấn gói eSIM đi Thụy Sĩ", List.of(), false, null);
        assertThat(explicitProduct.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.CATALOG_CONSULTATION);
        assertThat(explicitProduct.grounding().facts()).containsExactly(chPlan);

        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {"action":"SEARCH_CATALOG","confidence":0.93,"countries":["CH"],"min_days":7}
                """);
        var explicitDuration = agent.resolve("đi Thụy Sĩ 7 ngày", List.of(), false, null);
        assertThat(explicitDuration.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.CATALOG_CONSULTATION);
        assertThat(explicitDuration.grounding().facts()).containsExactly(chPlan);

        var activeState = new ProductConversationState(1, Set.of("CH"), List.of(7), false, false, false, false,
                null, null, null, null, false, null, false, null, false, List.of("BLU-ESIM-CH-7D"));
        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {"action":"SEARCH_CATALOG","confidence":0.92,"countries":["CH"]}
                """);
        var withActiveState = agent.resolve("có lựa chọn khác ở Thụy Sĩ không?", List.of(), false, activeState);
        assertThat(withActiveState.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.CATALOG_CONSULTATION);
        assertThat(withActiveState.grounding().facts()).containsExactly(chPlan);
    }

    @Test
    void detectsMultilingualCatalogAndConnectivityCues() {
        assertThat(CatalogToolPrompt.hasCatalogOrConnectivityCue("tư vấn gói eSIM đi Thụy Sĩ")).isTrue();
        assertThat(CatalogToolPrompt.hasCatalogOrConnectivityCue("日本 套餐 流量 多少钱")).isTrue();
        assertThat(CatalogToolPrompt.hasCatalogOrConnectivityCue("유심 요금제 가격")).isTrue();
        assertThat(CatalogToolPrompt.hasCatalogOrConnectivityCue("データ プラン 料金")).isTrue();
        assertThat(CatalogToolPrompt.hasCatalogOrConnectivityCue("купить симку тариф интернет")).isTrue();
        assertThat(CatalogToolPrompt.hasCatalogOrConnectivityCue("แพ็กเกจ ซิม เน็ต")).isTrue();
        assertThat(CatalogToolPrompt.hasCatalogOrConnectivityCue("सिम प्लान डेटा")).isTrue();
        assertThat(CatalogToolPrompt.hasCatalogOrConnectivityCue("ຊິມ ແພັກເກດ")).isTrue();
        assertThat(CatalogToolPrompt.hasCatalogOrConnectivityCue("ស៊ីម កញ្ចប់")).isTrue();
        assertThat(CatalogToolPrompt.hasCatalogOrConnectivityCue("شريحة باقة بيانات")).isTrue();
        assertThat(CatalogToolPrompt.hasCatalogOrConnectivityCue("Tell me about Switzerland, is smoking allowed?")).isFalse();
        assertThat(CatalogToolPrompt.hasCatalogOrConnectivityCue("tư vấn cho mình về Nước Thụy Sĩ đi , ở đó có được hút thuốc không ?")).isFalse();

        assertThat(CatalogToolPrompt.hasExplicitConnectivityCue("eSIM")).isTrue();
        assertThat(CatalogToolPrompt.hasExplicitConnectivityCue("gói cước")).isTrue();
        assertThat(CatalogToolPrompt.hasExplicitConnectivityCue("mạng 5G")).isTrue();
        assertThat(CatalogToolPrompt.hasCatalogOrConnectivityCue("eSIM")).isTrue();
        assertThat(CatalogToolPrompt.hasCatalogOrConnectivityCue("gói cước")).isTrue();
        assertThat(CatalogToolPrompt.hasCatalogOrConnectivityCue("mạng 5G")).isTrue();

        for (String nonConnectivity : List.of("mang theo vape", "gợi ý nước", "travel plan", "quốc gia")) {
            assertThat(CatalogToolPrompt.hasExplicitConnectivityCue(nonConnectivity)).as(nonConnectivity).isFalse();
            assertThat(CatalogToolPrompt.hasCatalogOrConnectivityCue(nonConnectivity)).as(nonConnectivity).isFalse();
        }
    }

    @Test
    void downgradesDestinationDiscoveryTripItineraryAndWholeTripBudgetToPassToKb() {
        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {
                  "action": "SEARCH_CATALOG",
                  "confidence": 0.91,
                  "countries": [],
                  "max_budget_amount": 20000000,
                  "max_budget_currency": "VND"
                }
                """);
        var discoveryTurn = agent.resolve(
                "chào bạn , dạo này mình áp lực công việc quá , tính tìm nơi nào đó để du lịch khuây khỏa , bạn có thể gợi ý cho mình nước nào đó không ? ngân sách của mình cỡ 20 triệu",
                List.of(),
                false,
                null);
        assertThat(discoveryTurn.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);

        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {
                  "action": "SEARCH_CATALOG",
                  "confidence": 0.93,
                  "countries": ["TH"],
                  "min_days": 5,
                  "max_budget_amount": 15000000,
                  "max_budget_currency": "VND"
                }
                """);
        var itineraryTurn = agent.resolve(
                "lập lịch trình đi Thái Lan 5 ngày 4 đêm nghỉ dưỡng biển, ngân sách 15 triệu",
                List.of(),
                false,
                null);
        assertThat(itineraryTurn.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);

        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {
                  "action": "SEARCH_CATALOG",
                  "confidence": 0.92,
                  "countries": ["ID"],
                  "min_days": 4,
                  "max_budget_amount": 300,
                  "max_budget_currency": "USD"
                }
                """);
        var wholeTripUsdTurn = agent.resolve(
                "Bali 4 days budget 300 USD",
                List.of(),
                false,
                null);
        assertThat(wholeTripUsdTurn.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.PASS_TO_KB);

        verify(catalog, never()).searchForLlmTool(any(), any(), any(), any(), any(), any(), any(), any(), anyInt());
        verify(catalog, never()).snapshotBySkus(any());
    }

    @Test
    void preservesSearchCatalogForTerseLookupCoupleMultiCountryAndMixedVapeWithEsimCue() {
        var chPlan = fact("BLU-ESIM-CH-7D", Set.of("CH"), 7, BigDecimal.valueOf(5120), false, "180000", "VND", "SANDBOX");
        var seaPlan = fact("BLU-ESIM-SEA-9D", Set.of("TH", "SG", "MY"), 9, BigDecimal.valueOf(10240), false, "550000", "VND", "SANDBOX");
        var twPlan = fact("BLU-ESIM-TW-5D", Set.of("TW"), 5, BigDecimal.valueOf(5120), false, "150000", "VND", "SANDBOX");

        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {"action":"SEARCH_CATALOG","confidence":0.93,"countries":["CH"],"min_days":7}
                """);
        when(catalog.searchForLlmTool(eq(Set.of("CH")), any(), any(), eq(7), any(), any(), any(), any(), anyInt()))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of(chPlan)));
        var terseCh = agent.resolve("đi Thụy Sĩ 7 ngày", List.of(), false, null);
        assertThat(terseCh.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.CATALOG_CONSULTATION);
        assertThat(terseCh.grounding().facts()).containsExactly(chPlan);

        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {
                  "action": "SEARCH_CATALOG",
                  "confidence": 0.93,
                  "countries": ["TH", "SG", "MY"],
                  "min_days": 9,
                  "max_budget_amount": 1200000,
                  "max_budget_currency": "VND",
                  "quantity": 2
                }
                """);
        when(catalog.searchForLlmTool(eq(Set.of("TH", "SG", "MY")), any(), any(), eq(9),
                eq(new ProductCatalogService.Budget(new BigDecimal("1200000"), "VND")),
                any(), any(), any(), anyInt()))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of(seaPlan)));
        var coupleMultiCountry = agent.resolve(
                "Mình đi Thái Lan 4 ngày rồi qua Singapore 3 ngày và Malaysia 2 ngày cho 2 vợ chồng, ngân sách dưới 1 triệu 2, tư vấn giúp mình nhé",
                List.of(),
                false,
                null);
        assertThat(coupleMultiCountry.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.CATALOG_CONSULTATION);
        assertThat(coupleMultiCountry.grounding().facts()).containsExactly(seaPlan);
        assertThat(coupleMultiCountry.grounding().continuation().requirements().quantity()).isEqualTo(2);

        when(completionClient.completeJson(anyList(), eq(1024))).thenReturn("""
                {
                  "action": "SEARCH_CATALOG",
                  "confidence": 0.94,
                  "needs_kb_context": true,
                  "countries": ["TW"],
                  "min_days": 5
                }
                """);
        when(catalog.searchForLlmTool(eq(Set.of("TW")), any(), any(), eq(5), any(), any(), any(), any(), anyInt()))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of(twPlan)));
        var mixedVapeEsim = agent.resolve(
                "Mình sắp đi Đài Loan 5 ngày, tư vấn giúp mình gói eSIM phù hợp và cho hỏi mang thuốc lá điện tử (vape) sang Đài Loan có bị cấm không?",
                List.of(),
                false,
                null);
        assertThat(mixedVapeEsim.outcome()).isEqualTo(ProductCatalogToolAgent.Outcome.CATALOG_CONSULTATION);
        assertThat(mixedVapeEsim.needsKbContext()).isTrue();
        assertThat(mixedVapeEsim.grounding().facts()).containsExactly(twPlan);
    }

    @Nested
    @SpringBootTest(classes = BlueAiAuthApplication.class,
            properties = {"app.products.api-key=synthetic-key", "app.products.auto-sync-enabled=false"})
    @ActiveProfiles("test")
    @Transactional
    class CatalogServiceToolMethodsIntegrationTest {
        @Autowired ProductCatalogService realCatalog;
        @Autowired ProductRepository products;
        @Autowired ProductProperties properties;
        @MockitoBean BluecomProductClient client;

        @BeforeEach
        void setupCatalog() {
            properties.setBaseUrl("https://api.sandbox.bluesim.com.vn/api/open/v1");
            properties.setSourceEnvironment("AUTO");
            properties.setApiKey("synthetic-key");
            properties.setProductionApproved(false);
            properties.setMaxAge(Duration.ofMinutes(30));
            properties.setSellingPriceCurrencyConfirmed(true);
            properties.setLlmCatalogFallbackEnabled(true);
            products.deleteAll();
        }

        @AfterEach
        void resetCatalog() {
            properties.setSellingPriceCurrencyConfirmed(false);
            properties.setLlmCatalogFallbackEnabled(false);
        }

        private ObjectNode plan(String sku, String countries, String regional, int days, String volume,
                                int dataType, String sellingPrice, String currency) {
            var item = mapper.createObjectNode()
                    .put("sku", sku)
                    .put("name", "Plan " + sku)
                    .put("regional", regional)
                    .put("sellingPrice", new BigDecimal(sellingPrice))
                    .put("currencyCode", currency)
                    .put("price", 999999);
            item.putObject("extraData")
                    .put("location", countries)
                    .put("duration", days)
                    .put("volume", volume)
                    .put("dataType", dataType);
            return item;
        }

        private void syncPlans(JsonNode... items) {
            when(client.fetchAll()).thenReturn(List.of(items));
            realCatalog.sync();
        }

        @Test
        void snapshotBySkusSupportsSingleAndMultiplePreservingOrderAndExcludesWholesalePrice() {
            syncPlans(
                    plan("SKU-A", "JP", "Asia", 7, "1024", 1, "100", "USD"),
                    plan("SKU-B", "JP", "Asia", 15, "5120", 1, "200", "USD"),
                    plan("TEST-DEMO", "JP", "Asia", 7, "1024", 1, "10", "USD")
            );

            assertThat(realCatalog.snapshotBySkus(List.of()).availability())
                    .isEqualTo(ProductCatalogService.Availability.UNAVAILABLE);
            assertThat(realCatalog.snapshotBySkus(List.of("1", "2", "3", "4", "5", "6", "7")).availability())
                    .isEqualTo(ProductCatalogService.Availability.UNAVAILABLE);

            var single = realCatalog.snapshotBySkus(List.of("sku-b"));
            assertThat(single.availability()).isEqualTo(ProductCatalogService.Availability.READY);
            assertThat(single.facts()).extracting(ProductFacts::sku).containsExactly("SKU-B");
            assertThat(mapper.valueToTree(single.facts().getFirst()).toString()).doesNotContain("999999");

            var ordered = realCatalog.snapshotBySkus(List.of("SKU-B", "SKU-A", "TEST-DEMO"));
            assertThat(ordered.facts()).extracting(ProductFacts::sku).containsExactly("SKU-B", "SKU-A");

            Product staleA = products.findById("SKU-A").orElseThrow();
            Product staleB = products.findById("SKU-B").orElseThrow();
            Product staleDemo = products.findById("TEST-DEMO").orElseThrow();
            Instant old = Instant.now().minus(Duration.ofHours(2));
            ReflectionTestUtils.setField(staleA, "syncedAt", old);
            ReflectionTestUtils.setField(staleB, "syncedAt", old);
            ReflectionTestUtils.setField(staleDemo, "syncedAt", old);
            products.saveAllAndFlush(List.of(staleA, staleB, staleDemo));
            assertThat(realCatalog.snapshotBySkus(List.of("SKU-A")).availability())
                    .isEqualTo(ProductCatalogService.Availability.STALE);
        }

        @Test
        void searchForLlmToolFiltersAndSortsByAllSortOrders() {
            syncPlans(
                    plan("JP-7-SMALL", "JP", "Asia", 7, "3072", 1, "10", "USD"),
                    plan("JP-15-MID", "JP", "Asia", 15, "10240", 1, "25", "USD"),
                    plan("JP-30-UNL", "JP", "Asia", 30, "unlimited", 1, "40", "USD"),
                    plan("APAC-A1", "JP,KR", "Asia", 10, "5120", 1, "18", "USD"),
                    plan("KR-5-ONLY", "KR", "Asia", 5, "2048", 1, "8", "USD")
            );

            assertThat(realCatalog.searchForLlmTool(Set.of("JP"), null, null, null, null, null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 3).facts())
                    .extracting(ProductFacts::sku)
                    .containsExactly("JP-7-SMALL", "APAC-A1", "JP-15-MID");

            assertThat(realCatalog.searchForLlmTool(Set.of("JP"), null, null, null, null, null, null,
                    ProductCatalogService.SortOrder.PRICE_DESC, 3).facts())
                    .extracting(ProductFacts::sku)
                    .containsExactly("JP-30-UNL", "JP-15-MID", "APAC-A1");

            assertThat(realCatalog.searchForLlmTool(Set.of("JP"), null, null, null, null, null, null,
                    ProductCatalogService.SortOrder.VALIDITY_ASC, 4).facts())
                    .extracting(ProductFacts::sku)
                    .containsExactly("JP-7-SMALL", "APAC-A1", "JP-15-MID", "JP-30-UNL");

            assertThat(realCatalog.searchForLlmTool(Set.of("JP"), null, null, null, null, null, null,
                    ProductCatalogService.SortOrder.DATA_DESC, 4).facts())
                    .extracting(ProductFacts::sku)
                    .containsExactly("JP-30-UNL", "JP-15-MID", "APAC-A1", "JP-7-SMALL");

            assertThat(realCatalog.searchForLlmTool(Set.of("JP"), null, null, null, null, null, null,
                    ProductCatalogService.SortOrder.PRICE_SPREAD, 4).facts())
                    .extracting(ProductFacts::sku)
                    .containsExactly("JP-7-SMALL", "APAC-A1", "JP-30-UNL", "JP-15-MID");

            assertThat(realCatalog.searchForLlmTool(null, "asia", "apac-a1", 10,
                    new ProductCatalogService.Budget(new BigDecimal("20"), "USD"), null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 6).facts())
                    .extracting(ProductFacts::sku)
                    .containsExactly("APAC-A1");

            properties.setSellingPriceCurrencyConfirmed(false);
            assertThat(realCatalog.searchForLlmTool(Set.of("JP"), null, null, null,
                    new ProductCatalogService.Budget(new BigDecimal("20"), "USD"), null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 6).availability())
                    .isEqualTo(ProductCatalogService.Availability.UNAVAILABLE);
        }

        @Test
        void searchForLlmToolAcceptsThbAndRubBudgets() {
            syncPlans(
                    plan("TH-1", "TH", "Asia", 7, "3072", 1, "350", "THB"),
                    plan("RU-1", "RU", "Asia", 7, "3072", 1, "900", "RUB"),
                    plan("TW-1", "TW", "Asia", 7, "3072", 1, "500", "TWD"),
                    plan("HK-1", "HK", "Asia", 7, "3072", 1, "200", "HKD"),
                    plan("MX-1", "MX", "North America", 7, "3072", 1, "450", "MXN"),
                    plan("BR-1", "BR", "South America", 7, "3072", 1, "100", "BRL")
            );
            assertThat(realCatalog.searchForLlmTool(Set.of("TH"), null, null, 7,
                    new ProductCatalogService.Budget(new BigDecimal("400"), "THB"), null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 4).facts())
                    .extracting(ProductFacts::sku).containsExactly("TH-1");
            assertThat(realCatalog.searchForLlmTool(Set.of("RU"), null, null, 7,
                    new ProductCatalogService.Budget(new BigDecimal("1000"), "RUB"), null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 4).facts())
                    .extracting(ProductFacts::sku).containsExactly("RU-1");
            assertThat(realCatalog.searchForLlmTool(Set.of("TW"), null, null, 7,
                    new ProductCatalogService.Budget(new BigDecimal("500"), "TWD"), null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 4).facts())
                    .extracting(ProductFacts::sku).containsExactly("TW-1");
            assertThat(realCatalog.searchForLlmTool(Set.of("HK"), null, null, 7,
                    new ProductCatalogService.Budget(new BigDecimal("200"), "HKD"), null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 4).facts())
                    .extracting(ProductFacts::sku).containsExactly("HK-1");
            assertThat(realCatalog.searchForLlmTool(Set.of("MX"), null, null, 7,
                    new ProductCatalogService.Budget(new BigDecimal("500"), "MXN"), null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 4).facts())
                    .extracting(ProductFacts::sku).containsExactly("MX-1");
            assertThat(realCatalog.searchForLlmTool(Set.of("BR"), null, null, 7,
                    new ProductCatalogService.Budget(new BigDecimal("100"), "BRL"), null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 4).facts())
                    .extracting(ProductFacts::sku).containsExactly("BR-1");
        }

        @Test
        void searchForLlmToolAcceptsIndicMekongAndGccMenaBudgets() {
            syncPlans(
                    plan("IN-1", "IN", "Asia", 7, "3072", 1, "100000", "INR"),
                    plan("LA-1", "LA", "Asia", 7, "3072", 1, "500000", "LAK"),
                    plan("KH-1", "KH", "Asia", 7, "3072", 1, "200000", "KHR"),
                    plan("SA-1", "SA", "Middle East", 7, "3072", 1, "50", "SAR"),
                    plan("AE-1", "AE", "Middle East", 7, "3072", 1, "100", "AED"),
                    plan("QAT-1", "QA", "Middle East", 7, "3072", 1, "75", "QAR"),
                    plan("KW-1", "KW", "Middle East", 7, "3072", 1, "1.50", "KWD"),
                    plan("EG-1", "EG", "Africa", 7, "3072", 1, "500", "EGP"),
                    plan("MA-1", "MA", "Africa", 7, "3072", 1, "150", "MAD")
            );
            assertThat(realCatalog.searchForLlmTool(Set.of("IN"), null, null, 7,
                    new ProductCatalogService.Budget(new BigDecimal("100000"), "INR"), null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 4).facts()).extracting(ProductFacts::sku).containsExactly("IN-1");
            assertThat(realCatalog.searchForLlmTool(Set.of("LA"), null, null, 7,
                    new ProductCatalogService.Budget(new BigDecimal("500000"), "LAK"), null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 4).facts()).extracting(ProductFacts::sku).containsExactly("LA-1");
            assertThat(realCatalog.searchForLlmTool(Set.of("KH"), null, null, 7,
                    new ProductCatalogService.Budget(new BigDecimal("200000"), "KHR"), null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 4).facts()).extracting(ProductFacts::sku).containsExactly("KH-1");
            assertThat(realCatalog.searchForLlmTool(Set.of("SA"), null, null, 7,
                    new ProductCatalogService.Budget(new BigDecimal("50"), "SAR"), null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 4).facts()).extracting(ProductFacts::sku).containsExactly("SA-1");
            assertThat(realCatalog.searchForLlmTool(Set.of("AE"), null, null, 7,
                    new ProductCatalogService.Budget(new BigDecimal("100"), "AED"), null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 4).facts()).extracting(ProductFacts::sku).containsExactly("AE-1");
            assertThat(realCatalog.searchForLlmTool(Set.of("QA"), null, null, 7,
                    new ProductCatalogService.Budget(new BigDecimal("75"), "QAR"), null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 4).facts()).extracting(ProductFacts::sku).containsExactly("QAT-1");
            assertThat(realCatalog.searchForLlmTool(Set.of("KW"), null, null, 7,
                    new ProductCatalogService.Budget(new BigDecimal("2"), "KWD"), null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 4).facts()).extracting(ProductFacts::sku).containsExactly("KW-1");
            assertThat(realCatalog.searchForLlmTool(Set.of("EG"), null, null, 7,
                    new ProductCatalogService.Budget(new BigDecimal("500"), "EGP"), null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 4).facts()).extracting(ProductFacts::sku).containsExactly("EG-1");
            assertThat(realCatalog.searchForLlmTool(Set.of("MA"), null, null, 7,
                    new ProductCatalogService.Budget(new BigDecimal("150"), "MAD"), null, null,
                    ProductCatalogService.SortOrder.PRICE_ASC, 4).facts()).extracting(ProductFacts::sku).containsExactly("MA-1");
        }
    }
}
