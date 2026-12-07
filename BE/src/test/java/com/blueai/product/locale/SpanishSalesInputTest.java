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
class SpanishSalesInputTest {
    private static final String FLAG = "blueai.chat.spanish-enabled";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\d+}");
    private String previous;
    private final ProductQueryParser parser = new ProductQueryParser();

    @BeforeEach
    void enableSpanish() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @Test
    void parsesSpanishSmallNumbersAndDurations() {
        assertThat(SpanishSalesInput.number("cero")).isEqualTo(0);
        assertThat(SpanishSalesInput.number("un")).isEqualTo(1);
        assertThat(SpanishSalesInput.number("uno")).isEqualTo(1);
        assertThat(SpanishSalesInput.number("una")).isEqualTo(1);
        assertThat(SpanishSalesInput.number("dieciséis")).isEqualTo(16);
        assertThat(SpanishSalesInput.number("veintiún")).isEqualTo(21);
        assertThat(SpanishSalesInput.number("veintiuno")).isEqualTo(21);
        assertThat(SpanishSalesInput.number("treinta y un")).isEqualTo(31);
        assertThat(SpanishSalesInput.number("treinta y uno")).isEqualTo(31);
        assertThat(SpanishSalesInput.number("cuarenta")).isNull();

        assertThat(SpanishSalesInput.durations("un día")).isEqualTo("1 day");
        assertThat(SpanishSalesInput.durations("7 días")).isEqualTo("7 days");
        assertThat(SpanishSalesInput.durations("una semana")).isEqualTo("1 week");
        assertThat(SpanishSalesInput.durations("dos semanas")).isEqualTo("2 weeks");
        assertThat(SpanishSalesInput.durations("un mes")).isEqualTo("1 month");
        assertThat(SpanishSalesInput.durations("2 meses")).isEqualTo("2 months");
        assertThat(SpanishSalesInput.durations("veintiún días")).isEqualTo("21 days");
        assertThat(SpanishSalesInput.durations("treinta y un días")).isEqualTo("31 days");
        assertThat(SpanishSalesInput.durations("dos o tres días")).isEqualTo("2 or 3 days");
        assertThat(SpanishSalesInput.durations("3 ó 5 días")).isEqualTo("3 or 5 days");
        assertThat(SpanishSalesInput.durations("dos días y medio")).isEqualTo("2 days and a half");
        assertThat(SpanishSalesInput.durations("una semana y media")).isEqualTo("1 week and a half");
        assertThat(SpanishSalesInput.durations("medio día")).isEqualTo("half a day");

        var sevenDays = parser.parse("Necesito una eSIM para Japón siete días", List.of(), null);
        assertThat(sevenDays.intent()).isTrue();
        assertThat(sevenDays.countries()).containsExactly("JP");
        assertThat(sevenDays.days()).isEqualTo(7);

        var twoWeeks = parser.parse("Quiero una eSIM para Corea dos semanas", List.of(), null);
        assertThat(twoWeeks.countries()).containsExactly("KR");
        assertThat(twoWeeks.days()).isEqualTo(14);

        var month = parser.parse("Busco una eSIM para Japón 1 mes", List.of(), null);
        assertThat(month.details()).contains(ProductAdvisor.Detail.CALENDAR_MONTH);

        var ambiguous = parser.parse("Busco una eSIM para Japón dos o tres días", List.of(), null);
        assertThat(ambiguous.details()).contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS);

        var halfWeek = parser.parse("Busco una eSIM para Japón una semana y media", List.of(), null);
        assertThat(halfWeek.details()).contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS);

        assertThat(ProductSalesFlow.bareDays("sí, 7")).isEqualTo(7);
        assertThat(ProductSalesFlow.bareDays("veintiuno")).isEqualTo(21);
        assertThat(ProductSalesFlow.unclearDays("7 o 10")).isTrue();
        assertThat(ProductSalesFlow.unclearDays("no estoy seguro")).isTrue();
    }

    @Test
    void normalizesSpanishGroupedMoneyAndCurrenciesWithoutFxConversion() {
        assertThat(SpanishSalesInput.money("1.000 €")).isEqualTo("1000 eur");
        assertThat(SpanishSalesInput.money("500.000 vnd")).isEqualTo("500000 vnd");
        assertThat(SpanishSalesInput.money("1.234,50 €")).isEqualTo("1234.50 eur");
        assertThat(SpanishSalesInput.money("20 euros")).isEqualTo("20 eur");
        assertThat(SpanishSalesInput.money("15 dólares")).isEqualTo("15 usd");
        assertThat(SpanishSalesInput.money("15 dolares")).isEqualTo("15 usd");
        assertThat(SpanishSalesInput.money("500 mxn")).isEqualTo("500 mxn");
        assertThat(SpanishSalesInput.money("500 pesos mexicanos")).isEqualTo("500 mxn");

        var eurGrouped = parser.parse("eSIM para Japón 7 días, presupuesto 1.000 €", List.of(), null);
        assertThat(eurGrouped.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("1000"), "EUR"));

        var vndGrouped = parser.parse("eSIM para Japón 7 días, menos de 500.000 vnd", List.of(), null);
        assertThat(vndGrouped.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("500000"), "VND"));

        var eurosMax = parser.parse("eSIM para Japón 7 días, como máximo 20 euros", List.of(), null);
        assertThat(eurosMax.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("20"), "EUR"));

        var usdUpTo = parser.parse("eSIM para Japón 7 días, hasta 15 dólares", List.of(), null);
        assertThat(usdUpTo.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("15"), "USD"));

        var noMoreThanMxn = parser.parse("eSIM para México 7 días, no más de 500 mxn", List.of(), null);
        assertThat(noMoreThanMxn.countries()).containsExactly("MX");
        assertThat(noMoreThanMxn.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("500"), "MXN"));

        var deferred = new ProductBudgetInput.State();
        deferred.apply("presupuesto 200.000");
        assertThat(deferred.amount).isEqualByComparingTo("200000");
        assertThat(deferred.pending).isTrue();
        deferred.apply("en vnd por favor");
        assertThat(deferred.value()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("200000"), "VND"));

        var nonMoney = parser.parse("eSIM para Japón 7 días, presupuesto 15 euros, 2 personas", List.of(), null);
        assertThat(nonMoney.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("15"), "EUR"));
        assertThat(nonMoney.details()).contains(ProductAdvisor.Detail.BUDGET_SCOPE);
    }

    @Test
    void masksSpanishLanguageMentionsWithoutBreakingSpainDestination() {
        assertThat(ProductCountryMatcher.countryCodes("Responde en español")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Quiero hablar español, idioma español, en castellano")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Trả lời bằng tiếng Tây Ban Nha nhé")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Responde en español, quiero una eSIM para Japón"))
                .containsExactly("JP");
        assertThat(ProductCountryMatcher.countryCodes("Quiero hablar español y necesito una eSIM para España"))
                .containsExactly("ES");
        assertThat(ProductCountryMatcher.countryCodes("Quiero hablar español y necesito una eSIM para Portugal"))
                .containsExactly("PT");
        assertThat(ProductCountryMatcher.countryCodes("Quiero hablar español y necesito una eSIM para Brasil"))
                .containsExactly("BR");
        assertThat(ProductCountryMatcher.countryCodes("eSIM para España 7 días")).containsExactly("ES");
        assertThat(ProductCountryMatcher.countryCodes("Voy a España")).containsExactly("ES");

        assertThat(parser.parse("Responde en español.", List.of(), null).intent()).isFalse();
        assertThat(parser.parse("En castellano por favor.", List.of(), null).intent()).isFalse();

        assertThat(ProductCountryMatcher.countryCodes(
                "España, Estados Unidos, EE. UU., EEUU, Japón, Corea, Corea del Sur, Tailandia, Alemania, Francia, Reino Unido, Italia, Suiza, Países Bajos, Holanda, Nueva Zelanda, Taiwán, Singapur, Malasia, Filipinas, Camboya, Laos, Indonesia, Australia, Canadá, China, Vietnam, Hong Kong, Brasil, Portugal, India, Turquía, Grecia, México"))
                .containsExactlyInAnyOrder(
                        "ES", "US", "JP", "KR", "TH", "DE", "FR", "GB", "IT", "CH",
                        "NL", "NZ", "TW", "SG", "MY", "PH", "KH", "LA", "ID", "AU",
                        "CA", "CN", "VN", "HK", "BR", "PT", "IN", "TR", "GR", "MX");

        assertThat(ProductCountryMatcher.countryInput("no Japón, sino Corea", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("en lugar de Japón, Corea", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("en vez de Japón, Corea", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("sin Japón, solo Corea", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("todos excepto Japón", true, false).excluded())
                .containsExactly("JP");
        assertThat(ProductCountryMatcher.countryInput("No, Japón", true, false).included())
                .containsExactly("JP");
        assertThat(ProductCountryMatcher.countryInput("no solo Japón sino también Corea", true, false).included())
                .containsExactlyInAnyOrder("JP", "KR");

        assertThat(parser.parse("eSIM Europa 7 días", List.of(), null).region()).isEqualTo("Europe");
        assertThat(parser.parse("eSIM Asia 7 días", List.of(), null).region()).isEqualTo("Asia");
        assertThat(parser.parse("eSIM global 7 días", List.of(), null).region()).isEqualTo("Global");
        assertThat(parser.parse("eSIM mundial 7 días", List.of(), null).region()).isEqualTo("Global");
        assertThat(parser.parse("eSIM internacional 7 días", List.of(), null).region()).isEqualTo("Global");

        assertThat(parser.parse("Japón o Corea eSIM 7 días", List.of(), null).details())
                .contains(ProductAdvisor.Detail.ALTERNATIVES);
        assertThat(parser.parse("eSIM dùng ở Mỹ và Canada 7 ngày", List.of(), null).details())
                .doesNotContain(ProductAdvisor.Detail.ALTERNATIVES);
    }

    @Test
    void parsesSpanishDataUnitsUnlimitedRequirementsAndRoutesSupportOutOfSales() {
        var fiveGigas = ProductDataRequirement.parse("5 gigas");
        assertThat(fiveGigas.requirement()).isNotNull();
        assertThat(fiveGigas.requirement().minimumMb()).isEqualByComparingTo("5120");
        assertThat(fiveGigas.requirement().period()).isEqualTo(ProductFacts.DataAllowance.Period.TOTAL);

        var dailyGigas = ProductDataRequirement.parse("1,5 gigas al día");
        assertThat(dailyGigas.requirement()).isNotNull();
        assertThat(dailyGigas.requirement().minimumMb()).isEqualByComparingTo("1536");
        assertThat(dailyGigas.requirement().period()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);

        var fiveHundredMegas = ProductDataRequirement.parse("500 megas");
        assertThat(fiveHundredMegas.requirement()).isNotNull();
        assertThat(fiveHundredMegas.requirement().minimumMb()).isEqualByComparingTo("500");

        for (String unlimited : List.of("ilimitado", "datos ilimitados", "sin límite", "sin límite de datos")) {
            var parsed = ProductDataRequirement.parse(unlimited);
            assertThat(parsed.requirement()).as(unlimited).isNotNull();
            assertThat(parsed.requirement().unlimited()).as(unlimited).isTrue();
        }
        assertThat(ProductDataRequirement.parse("sin límite de presupuesto").mentioned()).isFalse();
        assertThat(ProductDataRequirement.parse("presupuesto ilimitado").mentioned()).isFalse();

        var reqs = ProductSalesRequirements.update(ProductSalesRequirements.empty(), "2 personas, 5G, recargable", true);
        assertThat(reqs.quantity()).isEqualTo(2);
        assertThat(reqs.networks()).containsExactly("5G");
        assertThat(reqs.topUpRequired()).isTrue();

        assertThat(ProductSalesFlow.browse("Ver todos los planes")).isTrue();
        assertThat(ProductSalesFlow.next("página siguiente")).isTrue();
        assertThat(ProductSalesFlow.quantityChange("cambiar a 10 días")).isTrue();

        var range = ProductTravelDates.parse("del 10 de mayo de 2026 al 17 de mayo de 2026");
        assertThat(range.invalid()).isFalse();
        assertThat(range.range()).isNotNull();
        assertThat(range.range().start()).isEqualTo(java.time.LocalDate.of(2026, 5, 10));
        assertThat(range.range().end()).isEqualTo(java.time.LocalDate.of(2026, 5, 17));
        assertThat(range.range().elapsedDays()).isEqualTo(7);

        var depSingle = ProductTravelDates.parse("Salida el 2026-05-10");
        assertThat(depSingle.single()).isEqualTo(java.time.LocalDate.of(2026, 5, 10));
        assertThat(depSingle.endpoint()).isEqualTo(ProductTravelDates.Endpoint.DEPARTURE);
        var retSingle = ProductTravelDates.parse("Regreso el 2026-05-17");
        assertThat(retSingle.single()).isEqualTo(java.time.LocalDate.of(2026, 5, 17));
        assertThat(retSingle.endpoint()).isEqualTo(ProductTravelDates.Endpoint.RETURN);

        assertThat(ProductTravelDates.parse("mañana").invalid()).isTrue();
        assertThat(ProductTravelDates.parse("próxima semana").invalid()).isTrue();
        assertThat(ProductTravelDates.parse("15 de mayo").invalid()).isTrue();
        assertThat(ProductTravelDates.parse("mayo").mentioned()).isTrue();

        for (String support : List.of(
                "¿Cómo puedo instalar mi eSIM en iPhone?",
                "No funciona la itinerancia de datos y estoy sin señal",
                "¿Mi teléfono es compatible con eSIM?")) {
            assertThat(parser.parse(support, List.of(), null).intent()).as(support).isFalse();
        }
        assertThat(parser.parse("Pagar mi pedido", List.of(), null).details())
                .contains(ProductAdvisor.Detail.TRANSACTION);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Quiero el primero|1|NONE",
            "Elijo la primera opción|1|NONE",
            "Me quedo con el segundo paquete|2|NONE",
            "Tomo la segunda|2|NONE",
            "Quiero el tercer plan|3|NONE",
            "Quiero el cuarto|4|NONE",
            "La quinta opción, por favor|5|NONE",
            "El sexto paquete, por favor|6|NONE",
            "Quiero la opción 2|2|NONE",
            "Elijo opcion 3|3|NONE",
            "Tomo el plan 1|1|NONE",
            "Me quedo con el paquete 2|2|NONE",
            "Quiero el más barato|0|CHEAPEST",
            "Elijo el mas barato|0|CHEAPEST",
            "Me llevo el más económico|0|CHEAPEST",
            "Quiero el más caro|0|HIGHEST_PRICE",
            "Elijo el mas caro|0|HIGHEST_PRICE",
            "Quiero el de más datos|0|HIGHEST_DATA"
    })
    void recognizesSpanishOrderSelectionOrdinalsAndPreferences(
            String text, int expectedOrdinal, ProductSelection.Preference expectedPref) {
        assertThat(ProductSelection.ordinal("El cuarto")).isEqualTo(4);
        assertThat(ProductSelection.ordinal("La quinta opción")).isEqualTo(5);
        assertThat(ProductSelection.ordinal("El sexto paquete")).isEqualTo(6);
        assertThat(ProductSelection.isOrderSelection(text)).as(text).isTrue();
        if (expectedOrdinal > 0) {
            assertThat(ProductSelection.ordinal(text)).isEqualTo(expectedOrdinal);
        }
        assertThat(ProductSelection.preference(text)).isEqualTo(expectedPref);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "¿Cuál es el más barato?",
            "¿Cuánto cuesta el primer paquete?",
            "¿Puedo pedir el primer paquete?",
            "No quiero el primer paquete.",
            "No compro este plan.",
            "Quiero el primero o el segundo.",
            "Quiero el primero y el segundo.",
            "Compara las dos primeras opciones.",
            "Quiero una eSIM para el primer día de viaje."
    })
    void rejectsSpanishQuestionsRefusalsAndPluralOrAmbiguousChoices(String text) {
        assertThat(ProductSelection.isOrderSelection(text)).as(text).isFalse();
    }

    @Test
    void localizesLabelsSandboxNoticeAndDeterministicRepliesForEsEs() {
        assertThat(ProductLabels.locale("es")).isEqualTo(Locale.forLanguageTag("es-ES"));
        assertThat(ProductLabels.locale("es-ES")).isEqualTo(Locale.forLanguageTag("es-ES"));
        assertThat(ProductLabels.locale("es-419")).isEqualTo(Locale.forLanguageTag("es-ES"));

        var es = new ReplyLanguagePolicy.State("es-ES", true);
        String notice = ProductCatalogToolAgent.sandboxNotice(es);
        assertThat(notice).contains("SANDBOX");
        assertThat(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("es", false))).isEqualTo(notice);
        assertThat(OutputLanguageAssessment.assess(notice, es, List.of("SANDBOX")))
                .isEqualTo(OutputLanguageAssessment.Result.MATCH);

        ProductFacts jpFact = new ProductFacts(
                "JP-ES-7D",
                "Japan 5GB 7D",
                Set.of("JP"),
                7,
                new ProductFacts.DataAllowance(BigDecimal.valueOf(5120), "MB", ProductFacts.DataAllowance.Period.TOTAL, false),
                new BigDecimal("12.50"),
                "EUR",
                new ProductFacts.Provenance("https://sandbox.example/api", "SANDBOX", "snap-1", Instant.now()),
                new ProductFacts.Conditions(Set.of("4G", "5G"), false)
        );
        assertThat(ProductLabels.name(jpFact, "es-ES")).isEqualTo("Japón · 5 GB en total · 7 días");
        assertThat(ProductLabels.data(jpFact.data(), "es-ES")).isEqualTo("5 GB en total");

        var listGrounding = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.MATCHES,
                List.of(jpFact), Set.of(), new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null), null);
        String listReply = listGrounding.deterministicReply(es).orElseThrow();
        assertThat(listReply).contains("Planes del catálogo sincronizado", "12,5 EUR", "SANDBOX", "4G/5G");
        assertThat(ProductSelection.displayedSkus(listReply)).containsExactly("JP-ES-7D");

        var orderGrounding = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.MATCHES,
                List.of(jpFact), Set.of(ProductAdvisor.Detail.ORDER_SELECTION),
                new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null), null);
        String orderReply = orderGrounding.deterministicReply(es).orElseThrow();
        assertThat(orderReply).contains("Ha seleccionado el siguiente plan eSIM del catálogo sincronizado:",
                "El código del paquete seleccionado es JP-ES-7D");
        assertThat(ProductSelection.displayedSkus(orderReply)).containsExactly("JP-ES-7D");
        assertThat(OutputLanguageAssessment.assess(
                ProductLabels.label("es-ES", "reply.orderSelected") + " "
                        + ProductLabels.label("es-ES", "reply.orderNextStep").replace("{0}", "JP-ES-7D"),
                es, List.of("JP-ES-7D"))).isEqualTo(OutputLanguageAssessment.Result.MATCH);
    }

    @Test
    void labelsEsHasUtf8NoBomExactKeyAndPlaceholderParityWithFrenchAndPassesSpanishAssessment() throws Exception {
        String targetPath = "/com/blueai/product/labels_es.properties";
        try (InputStream stream = getClass().getResourceAsStream(targetPath)) {
            assertThat(stream).as(targetPath).isNotNull();
            byte[] bytes = stream.readAllBytes();
            assertThat(bytes.length).isGreaterThan(0);
            assertThat(bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF)
                    .as("No UTF-8 BOM in %s", targetPath).isFalse();
        }

        Properties fr = loadProps("/com/blueai/product/labels_fr.properties");
        Properties es = loadProps(targetPath);
        assertThat(es.keySet()).containsExactlyInAnyOrderElementsOf(fr.keySet()).hasSize(63);

        var esState = new ReplyLanguagePolicy.State("es-ES", true);
        for (String key : fr.stringPropertyNames()) {
            String frVal = fr.getProperty(key);
            String esVal = es.getProperty(key);
            assertThat(esVal).as("Non-blank %s", key).isNotBlank();
            assertThat(placeholders(esVal)).as("Placeholders for %s", key)
                    .containsExactlyInAnyOrderElementsOf(placeholders(frVal));
            if (frVal.startsWith(" ")) {
                assertThat(esVal).as("Leading space preserved for %s", key).startsWith(" ");
            }
            if (frVal.endsWith(" ")) {
                assertThat(esVal).as("Trailing space preserved for %s", key).endsWith(" ");
            }
            String sample = esVal
                    .replace("{0}", "Japón")
                    .replace("{1}", "7")
                    .replace("{2}", "10")
                    .replace("{3}", "11");
            assertThat(OutputLanguageAssessment.assess(sample, esState, List.of("Japón", "SANDBOX")))
                    .as("Spanish assessment for %s=%s", key, sample)
                    .isNotEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        }
    }

    private static Properties loadProps(String path) throws Exception {
        Properties props = new Properties();
        try (InputStream stream = SpanishSalesInputTest.class.getResourceAsStream(path)) {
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
