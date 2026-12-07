package com.blueai.product.pipeline.tier2;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductDataRequirement;
import com.blueai.product.model.ProductFacts;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.blueai.auth.exception.ApiException;
import com.blueai.quota.AiTokenQuotaService;
import com.blueai.rag.chat.RagChatProperties;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.rag.chat.service.RagRestClientFactory;
import com.blueai.system.service.GeminiUsageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ProductHybridExtractorTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private RagCompletionClient completionClient;
    private ProductHybridExtractor extractor;

    @BeforeEach
    void setUp() {
        completionClient = mock(RagCompletionClient.class);
        extractor = new ProductHybridExtractor(completionClient, mapper, true);
    }

    @Test
    void extractsTokyoAndColloquialDaysWithBudgetAndNetworks() {
        when(completionClient.completeJson(anyList(), anyInt())).thenReturn("""
                {
                  "intent": "SALES_ADVICE",
                  "countries": ["JP"],
                  "region": null,
                  "bundle_name": null,
                  "days": 7,
                  "budget_amount": 500000,
                  "budget_currency": "VND",
                  "data_gb": 2,
                  "data_period": "DAILY",
                  "networks": ["5G", "4G"],
                  "top_up_required": true,
                  "confidence": 0.94
                }
                """);

        Optional<ProductHybridExtractor.ExtractedQuery> result = extractor.extract(
                "I'm flying to Tokyo for a week, need 5G with 2GB/day under 500k VND, top up needed",
                List.of(),
                null
        );

        assertThat(result).isPresent();
        ProductHybridExtractor.ExtractedQuery query = result.get();
        assertThat(query.intent()).isEqualTo(ProductHybridExtractor.Intent.SALES_ADVICE);
        assertThat(query.countries()).containsExactly("JP");
        assertThat(query.region()).isNull();
        assertThat(query.bundleQuery()).isNull();
        assertThat(query.days()).isEqualTo(7);
        assertThat(query.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("500000"), "VND"));
        assertThat(query.data()).isEqualTo(new ProductDataRequirement(
                new BigDecimal("2048"),
                ProductFacts.DataAllowance.Period.DAILY,
                false,
                ProductDataRequirement.Relation.MINIMUM
        ));
        assertThat(query.networks()).containsExactlyInAnyOrder("4G", "5G");
        assertThat(query.topUpRequired()).isTrue();
        assertThat(query.confidence()).isEqualTo(0.94);
    }

    @ParameterizedTest
    @CsvSource({
            "Seoul, KR, 15",
            "Sydney, AU, 14",
            "Singapore, SG, 5"
    })
    void extractsCitiesAndColloquialDurations(String city, String expectedIso, int expectedDays) {
        when(completionClient.completeJson(anyList(), anyInt())).thenReturn("""
                {
                  "intent": "SALES_ADVICE",
                  "countries": ["%s"],
                  "region": null,
                  "bundle_name": null,
                  "days": %d,
                  "budget_amount": null,
                  "budget_currency": null,
                  "data_gb": 10,
                  "data_period": "TOTAL",
                  "networks": [],
                  "top_up_required": null,
                  "confidence": 0.88
                }
                """.formatted(expectedIso, expectedDays));

        Optional<ProductHybridExtractor.ExtractedQuery> result = extractor.extract(
                "Going to " + city + " for " + expectedDays + " days",
                List.of(),
                null
        );

        assertThat(result).isPresent();
        assertThat(result.get().countries()).containsExactly(expectedIso);
        assertThat(result.get().days()).isEqualTo(expectedDays);
        assertThat(result.get().data()).isEqualTo(new ProductDataRequirement(
                new BigDecimal("10240"),
                ProductFacts.DataAllowance.Period.TOTAL,
                false,
                ProductDataRequirement.Relation.MINIMUM
        ));
    }

    @Test
    void extractsRegionalBundleUnlimitedDataAndAvailabilityIntent() {
        when(completionClient.completeJson(anyList(), anyInt())).thenReturn("""
                {
                  "intent": "AVAILABILITY",
                  "countries": [],
                  "region": "asia",
                  "bundle_name": "APAC Plus",
                  "days": 10,
                  "budget_amount": 35.5,
                  "budget_currency": "usd",
                  "data_gb": null,
                  "data_period": "UNLIMITED",
                  "networks": ["4g"],
                  "top_up_required": false,
                  "confidence": 0.91
                }
                """);

        Optional<ProductHybridExtractor.ExtractedQuery> result = extractor.extract(
                "Do you have APAC Plus unlimited eSIM for Asia?",
                List.of(),
                null
        );

        assertThat(result).isPresent();
        ProductHybridExtractor.ExtractedQuery query = result.get();
        assertThat(query.intent()).isEqualTo(ProductHybridExtractor.Intent.AVAILABILITY);
        assertThat(query.countries()).isEmpty();
        assertThat(query.region()).isEqualTo("Asia");
        assertThat(query.bundleQuery()).isEqualTo("APAC Plus");
        assertThat(query.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("35.5"), "USD"));
        assertThat(query.data()).isEqualTo(new ProductDataRequirement(
                null,
                ProductFacts.DataAllowance.Period.TOTAL,
                true,
                ProductDataRequirement.Relation.MINIMUM
        ));
        assertThat(query.networks()).containsExactly("4G");
        assertThat(query.topUpRequired()).isFalse();
    }

    @Test
    void extractsSupportIntentAndBrowseIntent() {
        when(completionClient.completeJson(anyList(), anyInt())).thenReturn("""
                {
                  "intent": "SUPPORT",
                  "countries": [],
                  "region": null,
                  "bundle_name": null,
                  "days": null,
                  "budget_amount": null,
                  "budget_currency": null,
                  "data_gb": null,
                  "data_period": null,
                  "networks": [],
                  "top_up_required": null,
                  "confidence": 0.95
                }
                """);

        Optional<ProductHybridExtractor.ExtractedQuery> support = extractor.extract(
                "How do I scan the QR code to activate my eSIM?",
                List.of(),
                null
        );
        assertThat(support).isPresent();
        assertThat(support.get().intent()).isEqualTo(ProductHybridExtractor.Intent.SUPPORT);

        when(completionClient.completeJson(anyList(), anyInt())).thenReturn("""
                {
                  "intent": "BROWSE",
                  "countries": ["FR", "DE"],
                  "region": "Europe",
                  "bundle_name": null,
                  "days": null,
                  "budget_amount": null,
                  "budget_currency": null,
                  "data_gb": null,
                  "data_period": null,
                  "networks": [],
                  "top_up_required": null,
                  "confidence": 0.85
                }
                """);

        Optional<ProductHybridExtractor.ExtractedQuery> browse = extractor.extract(
                "Show me Europe plans",
                List.of(),
                null
        );
        assertThat(browse).isPresent();
        assertThat(browse.get().intent()).isEqualTo(ProductHybridExtractor.Intent.BROWSE);
        assertThat(browse.get().region()).isEqualTo("Europe");
        assertThat(browse.get().countries()).containsExactlyInAnyOrder("FR", "DE");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "```json\n{\"intent\":\"SALES_ADVICE\",\"countries\":[\"JP\"],\"confidence\":0.90}\n```",
            "```\n{\"intent\":\"SALES_ADVICE\",\"countries\":[\"JP\"],\"confidence\":0.90}\n```",
            "  ```JSON\r\n{\"intent\":\"SALES_ADVICE\",\"countries\":[\"JP\"],\"confidence\":0.90}\r\n```  "
    })
    void stripsMarkdownJsonFences(String fencedJson) {
        when(completionClient.completeJson(anyList(), anyInt())).thenReturn(fencedJson);

        Optional<ProductHybridExtractor.ExtractedQuery> result = extractor.extract("Japan eSIM", List.of(), null);

        assertThat(result).isPresent();
        assertThat(result.get().countries()).containsExactly("JP");
    }

    @Test
    void rejectsConfidenceBelowThresholdAndAcceptsBoundary() {
        when(completionClient.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"SALES_ADVICE","countries":["JP"],"confidence":0.69}
                """);
        assertThat(extractor.extract("maybe Japan", List.of(), null)).isEmpty();

        when(completionClient.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"SALES_ADVICE","countries":["JP"],"confidence":0.70}
                """);
        Optional<ProductHybridExtractor.ExtractedQuery> boundary = extractor.extract("Japan", List.of(), null);
        assertThat(boundary).isPresent();
        assertThat(boundary.get().confidence()).isEqualTo(0.70);
    }

    @Test
    void filtersInvalidIsoCountriesRegionsDaysBudgetsAndNetworks() {
        when(completionClient.completeJson(anyList(), anyInt())).thenReturn("""
                {
                  "intent": "SALES_ADVICE",
                  "countries": ["JP", "XX", "UK", "eu", "sg", "123"],
                  "region": "Atlantis",
                  "bundle_name": "   ",
                  "days": 3651,
                  "budget_amount": 500000,
                  "budget_currency": null,
                  "data_gb": -5,
                  "data_period": "TOTAL",
                  "networks": ["3G", "5G", "LTE", "4g"],
                  "top_up_required": null,
                  "confidence": 0.90
                }
                """);

        Optional<ProductHybridExtractor.ExtractedQuery> result = extractor.extract("Singapore or Japan", List.of(), null);

        assertThat(result).isPresent();
        ProductHybridExtractor.ExtractedQuery query = result.get();
        assertThat(query.countries()).containsExactlyInAnyOrder("JP", "SG");
        assertThat(query.region()).isNull();
        assertThat(query.bundleQuery()).isNull();
        assertThat(query.days()).isNull();
        assertThat(query.budget()).isNull();
        assertThat(query.data()).isNull();
        assertThat(query.networks()).containsExactlyInAnyOrder("4G", "5G");
    }

    @Test
    void dropsBudgetWhenCurrencyInvalidOrAmountNonPositive() {
        when(completionClient.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"SALES_ADVICE","budget_amount":100,"budget_currency":"XXX","confidence":0.85}
                """);
        assertThat(extractor.extract("under 100 XXX", List.of(), null))
                .get()
                .extracting(ProductHybridExtractor.ExtractedQuery::budget)
                .isNull();

        when(completionClient.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"SALES_ADVICE","budget_amount":500,"budget_currency":"thb","confidence":0.85}
                """);
        assertThat(extractor.extract("under 500 THB", List.of(), null))
                .get()
                .extracting(ProductHybridExtractor.ExtractedQuery::budget)
                .isEqualTo(new ProductCatalogService.Budget(new BigDecimal("500"), "THB"));

        when(completionClient.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"SALES_ADVICE","budget_amount":1500,"budget_currency":"RUB","confidence":0.85}
                """);
        assertThat(extractor.extract("under 1500 RUB", List.of(), null))
                .get()
                .extracting(ProductHybridExtractor.ExtractedQuery::budget)
                .isEqualTo(new ProductCatalogService.Budget(new BigDecimal("1500"), "RUB"));

        when(completionClient.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"SALES_ADVICE","budget_amount":0,"budget_currency":"USD","confidence":0.85}
                """);
        assertThat(extractor.extract("0 USD", List.of(), null))
                .get()
                .extracting(ProductHybridExtractor.ExtractedQuery::budget)
                .isNull();

        when(completionClient.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"SALES_ADVICE","budget_amount":null,"budget_currency":"USD","confidence":0.85}
                """);
        assertThat(extractor.extract("in USD", List.of(), null))
                .get()
                .extracting(ProductHybridExtractor.ExtractedQuery::budget)
                .isNull();
    }

    @Test
    void slicesHistoryToLastSixTurnsAndIncludesStateHints() {
        when(completionClient.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"SALES_ADVICE","countries":["JP"],"days":7,"confidence":0.90}
                """);
        List<LlmChatMessage> history = List.of(
                new LlmChatMessage("user", "turn-1-should-be-dropped"),
                new LlmChatMessage("assistant", "turn-2"),
                new LlmChatMessage("user", "turn-3"),
                new LlmChatMessage("assistant", "turn-4"),
                new LlmChatMessage("user", "turn-5"),
                new LlmChatMessage("assistant", "turn-6"),
                new LlmChatMessage("user", "turn-7")
        );
        ProductConversationState state = new ProductConversationState(
                1, Set.of("JP"), List.of(7),
                false, false, false, false,
                null, null, null, null, false,
                null, false, null, false, List.of()
        );

        extractor.extract("Any cheaper plan?", history, state);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<LlmChatMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(completionClient).completeJson(messagesCaptor.capture(), anyInt());
        List<LlmChatMessage> sent = messagesCaptor.getValue();
        assertThat(sent).hasSize(2);
        assertThat(sent.get(0).role()).isEqualTo("system");
        String userPrompt = sent.get(1).content();
        assertThat(userPrompt).doesNotContain("turn-1-should-be-dropped");
        assertThat(userPrompt).contains("turn-2", "turn-7");
        assertThat(userPrompt).contains("JP", "7");
        assertThat(userPrompt).contains("Any cheaper plan?");
    }

    @Test
    void disabledExtractorAndBlankQuestionMakeZeroLlmCalls() {
        ProductHybridExtractor disabled = new ProductHybridExtractor(completionClient, mapper, false);
        assertThat(disabled.isEnabled()).isFalse();
        assertThat(disabled.extract("Tokyo 7 days", List.of(), null)).isEmpty();
        verifyNoInteractions(completionClient);

        assertThat(extractor.isEnabled()).isTrue();
        assertThat(extractor.extract(null, List.of(), null)).isEmpty();
        assertThat(extractor.extract("   ", List.of(), null)).isEmpty();
        verifyNoInteractions(completionClient);
    }

    @Test
    void returnsEmptyGracefullyAndLogsSafeWarnOnErrors() {
        Logger logger = (Logger) LoggerFactory.getLogger(ProductHybridExtractor.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String sensitiveQuestion = "SECRET_CUSTOMER_PII_0901234567 Tokyo";

            doThrow(new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_PROVIDER_RATE_LIMITED", "Rate limited " + sensitiveQuestion, 60L))
                    .when(completionClient).completeJson(anyList(), anyInt());
            assertThat(extractor.extract(sensitiveQuestion, List.of(), null)).isEmpty();

            doReturn("not valid json " + sensitiveQuestion)
                    .when(completionClient).completeJson(anyList(), anyInt());
            assertThat(extractor.extract(sensitiveQuestion, List.of(), null)).isEmpty();

            doThrow(new IllegalStateException("boom " + sensitiveQuestion))
                    .when(completionClient).completeJson(anyList(), anyInt());
            assertThat(extractor.extract(sensitiveQuestion, List.of(), null)).isEmpty();

            assertThat(appender.list).hasSize(3);
            assertThat(appender.list).allSatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.WARN);
                assertThat(event.getFormattedMessage()).doesNotContain("SECRET_CUSTOMER_PII_0901234567");
                assertThat(event.getFormattedMessage()).doesNotContain("Tokyo");
            });
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Nested
    class RagCompletionClientJsonTransportTest {

        private RagChatProperties properties;
        private MockRestServiceServer server;
        private RagCompletionClient client;

        @BeforeEach
        void setUpTransport() {
            properties = new RagChatProperties();
            properties.setLlmBaseUrl("http://llm.test");
            properties.setLlmApiKey("test-key");
            properties.setLlmModel("gemini-3.5-flash-lite");
            RestClient.Builder builder = RestClient.builder();
            server = MockRestServiceServer.bindTo(builder).build();
            RagRestClientFactory factory = mock(RagRestClientFactory.class);
            when(factory.create()).thenAnswer(call -> builder.clone());
            client = new RagCompletionClient(properties, factory, mock(GeminiUsageService.class),
                    "worker-key", URI.create("http://worker.test"));
        }

        @Test
        void completeRemainsBackwardsCompatibleWithoutResponseFormatField() {
            server.expect(requestTo("http://llm.test/v1/chat/completions"))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(jsonPath("$.temperature").value(0.2))
                    .andExpect(jsonPath("$.response_format").doesNotExist())
                    .andExpect(content().string(not(containsString("response_format"))))
                    .andRespond(withSuccess("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Hello\"}}]}", MediaType.APPLICATION_JSON));

            String result = client.complete(List.of(new LlmChatMessage("user", "Hi")));
            assertThat(result).isEqualTo("Hello");
            server.verify();
        }

        @Test
        void completeJsonSendsTemperatureZeroResponseFormatJsonObjectAndBoundedMaxTokens() {
            server.expect(requestTo("http://llm.test/v1/chat/completions"))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(jsonPath("$.temperature").value(0.0))
                    .andExpect(jsonPath("$.max_tokens").value(384))
                    .andExpect(jsonPath("$.response_format.type").value("json_object"))
                    .andRespond(withSuccess("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"{\\\"ok\\\":true}\"}}]}", MediaType.APPLICATION_JSON));

            String result = client.completeJson(List.of(new LlmChatMessage("user", "extract")), 384);
            assertThat(result).isEqualTo("{\"ok\":true}");
            server.verify();
        }

        @Test
        void completeJsonBoundsMaxTokensAndRespectsTokenQuota() {
            AiTokenQuotaService quota = mock(AiTokenQuotaService.class);
            when(quota.maxOutputTokens()).thenReturn(256);
            var reservation = new AiTokenQuotaService.Reservation("op-123", 1280L, "gemini-3.5-flash-lite");
            when(quota.reserve(anyString(), anyLong(), eq(256)))
                    .thenReturn(reservation);
            client.setTokenQuota(quota);

            server.expect(requestTo("http://llm.test/v1/chat/completions"))
                    .andExpect(jsonPath("$.temperature").value(0.0))
                    .andExpect(jsonPath("$.max_tokens").value(256))
                    .andExpect(jsonPath("$.operation_id").value("op-123"))
                    .andExpect(jsonPath("$.response_format.type").value("json_object"))
                    .andRespond(withSuccess(
                            "{\"model\":\"gemini-3.5-flash-lite\",\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"{}\"}}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":2,\"total_tokens\":12}}",
                            MediaType.APPLICATION_JSON));

            String result = client.completeJson(List.of(new LlmChatMessage("user", "extract")), 2048);
            assertThat(result).isEqualTo("{}");
            verify(quota).reserve(anyString(), anyLong(), eq(256));
            verify(quota).confirm(eq(reservation), eq(10L), eq(2L), eq(12L));
            server.verify();
        }

        @Test
        void completeJsonReleasesQuotaOnRateLimit429() {
            AiTokenQuotaService quota = mock(AiTokenQuotaService.class);
            var reservation = new AiTokenQuotaService.Reservation("op-429", 1025L, "gemini-3.5-flash-lite");
            when(quota.maxOutputTokens()).thenReturn(512);
            when(quota.reserve(anyString(), anyLong(), eq(1))).thenReturn(reservation);
            client.setTokenQuota(quota);

            server.expect(requestTo("http://llm.test/v1/chat/completions"))
                    .andExpect(jsonPath("$.max_tokens").value(1))
                    .andExpect(jsonPath("$.response_format.type").value("json_object"))
                    .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

            assertThatThrownBy(() -> client.completeJson(List.of(new LlmChatMessage("user", "extract")), 0))
                    .isInstanceOfSatisfying(ApiException.class,
                            ex -> assertThat(ex.getCode()).isEqualTo("AI_PROVIDER_RATE_LIMITED"));
            verify(quota).release(reservation);
            server.verify();
        }
    }

    @Test
    void parsesHighestPriceOptionIndexAndSafeSelectedSkuAndPreservesLegacyConstructors() {
        when(completionClient.completeJson(anyList(), anyInt())).thenReturn("""
                {
                  "intent": "ORDER_SELECTION",
                  "selection_preference": "HIGHEST_PRICE",
                  "option_index": 2,
                  "selected_sku": "  BLU-ESIM-JP-7D  ",
                  "confidence": 0.92
                }
                """);
        Optional<ProductHybridExtractor.ExtractedQuery> valid = extractor.extract("Take the most expensive one", List.of(), null);
        assertThat(valid).isPresent();
        assertThat(valid.get().selectionPreference()).isEqualTo(ProductHybridExtractor.SelectionPreference.HIGHEST_PRICE);
        assertThat(valid.get().optionIndex()).isEqualTo(2);
        assertThat(valid.get().selectedSku()).isEqualTo("BLU-ESIM-JP-7D");

        for (String badJson : List.of(
                "{\"intent\":\"ORDER_SELECTION\",\"option_index\":0,\"selected_sku\":\"   \",\"confidence\":0.9}",
                "{\"intent\":\"ORDER_SELECTION\",\"option_index\":7,\"selected_sku\":\"BAD<SKU>\",\"confidence\":0.9}",
                "{\"intent\":\"ORDER_SELECTION\",\"option_index\":1.5,\"selected_sku\":\"" + "A".repeat(161) + "\",\"confidence\":0.9}"
        )) {
            when(completionClient.completeJson(anyList(), anyInt())).thenReturn(badJson);
            Optional<ProductHybridExtractor.ExtractedQuery> invalid = extractor.extract("Select", List.of(), null);
            assertThat(invalid).isPresent();
            assertThat(invalid.get().optionIndex()).isNull();
            assertThat(invalid.get().selectedSku()).isNull();
        }

        // Verify legacy 10-arg and 11-arg constructor overloads remain intact
        var legacy10 = new ProductHybridExtractor.ExtractedQuery(
                ProductHybridExtractor.Intent.SALES_ADVICE, Set.of("JP"), null, null, 7, null, null, Set.of(), null, 0.9);
        assertThat(legacy10.selectionPreference()).isNull();
        assertThat(legacy10.optionIndex()).isNull();
        assertThat(legacy10.selectedSku()).isNull();

        var legacy11 = new ProductHybridExtractor.ExtractedQuery(
                ProductHybridExtractor.Intent.ORDER_SELECTION, Set.of("JP"), null, null, 7, null, null, Set.of(), null, 0.9,
                ProductHybridExtractor.SelectionPreference.HIGHEST_PRICE);
        assertThat(legacy11.selectionPreference()).isEqualTo(ProductHybridExtractor.SelectionPreference.HIGHEST_PRICE);
        assertThat(legacy11.optionIndex()).isNull();
        assertThat(legacy11.selectedSku()).isNull();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<LlmChatMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(completionClient, org.mockito.Mockito.atLeastOnce()).completeJson(messagesCaptor.capture(), anyInt());
        String systemPrompt = messagesCaptor.getValue().getFirst().content();
        assertThat(systemPrompt).contains("HIGHEST_PRICE", "option_index", "selected_sku", "RUB", "THB");
    }
}
