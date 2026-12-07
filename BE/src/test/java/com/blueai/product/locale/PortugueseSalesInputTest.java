package com.blueai.product.locale;

import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.pipeline.tier1.ProductBudgetInput;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.pipeline.tier3.ProductCatalogToolAgent;
import com.blueai.product.pipeline.tier1.ProductCountryMatcher;
import com.blueai.product.model.ProductDataRequirement;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.pipeline.tier1.ProductQueryParser;
import com.blueai.product.model.ProductSalesFlow;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.product.pipeline.tier1.ProductSelection;
import com.blueai.product.pipeline.tier1.ProductTravelDates;
import com.blueai.rag.chat.service.OutputLanguageAssessment;
import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class PortugueseSalesInputTest {
    private static final String FLAG = "blueai.chat.portuguese-enabled";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\d+}");
    private String previous;
    private final ProductQueryParser parser = new ProductQueryParser();

    @BeforeEach
    void enablePortuguese() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @Test
    void parsesPortuguesePtPtAndPtBrNumbersAndDurations() {
        assertThat(PortugueseSalesInput.number("zero")).isEqualTo(0);
        assertThat(PortugueseSalesInput.number("um")).isEqualTo(1);
        assertThat(PortugueseSalesInput.number("uma")).isEqualTo(1);
        assertThat(PortugueseSalesInput.number("dois")).isEqualTo(2);
        assertThat(PortugueseSalesInput.number("duas")).isEqualTo(2);
        assertThat(PortugueseSalesInput.number("três")).isEqualTo(3);
        assertThat(PortugueseSalesInput.number("catorze")).isEqualTo(14);
        assertThat(PortugueseSalesInput.number("quatorze")).isEqualTo(14);
        assertThat(PortugueseSalesInput.number("dezasseis")).isEqualTo(16);
        assertThat(PortugueseSalesInput.number("dezesseis")).isEqualTo(16);
        assertThat(PortugueseSalesInput.number("dezassete")).isEqualTo(17);
        assertThat(PortugueseSalesInput.number("dezessete")).isEqualTo(17);
        assertThat(PortugueseSalesInput.number("dezanove")).isEqualTo(19);
        assertThat(PortugueseSalesInput.number("dezenove")).isEqualTo(19);
        assertThat(PortugueseSalesInput.number("vinte e um")).isEqualTo(21);
        assertThat(PortugueseSalesInput.number("vinte e duas")).isEqualTo(22);
        assertThat(PortugueseSalesInput.number("trinta e um")).isEqualTo(31);
        assertThat(PortugueseSalesInput.number("trinta e uma")).isEqualTo(31);
        assertThat(PortugueseSalesInput.number("quarenta")).isNull();

        assertThat(PortugueseSalesInput.durations("um dia")).isEqualTo("1 day");
        assertThat(PortugueseSalesInput.durations("7 dias")).isEqualTo("7 days");
        assertThat(PortugueseSalesInput.durations("uma semana")).isEqualTo("1 week");
        assertThat(PortugueseSalesInput.durations("duas semanas")).isEqualTo("2 weeks");
        assertThat(PortugueseSalesInput.durations("um mês")).isEqualTo("1 month");
        assertThat(PortugueseSalesInput.durations("2 meses")).isEqualTo("2 months");
        assertThat(PortugueseSalesInput.durations("vinte e um dias")).isEqualTo("21 days");
        assertThat(PortugueseSalesInput.durations("trinta e um dias")).isEqualTo("31 days");
        assertThat(PortugueseSalesInput.durations("dois ou três dias")).isEqualTo("2 or 3 days");
        assertThat(PortugueseSalesInput.durations("3 a 5 dias")).isEqualTo("3 to 5 days");
        assertThat(PortugueseSalesInput.durations("dois dias e meio")).isEqualTo("2 days and a half");
        assertThat(PortugueseSalesInput.durations("uma semana e meia")).isEqualTo("1 week and a half");
        assertThat(PortugueseSalesInput.durations("meio dia")).isEqualTo("half a day");
        assertThat(PortugueseSalesInput.durations("meia semana")).isEqualTo("half a week");
        assertThat(PortugueseSalesInput.durations("meio mês")).isEqualTo("half a month");

        var sevenDays = parser.parse("Preciso de uma eSIM para o Japão sete dias", List.of(), null);
        assertThat(sevenDays.intent()).isTrue();
        assertThat(sevenDays.countries()).containsExactly("JP");
        assertThat(sevenDays.days()).isEqualTo(7);

        var twoWeeks = parser.parse("Quero uma eSIM para a Coreia duas semanas", List.of(), null);
        assertThat(twoWeeks.countries()).containsExactly("KR");
        assertThat(twoWeeks.days()).isEqualTo(14);

        var month = parser.parse("Procuro uma eSIM para o Japão 1 mês", List.of(), null);
        assertThat(month.details()).contains(ProductAdvisor.Detail.CALENDAR_MONTH);

        var ambiguous = parser.parse("Procuro uma eSIM para o Japão dois ou três dias", List.of(), null);
        assertThat(ambiguous.details()).contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS);

        var halfWeek = parser.parse("Procuro uma eSIM para o Japão uma semana e meia", List.of(), null);
        assertThat(halfWeek.details()).contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS);

        assertThat(ProductSalesFlow.bareDays("sim, 7")).isEqualTo(7);
        assertThat(ProductSalesFlow.bareDays("vinte e um")).isEqualTo(21);
        assertThat(ProductSalesFlow.unclearDays("7 ou 10")).isTrue();
        assertThat(ProductSalesFlow.unclearDays("não tenho certeza")).isTrue();
    }

    @Test
    void normalizesPortugueseGroupedMoneyAndCurrenciesWithoutFxConversion() {
        assertThat(PortugueseSalesInput.money("1.000 €")).isEqualTo("1000 eur");
        assertThat(PortugueseSalesInput.money("500.000 vnd")).isEqualTo("500000 vnd");
        assertThat(PortugueseSalesInput.money("1.234,50 €")).isEqualTo("1234.50 eur");
        assertThat(PortugueseSalesInput.money("20 euros")).isEqualTo("20 eur");
        assertThat(PortugueseSalesInput.money("15 dólares")).isEqualTo("15 usd");
        assertThat(PortugueseSalesInput.money("15 dolares")).isEqualTo("15 usd");
        assertThat(PortugueseSalesInput.money("R$ 100")).isEqualTo("brl 100");
        assertThat(PortugueseSalesInput.money("R$ 1.234,50")).isEqualTo("brl 1234.50");
        assertThat(PortugueseSalesInput.money("100 reais")).isEqualTo("100 brl");

        var eurGrouped = parser.parse("eSIM para o Japão 7 dias, orçamento 1.000 €", List.of(), null);
        assertThat(eurGrouped.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("1000"), "EUR"));

        var vndGrouped = parser.parse("eSIM para o Japão 7 dias, menos de 500.000 vnd", List.of(), null);
        assertThat(vndGrouped.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("500000"), "VND"));

        var eurosMax = parser.parse("eSIM para o Japão 7 dias, no máximo 20 euros", List.of(), null);
        assertThat(eurosMax.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("20"), "EUR"));

        var usdUpTo = parser.parse("eSIM para o Japão 7 dias, até 15 dólares", List.of(), null);
        assertThat(usdUpTo.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("15"), "USD"));

        var brlSymbol = parser.parse("eSIM para o Brasil 7 dias, até R$ 100", List.of(), null);
        assertThat(brlSymbol.countries()).containsExactly("BR");
        assertThat(brlSymbol.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("100"), "BRL"));

        var brlWords = parser.parse("eSIM para Portugal 7 dias, máximo 100 reais", List.of(), null);
        assertThat(brlWords.countries()).containsExactly("PT");
        assertThat(brlWords.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("100"), "BRL"));

        var deferred = new ProductBudgetInput.State();
        deferred.apply("orçamento 200.000");
        assertThat(deferred.amount).isEqualByComparingTo("200000");
        assertThat(deferred.pending).isTrue();
        deferred.apply("em vnd por favor");
        assertThat(deferred.value()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("200000"), "VND"));

        var nonMoney = parser.parse("eSIM para o Japão 7 dias, orçamento 15 euros, 2 pessoas", List.of(), null);
        assertThat(nonMoney.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("15"), "EUR"));
        assertThat(nonMoney.details()).contains(ProductAdvisor.Detail.BUDGET_SCOPE);
    }

    @Test
    void masksPortugueseLanguageMentionsWithoutBreakingPortugalOrBrazilDestinations() {
        assertThat(ProductCountryMatcher.countryCodes("Responde em português")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Em português por favor")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Quero falar português, idioma português, língua portuguesa")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Sou português")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Sou brasileiro")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Sou brasileira")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Answer in Portuguese")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("En portugais")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("En portugués")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Trả lời bằng tiếng Bồ Đào Nha nhé")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Responda em português do Brasil, quero eSIM para o Japão"))
                .containsExactly("JP");
        assertThat(ProductCountryMatcher.countryCodes("Responde em português, quero uma eSIM para o Japão"))
                .containsExactly("JP");
        assertThat(ProductCountryMatcher.countryCodes("Quero falar português e preciso de uma eSIM para Portugal"))
                .containsExactly("PT");
        assertThat(ProductCountryMatcher.countryCodes("Sou brasileiro e preciso de uma eSIM para o Japão"))
                .containsExactly("JP");
        assertThat(ProductCountryMatcher.countryCodes("eSIM para Portugal 7 dias")).containsExactly("PT");
        assertThat(ProductCountryMatcher.countryCodes("Vou para o Brasil")).containsExactly("BR");
        assertThat(ProductCountryMatcher.countryCodes("eSIM para Omã")).containsExactly("OM");
        assertThat(ProductCountryMatcher.countryCodes("eSIM para Oman")).containsExactly("OM");

        assertThat(parser.parse("Responde em português.", List.of(), null).intent()).isFalse();
        assertThat(parser.parse("Em português por favor.", List.of(), null).intent()).isFalse();

        assertThat(ProductCountryMatcher.countryCodes(
                "Portugal, Brasil, Estados Unidos, EUA, Japão, Coreia, Coreia do Sul, Tailândia, Alemanha, França, Reino Unido, Itália, Suíça, Países Baixos, Holanda, Nova Zelândia, Taiwan, Singapura, Cingapura, Malásia, Filipinas, Camboja, Laos, Indonésia, Austrália, Canadá, China, Vietname, Vietnã, Hong Kong, Macau, Turquia, Índia, Emirados Árabes Unidos, Grécia, Espanha, República Checa, República Tcheca"))
                .containsExactlyInAnyOrder(
                        "PT", "BR", "US", "JP", "KR", "TH", "DE", "FR", "GB", "IT", "CH",
                        "NL", "NZ", "TW", "SG", "MY", "PH", "KH", "LA", "ID", "AU",
                        "CA", "CN", "VN", "HK", "MO", "TR", "IN", "AE", "GR", "ES", "CZ");

        assertThat(ProductCountryMatcher.countryInput("não Japão, mas Coreia", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("em vez do Japão, Coreia", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("no lugar do Japão, Coreia", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("sem Japão, apenas Coreia", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("todos exceto o Japão", true, false).excluded())
                .containsExactly("JP");
        assertThat(ProductCountryMatcher.countryInput("Não, Japão", true, false).included())
                .containsExactly("JP");
        assertThat(ProductCountryMatcher.countryInput("não só Japão mas também Coreia", true, false).included())
                .containsExactlyInAnyOrder("JP", "KR");
        assertThat(ProductCountryMatcher.countryInput("eSIM nào ở Nhật", true, false).included())
                .containsExactly("JP");

        assertThat(parser.parse("eSIM Europa 7 dias", List.of(), null).region()).isEqualTo("Europe");
        assertThat(parser.parse("eSIM Ásia 7 dias", List.of(), null).region()).isEqualTo("Asia");
        assertThat(parser.parse("eSIM global 7 dias", List.of(), null).region()).isEqualTo("Global");
        assertThat(parser.parse("eSIM mundial 7 dias", List.of(), null).region()).isEqualTo("Global");
        assertThat(parser.parse("eSIM internacional 7 dias", List.of(), null).region()).isEqualTo("Global");

        assertThat(parser.parse("Japão ou Coreia eSIM 7 dias", List.of(), null).details())
                .contains(ProductAdvisor.Detail.ALTERNATIVES);
        assertThat(parser.parse("eSIM dùng ở Mỹ và Canada 7 ngày", List.of(), null).details())
                .doesNotContain(ProductAdvisor.Detail.ALTERNATIVES);
        assertThat(PortugueseSalesInput.alternatives("Japão ou Coreia", "japao ou coreia")).isTrue();
        assertThat(PortugueseSalesInput.alternatives("eSIM dùng ở Mỹ và Nhật", "esim dung o my va nhat")).isFalse();
    }

    @Test
    void parsesPortugueseDataUnitsUnlimitedRequirementsAndRoutesSupportOutOfSales() {
        var fiveGigas = ProductDataRequirement.parse("5 gigas");
        assertThat(fiveGigas.requirement()).isNotNull();
        assertThat(fiveGigas.requirement().minimumMb()).isEqualByComparingTo("5120");
        assertThat(fiveGigas.requirement().period()).isEqualTo(ProductFacts.DataAllowance.Period.TOTAL);

        var dailyGigas = ProductDataRequirement.parse("1,5 gigas por dia");
        assertThat(dailyGigas.requirement()).isNotNull();
        assertThat(dailyGigas.requirement().minimumMb()).isEqualByComparingTo("1536");
        assertThat(dailyGigas.requirement().period()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);

        var dailyAoDia = ProductDataRequirement.parse("2 gigas ao dia");
        assertThat(dailyAoDia.requirement()).isNotNull();
        assertThat(dailyAoDia.requirement().minimumMb()).isEqualByComparingTo("2048");
        assertThat(dailyAoDia.requirement().period()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);

        var fiveHundredMegas = ProductDataRequirement.parse("500 megas");
        assertThat(fiveHundredMegas.requirement()).isNotNull();
        assertThat(fiveHundredMegas.requirement().minimumMb()).isEqualByComparingTo("500");

        for (String unlimited : List.of("ilimitado", "dados ilimitados", "internet ilimitada", "sem limite", "sem limite de dados")) {
            var parsed = ProductDataRequirement.parse(unlimited);
            assertThat(parsed.requirement()).as(unlimited).isNotNull();
            assertThat(parsed.requirement().unlimited()).as(unlimited).isTrue();
        }
        assertThat(ProductDataRequirement.parse("sem limite de orçamento").mentioned()).isFalse();
        assertThat(ProductDataRequirement.parse("sem limite de preço").mentioned()).isFalse();
        assertThat(ProductDataRequirement.parse("orçamento ilimitado").mentioned()).isFalse();

        var reqs = ProductSalesRequirements.update(ProductSalesRequirements.empty(), "2 pessoas, 5G, carregamento", true);
        assertThat(reqs.quantity()).isEqualTo(2);
        assertThat(reqs.networks()).containsExactly("5G");
        assertThat(reqs.topUpRequired()).isTrue();

        assertThat(ProductSalesFlow.browse("Ver todos os planos")).isTrue();
        assertThat(ProductSalesFlow.next("página seguinte")).isTrue();
        assertThat(ProductSalesFlow.quantityChange("alterar para 10 dias")).isTrue();

        var range = ProductTravelDates.parse("de 10 de maio de 2026 a 17 de maio de 2026");
        assertThat(range.invalid()).isFalse();
        assertThat(range.range()).isNotNull();
        assertThat(range.range().start()).isEqualTo(java.time.LocalDate.of(2026, 5, 10));
        assertThat(range.range().end()).isEqualTo(java.time.LocalDate.of(2026, 5, 17));
        assertThat(range.range().elapsedDays()).isEqualTo(7);

        var marcoDate = ProductTravelDates.parse("Partida 15 de março de 2026");
        assertThat(marcoDate.invalid()).isFalse();
        assertThat(marcoDate.single()).isEqualTo(java.time.LocalDate.of(2026, 3, 15));
        assertThat(marcoDate.endpoint()).isEqualTo(ProductTravelDates.Endpoint.DEPARTURE);

        var depSingle = ProductTravelDates.parse("Partida em 2026-05-10");
        assertThat(depSingle.single()).isEqualTo(java.time.LocalDate.of(2026, 5, 10));
        assertThat(depSingle.endpoint()).isEqualTo(ProductTravelDates.Endpoint.DEPARTURE);
        var retSingle = ProductTravelDates.parse("Regresso em 2026-05-17");
        assertThat(retSingle.single()).isEqualTo(java.time.LocalDate.of(2026, 5, 17));
        assertThat(retSingle.endpoint()).isEqualTo(ProductTravelDates.Endpoint.RETURN);

        assertThat(ProductTravelDates.parse("amanhã").invalid()).isTrue();
        assertThat(ProductTravelDates.parse("próxima semana").invalid()).isTrue();
        assertThat(ProductTravelDates.parse("15 de maio").invalid()).isTrue();
        assertThat(ProductTravelDates.parse("maio").mentioned()).isTrue();
        assertThat(ProductTravelDates.parse("Marco").mentioned()).isFalse();

        for (String support : List.of(
                "Como posso instalar o meu eSIM no iPhone?",
                "Não funciona o roaming de dados e estou sem sinal",
                "O meu telemóvel é compatível com eSIM?")) {
            assertThat(parser.parse(support, List.of(), null).intent()).as(support).isFalse();
        }
        assertThat(parser.parse("Pagar o meu pedido", List.of(), null).details())
                .contains(ProductAdvisor.Detail.TRANSACTION);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Quero o primeiro|1|NONE",
            "Escolho a primeira opção|1|NONE",
            "Fico com o segundo pacote|2|NONE",
            "Levo a segunda|2|NONE",
            "Quero o terceiro plano|3|NONE",
            "Quero o quarto|4|NONE",
            "A quinta opção, por favor|5|NONE",
            "O sexto pacote, por favor|6|NONE",
            "Quero a opção 2|2|NONE",
            "Escolho opcao 3|3|NONE",
            "Levo o plano 1|1|NONE",
            "Fico com o pacote 2|2|NONE",
            "Quero o mais barato|0|CHEAPEST",
            "Escolho o mais económico|0|CHEAPEST",
            "Quero o mais caro|0|HIGHEST_PRICE",
            "Quero o com mais dados|0|HIGHEST_DATA"
    })
    void recognizesPortugueseOrderSelectionOrdinalsAndPreferences(
            String text, int expectedOrdinal, ProductSelection.Preference expectedPref) {
        assertThat(ProductSelection.ordinal("O quarto")).isEqualTo(4);
        assertThat(ProductSelection.ordinal("A quinta opção")).isEqualTo(5);
        assertThat(ProductSelection.ordinal("O sexto pacote")).isEqualTo(6);
        assertThat(ProductSelection.isOrderSelection(text)).as(text).isTrue();
        if (expectedOrdinal > 0) {
            assertThat(ProductSelection.ordinal(text)).isEqualTo(expectedOrdinal);
        }
        assertThat(ProductSelection.preference(text)).isEqualTo(expectedPref);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Qual é o mais barato?",
            "Quanto custa o primeiro pacote?",
            "Posso pedir o primeiro pacote?",
            "Não quero o primeiro pacote.",
            "Não compro este plano.",
            "Quero o primeiro ou o segundo.",
            "Quero o primeiro e o segundo.",
            "Compara as duas primeiras opções.",
            "Quero uma eSIM para o primeiro dia de viagem."
    })
    void rejectsPortugueseQuestionsRefusalsAndPluralOrAmbiguousChoices(String text) {
        assertThat(ProductSelection.isOrderSelection(text)).as(text).isFalse();
    }

    @Test
    void localizesLabelsSandboxNoticeAndDeterministicRepliesForPtPt() {
        assertThat(ProductLabels.locale("pt")).isEqualTo(Locale.forLanguageTag("pt-PT"));
        assertThat(ProductLabels.locale("pt-PT")).isEqualTo(Locale.forLanguageTag("pt-PT"));
        assertThat(ProductLabels.locale("pt-BR")).isEqualTo(Locale.forLanguageTag("pt-PT"));

        var pt = new ReplyLanguagePolicy.State("pt-PT", true);
        String notice = ProductCatalogToolAgent.sandboxNotice(pt);
        assertThat(notice).contains("SANDBOX");
        assertThat(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("pt", false))).isEqualTo(notice);
        assertThat(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("pt-BR", false))).isEqualTo(notice);
        assertThat(OutputLanguageAssessment.assess(notice, pt, List.of("SANDBOX")))
                .isEqualTo(OutputLanguageAssessment.Result.MATCH);

        ProductFacts jpFact = new ProductFacts(
                "JP-PT-7D",
                "Japan 5GB 7D",
                Set.of("JP"),
                7,
                new ProductFacts.DataAllowance(BigDecimal.valueOf(5120), "MB", ProductFacts.DataAllowance.Period.TOTAL, false),
                new BigDecimal("12.50"),
                "EUR",
                new ProductFacts.Provenance("https://sandbox.example/api", "SANDBOX", "snap-1", Instant.now()),
                new ProductFacts.Conditions(Set.of("4G", "5G"), false)
        );
        assertThat(ProductLabels.name(jpFact, "pt-PT")).isEqualTo("Japão · 5 GB no total · 7 dias");
        assertThat(ProductLabels.data(jpFact.data(), "pt-PT")).isEqualTo("5 GB no total");

        var listGrounding = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.MATCHES,
                List.of(jpFact), Set.of(), new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null), null);
        String listReply = listGrounding.deterministicReply(pt).orElseThrow();
        assertThat(listReply).contains("Planos do catálogo sincronizado", "12,5 EUR", "SANDBOX", "4G/5G");
        assertThat(ProductSelection.displayedSkus(listReply)).containsExactly("JP-PT-7D");

        var orderGrounding = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.MATCHES,
                List.of(jpFact), Set.of(ProductAdvisor.Detail.ORDER_SELECTION),
                new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null), null);
        String orderReply = orderGrounding.deterministicReply(pt).orElseThrow();
        assertThat(orderReply).contains("Selecionou o seguinte plano eSIM do catálogo sincronizado:",
                "O código SKU do pacote selecionado é JP-PT-7D");
        assertThat(ProductSelection.displayedSkus(orderReply)).containsExactly("JP-PT-7D");
        assertThat(OutputLanguageAssessment.assess(
                ProductLabels.label("pt-PT", "reply.orderSelected") + " "
                        + ProductLabels.label("pt-PT", "reply.orderNextStep").replace("{0}", "JP-PT-7D"),
                pt, List.of("JP-PT-7D"))).isEqualTo(OutputLanguageAssessment.Result.MATCH);
    }

    @Test
    void labelsPtHasUtf8NoBomExactKeyAndPlaceholderParityWithFrenchAndPassesPortugueseAssessment() throws Exception {
        String targetPath = "/com/blueai/product/labels_pt.properties";
        try (InputStream stream = getClass().getResourceAsStream(targetPath)) {
            assertThat(stream).as(targetPath).isNotNull();
            byte[] bytes = stream.readAllBytes();
            assertThat(bytes.length).isGreaterThan(0);
            assertThat(bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF)
                    .as("No UTF-8 BOM in %s", targetPath).isFalse();
        }

        Properties fr = loadProps("/com/blueai/product/labels_fr.properties");
        Properties pt = loadProps(targetPath);
        assertThat(pt.keySet()).containsExactlyInAnyOrderElementsOf(fr.keySet()).hasSize(63);

        var ptState = new ReplyLanguagePolicy.State("pt-PT", true);
        for (String key : fr.stringPropertyNames()) {
            String frVal = fr.getProperty(key);
            String ptVal = pt.getProperty(key);
            assertThat(ptVal).as("Non-blank %s", key).isNotBlank();
            assertThat(placeholders(ptVal)).as("Placeholders for %s", key)
                    .containsExactlyInAnyOrderElementsOf(placeholders(frVal));
            if (frVal.startsWith(" ")) {
                assertThat(ptVal).as("Leading space preserved for %s", key).startsWith(" ");
            }
            if (frVal.endsWith(" ")) {
                assertThat(ptVal).as("Trailing space preserved for %s", key).endsWith(" ");
            }
            String sample = ptVal
                    .replace("{0}", "Japão")
                    .replace("{1}", "7")
                    .replace("{2}", "10")
                    .replace("{3}", "11");
            assertThat(OutputLanguageAssessment.assess(sample, ptState, List.of("Japão", "SANDBOX")))
                    .as("Portuguese assessment for %s=%s", key, sample)
                    .isNotEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        }
    }

    private static Properties loadProps(String path) throws Exception {
        Properties props = new Properties();
        try (InputStream stream = PortugueseSalesInputTest.class.getResourceAsStream(path)) {
            assertThat(stream).as(path).isNotNull();
            props.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        return props;
    }

    private static Set<String> placeholders(String text) {
        Set<String> found = new LinkedHashSet<>();
        Matcher matcher = PLACEHOLDER.matcher(text == null ? "" : text);
        while (matcher.find()) {
            found.add(matcher.group());
        }
        return found;
    }
}
