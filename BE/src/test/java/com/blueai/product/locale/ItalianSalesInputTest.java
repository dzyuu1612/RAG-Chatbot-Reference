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
class ItalianSalesInputTest {
    private static final String FLAG = "blueai.chat.italian-enabled";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\d+}");
    private String previous;
    private final ProductQueryParser parser = new ProductQueryParser();

    @BeforeEach
    void enableItalian() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @Test
    void parsesItalianNumbersAndDurations() {
        assertThat(ItalianSalesInput.number("zero")).isEqualTo(0);
        assertThat(ItalianSalesInput.number("un")).isEqualTo(1);
        assertThat(ItalianSalesInput.number("uno")).isEqualTo(1);
        assertThat(ItalianSalesInput.number("una")).isEqualTo(1);
        assertThat(ItalianSalesInput.number("due")).isEqualTo(2);
        assertThat(ItalianSalesInput.number("tre")).isEqualTo(3);
        assertThat(ItalianSalesInput.number("cinque")).isEqualTo(5);
        assertThat(ItalianSalesInput.number("dodici")).isEqualTo(12);
        assertThat(ItalianSalesInput.number("diciannove")).isEqualTo(19);
        assertThat(ItalianSalesInput.number("venti")).isEqualTo(20);
        assertThat(ItalianSalesInput.number("ventuno")).isEqualTo(21);
        assertThat(ItalianSalesInput.number("ventitré")).isEqualTo(23);
        assertThat(ItalianSalesInput.number("ventitre")).isEqualTo(23);
        assertThat(ItalianSalesInput.number("ventotto")).isEqualTo(28);
        assertThat(ItalianSalesInput.number("trenta")).isEqualTo(30);
        assertThat(ItalianSalesInput.number("trentuno")).isEqualTo(31);
        assertThat(ItalianSalesInput.number("quaranta")).isNull();

        assertThat(ItalianSalesInput.durations("un giorno")).isEqualTo("1 day");
        assertThat(ItalianSalesInput.durations("7 giorni")).isEqualTo("7 days");
        assertThat(ItalianSalesInput.durations("una settimana")).isEqualTo("1 week");
        assertThat(ItalianSalesInput.durations("due settimane")).isEqualTo("2 weeks");
        assertThat(ItalianSalesInput.durations("un mese")).isEqualTo("1 month");
        assertThat(ItalianSalesInput.durations("2 mesi")).isEqualTo("2 months");
        assertThat(ItalianSalesInput.durations("ventuno giorni")).isEqualTo("21 days");
        assertThat(ItalianSalesInput.durations("ventotto giorni")).isEqualTo("28 days");
        assertThat(ItalianSalesInput.durations("trentuno giorni")).isEqualTo("31 days");
        assertThat(ItalianSalesInput.durations("due o tre giorni")).isEqualTo("2 or 3 days");
        assertThat(ItalianSalesInput.durations("3 oppure 5 giorni")).isEqualTo("3 or 5 days");
        assertThat(ItalianSalesInput.durations("3 a 5 giorni")).isEqualTo("3 to 5 days");
        assertThat(ItalianSalesInput.durations("3 fino a 5 giorni")).isEqualTo("3 to 5 days");
        assertThat(ItalianSalesInput.durations("7 giorni o 10 giorni")).isEqualTo("7 or 10 days");
        assertThat(ItalianSalesInput.durations("7 giorni oppure 10 giorni")).isEqualTo("7 or 10 days");
        assertThat(ItalianSalesInput.durations("una settimana e mezza")).isEqualTo("1 week and a half");
        assertThat(ItalianSalesInput.durations("un mese e mezzo")).isEqualTo("1 month and a half");
        assertThat(ItalianSalesInput.durations("2 giorni e mezzo")).isEqualTo("2 days and a half");
        assertThat(ItalianSalesInput.durations("mezzo giorno")).isEqualTo("half a day");
        assertThat(ItalianSalesInput.durations("mezza giornata")).isEqualTo("half a day");
        assertThat(ItalianSalesInput.durations("mezza settimana")).isEqualTo("half a week");
        assertThat(ItalianSalesInput.durations("mezzo mese")).isEqualTo("half a month");

        var sevenDays = parser.parse("Mi serve una eSIM per il Giappone sette giorni", List.of(), null);
        assertThat(sevenDays.intent()).isTrue();
        assertThat(sevenDays.countries()).containsExactly("JP");
        assertThat(sevenDays.days()).isEqualTo(7);

        var twoWeeks = parser.parse("Vorrei una eSIM per la Corea del Sud due settimane", List.of(), null);
        assertThat(twoWeeks.countries()).containsExactly("KR");
        assertThat(twoWeeks.days()).isEqualTo(14);

        var month = parser.parse("Cerco una eSIM per il Giappone 1 mese", List.of(), null);
        assertThat(month.details()).contains(ProductAdvisor.Detail.CALENDAR_MONTH);

        var ambiguous = parser.parse("Cerco una eSIM per il Giappone due o tre giorni", List.of(), null);
        assertThat(ambiguous.details()).contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS);

        var halfWeek = parser.parse("Cerco una eSIM per il Giappone una settimana e mezza", List.of(), null);
        assertThat(halfWeek.details()).contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS);

        assertThat(ProductSalesFlow.bareDays("sì, 7")).isEqualTo(7);
        assertThat(ProductSalesFlow.bareDays("ventuno")).isEqualTo(21);
        assertThat(ProductSalesFlow.unclearDays("7 o 10")).isTrue();
        assertThat(ProductSalesFlow.unclearDays("7 oppure 10")).isTrue();
        assertThat(ProductSalesFlow.unclearDays("non sono ancora sicuro")).isTrue();
    }

    @Test
    void normalizesItalianAndSwissMoneyWithoutFxConversion() {
        assertThat(ItalianSalesInput.money("1.500 EUR")).isEqualTo("1500 eur");
        assertThat(ItalianSalesInput.money("1.500,50 EUR")).isEqualTo("1500.50 eur");
        assertThat(ItalianSalesInput.money("1'500 CHF")).isEqualTo("1500 chf");
        assertThat(ItalianSalesInput.money("1’500.50 CHF")).isEqualTo("1500.50 chf");
        assertThat(ItalianSalesInput.money("1 500 EUR")).isEqualTo("1500 eur");
        assertThat(ItalianSalesInput.money("20 €")).isEqualTo("20 eur");
        assertThat(ItalianSalesInput.money("20 euro")).isEqualTo("20 eur");
        assertThat(ItalianSalesInput.money("50 SFr.")).isEqualTo("50 chf");
        assertThat(ItalianSalesInput.money("50 franchi svizzeri")).isEqualTo("50 chf");
        assertThat(ItalianSalesInput.money("50 franchi")).isEqualTo("50 chf");
        assertThat(ItalianSalesInput.money("1 franco")).isEqualTo("1 chf");
        assertThat(ItalianSalesInput.money("15 dollari")).isEqualTo("15 usd");
        assertThat(ItalianSalesInput.money("15 dollari americani")).isEqualTo("15 usd");
        assertThat(ItalianSalesInput.money("1 dollaro")).isEqualTo("1 usd");
        assertThat(ItalianSalesInput.money("30 sterline")).isEqualTo("30 gbp");
        assertThat(ItalianSalesInput.money("1 sterlina")).isEqualTo("1 gbp");
        assertThat(ItalianSalesInput.money("sterline")).isEqualTo("gbp");
        assertThat(ItalianSalesInput.money("valuta sterline per favore")).isEqualTo("valuta gbp per favore");
        assertThat(ItalianSalesInput.money("una sterlina di caffè")).isEqualTo("una sterlina di caffè");

        var eurGrouped = parser.parse("eSIM per il Giappone 7 giorni, budget 1.500 €", List.of(), null);
        assertThat(eurGrouped.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("1500"), "EUR"));

        var chfGrouped = parser.parse("eSIM per la Svizzera 7 giorni, budget 1'500 CHF", List.of(), null);
        assertThat(chfGrouped.countries()).containsExactly("CH");
        assertThat(chfGrouped.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("1500"), "CHF"));

        var chfDecimal = parser.parse("eSIM per il Giappone 7 giorni, al massimo 1’500.50 SFr.", List.of(), null);
        assertThat(chfDecimal.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("1500.50"), "CHF"));

        var gbpBudget = parser.parse("eSIM per il Regno Unito 7 giorni, non più di 30 sterline", List.of(), null);
        assertThat(gbpBudget.countries()).containsExactly("GB");
        assertThat(gbpBudget.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("30"), "GBP"));

        var deferred = new ProductBudgetInput.State();
        deferred.apply("budget 1.500");
        assertThat(deferred.amount).isEqualByComparingTo("1500");
        assertThat(deferred.pending).isTrue();
        deferred.apply("in CHF per favore");
        assertThat(deferred.value()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("1500"), "CHF"));

        var nonMoney = parser.parse("eSIM per il Giappone 7 giorni, budget 15 euro, 2 persone", List.of(), null);
        assertThat(nonMoney.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("15"), "EUR"));
        assertThat(nonMoney.details()).contains(ProductAdvisor.Detail.BUDGET_SCOPE);
    }

    @Test
    void masksItalianLanguageMentionsWithoutBreakingItalyOrSwitzerland() {
        assertThat(ProductCountryMatcher.countryCodes("Risponda in italiano")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("In italiano per favore")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Italiano")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("lingua italiana")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Sono italiano")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Sono italiana")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Siamo italiani")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Siamo italiane")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Answer in Italian")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("En italien")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("En italiano")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Em italiano")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Auf Italienisch")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Trả lời bằng tiếng Ý nhé")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("In italiano per favore, mi serve una eSIM per il Giappone"))
                .containsExactly("JP");
        assertThat(ProductCountryMatcher.countryCodes("Sono italiano e cerco una eSIM per l'Italia"))
                .containsExactly("IT");
        assertThat(ProductCountryMatcher.countryCodes("Siamo italiane e viaggiamo in Svizzera"))
                .containsExactly("CH");
        assertThat(ProductCountryMatcher.countryCodes("eSIM per la Svizzera 7 giorni"))
                .containsExactly("CH");

        assertThat(parser.parse("Risponda in italiano.", List.of(), null).intent()).isFalse();
        assertThat(parser.parse("Italiano per favore.", List.of(), null).intent()).isFalse();

        assertThat(ProductCountryMatcher.countryCodes(
                "Italia, Giappone, Corea del Sud, Corea, Cina, Tailandia, Thailandia, Singapore, Malesia, Filippine, Cambogia, Nuova Zelanda, Francia, Germania, Spagna, Portogallo, Svizzera, Austria, Regno Unito, Inghilterra, Gran Bretagna, Scozia, Stati Uniti, Paesi Bassi, Olanda, Belgio, Grecia, Turchia, Russia, Polonia, Svezia, Norvegia, Danimarca, Finlandia, Irlanda, Repubblica Ceca, Cechia, Ungheria, Croazia, Egitto, Sudafrica, Emirati Arabi Uniti, Emirati Arabi, Arabia Saudita, Messico, Brasile, Macao"))
                .containsExactlyInAnyOrder(
                        "IT", "JP", "KR", "CN", "TH", "SG", "MY", "PH", "KH", "NZ",
                        "FR", "DE", "ES", "PT", "CH", "AT", "GB", "US", "NL", "BE",
                        "GR", "TR", "RU", "PL", "SE", "NO", "DK", "FI", "IE", "CZ",
                        "HU", "HR", "EG", "ZA", "AE", "SA", "MX", "BR", "MO");

        assertThat(ProductCountryMatcher.countryInput("non Giappone, ma Corea", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("invece di Giappone, Corea", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("al posto di Giappone, Corea", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("senza Giappone, solo Corea", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("tutti tranne Giappone", true, false).excluded())
                .containsExactly("JP");
        assertThat(ProductCountryMatcher.countryInput("tutti eccetto Giappone", true, false).excluded())
                .containsExactly("JP");
        assertThat(ProductCountryMatcher.countryInput("escluso Giappone", true, false).excluded())
                .containsExactly("JP");
        assertThat(ProductCountryMatcher.countryInput("non solo Giappone, ma anche Corea", true, false).included())
                .containsExactlyInAnyOrder("JP", "KR");

        assertThat(parser.parse("eSIM Europa 7 giorni", List.of(), null).region()).isEqualTo("Europe");
        assertThat(parser.parse("eSIM Asia 7 giorni", List.of(), null).region()).isEqualTo("Asia");
        assertThat(parser.parse("eSIM America del Nord 7 giorni", List.of(), null).region()).isEqualTo("North America");
        assertThat(parser.parse("eSIM America del Sud 7 giorni", List.of(), null).region()).isEqualTo("South America");
        assertThat(parser.parse("eSIM globale 7 giorni", List.of(), null).region()).isEqualTo("Global");

        assertThat(parser.parse("eSIM Giappone o Corea 7 giorni", List.of(), null).details())
                .contains(ProductAdvisor.Detail.ALTERNATIVES);
        assertThat(parser.parse("eSIM Giappone oppure Corea 7 giorni", List.of(), null).details())
                .contains(ProductAdvisor.Detail.ALTERNATIVES);
        assertThat(parser.parse("eSIM dùng ở Mỹ và Canada 7 ngày", List.of(), null).details())
                .doesNotContain(ProductAdvisor.Detail.ALTERNATIVES);
        assertThat(ItalianSalesInput.alternatives("Giappone o Corea", "giappone o corea")).isTrue();
        assertThat(ItalianSalesInput.alternatives("Giappone oppure Corea", "giappone oppure corea")).isTrue();
        assertThat(ItalianSalesInput.alternatives("eSIM dùng ở Mỹ và Nhật", "esim dung o my va nhat")).isFalse();
    }

    @Test
    void parsesItalianDataUnitsTravelDatesAndRoutesSupportOutOfSales() {
        var fiveGigs = ProductDataRequirement.parse("cinque gigabyte");
        assertThat(fiveGigs.requirement()).isNotNull();
        assertThat(fiveGigs.requirement().minimumMb()).isEqualByComparingTo("5120");
        assertThat(fiveGigs.requirement().period()).isEqualTo(ProductFacts.DataAllowance.Period.TOTAL);

        var dailyGigas = ProductDataRequirement.parse("1,5 GB al giorno");
        assertThat(dailyGigas.requirement()).isNotNull();
        assertThat(dailyGigas.requirement().minimumMb()).isEqualByComparingTo("1536");
        assertThat(dailyGigas.requirement().period()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);

        var dailyOgni = ProductDataRequirement.parse("2 GB ogni giorno");
        assertThat(dailyOgni.requirement()).isNotNull();
        assertThat(dailyOgni.requirement().minimumMb()).isEqualByComparingTo("2048");
        assertThat(dailyOgni.requirement().period()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);

        var dailyGiornaliero = ProductDataRequirement.parse("3 GB giornalieri");
        assertThat(dailyGiornaliero.requirement()).isNotNull();
        assertThat(dailyGiornaliero.requirement().minimumMb()).isEqualByComparingTo("3072");
        assertThat(dailyGiornaliero.requirement().period()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);

        var fiveHundredMegas = ProductDataRequirement.parse("500 megabyte");
        assertThat(fiveHundredMegas.requirement()).isNotNull();
        assertThat(fiveHundredMegas.requirement().minimumMb()).isEqualByComparingTo("500");

        for (String unlimited : List.of("dati illimitati", "internet illimitato", "giga illimitati", "senza limiti di dati")) {
            var parsed = ProductDataRequirement.parse(unlimited);
            assertThat(parsed.requirement()).as(unlimited).isNotNull();
            assertThat(parsed.requirement().unlimited()).as(unlimited).isTrue();
        }
        assertThat(ProductDataRequirement.parse("budget illimitato").mentioned()).isFalse();
        assertThat(ProductDataRequirement.parse("durata illimitata").mentioned()).isFalse();
        assertThat(ProductDataRequirement.parse("tempo illimitato").mentioned()).isFalse();

        var range = ProductTravelDates.parse("Partenza 15 maggio 2026, ritorno 22 maggio 2026");
        assertThat(range.invalid()).isFalse();
        assertThat(range.range().elapsedDays()).isEqualTo(7);

        var firstMay = ProductTravelDates.parse("Partenza 1º maggio 2026");
        assertThat(firstMay.single()).isEqualTo(java.time.LocalDate.of(2026, 5, 1));
        assertThat(firstMay.endpoint()).isEqualTo(ProductTravelDates.Endpoint.DEPARTURE);

        var returnDate = ProductTravelDates.parse("Rientro 22 maggio 2026");
        assertThat(returnDate.single()).isEqualTo(java.time.LocalDate.of(2026, 5, 22));
        assertThat(returnDate.endpoint()).isEqualTo(ProductTravelDates.Endpoint.RETURN);

        assertThat(ProductTravelDates.parse("Parto domani").invalid()).isTrue();
        assertThat(ProductTravelDates.parse("dopodomani").invalid()).isTrue();
        assertThat(ProductTravelDates.parse("la prossima settimana").invalid()).isTrue();
        assertThat(ProductTravelDates.parse("settimana prossima").invalid()).isTrue();
        assertThat(ProductTravelDates.parse("questo fine settimana").invalid()).isTrue();
        assertThat(ProductTravelDates.parse("prossimo mese").invalid()).isTrue();
        assertThat(ProductTravelDates.parse("ngày mai đi Nhật").mentioned()).isTrue();
        assertThat(ProductTravelDates.parse("mai đi chơi nhé").mentioned()).isFalse();
        assertThat(ProductTravelDates.parse("a maggio").mentioned()).isTrue();
        assertThat(ProductTravelDates.parse("inizio maggio").mentioned()).isTrue();
        assertThat(ProductTravelDates.parse("fine maggio").mentioned()).isTrue();

        var reqs = ProductSalesRequirements.update(ProductSalesRequirements.empty(), "2 persone, 5G, ricaricabile", true);
        assertThat(reqs.quantity()).isEqualTo(2);
        assertThat(reqs.networks()).containsExactly("5G");
        assertThat(reqs.topUpRequired()).isTrue();

        assertThat(ProductSalesFlow.browse("Mostrami tutti i piani")).isTrue();
        assertThat(ProductSalesFlow.next("pagina successiva")).isTrue();
        assertThat(ProductSalesFlow.quantityChange("cambia a 10 giorni")).isTrue();

        for (String support : List.of(
                "Come installo la eSIM sul mio iPhone?",
                "Il roaming dati non funziona e sono senza segnale",
                "Il mio telefono è compatibile con la eSIM?")) {
            assertThat(parser.parse(support, List.of(), null).intent()).as(support).isFalse();
        }
        assertThat(parser.parse("Pagare il mio ordine", List.of(), null).details())
                .contains(ProductAdvisor.Detail.TRANSACTION);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Prendo il primo|1|NONE",
            "Scelgo la prima opzione|1|NONE",
            "Prendo il secondo pacchetto|2|NONE",
            "Prendo la seconda tariffa|2|NONE",
            "Vorrei il terzo pacchetto|3|NONE",
            "Scelgo il quarto|4|NONE",
            "La quinta opzione, per favore|5|NONE",
            "Il sesto pacchetto, per favore|6|NONE",
            "Scelgo opzione 2|2|NONE",
            "Prendo tariffa n. 3|3|NONE",
            "Pacchetto 1, per favore|1|NONE",
            "Prendo il più economico|0|CHEAPEST",
            "Scelgo il pacchetto più conveniente|0|CHEAPEST",
            "Prendo il più caro|0|HIGHEST_PRICE",
            "Prendo il pacchetto con più dati|0|HIGHEST_DATA"
    })
    void recognizesItalianOrderSelectionOrdinalsAndPreferences(
            String text, int expectedOrdinal, ProductSelection.Preference expectedPref) {
        assertThat(ProductSelection.ordinal("Il quarto")).isEqualTo(4);
        assertThat(ProductSelection.ordinal("La quinta opzione")).isEqualTo(5);
        assertThat(ProductSelection.ordinal("Il sesto pacchetto")).isEqualTo(6);
        assertThat(ProductSelection.isOrderSelection(text)).as(text).isTrue();
        if (expectedOrdinal > 0) {
            assertThat(ProductSelection.ordinal(text)).isEqualTo(expectedOrdinal);
        }
        assertThat(ProductSelection.preference(text)).isEqualTo(expectedPref);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Quale piano è il più economico?",
            "Quanto costa il primo pacchetto?",
            "Posso ordinare il primo pacchetto?",
            "Non prendo la prima tariffa.",
            "Non compro questa tariffa.",
            "Prendo il primo o il secondo piano.",
            "Prendo il primo e il secondo pacchetto.",
            "Confronta le due prime opzioni.",
            "Mi serve una eSIM per il primo giorno di viaggio."
    })
    void rejectsItalianQuestionsRefusalsAndPluralOrAmbiguousChoices(String text) {
        assertThat(ProductSelection.isOrderSelection(text)).as(text).isFalse();
    }

    @Test
    void localizesLabelsSandboxNoticeAndDeterministicRepliesForItIt() {
        assertThat(ProductLabels.locale("it")).isEqualTo(Locale.ITALY);
        assertThat(ProductLabels.locale("it-IT")).isEqualTo(Locale.ITALY);
        assertThat(ProductLabels.locale("it-CH")).isEqualTo(Locale.ITALY);

        var it = new ReplyLanguagePolicy.State("it-IT", true);
        String notice = ProductCatalogToolAgent.sandboxNotice(it);
        assertThat(notice).contains("SANDBOX");
        assertThat(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("it", false))).isEqualTo(notice);
        assertThat(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("it-CH", false))).isEqualTo(notice);
        assertThat(OutputLanguageAssessment.assess(notice, it, List.of("SANDBOX")))
                .isEqualTo(OutputLanguageAssessment.Result.MATCH);

        ProductFacts jpFact = new ProductFacts(
                "JP-IT-7D",
                "Japan 5GB 7D",
                Set.of("JP"),
                7,
                new ProductFacts.DataAllowance(BigDecimal.valueOf(5120), "MB", ProductFacts.DataAllowance.Period.TOTAL, false),
                new BigDecimal("12.50"),
                "EUR",
                new ProductFacts.Provenance("https://sandbox.example/api", "SANDBOX", "snap-1", Instant.now()),
                new ProductFacts.Conditions(Set.of("4G", "5G"), false)
        );
        assertThat(ProductLabels.name(jpFact, "it-IT")).isEqualTo("Giappone · 5 GB al totale · 7 giorni");
        assertThat(ProductLabels.data(jpFact.data(), "it-IT")).isEqualTo("5 GB al totale");

        var listGrounding = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.MATCHES,
                List.of(jpFact), Set.of(), new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null), null);
        String listReply = listGrounding.deterministicReply(it).orElseThrow();
        assertThat(listReply).contains("Piani dal catalogo sincronizzato", "12,5 EUR", "SANDBOX", "4G/5G");
        assertThat(ProductSelection.displayedSkus(listReply)).containsExactly("JP-IT-7D");

        var orderGrounding = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.MATCHES,
                List.of(jpFact), Set.of(ProductAdvisor.Detail.ORDER_SELECTION),
                new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null), null);
        String orderReply = orderGrounding.deterministicReply(it).orElseThrow();
        assertThat(orderReply).contains("Ha selezionato il seguente piano eSIM dal catalogo sincronizzato:",
                "Il codice SKU del pacchetto selezionato è JP-IT-7D");
        assertThat(ProductSelection.displayedSkus(orderReply)).containsExactly("JP-IT-7D");
        assertThat(OutputLanguageAssessment.assess(
                ProductLabels.label("it-IT", "reply.orderSelected") + " "
                        + ProductLabels.label("it-IT", "reply.orderNextStep").replace("{0}", "JP-IT-7D"),
                it, List.of("JP-IT-7D"))).isEqualTo(OutputLanguageAssessment.Result.MATCH);
    }

    @Test
    void labelsItHasUtf8NoBomExactKeyAndPlaceholderParityWithFrenchAndPassesItalianAssessment() throws Exception {
        String targetPath = "/com/blueai/product/labels_it.properties";
        try (InputStream stream = getClass().getResourceAsStream(targetPath)) {
            assertThat(stream).as(targetPath).isNotNull();
            byte[] bytes = stream.readAllBytes();
            assertThat(bytes.length).isGreaterThan(0);
            assertThat(bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF)
                    .as("No UTF-8 BOM in %s", targetPath).isFalse();
        }

        Properties fr = loadProps("/com/blueai/product/labels_fr.properties");
        Properties it = loadProps(targetPath);
        assertThat(it.keySet()).containsExactlyInAnyOrderElementsOf(fr.keySet()).hasSize(63);

        var itState = new ReplyLanguagePolicy.State("it-IT", true);
        for (String key : fr.stringPropertyNames()) {
            String frVal = fr.getProperty(key);
            String itVal = it.getProperty(key);
            assertThat(itVal).as("Non-blank %s", key).isNotBlank();
            assertThat(placeholders(itVal)).as("Placeholders for %s", key)
                    .containsExactlyInAnyOrderElementsOf(placeholders(frVal));
            if (frVal.startsWith(" ")) {
                assertThat(itVal).as("Leading space preserved for %s", key).startsWith(" ");
            }
            if (frVal.endsWith(" ")) {
                assertThat(itVal).as("Trailing space preserved for %s", key).endsWith(" ");
            }
            String sample = itVal
                    .replace("{0}", "Giappone")
                    .replace("{1}", "7")
                    .replace("{2}", "10")
                    .replace("{3}", "11");
            assertThat(OutputLanguageAssessment.assess(sample, itState, List.of("Giappone", "SANDBOX")))
                    .as("Italian assessment for %s=%s", key, sample)
                    .isNotEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        }
    }

    private static Properties loadProps(String path) throws Exception {
        Properties props = new Properties();
        try (InputStream stream = ItalianSalesInputTest.class.getResourceAsStream(path)) {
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
