package com.blueai.product.pipeline.tier1;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductDataRequirement;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.pipeline.tier2.ProductHybridExtractor;
import com.blueai.product.locale.ProductLabels;
import com.blueai.product.model.ProductSalesFlow;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.OutputLanguageAssessment;
import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OrderSelectionFlowTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private ProductCatalogService catalog;
    private ProductAdvisor advisor;
    private List<ProductFacts> plans;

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
                new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1", env, "snap-1", Instant.parse("2026-12-01T00:00:00Z")),
                new ProductFacts.Conditions(Set.of("4G", "5G"), true)
        );
    }

    @BeforeEach
    void setUp() {
        catalog = mock(ProductCatalogService.class);
        advisor = new ProductAdvisor(catalog, mapper);
        plans = new ArrayList<>(List.of(
                fact("JP-CHEAP", Set.of("JP"), 7, BigDecimal.valueOf(3072), false, "86000", "VND", "SANDBOX"),
                fact("JP-MID", Set.of("JP"), 7, BigDecimal.valueOf(10240), false, "150000", "VND", "SANDBOX"),
                fact("JP-UNLIMITED", Set.of("JP"), 7, null, true, "240000", "VND", "SANDBOX"),
                fact("US-SMALL", Set.of("US"), 30, BigDecimal.valueOf(3072), false, "121000", "VND", "PRODUCTION"),
                fact("US-MEDIUM", Set.of("US"), 30, BigDecimal.valueOf(5120), false, "163000", "VND", "PRODUCTION"),
                fact("DASH-US-10GB-30D", Set.of("US"), 30, BigDecimal.valueOf(10240), false, "275000", "VND", "PRODUCTION"),
                fact("US-BIG", Set.of("US"), 30, BigDecimal.valueOf(30720), false, "500000", "VND", "PRODUCTION")
        ));

        when(catalog.integrationConfigured()).thenReturn(true);
        when(catalog.publicAdviceEnabled()).thenReturn(true);
        when(catalog.adviceSnapshot(anySet(), nullable(Integer.class), nullable(ProductCatalogService.Budget.class), nullable(String.class)))
                .thenAnswer(i -> snapshot(i.getArgument(0), i.getArgument(1), i.getArgument(2), i.getArgument(3), null));
        when(catalog.adviceSnapshot(anySet(), nullable(Integer.class), nullable(ProductCatalogService.Budget.class), nullable(String.class), nullable(ProductDataRequirement.class)))
                .thenAnswer(i -> snapshot(i.getArgument(0), i.getArgument(1), i.getArgument(2), i.getArgument(3), i.getArgument(4)));
        when(catalog.adviceSnapshot(anySet(), nullable(Integer.class), nullable(ProductCatalogService.Budget.class), nullable(String.class), nullable(ProductDataRequirement.class), any(ProductSalesRequirements.class)))
                .thenAnswer(i -> snapshot(i.getArgument(0), i.getArgument(1), i.getArgument(2), i.getArgument(3), i.getArgument(4)));
        when(catalog.comparisonSnapshot(anyList())).thenAnswer(i -> {
            List<String> skus = i.getArgument(0);
            List<ProductFacts> matched = skus.stream()
                    .flatMap(sku -> plans.stream().filter(f -> f.sku().equalsIgnoreCase(sku)))
                    .toList();
            return new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, matched);
        });
    }

    private ProductCatalogService.AdviceSnapshot snapshot(Set<String> countries, Integer days,
                                                          ProductCatalogService.Budget budget, String sku,
                                                          ProductDataRequirement data) {
        List<ProductFacts> filtered = plans.stream()
                .filter(f -> countries == null || countries.isEmpty() || f.countryCodes().containsAll(countries))
                .filter(f -> sku == null || f.sku().equalsIgnoreCase(sku))
                .filter(f -> budget == null || (budget.currencyCode().equals(f.currencyCode())
                        && f.sellingPrice() != null && f.sellingPrice().compareTo(budget.amount()) <= 0))
                .filter(f -> data == null || data.matches(f))
                .filter(f -> days == null || (f.validityDays() != null && f.validityDays() >= days))
                .toList();
        return new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, filtered);
    }

    @Test
    void russianOrderUsesTheDisplayedExactPriceAndNeverSubstitutesACheaperSku() {
        withRussian(() -> {
            plans.add(fact("VN-DATA", Set.of("VN"), 30, BigDecimal.valueOf(20480), false, "12.20", "USD", "SANDBOX"));
            plans.add(fact("VN-PRICE", Set.of("VN"), 30, BigDecimal.valueOf(3072), false, "19.95", "USD", "SANDBOX"));
            plans.add(fact("VN-BASIC", Set.of("VN"), 30, BigDecimal.valueOf(2048), false, "7.30", "USD", "SANDBOX"));
            var ru = new ReplyLanguagePolicy.State("ru-RU", false);
            var start = advisor.grounding("Нужна eSIM", List.of(), true, null);
            assertThat(start.details()).contains(ProductAdvisor.Detail.COUNTRY);
            var destination = advisor.grounding("Во Вьетнам", List.of(), true, start.continuation());
            assertThat(destination.request().countries()).containsExactly("VN");
            assertThat(destination.details()).contains(ProductAdvisor.Detail.DAYS);
            assertThat(destination.facts()).isEmpty();
            assertThat(destination.deterministicReply(ru)).get().asString().contains("На сколько дней");
            var offers = advisor.grounding("Тогда на 30 дней", List.of(), true, destination.continuation());
            assertThat(offers.request().countries()).containsExactly("VN");
            assertThat(offers.request().days()).isEqualTo(30);
            assertThat(offers.facts()).extracting(ProductFacts::sku).containsExactly("VN-DATA", "VN-PRICE", "VN-BASIC");
            var highest = advisor.grounding("Какой самый дорогой?", List.of(), true, offers.continuation());
            assertThat(highest.isOrderSelection()).isFalse();
            assertThat(highest.facts()).extracting(ProductFacts::sku).containsExactly("VN-PRICE");
            var choice = advisor.grounding("Беру пакет за 19,95 USD", List.of(), true, offers.continuation());
            assertThat(choice.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("VN-PRICE");
            assertThat(choice.orderSelectionFallbackReply(ru)).get().asString().contains("19,95 USD", "VN-PRICE");
            var explicitHighest = advisor.grounding("Беру самый дорогой", List.of(), true, offers.continuation());
            assertThat(explicitHighest.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("VN-PRICE");

            plans.removeIf(f -> f.sku().equals("VN-PRICE") || f.sku().equals("VN-DATA"));
            plans.add(fact("VN-PRICE", Set.of("VN"), 30, BigDecimal.valueOf(3072), false, "23.00", "USD", "SANDBOX"));
            plans.add(fact("VN-DATA", Set.of("VN"), 30, BigDecimal.valueOf(20480), false, "19.95", "USD", "SANDBOX"));
            var changed = advisor.grounding("Беру пакет за 19,95 USD", List.of(), true, offers.continuation());
            assertThat(changed.selectedProduct()).isEmpty();
            assertThat(changed.details()).contains(ProductAdvisor.Detail.SELECTION);
            assertThat(advisor.recheckCheckoutSelection(choice.continuation(), true).selectedProduct()).isEmpty();
            var refreshed = advisor.grounding("Снова покажите список пакетов", List.of(), true, changed.continuation());
            assertThat(refreshed.facts()).extracting(ProductFacts::sku).contains("VN-DATA", "VN-PRICE");
            assertThat(advisor.grounding("Беру пакет за 19,95 USD", List.of(), true, refreshed.continuation())
                    .selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("VN-DATA");
        });
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Я хочу заказать первый пакет.|RU-CN-10D-5GB-160K",
            "Хочу взять первую eSIM.|RU-CN-10D-5GB-160K",
            "Пожалуйста, оформите первый пакет.|RU-CN-10D-5GB-160K",
            "Первый пакет, пожалуйста.|RU-CN-10D-5GB-160K",
            "Тогда я возьму первый пакет.|RU-CN-10D-5GB-160K",
            "Я выбираю вторую опцию.|RU-CN-15D-10GB-210K",
            "chốt gói đầu tiên|RU-CN-10D-5GB-160K"
    })
    void confirmsTheDisplayedRussianPlanForCommonPurchasePhrases(String message, String expectedSku) {
        withRussian(() -> {
            plans.add(fact("RU-CN-10D-5GB-160K", Set.of("CN"), 10, BigDecimal.valueOf(5120), false, "160000", "VND", "SANDBOX"));
            plans.add(fact("RU-CN-15D-10GB-210K", Set.of("CN"), 15, BigDecimal.valueOf(10240), false, "210000", "VND", "SANDBOX"));
            var offers = advisor.grounding("Нужна eSIM в Китай на 10 дней.", List.of(), true, null);
            assertThat(offers.continuation().displayedSkus()).containsExactly("RU-CN-10D-5GB-160K", "RU-CN-15D-10GB-210K");

            var reply = advisor.grounding(message, List.of(), true, offers.continuation());
            assertThat(reply.isOrderSelection()).isTrue();
            assertThat(reply.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo(expectedSku);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Можно заказать первый пакет?",
            "Сколько стоит первый пакет?",
            "Я не хочу заказать первый пакет.",
            "Беру первый пакет, если он подходит для iPhone.",
            "Беру первый или второй пакет.",
            "Беру первый и второй пакет.",
            "Хочу купить eSIM на первый день поездки в Китай.",
            "Хочу заказать третий пакет."
    })
    void doesNotConfirmAQuestionConditionalOrUndisplayedRussianChoice(String message) {
        withRussian(() -> {
            plans.add(fact("RU-CN-10D-5GB-160K", Set.of("CN"), 10, BigDecimal.valueOf(5120), false, "160000", "VND", "SANDBOX"));
            plans.add(fact("RU-CN-15D-10GB-210K", Set.of("CN"), 15, BigDecimal.valueOf(10240), false, "210000", "VND", "SANDBOX"));
            var offers = advisor.grounding("Нужна eSIM в Китай на 10 дней.", List.of(), true, null);
            var reply = advisor.grounding(message, List.of(), true, offers.continuation());
            assertThat(reply.isOrderSelection()).isFalse();
            assertThat(reply.selectedProduct()).isEmpty();
        });
    }

    @Test
    void russianPriceSelectionAsksForAnSkuWhenTwoDisplayedPlansHaveTheSamePrice() {
        withRussian(() -> {
            plans.add(fact("VN-1", Set.of("VN"), 7, BigDecimal.valueOf(1024), false, "19.95", "USD", "SANDBOX"));
            plans.add(fact("VN-2", Set.of("VN"), 7, BigDecimal.valueOf(3072), false, "19.95", "USD", "SANDBOX"));
            var offers = advisor.grounding("Нужна eSIM во Вьетнаме на 7 дней", List.of(), true, null);
            var choice = advisor.grounding("Беру пакет за 19,95 USD", List.of(), true, offers.continuation());
            assertThat(choice.details()).contains(ProductAdvisor.Detail.SELECTION);
            assertThat(choice.selectedProduct()).isEmpty();
        });
    }

    @Test
    void russianDatesAndBudgetUseTheSameValidationAsOtherLanguages() {
        withRussian(() -> {
            var parser = new ProductQueryParser();
            var budget = parser.parse("Нужна eSIM во Вьетнаме на 7 дней. Мой бюджет — 200\u202f000 VND.", List.of(), null);
            assertThat(budget.countries()).containsExactly("VN");
            assertThat(budget.days()).isEqualTo(7);
            assertThat(budget.budget().amount()).isEqualByComparingTo("200000");
            assertThat(budget.budget().currencyCode()).isEqualTo("VND");
            var dates = ProductTravelDates.parse("Вылетаю 1 декабря 2026 года и возвращаюсь 1 января 2027 года.");
            assertThat(dates.invalid()).isFalse();
            assertThat(dates.range().elapsedDays()).isEqualTo(31);
            assertThat(ProductTravelDates.parse("Вылетаю 31 февраля 2027").invalid()).isTrue();
            assertThat(parser.parse("Нужна eSIM для Вьетнама на месяц.", List.of(), null).details())
                    .contains(ProductAdvisor.Detail.CALENDAR_MONTH);
            var awaiting = parser.parse("Нужна eSIM во Вьетнаме на 7 дней, бюджет 700 рублей.", List.of(), null);
            assertThat(awaiting.budget()).isNull();
            assertThat(awaiting.details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
        });
    }

    private static void withRussian(Runnable test) {
        withChatFlag("blueai.chat.russian-enabled", test);
    }

    private static void withThai(Runnable test) {
        withChatFlag("blueai.chat.thai-enabled", test);
    }

    private static void withChatFlag(String key, Runnable test) {
        String previous = System.getProperty(key);
        System.setProperty(key, "true");
        try {
            test.run();
        } finally {
            if (previous == null) System.clearProperty(key);
            else System.setProperty(key, previous);
        }
    }

    private static void withoutChatFlag(String key, Runnable test) {
        String previous = System.getProperty(key);
        System.setProperty(key, "false");
        try {
            test.run();
        } finally {
            if (previous == null) System.clearProperty(key);
            else System.setProperty(key, previous);
        }
    }

    @Test
    void frenchAdviceAsksForDaysThenSelectsTheVerifiedSecondSku() {
        var fr = new ReplyLanguagePolicy.State("fr-FR", false);
        var start = advisor.grounding("Je voudrais une eSIM au Japon.", List.of(), true, null);
        assertThat(start.details()).contains(ProductAdvisor.Detail.DAYS);
        assertThat(start.deterministicReply(fr)).get().asString().contains("Combien de jours");

        var offers = advisor.grounding("Une semaine", List.of(), true, start.continuation());
        assertThat(offers.request().countries()).containsExactly("JP");
        assertThat(offers.request().days()).isEqualTo(7);
        assertThat(offers.facts()).extracting(ProductFacts::sku).containsExactly("JP-CHEAP", "JP-MID", "JP-UNLIMITED");

        var choice = advisor.grounding("Je prends le deuxième forfait.", List.of(), true, offers.continuation());
        assertThat(choice.isOrderSelection()).isTrue();
        assertThat(choice.continuation().selectedSku()).isEqualTo("JP-MID");
        assertThat(choice.orderSelectionFallbackReply(fr)).get().asString().contains("JP-MID", "150\u202f000 VND", "SANDBOX");
        assertThat(advisor.recheckCheckoutSelection(choice.continuation(), true).isOrderSelection()).isTrue();
        assertThat(ProductSelection.isOrderSelection("Combien coûte ce forfait ?")).isFalse();
        assertThat(ProductSelection.isOrderSelection("Je ne prends pas le deuxième forfait.")).isFalse();
        assertThat(ProductSelection.preference("Je prends le moins cher.")).isEqualTo(ProductSelection.Preference.CHEAPEST);
    }

    @Test
    void frenchCalendarDatesWithAYearRemainSeparateFromDuration() {
        var dates = ProductTravelDates.parse("Je pars le 1er juillet 2027 et je rentre le 8 juillet 2027.");
        assertThat(dates.invalid()).isFalse();
        assertThat(dates.range().minimumDays()).isEqualTo(7);
        assertThat(dates.range().inclusiveDays()).isEqualTo(8);
        assertThat(ProductTravelDates.parse("Je pars demain").invalid()).isTrue();
        assertThat(ProductTravelDates.parse("Je pars le 31 février 2027").invalid()).isTrue();
    }

    @Test
    void frenchCityAdviceUsesValidatedHybridSlotsAndFiltersTheCatalogue() {
        var completion = mock(RagCompletionClient.class);
        advisor.setHybridExtractor(new ProductHybridExtractor(completion, mapper, true));
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"SALES_ADVICE","countries":["JP"],"region":null,"bundle_name":null,"days":7,"budget_amount":null,"budget_currency":null,"data_gb":null,"data_period":null,"networks":[],"top_up_required":null,"selection_preference":null,"confidence":0.95}
                """);
        var offers = advisor.grounding("Mon déplacement professionnel à Tokyo dure une semaine.", List.of(), true, null);
        assertThat(offers.request().countries()).containsExactly("JP");
        assertThat(offers.request().days()).isEqualTo(7);
        assertThat(offers.facts()).extracting(ProductFacts::sku).containsExactly("JP-CHEAP", "JP-MID", "JP-UNLIMITED");
        verify(completion).completeJson(anyList(), anyInt());

        var support = advisor.grounding("Comment activer mon eSIM sur iPhone ?", List.of(), true, offers.continuation());
        assertThat(support.status()).isEqualTo(ProductAdvisor.Status.NONE);
        verifyNoMoreInteractions(completion);
    }

    @Test
    void frenchNumericConstraintsPreserveDecimalsAndCurrency() {
        var parser = new ProductQueryParser();
        var query = parser.parse("Je voudrais une eSIM à Taïwan pour 7 jours, budget 1\u202f234,50 EUR et 1,5 Go/jour.",
                List.of(), null);
        assertThat(query.countries()).containsExactly("TW");
        assertThat(query.days()).isEqualTo(7);
        assertThat(query.budget().amount()).isEqualByComparingTo("1234.50");
        assertThat(query.budget().currencyCode()).isEqualTo("EUR");
        assertThat(query.data().minimumMb()).isEqualByComparingTo("1536");
        assertThat(query.data().period()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);
        var budget = new ProductBudgetInput.State();
        budget.apply("budget de 12,50 € et il me faut 1,5 Go/jour");
        assertThat(budget.value().amount()).isEqualByComparingTo("12.50");
        assertThat(budget.value().currencyCode()).isEqualTo("EUR");
        budget.apply("budget de 12,500 EUR");
        assertThat(budget.value().amount()).isEqualByComparingTo("12500");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "under €1,500 | 1500 | EUR",
            "budget de 200,000 VND | 200000 | VND",
            "moins de 150,000 vnd | 150000 | VND",
            "budget de 12,500 EUR | 12500 | EUR",
            "budget de 15,5 EUR | 15.5 | EUR",
            "budget de 12,50 € | 12.50 | EUR",
            "budget de 15,000 JPY | 15000 | JPY",
            "budget de 15,000 KRW | 15000 | KRW"
    })
    void budgetDistinguishesThousandsGroupsFromCentAmounts(String text, String amount, String currency) {
        var history = List.of(new LlmChatMessage("user", "I need an eSIM for Japan for 7 days."));
        var parsed = new ProductQueryParser().parse(text, history, null);
        assertThat(parsed.budget()).isNotNull();
        assertThat(parsed.budget().amount()).isEqualByComparingTo(amount);
        assertThat(parsed.budget().currencyCode()).isEqualTo(currency);
    }

    @ParameterizedTest
    @ValueSource(strings = {"vnd", "jpy", "krw"})
    void fractionalBudgetsForWholeUnitCurrenciesRemainPending(String currency) {
        var budget = new ProductBudgetInput.State();
        budget.apply("budget de 12,50 " + currency);
        assertThat(budget.value()).isNull();
        assertThat(budget.pending).isTrue();

        var deferred = new ProductBudgetInput.State();
        deferred.apply("budget de 12,50");
        deferred.apply(currency);
        assertThat(deferred.value()).isNull();
        assertThat(deferred.pending).isTrue();
    }

    @Test
    void englishMonthAbbreviationIsNotAFrenchDataUnit() {
        var data = ProductDataRequirement.parse("3 mo plan for japan");
        assertThat(data.mentioned()).isFalse();
        assertThat(data.requirement()).isNull();

        var parsed = new ProductQueryParser().parse("3 mo plan for japan", List.of(), null);
        assertThat(parsed.data()).isNull();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Je voudrais un forfait de 3 Go pour le Japon. | 3072 | TOTAL",
            "Je voudrais 500 Mo par jour pour mon voyage. | 500 | DAILY",
            "I need a 3 GB plan for Japan. | 3072 | TOTAL"
    })
    void dataUnitsRespectTheQuestionLanguage(String text, String amount, ProductFacts.DataAllowance.Period period) {
        var data = ProductDataRequirement.parse(text);
        assertThat(data.requirement()).isNotNull();
        assertThat(data.requirement().minimumMb()).isEqualByComparingTo(amount);
        assertThat(data.requirement().period()).isEqualTo(period);
    }

    @Test
    void screenshotFlow1_adviceThenCheapestQuestionThenDeicticClose() throws Exception {
        ReplyLanguagePolicy.State vi = new ReplyLanguagePolicy.State("vi", false);
        List<LlmChatMessage> history = new ArrayList<>();

        var list = advisor.grounding("Tư vấn eSIM Nhật Bản 7 ngày", history, true, null);
        assertThat(list.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(list.isOrderSelection()).isFalse();
        assertThat(list.facts()).extracting(ProductFacts::sku).containsExactly("JP-CHEAP", "JP-MID", "JP-UNLIMITED");
        history.add(new LlmChatMessage("user", "Tư vấn eSIM Nhật Bản 7 ngày"));
        history.add(new LlmChatMessage("assistant", list.deterministicReply(vi).orElseThrow()));

        var cheapestQuestion = advisor.grounding("Có gói nào rẻ nhất không?", history, true, list.continuation());
        assertThat(cheapestQuestion.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(cheapestQuestion.isOrderSelection()).isFalse();
        assertThat(cheapestQuestion.facts()).extracting(ProductFacts::sku).containsExactly("JP-CHEAP");
        assertThat(cheapestQuestion.continuation().displayedSkus()).containsExactly("JP-CHEAP");
        history.add(new LlmChatMessage("user", "Có gói nào rẻ nhất không?"));
        history.add(new LlmChatMessage("assistant", cheapestQuestion.deterministicReply(vi).orElseThrow()));

        ProductConversationState persisted = mapper.readValue(
                mapper.writeValueAsString(cheapestQuestion.continuation()), ProductConversationState.class);
        var closed = advisor.grounding("Mình lấy gói này", history, true, persisted);
        assertThat(closed.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(closed.isOrderSelection()).isTrue();
        assertThat(closed.details()).contains(ProductAdvisor.Detail.ORDER_SELECTION);
        assertThat(closed.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-CHEAP");
        assertThat(closed.continuation().selectedSku()).isEqualTo("JP-CHEAP");
        assertThat(closed.continuation().displayedSkus()).containsExactly("JP-CHEAP");
        assertThat(closed.selectedProductVariables(vi)).containsEntry("selected_sku", "JP-CHEAP")
                .containsEntry("selected_days", "7 ngày")
                .containsEntry("selected_coverage", "Nhật Bản");
        assertThat(closed.selectedProductVariables(vi).get("selected_sandbox_note")).contains("SANDBOX");
        String reply = closed.orderSelectionFallbackReply(vi).orElseThrow();
        assertThat(reply).contains("JP-CHEAP", "SANDBOX");
        assertThat(closed.deterministicReply(vi)).contains(reply);
        assertThat(ProductSelection.displayedSkus(reply)).containsExactly("JP-CHEAP");
    }

    @Test
    void screenshotFlow2_directPreferenceOrderSelectionPreservesDisplayedSkus() {
        ReplyLanguagePolicy.State vi = new ReplyLanguagePolicy.State("vi", false);
        var list = advisor.grounding("Tư vấn eSIM Nhật Bản 7 ngày", List.of(), true, null);
        assertThat(list.continuation().displayedSkus()).containsExactly("JP-CHEAP", "JP-MID", "JP-UNLIMITED");

        var cheapestOrder = advisor.grounding("Lấy cho mình gói rẻ nhất", List.of(), true, list.continuation());
        assertThat(cheapestOrder.isOrderSelection()).isTrue();
        assertThat(cheapestOrder.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-CHEAP");
        assertThat(cheapestOrder.continuation().selectedSku()).isEqualTo("JP-CHEAP");
        assertThat(cheapestOrder.continuation().displayedSkus()).containsExactly("JP-CHEAP", "JP-MID", "JP-UNLIMITED");

        var highestDataOrder = advisor.grounding("Lấy cho mình gói nhiều data nhất", List.of(), true, list.continuation());
        assertThat(highestDataOrder.isOrderSelection()).isTrue();
        assertThat(highestDataOrder.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-UNLIMITED");
        assertThat(highestDataOrder.continuation().selectedSku()).isEqualTo("JP-UNLIMITED");
        assertThat(highestDataOrder.orderSelectionFallbackReply(vi)).get().asString().contains("JP-UNLIMITED");
    }

    @Test
    void screenshotFlow3_ordinalViewThenBareCloseAndExplicitSkuOrder() {
        ReplyLanguagePolicy.State vi = new ReplyLanguagePolicy.State("vi", false);
        var list = advisor.grounding("Tư vấn eSIM Mỹ 30 ngày", List.of(), true, null);
        assertThat(list.facts()).extracting(ProductFacts::sku).containsExactly("US-SMALL", "US-MEDIUM", "DASH-US-10GB-30D");

        var viewSecond = advisor.grounding("xem lại gói thứ 2", List.of(), true, list.continuation());
        assertThat(viewSecond.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(viewSecond.isOrderSelection()).isFalse();
        assertThat(viewSecond.facts()).extracting(ProductFacts::sku).containsExactly("US-MEDIUM");
        assertThat(viewSecond.continuation().selectedSku()).isEqualTo("US-MEDIUM");
        assertThat(viewSecond.continuation().displayedSkus()).containsExactly("US-SMALL", "US-MEDIUM", "DASH-US-10GB-30D");

        var bareClose = advisor.grounding("chốt đơn", List.of(), true, viewSecond.continuation());
        assertThat(bareClose.isOrderSelection()).isTrue();
        assertThat(bareClose.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("US-MEDIUM");
        assertThat(bareClose.selectedProductVariables(vi).get("selected_sandbox_note")).isEmpty();

        var directSku = advisor.grounding("Đặt mua gói DASH-US-10GB-30D", List.of(), true, null);
        assertThat(directSku.isOrderSelection()).isTrue();
        assertThat(directSku.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("DASH-US-10GB-30D");
        assertThat(directSku.continuation().selectedSku()).isEqualTo("DASH-US-10GB-30D");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "vi|Tư vấn eSIM Nhật Bản 7 ngày|Lấy cho mình gói thứ hai|Lấy gói nhiều data nhất|Mình lấy gói này|Chốt đơn",
            "en|Recommend Japan eSIM 7 days|I'll take the second option|Get the highest data plan|I'll take this one|Place an order",
            "zh-CN|推荐日本eSIM7天|我要第二个|买流量最多的套餐|我要这款|下单",
            "ko-KR|일본 eSIM 7일 추천해 주세요|두 번째 걸로 할게요|데이터 제일 많은 걸로 주세요|이걸로 할게요|주문할게요",
            "ja-JP|日本eSIM7日をおすすめしてください|2番目にします|データが一番多いプランにします|これにします|注文したい"
    })
    void multilingualOrderSelectionAndTemplatesAcrossAllFiveLanguages(
            String langCode,
            String searchTurn,
            String ordinalOrderTurn,
            String highestDataTurn,
            String deicticTurn,
            String bareCloseTurn
    ) {
        ReplyLanguagePolicy.State lang = new ReplyLanguagePolicy.State(langCode, false);
        assertThat(ProductSelection.isOrderSelection(ordinalOrderTurn)).isTrue();
        assertThat(ProductSelection.isOrderSelection(highestDataTurn)).isTrue();
        assertThat(ProductSelection.isOrderSelection(deicticTurn)).isTrue();
        assertThat(ProductSelection.isOrderSelection(bareCloseTurn)).isTrue();
        assertThat(ProductSelection.preference(highestDataTurn)).isEqualTo(ProductSelection.Preference.HIGHEST_DATA);

        var list = advisor.grounding(searchTurn, List.of(), true, null);
        assertThat(list.status()).isEqualTo(ProductAdvisor.Status.MATCHES);

        var ordinalChosen = advisor.grounding(ordinalOrderTurn, List.of(), true, list.continuation());
        assertThat(ordinalChosen.isOrderSelection()).isTrue();
        assertThat(ordinalChosen.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-MID");

        var highestChosen = advisor.grounding(highestDataTurn, List.of(), true, list.continuation());
        assertThat(highestChosen.isOrderSelection()).isTrue();
        assertThat(highestChosen.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-UNLIMITED");

        String reply = highestChosen.orderSelectionFallbackReply(lang).orElseThrow();
        assertThat(reply).contains("JP-UNLIMITED");
        assertThat(ProductSelection.displayedSkus(reply)).containsExactly("JP-UNLIMITED");
        String langKey = ProductLabels.locale(langCode.toLowerCase(Locale.ROOT)).getLanguage();
        String orderLabels = ProductLabels.label(langKey, "reply.orderSelected") + " "
                + ProductLabels.label(langKey, "reply.orderNextStep").replace("{0}", "JP-UNLIMITED");
        assertThat(OutputLanguageAssessment.assess(orderLabels, lang, List.of("JP-UNLIMITED")))
                .as("language=%s orderLabels=%s", langCode, orderLabels)
                .isEqualTo(OutputLanguageAssessment.Result.MATCH);

        var confirmCurrent = advisor.grounding(bareCloseTurn, List.of(), true, highestChosen.continuation());
        assertThat(confirmCurrent.isOrderSelection()).isTrue();
        assertThat(confirmCurrent.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-UNLIMITED");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "DASH-US-10GB-30D giá bao nhiêu?",
            "How much is DASH-US-10GB-30D?",
            "Price for DASH-US-10GB-30D",
            "DASH-US-10GB-30D价格是多少？",
            "第二款呢？",
            "DASH-US-10GB-30D 가격이 얼마인가요?",
            "DASH-US-10GB-30Dの価格を教えてください。"
    })
    void purePriceAndInfoQuestionsAreNotOrderSelectionUnlessPairedWithClosingVerb(String question) {
        assertThat(ProductSelection.isOrderSelection(question)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "DASH-US-10GB-30D giá bao nhiêu, ok mình chốt đơn",
            "How much is this plan? Actually place an order",
            "价格是多少？我要下单",
            "가격이 얼마인가요? 주문할게요",
            "価格を教えてください。注文したいです"
    })
    void priceQuestionPairedWithExplicitClosingVerbCountsAsOrderSelection(String utterance) {
        assertThat(ProductSelection.isOrderSelection(utterance)).isTrue();
    }

    @Test
    void ambiguousDeicticWithThreePlansReturnsDetailSelectionAndPreservesDisplayedSkus() {
        var list = advisor.grounding("Tư vấn eSIM Nhật Bản 7 ngày", List.of(), true, null);
        assertThat(list.facts()).hasSize(3);

        var ambiguous = advisor.grounding("mình lấy gói này", List.of(), true, list.continuation());
        assertThat(ambiguous.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(ambiguous.details()).contains(ProductAdvisor.Detail.SELECTION);
        assertThat(ambiguous.isOrderSelection()).isFalse();
        assertThat(ambiguous.selectedProduct()).isEmpty();
        assertThat(ambiguous.continuation().displayedSkus()).containsExactly("JP-CHEAP", "JP-MID", "JP-UNLIMITED");

        var resolved = advisor.grounding("Lấy gói thứ 2", List.of(), true, ambiguous.continuation());
        assertThat(resolved.isOrderSelection()).isTrue();
        assertThat(resolved.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-MID");
    }

    @Test
    void bareDeicticOrCloseWithoutPriorContextDoesNotForceProductIntent() {
        assertThat(advisor.grounding("mình lấy gói này", List.of(), true, null).status())
                .isEqualTo(ProductAdvisor.Status.NONE);
        assertThat(advisor.grounding("chốt đơn", List.of(), true, null).status())
                .isEqualTo(ProductAdvisor.Status.NONE);

        var incompleteTrip = advisor.grounding("Tư vấn eSIM Nhật Bản", List.of(), true, null);
        assertThat(incompleteTrip.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(advisor.grounding("chốt đơn", List.of(), true, incompleteTrip.continuation()).status())
                .isEqualTo(ProductAdvisor.Status.NONE);
    }

    @Test
    void skuPriceQuestionIsNotOrderSelection() {
        ReplyLanguagePolicy.State vi = new ReplyLanguagePolicy.State("vi", false);
        var priceQuery = advisor.grounding("DASH-US-10GB-30D giá bao nhiêu?", List.of(), true, null);
        assertThat(priceQuery.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(priceQuery.facts()).extracting(ProductFacts::sku).containsExactly("DASH-US-10GB-30D");
        assertThat(priceQuery.details()).doesNotContain(ProductAdvisor.Detail.ORDER_SELECTION);
        assertThat(priceQuery.isOrderSelection()).isFalse();
        assertThat(priceQuery.selectedProduct()).isEmpty();
        assertThat(priceQuery.orderSelectionFallbackReply(vi)).isEmpty();
        assertThat(priceQuery.selectedProductVariables(vi)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Thanh toán đặt mua 2 eSIM Mỹ 30 ngày bằng Visa",
            "Cancel my order ABC123",
            "订单状态ABC123",
            "주문 취소해 주세요"
    })
    void transactionRequestsRemainDetailTransaction(String request) {
        var grounding = advisor.grounding(request, List.of(), true, null);
        assertThat(grounding.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(grounding.details()).containsExactly(ProductAdvisor.Detail.TRANSACTION);
        assertThat(grounding.isOrderSelection()).isFalse();
    }

    @Test
    void hybridOrderSelectionPreservesSelectedSkuAndZoneAStateWhenDestinationUnchanged() {
        RagCompletionClient completion = mock(RagCompletionClient.class);
        ProductHybridExtractor extractor = new ProductHybridExtractor(completion, mapper, true);
        ProductAdvisor hybridAdvisor = new ProductAdvisor(catalog, mapper);
        hybridAdvisor.setHybridExtractor(extractor);

        // Turn 1: Zone A resolves Tokyo + 1 week -> 3 plans displayed
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"SALES_ADVICE","countries":["JP"],"region":null,"bundle_name":null,"days":7,"budget_amount":null,"budget_currency":null,"data_gb":null,"data_period":null,"networks":[],"top_up_required":null,"selection_preference":null,"confidence":0.95}
                """);
        var list = hybridAdvisor.grounding("Mình bay sang Tokyo 1 tuần nhé", List.of(), true, null);
        assertThat(list.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(list.continuation().displayedSkus()).containsExactly("JP-CHEAP", "JP-MID", "JP-UNLIMITED");

        // Turn 2: Hybrid ORDER_SELECTION + CHEAPEST preserves JP & displayedSkus
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"ORDER_SELECTION","countries":["JP"],"region":null,"bundle_name":null,"days":7,"budget_amount":null,"budget_currency":null,"data_gb":null,"data_period":null,"networks":[],"top_up_required":null,"selection_preference":"CHEAPEST","confidence":0.93}
                """);
        var hybridCheapest = hybridAdvisor.grounding("Chốt cho mình phương án tiết kiệm nhất nha", List.of(), true, list.continuation());
        assertThat(hybridCheapest.isOrderSelection()).isTrue();
        assertThat(hybridCheapest.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-CHEAP");
        assertThat(hybridCheapest.continuation().selectedSku()).isEqualTo("JP-CHEAP");

        // Turn 3: Hybrid ORDER_SELECTION + CURRENT with same destination & days preserves selectedSku
        when(completion.completeJson(anyList(), anyInt())).thenReturn("""
                {"intent":"ORDER_SELECTION","countries":["JP"],"region":null,"bundle_name":null,"days":7,"budget_amount":null,"budget_currency":null,"data_gb":null,"data_period":null,"networks":[],"top_up_required":null,"selection_preference":"CURRENT","confidence":0.92}
                """);
        var hybridCurrent = hybridAdvisor.grounding("Ok xác nhận gói đó nha", List.of(), true, hybridCheapest.continuation());
        assertThat(hybridCurrent.isOrderSelection()).isTrue();
        assertThat(hybridCurrent.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-CHEAP");
        assertThat(hybridCurrent.continuation().selectedSku()).isEqualTo("JP-CHEAP");

        // Deterministic ORDER_SELECTION must NOT call hybrid extractor again (excluded from Zone B)
        clearInvocations(completion);
        var deterministicOrder = hybridAdvisor.grounding("Mình lấy gói thứ 2", List.of(), true, list.continuation());
        assertThat(deterministicOrder.isOrderSelection()).isTrue();
        assertThat(deterministicOrder.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-MID");
        verifyNoInteractions(completion);
    }

    @Test
    void filterChangeClearsOrderSelectionAndStateWithSelectedSkuWorks() {
        List<LlmChatMessage> history = new ArrayList<>();
        var t1 = advisor.grounding("Tư vấn eSIM Nhật Bản 7 ngày", history, true, null);
        history.add(new LlmChatMessage("user", "Tư vấn eSIM Nhật Bản 7 ngày"));
        history.add(new LlmChatMessage("assistant", t1.deterministicReply(new ReplyLanguagePolicy.State("vi", false)).orElseThrow()));

        var t2 = advisor.grounding("Lấy gói rẻ nhất", history, true, null);
        assertThat(t2.isOrderSelection()).isTrue();
        history.add(new LlmChatMessage("user", "Lấy gói rẻ nhất"));
        history.add(new LlmChatMessage("assistant", t2.deterministicReply(new ReplyLanguagePolicy.State("vi", false)).orElseThrow()));

        var t3 = advisor.grounding("Đổi sang Mỹ 30 ngày", history, true, null);
        assertThat(t3.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(t3.isOrderSelection()).isFalse();
        assertThat(t3.facts()).extracting(ProductFacts::sku).containsExactly("US-SMALL", "US-MEDIUM", "DASH-US-10GB-30D");

        ProductConversationState manual = t3.continuation().withSelectedSku("US-BIG");
        assertThat(manual.selectedSku()).isEqualTo("US-BIG");
        var closedManual = advisor.grounding("chốt đơn", List.of(), true, manual);
        assertThat(closedManual.isOrderSelection()).isTrue();
        assertThat(closedManual.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("US-BIG");
    }

    @Test
    void cheapestWithMixedCurrenciesAsksForCurrencyInsteadOfGuessing() {
        plans = List.of(
                fact("JP-USD", Set.of("JP"), 7, BigDecimal.valueOf(3072), false, "5", "USD", "SANDBOX"),
                fact("JP-VND", Set.of("JP"), 7, BigDecimal.valueOf(3072), false, "86000", "VND", "SANDBOX")
        );
        var list = advisor.grounding("Tư vấn eSIM Nhật Bản 7 ngày", List.of(), true, null);
        var ambiguousCurrency = advisor.grounding("Lấy gói rẻ nhất", List.of(), true, list.continuation());
        assertThat(ambiguousCurrency.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(ambiguousCurrency.details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
        assertThat(ambiguousCurrency.isOrderSelection()).isFalse();
    }

    @Test
    void frenchShortDataSlotsRefusalsOrderHeaderLabelsAndHelpersWorkEndToEnd() {
        var fr = new ReplyLanguagePolicy.State("fr-FR", false);
        var parser = new ProductQueryParser();

        // Short French data slot replies (10 Go, 500 Mo, 1 Go/jour, 10 Go au total) vs "3 mo plan for japan" / "3 mo contract"
        for (String slot : List.of("10 Go", "10 Go au total")) {
            var parsed = ProductDataRequirement.parse(slot);
            assertThat(parsed.requirement()).as(slot).isNotNull();
            assertThat(parsed.requirement().minimumMb()).isEqualByComparingTo("10240");
            assertThat(parsed.requirement().period()).isEqualTo(ProductFacts.DataAllowance.Period.TOTAL);
        }
        var dailyGo = ProductDataRequirement.parse("1 Go/jour");
        assertThat(dailyGo.requirement().minimumMb()).isEqualByComparingTo("1024");
        assertThat(dailyGo.requirement().period()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);
        var shortMo = ProductDataRequirement.parse("500 Mo");
        assertThat(shortMo.requirement()).isNotNull();
        assertThat(shortMo.requirement().minimumMb()).isEqualByComparingTo("500");
        assertThat(shortMo.requirement().period()).isEqualTo(ProductFacts.DataAllowance.Period.TOTAL);
        assertThat(ProductDataRequirement.parse("2 go to japan").mentioned()).isFalse();
        assertThat(ProductDataRequirement.parse("3 mo contract").mentioned()).isFalse();

        // French orderHeader replay in displayedSkus + hardened FRENCH_REFUSAL
        var offers = advisor.grounding("Je voudrais une eSIM au Japon pour 7 jours.", List.of(), true, null);
        var selected = advisor.grounding("Je prends le deuxième forfait.", List.of(), true, offers.continuation());
        String frOrderReply = selected.orderSelectionFallbackReply(fr).orElseThrow();
        assertThat(frOrderReply).contains("Couverture: ", "Validité: ", "Données: ", "Prix de vente conseillé: ", "Technologie réseau compatible: ");
        assertThat(ProductSelection.displayedSkus(frOrderReply)).containsExactly("JP-MID");
        for (String refusal : List.of(
                "Je ne veux pas prendre le deuxième forfait.",
                "Je ne le prends pas.",
                "Je ne souhaite pas commander.",
                "Je ne prends aucun.",
                "Non, je prends pas.")) {
            assertThat(ProductSelection.isOrderSelection(refusal)).as(refusal).isFalse();
        }

        // French budget formats & durations & regions & requirements
        var prefixGrouped = new ProductBudgetInput.State();
        prefixGrouped.apply("budget de € 1 500");
        assertThat(prefixGrouped.value().amount()).isEqualByComparingTo("1500");
        assertThat(prefixGrouped.value().currencyCode()).isEqualTo("EUR");
        var dotDecimal = new ProductBudgetInput.State();
        dotDecimal.apply("1 500.50 EUR maximum");
        assertThat(dotDecimal.value().amount()).isEqualByComparingTo("1500.50");
        assertThat(dotDecimal.value().currencyCode()).isEqualTo("EUR");
        var dongBudget = new ProductBudgetInput.State();
        dongBudget.apply("1 500 dong svp");
        assertThat(dongBudget.value().amount()).isEqualByComparingTo("1500");
        assertThat(dongBudget.value().currencyCode()).isEqualTo("VND");
        var bareGrouped = new ProductBudgetInput.State();
        bareGrouped.apply("budget de 200 000 pour 2 personnes");
        assertThat(bareGrouped.amount).isEqualByComparingTo("200000");
        assertThat(bareGrouped.pending).isTrue();
        bareGrouped.apply("en vnd merci");
        assertThat(bareGrouped.value().currencyCode()).isEqualTo("VND");
        bareGrouped.apply("sans limite de budget");
        assertThat(bareGrouped.amount).isNull();
        assertThat(bareGrouped.pending).isFalse();

        assertThat(parser.parse("eSIM Japon vingt-et-un jours", List.of(), null).days()).isEqualTo(21);
        assertThat(parser.parse("eSIM Japon trente-et-un jours", List.of(), null).days()).isEqualTo(31);
        assertThat(parser.parse("eSIM Japon deux ou trois jours", List.of(), null).details())
                .contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS);
        assertThat(parser.parse("eSIM Japon deux mois", List.of(), null).details())
                .contains(ProductAdvisor.Detail.CALENDAR_MONTH);
        assertThat(ProductCountryMatcher.countryInput("pas le Japon, mais la Corée", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("au lieu du Japon, seulement la Corée", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("tous sauf le Japon, sans le Japon, hors Japon, excepté le Japon", true, false).excluded())
                .containsExactly("JP");
        assertThat(parser.parse("Je voudrais une eSIM Asie pour 7 jours", List.of(), null).region()).isEqualTo("Asia");
        assertThat(parser.parse("Je voudrais une eSIM Afrique pour 7 jours", List.of(), null).region()).isEqualTo("Africa");
        assertThat(parser.parse("Je voudrais une eSIM Amérique du Nord pour 7 jours", List.of(), null).region()).isEqualTo("North America");
        assertThat(parser.parse("Je voudrais une eSIM Océanie pour 7 jours", List.of(), null).region()).isEqualTo("Oceania");
        assertThat(parser.parse("Je voudrais une eSIM mondial pour 7 jours", List.of(), null).region()).isEqualTo("Global");
        assertThat(parser.parse("Japon ou Corée eSIM 7 jours", List.of(), null).details())
                .contains(ProductAdvisor.Detail.ALTERNATIVES);
        assertThat(parser.parse("Payer ma commande", List.of(), null).details())
                .contains(ProductAdvisor.Detail.TRANSACTION);
        assertThat(ProductSalesFlow.bareDays("oui, 7")).isEqualTo(7);
        assertThat(ProductSalesFlow.unclearDays("7 ou 10")).isTrue();
        var frReqs = ProductSalesRequirements.update(ProductSalesRequirements.empty(),
                "2 personnes, partage de connexion, pas besoin de recharge", true);
        assertThat(frReqs.quantity()).isEqualTo(2);
        assertThat(frReqs.topUpRequired()).isNull();
        assertThat(frReqs.pending()).contains(ProductSalesRequirements.Clarification.CAPABILITIES);
    }

    @Test
    void russianCountriesDurationsBudgetsDataDatesAndTurn1HighestPriceWork() {
        withRussian(() -> {
            var parser = new ProductQueryParser();
            assertThat(parser.parse("Нужна eSIM в Корею на 7 дней", List.of(), null).countries()).containsExactly("KR");
            assertThat(parser.parse("Нужна eSIM в Южную Корею на 7 дней", List.of(), null).countries()).containsExactly("KR");
            assertThat(parser.parse("Нужна eSIM в США на 7 дней", List.of(), null).countries()).containsExactly("US");
            assertThat(parser.parse("Нужна eSIM в Соединенные Штаты на 7 дней", List.of(), null).countries()).containsExactly("US");
            assertThat(parser.parse("Нужна eSIM в ОАЭ на 7 дней", List.of(), null).countries()).containsExactly("AE");
            assertThat(ProductCountryMatcher.countryCodes("в Турцию, Великобританию, Индонезию, Малайзию, Индию, на Филиппины, в Камбоджу, Швейцарию, Египет, Гонконг"))
                    .containsExactlyInAnyOrder("TR", "GB", "ID", "MY", "IN", "PH", "KH", "CH", "EG", "HK");

            var northAmerica = parser.parse("Нужна eSIM в Северную Америку на 7 дней", List.of(), null);
            assertThat(northAmerica.region()).isEqualTo("North America");
            assertThat(northAmerica.countries()).isEmpty();
            assertThat(parser.parse("Нужна глобальная eSIM на 7 дней", List.of(), null).region()).isEqualTo("Global");
            assertThat(ProductCountryMatcher.countryInput("не хочу в Японию, вместо Японии в Корею", true, false).included())
                    .containsExactly("KR");
            assertThat(ProductCountryMatcher.countryInput("за исключением Японии", true, false).excluded())
                    .containsExactly("JP");

            assertThat(parser.parse("Нужна eSIM для Вьетнама на 1 месяц", List.of(), null).details())
                    .contains(ProductAdvisor.Detail.CALENDAR_MONTH);
            assertThat(ProductSalesFlow.next("следующая страница")).isTrue();
            assertThat(ProductSalesFlow.next("дальше")).isTrue();
            assertThat(ProductSalesFlow.next("показать ещё")).isTrue();
            assertThat(ProductSalesFlow.browse("покажите все пакеты")).isTrue();

            var start = parser.parse("Нужна eSIM в Японию на 7 дней", List.of(), null);
            var priceAsk = parser.parse("Сколько стоит eSIM?", List.of(), start.continuation());
            assertThat(priceAsk.countries()).containsExactly("JP");
            assertThat(priceAsk.days()).isEqualTo(7);

            var hyphenBudget = parser.parse("Нужна eSIM во Вьетнаме на 7 дней. Мой бюджет - 200 000 VND.", List.of(), null);
            assertThat(hyphenBudget.budget().amount()).isEqualByComparingTo("200000");
            assertThat(hyphenBudget.budget().currencyCode()).isEqualTo("VND");
            var negativeBudget = new ProductBudgetInput.State();
            negativeBudget.apply("Мой бюджет -200 VND");
            assertThat(negativeBudget.value()).isNull();
            var trailingProse = parser.parse("Нужна eSIM, бюджет 20 USD на 7 дней в Японию", List.of(), null);
            assertThat(trailingProse.budget().amount()).isEqualByComparingTo("20");
            assertThat(trailingProse.budget().currencyCode()).isEqualTo("USD");
            assertThat(parser.parse("Нужна eSIM в Японию на 7 дней, бюджет 700 рублей", List.of(), null).details())
                    .contains(ProductAdvisor.Detail.BUDGET_CURRENCY);

            assertThat(ProductDataRequirement.parse("не более 5 ГБ").requirement().relation())
                    .isEqualTo(ProductDataRequirement.Relation.MAXIMUM);
            assertThat(ProductDataRequirement.parse("ровно 5 ГБ").requirement().relation())
                    .isEqualTo(ProductDataRequirement.Relation.EXACT);
            assertThat(ProductDataRequirement.parse("Мне не нужно 10 ГБ").ambiguous()).isTrue();
            assertThat(ProductDataRequirement.parse("без 10 ГБ").ambiguous()).isTrue();
            assertThat(ProductDataRequirement.parse("3–5 ГБ").ambiguous()).isTrue();
            assertThat(ProductDataRequirement.parse("2 ГБ/сутки").requirement().period())
                    .isEqualTo(ProductFacts.DataAllowance.Period.DAILY);
            assertThat(ProductDataRequirement.parse("неограниченный трафик").requirement().unlimited()).isTrue();

            assertThat(ProductSelection.ordinal("пакет 2")).isEqualTo(2);
            assertThat(ProductSelection.ordinal("второе предложение")).isEqualTo(2);
            assertThat(ProductSelection.isDeicticThisPlan("эту eSIM")).isTrue();
            assertThat(ProductSelection.isBareOrderClose("подтверждаю")).isTrue();
            assertThat(ProductSelection.preference("с самым большим объёмом данных"))
                    .isEqualTo(ProductSelection.Preference.HIGHEST_DATA);
            assertThat(ProductSelection.priceChoice("Беру за 7 дней")).isNull();

            // Turn-1 HIGHEST_PRICE when previousDisplayed is empty
            plans.add(fact("VN-LOW", Set.of("VN"), 30, BigDecimal.valueOf(2048), false, "7.30", "USD", "SANDBOX"));
            plans.add(fact("VN-TOP", Set.of("VN"), 30, BigDecimal.valueOf(5120), false, "19.95", "USD", "SANDBOX"));
            var turn1Highest = advisor.grounding("Какой самый дорогой eSIM во Вьетнам на 30 дней?", List.of(), true, null);
            assertThat(turn1Highest.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
            assertThat(turn1Highest.facts()).extracting(ProductFacts::sku).containsExactly("VN-TOP");

            // Dot dates & partial dates
            var dotDates = ProductTravelDates.parse("выезд 15.02.2026 и возвращение 20.02.2026");
            assertThat(dotDates.invalid()).isFalse();
            assertThat(dotDates.range().elapsedDays()).isEqualTo(5);
            assertThat(ProductTravelDates.parse("выезд 01.02.2026").invalid()).isTrue();
            assertThat(ProductTravelDates.parse("1 декабря").invalid()).isTrue();
        });
        // Russian displayedSkus must be guarded when russianEnabled() is false
        withoutChatFlag("blueai.chat.russian-enabled", () ->
                assertThat(ProductSelection.displayedSkus("Пакеты из синхронизированного каталога (вариантов: 1)\n- VN-1 — VN")).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "mình sử dụng iphone lock",
            "điện thoại khóa mạng dùng được không?",
            "carrier-lock phone",
            "my iphone is sim locked",
            "mon iphone est verrouillé",
            "有锁手机能用吗",
            "컨트리락 아이폰",
            "simロックのスマホ"
    })
    void standaloneDeviceLockRoutesToSupportWithoutCapabilities(String question) {
        var grounding = advisor.grounding(question, List.of(), true, null, true);
        assertThat(grounding.status()).isEqualTo(ProductAdvisor.Status.NONE);
        assertThat(grounding.details()).doesNotContain(ProductAdvisor.Detail.CAPABILITIES);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "мой телефон заблокирован под оператора",
            "у меня сим-лок айфон",
            "телефон привязан к оператору"
    })
    void standaloneRussianDeviceLockRoutesToSupportWithoutCapabilities(String question) {
        withRussian(() -> {
            var grounding = advisor.grounding(question, List.of(), true, null, true);
            assertThat(grounding.status()).isEqualTo(ProductAdvisor.Status.NONE);
            assertThat(grounding.details()).doesNotContain(ProductAdvisor.Detail.CAPABILITIES);
        });
    }

    @Test
    void terminalCompatibilityInJapaneseStillTriggersCapabilities() {
        var grounding = advisor.grounding("アメリカeSIM30日を探しています。端末対応を確認してください。", List.of(), true, null);
        assertThat(grounding.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(grounding.details()).contains(ProductAdvisor.Detail.CAPABILITIES);
    }

    @Test
    void conversationalModeEnrichesUnfilteredAdviceMatchesWithDataDescUpToFourSkusAndPreservesFiltered() {
        var vn1 = fact("VN-CHEAP-1", Set.of("VN"), 7, BigDecimal.valueOf(1024), false, "50000", "VND", "SANDBOX");
        var vn2 = fact("VN-CHEAP-2", Set.of("VN"), 7, BigDecimal.valueOf(3072), false, "80000", "VND", "SANDBOX");
        var vn3 = fact("VN-MID-3", Set.of("VN"), 7, BigDecimal.valueOf(5120), false, "120000", "VND", "SANDBOX");
        var vn4 = fact("VN-DATA-4", Set.of("VN"), 7, BigDecimal.valueOf(20480), false, "220000", "VND", "SANDBOX");
        var vn5 = fact("VN-UNL-5", Set.of("VN"), 7, null, true, "350000", "VND", "SANDBOX");
        plans.addAll(List.of(vn1, vn2, vn3, vn4, vn5));

        when(catalog.searchForLlmTool(
                eq(Set.of("VN")),
                isNull(),
                isNull(),
                eq(7),
                isNull(),
                isNull(),
                any(ProductSalesRequirements.class),
                eq(ProductCatalogService.SortOrder.DATA_DESC),
                eq(6)))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(
                        ProductCatalogService.Availability.READY, List.of(vn5, vn4, vn3)));

        // Legacy 4-arg mode stays at 3 cheapest matches without enrichment
        var nonConv = advisor.grounding("Tư vấn eSIM Việt Nam 7 ngày", List.of(), true, null);
        assertThat(nonConv.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(nonConv.facts()).extracting(ProductFacts::sku)
                .containsExactly("VN-CHEAP-1", "VN-CHEAP-2", "VN-MID-3");

        // Conversational mode enriches unfiltered ADVICE MATCHES to 2 cheap + 2 highest-data SKUs (max 4)
        var enriched = advisor.grounding("Tư vấn eSIM Việt Nam 7 ngày", List.of(), true, null, true);
        assertThat(enriched.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(enriched.facts()).extracting(ProductFacts::sku)
                .containsExactly("VN-CHEAP-1", "VN-CHEAP-2", "VN-UNL-5", "VN-DATA-4");
        assertThat(enriched.continuation().displayedSkus())
                .containsExactly("VN-CHEAP-1", "VN-CHEAP-2", "VN-UNL-5", "VN-DATA-4");
        assertThat(enriched.continuation().displayedQuoteSignatures())
                .containsOnlyKeys("VN-CHEAP-1", "VN-CHEAP-2", "VN-UNL-5", "VN-DATA-4");

        // Budget-filtered advice must NOT widen results
        clearInvocations(catalog);
        var budgeted = advisor.grounding("Tư vấn eSIM Việt Nam 7 ngày dưới 150000 VND", List.of(), true, null, true);
        assertThat(budgeted.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(budgeted.facts()).extracting(ProductFacts::sku)
                .containsExactly("VN-CHEAP-1", "VN-CHEAP-2", "VN-MID-3");
        verify(catalog, never()).searchForLlmTool(any(), any(), any(), any(), any(), any(), any(), any(), anyInt());
    }

    @Test
    void conversationalModeEnrichesUnfilteredAdviceWithoutSamePriceTwinsSoHighestPriceCheckoutSucceeds() {
        withThai(() -> {
            var vn3gbA = fact("VN-3GB-A", Set.of("VN"), 7, BigDecimal.valueOf(3072), false, "112000", "VND", "SANDBOX");
            var vn3gbB = fact("VN-3GB-B", Set.of("VN"), 7, BigDecimal.valueOf(3072), false, "112000", "VND", "SANDBOX");
            var vn500mb = fact("VN-500MB", Set.of("VN"), 7, BigDecimal.valueOf(500), false, "138000", "VND", "SANDBOX");
            var vn50gbA = fact("VN-50GB-A", Set.of("VN"), 7, BigDecimal.valueOf(51200), false, "1115000", "VND", "SANDBOX");
            var vn50gbB = fact("VN-50GB-B", Set.of("VN"), 7, BigDecimal.valueOf(51200), false, "1115000", "VND", "SANDBOX");
            var vn50gb10d = fact("VN-50GB-10D", Set.of("VN"), 10, BigDecimal.valueOf(51200), false, "1183000", "VND", "SANDBOX");
            plans.addAll(List.of(vn3gbA, vn3gbB, vn500mb, vn50gbA, vn50gbB, vn50gb10d));

            when(catalog.searchForLlmTool(
                    eq(Set.of("VN")),
                    isNull(),
                    isNull(),
                    eq(7),
                    isNull(),
                    isNull(),
                    any(ProductSalesRequirements.class),
                    eq(ProductCatalogService.SortOrder.DATA_DESC),
                    eq(6)))
                    .thenReturn(new ProductCatalogService.AdviceSnapshot(
                            ProductCatalogService.Availability.READY, List.of(vn50gbA, vn50gbB, vn50gb10d)));

            var enriched = advisor.grounding("อยากซื้อ eSIM ไปเวียดนาม 7 วัน", List.of(), true, null, true);
            assertThat(enriched.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
            assertThat(enriched.facts()).extracting(ProductFacts::sku)
                    .containsExactly("VN-3GB-A", "VN-500MB", "VN-50GB-A", "VN-50GB-10D");

            var highestCheckout = advisor.grounding("เลือกแพ็กเกจที่แพงที่สุดค่ะ", List.of(), true, enriched.continuation(), true);
            assertThat(highestCheckout.isOrderSelection()).isTrue();
            assertThat(highestCheckout.selectedProduct()).get().extracting(ProductFacts::sku)
                    .isEqualTo("VN-50GB-10D");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "sao mấy cái này ít dung lượng vậy ?",
            "sao may cai nay it dung luong vay ?",
            "mình dùng máy samsung",
            "May I ask about eSIM?",
            "It may not work"
    })
    void vietnameseMayAndEnglishModalMayDoNotTriggerTravelDatesMentioned(String text) {
        assertThat(ProductTravelDates.parse(text).mentioned()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Early May to late May",
            "Traveling in May",
            "May 2027",
            "May 15",
            "From May to June",
            "May"
    })
    void explicitEnglishMayDatePhrasesTriggerTravelDatesMentioned(String text) {
        assertThat(ProductTravelDates.parse(text).mentioned()).isTrue();
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void traditionalChineseMultiTurnFlowAndDisplayedSkusGuardWorkEndToEnd() {
        withChatFlag("blueai.chat.traditional-chinese-enabled", () -> {
            var zhTw = new ReplyLanguagePolicy.State("zh-TW", true);
            plans.add(fact("JP-TWD-500", Set.of("JP"), 7, BigDecimal.valueOf(5120), false, "500", "TWD", "SANDBOX"));
            plans.add(fact("JP-HKD-200", Set.of("JP"), 7, BigDecimal.valueOf(10240), false, "200", "HKD", "SANDBOX"));

            var open = advisor.grounding("我是台灣人，想找日本 eSIM 方案", List.of(), true, null);
            assertThat(open.request().countries()).containsExactly("JP");
            assertThat(open.details()).contains(ProductAdvisor.Detail.DAYS);
            assertThat(open.deterministicReply(zhTw)).get().asString().contains("旅遊天數");

            var month = advisor.grounding("1個月", List.of(), true, open.continuation());
            assertThat(month.details()).contains(ProductAdvisor.Detail.CALENDAR_MONTH);
            assertThat(month.deterministicReply(zhTw)).get().asString().contains("30 天或 31 天");

            var list = advisor.grounding("預算 20 萬越南盾，去日本 7 天", List.of(), true, month.continuation());
            assertThat(list.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
            assertThat(list.facts()).extracting(ProductFacts::sku).containsExactly("JP-CHEAP", "JP-MID");
            String listReply = list.deterministicReply(zhTw).orElseThrow();
            assertThat(listReply).contains("已同步目錄中的方案（2 個選項）：", "以上為 SANDBOX 測試資料，並非已核實的正式報價。");
            assertThat(ProductSelection.displayedSkus(listReply)).containsExactly("JP-CHEAP", "JP-MID");

            var second = advisor.grounding("我要第二個方案", List.of(), true, list.continuation());
            assertThat(second.isOrderSelection()).isTrue();
            assertThat(second.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-MID");
            String orderReply = second.orderSelectionFallbackReply(zhTw).orElseThrow();
            assertThat(orderReply).contains("您已選擇以下已同步目錄中的 eSIM 方案：", "已選方案編號：JP-MID");
            assertThat(ProductSelection.displayedSkus(orderReply)).containsExactly("JP-MID");

            var bareConfirm = advisor.grounding("請確認下單", List.of(), true, second.continuation());
            assertThat(bareConfirm.isOrderSelection()).isTrue();
            assertThat(bareConfirm.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-MID");

            var twdFiltered = advisor.grounding("去日本 7 天 eSIM 方案，預算 NT$ 500", List.of(), true, null);
            assertThat(twdFiltered.facts()).extracting(ProductFacts::sku).containsExactly("JP-TWD-500");

            var hkdFiltered = advisor.grounding("去日本 7 天 eSIM 方案，預算 HK$ 200", List.of(), true, null);
            assertThat(hkdFiltered.facts()).extracting(ProductFacts::sku).containsExactly("JP-HKD-200");
        });
        withoutChatFlag("blueai.chat.traditional-chinese-enabled", () -> {
            assertThat(ProductSelection.displayedSkus("已同步目錄中的方案（1 個選項）：\n- JP-CHEAP — JP")).isEmpty();
            assertThat(ProductSelection.displayedSkus("您已選擇以下已同步目錄中的 eSIM 方案：\n- JP-MID — JP")).isEmpty();
        });
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void spanishMultiTurnFlowPriceChoiceAndDisplayedSkusGuardWorkEndToEnd() {
        withChatFlag("blueai.chat.spanish-enabled", () -> {
            var es = new ReplyLanguagePolicy.State("es-ES", true);
            plans.add(fact("JP-EUR-12", Set.of("JP"), 7, BigDecimal.valueOf(5120), false, "12.50", "EUR", "SANDBOX"));
            plans.add(fact("MX-MXN-500", Set.of("MX"), 7, BigDecimal.valueOf(5120), false, "500", "MXN", "SANDBOX"));

            var open = advisor.grounding("Responde en español, quiero una eSIM para Japón", List.of(), true, null);
            assertThat(open.request().countries()).containsExactly("JP");
            assertThat(open.details()).contains(ProductAdvisor.Detail.DAYS);
            assertThat(open.deterministicReply(es)).get().asString().contains("Cuántos días");

            var list = advisor.grounding("siete días, presupuesto menos de 1.000 €", List.of(), true, open.continuation());
            assertThat(list.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
            assertThat(list.facts()).extracting(ProductFacts::sku).containsExactly("JP-EUR-12");
            String listReply = list.deterministicReply(es).orElseThrow();
            assertThat(listReply).contains("Planes del catálogo sincronizado", "12,5 EUR", "SANDBOX");
            assertThat(ProductSelection.displayedSkus(listReply)).containsExactly("JP-EUR-12");

            var chosen = advisor.grounding("Quiero la primera opción", List.of(), true, list.continuation());
            assertThat(chosen.isOrderSelection()).isTrue();
            assertThat(chosen.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-EUR-12");
            String orderReply = chosen.orderSelectionFallbackReply(es).orElseThrow();
            assertThat(orderReply).contains("Ha seleccionado el siguiente plan eSIM del catálogo sincronizado:",
                    "El código del paquete seleccionado es JP-EUR-12");
            assertThat(ProductSelection.displayedSkus(orderReply)).containsExactly("JP-EUR-12");

            var mxnOffers = advisor.grounding("Necesito una eSIM para México 7 días, presupuesto 500 mxn", List.of(), true, null);
            assertThat(mxnOffers.facts()).extracting(ProductFacts::sku).containsExactly("MX-MXN-500");

            var pricePicked = advisor.grounding("Me quedo con el de 500 MXN", List.of(), true, mxnOffers.continuation());
            assertThat(pricePicked.isOrderSelection()).isTrue();
            assertThat(pricePicked.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("MX-MXN-500");
        });
        withoutChatFlag("blueai.chat.spanish-enabled", () -> {
            assertThat(ProductSelection.displayedSkus("Planes del catálogo sincronizado (1 opciones):\n- JP-CHEAP — JP")).isEmpty();
            assertThat(ProductSelection.displayedSkus("Ha seleccionado el siguiente plan eSIM del catálogo sincronizado:\n- JP-MID — JP")).isEmpty();
        });
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void portugueseMultiTurnFlowPriceChoiceAndDisplayedSkusGuardWorkEndToEnd() {
        withChatFlag("blueai.chat.portuguese-enabled", () -> {
            var pt = new ReplyLanguagePolicy.State("pt-PT", true);
            plans.add(fact("JP-EUR-12", Set.of("JP"), 7, BigDecimal.valueOf(5120), false, "12.50", "EUR", "SANDBOX"));
            plans.add(fact("BR-BRL-100", Set.of("BR"), 7, BigDecimal.valueOf(5120), false, "100", "BRL", "SANDBOX"));

            var open = advisor.grounding("Responde em português, quero uma eSIM para o Japão", List.of(), true, null);
            assertThat(open.request().countries()).containsExactly("JP");
            assertThat(open.details()).contains(ProductAdvisor.Detail.DAYS);
            assertThat(open.deterministicReply(pt)).get().asString().contains("quantos dias");

            var list = advisor.grounding("sete dias, orçamento menos de 1.000 €", List.of(), true, open.continuation());
            assertThat(list.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
            assertThat(list.facts()).extracting(ProductFacts::sku).containsExactly("JP-EUR-12");
            String listReply = list.deterministicReply(pt).orElseThrow();
            assertThat(listReply).contains("Planos do catálogo sincronizado", "12,5 EUR", "SANDBOX");
            assertThat(ProductSelection.displayedSkus(listReply)).containsExactly("JP-EUR-12");

            var chosen = advisor.grounding("Quero a primeira opção", List.of(), true, list.continuation());
            assertThat(chosen.isOrderSelection()).isTrue();
            assertThat(chosen.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-EUR-12");
            String orderReply = chosen.orderSelectionFallbackReply(pt).orElseThrow();
            assertThat(orderReply).contains("Selecionou o seguinte plano eSIM do catálogo sincronizado:",
                    "O código SKU do pacote selecionado é JP-EUR-12");
            assertThat(ProductSelection.displayedSkus(orderReply)).containsExactly("JP-EUR-12");

            var brlOffers = advisor.grounding("Preciso de uma eSIM para o Brasil 7 dias, orçamento R$ 100", List.of(), true, null);
            assertThat(brlOffers.facts()).extracting(ProductFacts::sku).containsExactly("BR-BRL-100");

            var pricePicked = advisor.grounding("Fico com o de 100 reais", List.of(), true, brlOffers.continuation());
            assertThat(pricePicked.isOrderSelection()).isTrue();
            assertThat(pricePicked.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("BR-BRL-100");
        });
        withoutChatFlag("blueai.chat.portuguese-enabled", () -> {
            assertThat(ProductSelection.displayedSkus("Planos do catálogo sincronizado (1 opções):\n- JP-CHEAP — JP")).isEmpty();
            assertThat(ProductSelection.displayedSkus("Selecionou o seguinte plano eSIM do catálogo sincronizado:\n- JP-MID — JP")).isEmpty();
        });
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void germanMultiTurnFlowPriceChoiceAndDisplayedSkusGuardWorkEndToEnd() {
        withChatFlag("blueai.chat.german-enabled", () -> {
            var de = new ReplyLanguagePolicy.State("de-DE", true);
            plans.add(fact("JP-EUR-12", Set.of("JP"), 7, BigDecimal.valueOf(5120), false, "12.50", "EUR", "SANDBOX"));
            plans.add(fact("CH-CHF-18", Set.of("CH"), 7, BigDecimal.valueOf(5120), false, "18", "CHF", "SANDBOX"));

            var open = advisor.grounding("Antworten Sie auf Deutsch, ich brauche eine eSIM für Japan", List.of(), true, null);
            assertThat(open.request().countries()).containsExactly("JP");
            assertThat(open.details()).contains(ProductAdvisor.Detail.DAYS);
            assertThat(open.deterministicReply(de)).get().asString().contains("wie viele Tage");

            var list = advisor.grounding("sieben Tage, Budget unter 1.500 €", List.of(), true, open.continuation());
            assertThat(list.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
            assertThat(list.facts()).extracting(ProductFacts::sku).containsExactly("JP-EUR-12");
            String listReply = list.deterministicReply(de).orElseThrow();
            assertThat(listReply).contains("Tarife aus dem synchronisierten Katalog", "12,5 EUR", "SANDBOX");
            assertThat(ProductSelection.displayedSkus(listReply)).containsExactly("JP-EUR-12");

            var chosen = advisor.grounding("Ich wähle die erste Option", List.of(), true, list.continuation());
            assertThat(chosen.isOrderSelection()).isTrue();
            assertThat(chosen.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-EUR-12");
            String orderReply = chosen.orderSelectionFallbackReply(de).orElseThrow();
            assertThat(orderReply).contains("Sie haben folgenden eSIM-Tarif aus dem synchronisierten Katalog ausgewählt:",
                    "Der SKU-Code des ausgewählten Pakets lautet JP-EUR-12");
            assertThat(ProductSelection.displayedSkus(orderReply)).containsExactly("JP-EUR-12");

            var chfOffers = advisor.grounding("Ich brauche eine eSIM für die Schweiz 7 Tage, Budget 18 CHF", List.of(), true, null);
            assertThat(chfOffers.facts()).extracting(ProductFacts::sku).containsExactly("CH-CHF-18");

            var pricePicked = advisor.grounding("Ich nehme den Tarif für 18 Franken", List.of(), true, chfOffers.continuation());
            assertThat(pricePicked.isOrderSelection()).isTrue();
            assertThat(pricePicked.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("CH-CHF-18");
        });
        withoutChatFlag("blueai.chat.german-enabled", () -> {
            assertThat(ProductSelection.displayedSkus("Tarife aus dem synchronisierten Katalog (1 Optionen):\n- JP-CHEAP — JP")).isEmpty();
            assertThat(ProductSelection.displayedSkus("Sie haben folgenden eSIM-Tarif aus dem synchronisierten Katalog ausgewählt:\n- JP-MID — JP")).isEmpty();
        });
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void italianMultiTurnFlowPriceChoiceAndDisplayedSkusGuardWorkEndToEnd() {
        withChatFlag("blueai.chat.italian-enabled", () -> {
            var it = new ReplyLanguagePolicy.State("it-IT", true);
            plans.add(fact("JP-EUR-12", Set.of("JP"), 7, BigDecimal.valueOf(5120), false, "12.50", "EUR", "SANDBOX"));
            plans.add(fact("CH-CHF-18", Set.of("CH"), 7, BigDecimal.valueOf(5120), false, "18", "CHF", "SANDBOX"));

            var open = advisor.grounding("Risponda in italiano, mi serve una eSIM per il Giappone", List.of(), true, null);
            assertThat(open.request().countries()).containsExactly("JP");
            assertThat(open.details()).contains(ProductAdvisor.Detail.DAYS);
            assertThat(open.deterministicReply(it)).get().asString().contains("quanti giorni");

            var list = advisor.grounding("sette giorni, budget meno di 1.500 €", List.of(), true, open.continuation());
            assertThat(list.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
            assertThat(list.facts()).extracting(ProductFacts::sku).containsExactly("JP-EUR-12");
            String listReply = list.deterministicReply(it).orElseThrow();
            assertThat(listReply).contains("Piani dal catalogo sincronizzato", "12,5 EUR", "SANDBOX");
            assertThat(ProductSelection.displayedSkus(listReply)).containsExactly("JP-EUR-12");

            var chosen = advisor.grounding("Scelgo la prima opzione", List.of(), true, list.continuation());
            assertThat(chosen.isOrderSelection()).isTrue();
            assertThat(chosen.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-EUR-12");
            String orderReply = chosen.orderSelectionFallbackReply(it).orElseThrow();
            assertThat(orderReply).contains("Ha selezionato il seguente piano eSIM dal catalogo sincronizzato:",
                    "Il codice SKU del pacchetto selezionato è JP-EUR-12");
            assertThat(ProductSelection.displayedSkus(orderReply)).containsExactly("JP-EUR-12");

            var chfOffers = advisor.grounding("Mi serve una eSIM per la Svizzera 7 giorni, budget 18 CHF", List.of(), true, null);
            assertThat(chfOffers.facts()).extracting(ProductFacts::sku).containsExactly("CH-CHF-18");

            var pricePicked = advisor.grounding("Prendo il piano da 18 franchi", List.of(), true, chfOffers.continuation());
            assertThat(pricePicked.isOrderSelection()).isTrue();
            assertThat(pricePicked.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("CH-CHF-18");
        });
        withoutChatFlag("blueai.chat.italian-enabled", () -> {
            assertThat(ProductSelection.displayedSkus("Piani dal catalogo sincronizzato (1 opzioni):\n- JP-CHEAP — JP")).isEmpty();
            assertThat(ProductSelection.displayedSkus("Ha selezionato il seguente piano eSIM dal catalogo sincronizzato:\n- JP-MID — JP")).isEmpty();
        });
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void hindiMultiTurnFlowIndianGroupingAndDisplayedSkusGuardWorkEndToEnd() {
        withChatFlag("blueai.chat.hindi-enabled", () -> {
            var hi = new ReplyLanguagePolicy.State("hi-IN", true);
            plans.add(fact("JP-INR-100K", Set.of("JP"), 7, BigDecimal.valueOf(5120), false, "95000", "INR", "SANDBOX"));

            var open = advisor.grounding("हिंदी में जवाब दें, मुझे जापान के लिए eSIM चाहिए", List.of(), true, null);
            assertThat(open.request().countries()).containsExactly("JP");
            assertThat(open.details()).contains(ProductAdvisor.Detail.DAYS);

            var list = advisor.grounding("7 दिन, बजट 1,00,000 INR", List.of(), true, open.continuation());
            assertThat(list.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
            assertThat(list.facts()).extracting(ProductFacts::sku).containsExactly("JP-INR-100K");
            String listReply = list.deterministicReply(hi).orElseThrow();
            assertThat(listReply).contains("सिंक किए गए कैटलॉग के प्लान", "95,000 INR", "SANDBOX");
            assertThat(ProductSelection.displayedSkus(listReply)).containsExactly("JP-INR-100K");

            var chosen = advisor.grounding("मुझे पहला प्लान चाहिए", List.of(), true, list.continuation());
            assertThat(chosen.isOrderSelection()).isTrue();
            assertThat(chosen.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-INR-100K");
            String orderReply = chosen.orderSelectionFallbackReply(hi).orElseThrow();
            assertThat(orderReply).contains("JP-INR-100K", "SANDBOX");
            assertThat(ProductSelection.displayedSkus(orderReply)).containsExactly("JP-INR-100K");
        });
        withoutChatFlag("blueai.chat.hindi-enabled", () -> {
            assertThat(ProductSelection.displayedSkus("सिंक किए गए कैटलॉग के प्लान (1 विकल्प):\n- JP-INR-100K — JP")).isEmpty();
            assertThat(ProductSelection.displayedSkus("आपने सिंक किए गए कैटलॉग से यह eSIM प्लान चुना है:\n- JP-INR-100K — JP")).isEmpty();
        });
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void laoMultiTurnFlowPriceChoiceAndDisplayedSkusGuardWorkEndToEnd() {
        withChatFlag("blueai.chat.lao-enabled", () -> {
            var lo = new ReplyLanguagePolicy.State("lo-LA", true);
            plans.add(fact("JP-LAK-500K", Set.of("JP"), 7, BigDecimal.valueOf(5120), false, "500000", "LAK", "SANDBOX"));

            var open = advisor.grounding("ຢາກໄດ້ eSIM ໄປຍີ່ປຸ່ນ", List.of(), true, null);
            assertThat(open.request().countries()).containsExactly("JP");
            assertThat(open.details()).contains(ProductAdvisor.Detail.DAYS);

            var list = advisor.grounding("7 ມື້, ງົບປະມານ 500000 ກີບ", List.of(), true, open.continuation());
            assertThat(list.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
            assertThat(list.facts()).extracting(ProductFacts::sku).containsExactly("JP-LAK-500K");
            String listReply = list.deterministicReply(lo).orElseThrow();
            assertThat(listReply).contains("ແພັກເກັດຈາກແຄັດຕາລັອກທີ່ຊິງຄ໌ແລ້ວ", "500.000 LAK", "SANDBOX");
            assertThat(ProductSelection.displayedSkus(listReply)).containsExactly("JP-LAK-500K");

            var chosen = advisor.grounding("ຂໍສັ່ງຊື້ແພັກເກັດທຳອິດ", List.of(), true, list.continuation());
            assertThat(chosen.isOrderSelection()).isTrue();
            assertThat(chosen.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-LAK-500K");
        });
        withoutChatFlag("blueai.chat.lao-enabled", () -> {
            assertThat(ProductSelection.displayedSkus("ແພັກເກັດຈາກແຄັດຕາລັອກທີ່ຊິງຄ໌ແລ້ວ (1 ທາງເລືອກ):\n- JP-LAK-500K — JP")).isEmpty();
            assertThat(ProductSelection.displayedSkus("ທ່ານໄດ້ເລືອກແພັກເກັດ eSIM ຕໍ່ໄປນີ້ຈາກແຄັດຕາລັອກທີ່ຊິງຄ໌ແລ້ວ:\n- JP-LAK-500K — JP")).isEmpty();
        });
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void khmerMultiTurnFlowPriceChoiceAndDisplayedSkusGuardWorkEndToEnd() {
        withChatFlag("blueai.chat.khmer-enabled", () -> {
            var km = new ReplyLanguagePolicy.State("km-KH", true);
            plans.add(fact("JP-KHR-200K", Set.of("JP"), 7, BigDecimal.valueOf(5120), false, "200000", "KHR", "SANDBOX"));

            var open = advisor.grounding("ចង់ទិញ eSIM ទៅជប៉ុន", List.of(), true, null);
            assertThat(open.request().countries()).containsExactly("JP");
            assertThat(open.details()).contains(ProductAdvisor.Detail.DAYS);

            var list = advisor.grounding("៧ ថ្ងៃ, ថវិកា 200000 រៀល", List.of(), true, open.continuation());
            assertThat(list.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
            assertThat(list.facts()).extracting(ProductFacts::sku).containsExactly("JP-KHR-200K");
            String listReply = list.deterministicReply(km).orElseThrow();
            assertThat(listReply).contains("កញ្ចប់ពីកាតាឡុកដែលបានធ្វើសមកាលកម្ម", "200,000 KHR", "SANDBOX");
            assertThat(ProductSelection.displayedSkus(listReply)).containsExactly("JP-KHR-200K");

            var chosen = advisor.grounding("សុំបញ្ជាទិញកញ្ចប់ដំបូង", List.of(), true, list.continuation());
            assertThat(chosen.isOrderSelection()).isTrue();
            assertThat(chosen.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-KHR-200K");
        });
        withoutChatFlag("blueai.chat.khmer-enabled", () -> {
            assertThat(ProductSelection.displayedSkus("កញ្ចប់ពីកាតាឡុកដែលបានធ្វើសមកាលកម្ម (1 ជម្រើស):\n- JP-KHR-200K — JP")).isEmpty();
            assertThat(ProductSelection.displayedSkus("អ្នកបានជ្រើសរើសកញ្ចប់ eSIM ខាងក្រោមពីកាតាឡុកដែលបានធ្វើសមកាលកម្ម៖\n- JP-KHR-200K — JP")).isEmpty();
        });
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void arabicMultiTurnFlowAsciiPricesDualSuppressionAndDisplayedSkusGuardWorkEndToEnd() {
        withChatFlag("blueai.chat.arabic-enabled", () -> {
            var ar = new ReplyLanguagePolicy.State("ar-SA", true);
            plans.add(fact("JP-AR-1183K", Set.of("JP"), 30, BigDecimal.valueOf(10240), false, "1183000", "VND", "SANDBOX"));

            var open = advisor.grounding("أريد شراء باقة eSIM إلى اليابان", List.of(), true, null);
            assertThat(open.request().countries()).containsExactly("JP");
            assertThat(open.details()).contains(ProductAdvisor.Detail.DAYS);

            var list = advisor.grounding("30 يوماً، ميزانية 1,200,000 دونغ", List.of(), true, open.continuation());
            assertThat(list.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
            assertThat(list.facts()).extracting(ProductFacts::sku).containsExactly("JP-AR-1183K");
            String listReply = list.deterministicReply(ar).orElseThrow();
            assertThat(listReply).contains("الباقات المتوفرة في الكتالوج المتزامن", "1,183,000 VND", "30 يوماً", "SANDBOX");
            assertThat(ProductSelection.displayedSkus(listReply)).containsExactly("JP-AR-1183K");

            var dualGuard = advisor.grounding("أريد الباقتين", List.of(), true, list.continuation());
            assertThat(dualGuard.isOrderSelection()).isFalse();

            var chosen = advisor.grounding("أختار الباقة الأولى", List.of(), true, list.continuation());
            assertThat(chosen.isOrderSelection()).isTrue();
            assertThat(chosen.selectedProduct()).get().extracting(ProductFacts::sku).isEqualTo("JP-AR-1183K");
            String orderReply = chosen.orderSelectionFallbackReply(ar).orElseThrow();
            assertThat(orderReply).contains("لقد اخترت باقة eSIM التالية من الكتالوج المتزامن:", "JP-AR-1183K", "1,183,000 VND");
            assertThat(ProductSelection.displayedSkus(orderReply)).containsExactly("JP-AR-1183K");
        });
        withoutChatFlag("blueai.chat.arabic-enabled", () -> {
            assertThat(ProductSelection.displayedSkus("الباقات المتوفرة في الكتالوج المتزامن (1 خيارات):\n- JP-AR-1183K — JP")).isEmpty();
            assertThat(ProductSelection.displayedSkus("لقد اخترت باقة eSIM التالية من الكتالوج المتزامن:\n- JP-AR-1183K — JP")).isEmpty();
        });
    }
}
