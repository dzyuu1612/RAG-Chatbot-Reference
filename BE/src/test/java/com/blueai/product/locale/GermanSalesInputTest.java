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
class GermanSalesInputTest {
    private static final String FLAG = "blueai.chat.german-enabled";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\d+}");
    private String previous;
    private final ProductQueryParser parser = new ProductQueryParser();

    @BeforeEach
    void enableGerman() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @Test
    void parsesGermanNumbersAndDurations() {
        assertThat(GermanSalesInput.number("null")).isEqualTo(0);
        assertThat(GermanSalesInput.number("ein")).isEqualTo(1);
        assertThat(GermanSalesInput.number("eine")).isEqualTo(1);
        assertThat(GermanSalesInput.number("einen")).isEqualTo(1);
        assertThat(GermanSalesInput.number("einem")).isEqualTo(1);
        assertThat(GermanSalesInput.number("einer")).isEqualTo(1);
        assertThat(GermanSalesInput.number("eins")).isEqualTo(1);
        assertThat(GermanSalesInput.number("zwei")).isEqualTo(2);
        assertThat(GermanSalesInput.number("zwo")).isEqualTo(2);
        assertThat(GermanSalesInput.number("fünf")).isEqualTo(5);
        assertThat(GermanSalesInput.number("fuenf")).isEqualTo(5);
        assertThat(GermanSalesInput.number("zwölf")).isEqualTo(12);
        assertThat(GermanSalesInput.number("zwoelf")).isEqualTo(12);
        assertThat(GermanSalesInput.number("einundzwanzig")).isEqualTo(21);
        assertThat(GermanSalesInput.number("fünfundzwanzig")).isEqualTo(25);
        assertThat(GermanSalesInput.number("dreißig")).isEqualTo(30);
        assertThat(GermanSalesInput.number("dreissig")).isEqualTo(30);
        assertThat(GermanSalesInput.number("einunddreißig")).isEqualTo(31);
        assertThat(GermanSalesInput.number("vierzig")).isNull();

        assertThat(GermanSalesInput.durations("ein Tag")).isEqualTo("1 day");
        assertThat(GermanSalesInput.durations("einen Tag")).isEqualTo("1 day");
        assertThat(GermanSalesInput.durations("7 Tage")).isEqualTo("7 days");
        assertThat(GermanSalesInput.durations("seit 3 Tagen")).isEqualTo("seit 3 days");
        assertThat(GermanSalesInput.durations("eine Woche")).isEqualTo("1 week");
        assertThat(GermanSalesInput.durations("zwei Wochen")).isEqualTo("2 weeks");
        assertThat(GermanSalesInput.durations("ein Monat")).isEqualTo("1 month");
        assertThat(GermanSalesInput.durations("2 Monate")).isEqualTo("2 months");
        assertThat(GermanSalesInput.durations("3 Monaten")).isEqualTo("3 months");
        assertThat(GermanSalesInput.durations("einundzwanzig Tage")).isEqualTo("21 days");
        assertThat(GermanSalesInput.durations("einunddreißig Tage")).isEqualTo("31 days");
        assertThat(GermanSalesInput.durations("zwei oder drei Tage")).isEqualTo("2 or 3 days");
        assertThat(GermanSalesInput.durations("3 bis 5 Tage")).isEqualTo("3 to 5 days");
        assertThat(GermanSalesInput.durations("7 Tage oder 10 Tage")).isEqualTo("7 or 10 days");
        assertThat(GermanSalesInput.durations("anderthalb Wochen")).isEqualTo("1 week and a half");
        assertThat(GermanSalesInput.durations("eineinhalb Monate")).isEqualTo("1 month and a half");
        assertThat(GermanSalesInput.durations("2 Tage und ein halb")).isEqualTo("2 days and a half");
        assertThat(GermanSalesInput.durations("ein halber Tag")).isEqualTo("half a day");
        assertThat(GermanSalesInput.durations("eine halbe Woche")).isEqualTo("half a week");
        assertThat(GermanSalesInput.durations("ein halber Monat")).isEqualTo("half a month");

        var sevenDays = parser.parse("Ich brauche eine eSIM für Japan sieben Tage", List.of(), null);
        assertThat(sevenDays.intent()).isTrue();
        assertThat(sevenDays.countries()).containsExactly("JP");
        assertThat(sevenDays.days()).isEqualTo(7);

        var twoWeeks = parser.parse("Ich möchte eine eSIM für Südkorea zwei Wochen", List.of(), null);
        assertThat(twoWeeks.countries()).containsExactly("KR");
        assertThat(twoWeeks.days()).isEqualTo(14);

        var month = parser.parse("Ich suche eine eSIM für Japan 1 Monat", List.of(), null);
        assertThat(month.details()).contains(ProductAdvisor.Detail.CALENDAR_MONTH);

        var ambiguous = parser.parse("Ich suche eine eSIM für Japan zwei oder drei Tage", List.of(), null);
        assertThat(ambiguous.details()).contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS);

        var halfWeek = parser.parse("Ich suche eine eSIM für Japan anderthalb Wochen", List.of(), null);
        assertThat(halfWeek.details()).contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS);

        assertThat(ProductSalesFlow.bareDays("ja, 7")).isEqualTo(7);
        assertThat(ProductSalesFlow.bareDays("einundzwanzig")).isEqualTo(21);
        assertThat(ProductSalesFlow.unclearDays("7 oder 10")).isTrue();
        assertThat(ProductSalesFlow.unclearDays("bin mir noch nicht sicher")).isTrue();
    }

    @Test
    void normalizesGermanAndSwissMoneyWithoutFxConversion() {
        assertThat(GermanSalesInput.money("1.500 EUR")).isEqualTo("1500 eur");
        assertThat(GermanSalesInput.money("1.500,50 EUR")).isEqualTo("1500.50 eur");
        assertThat(GermanSalesInput.money("1'500 CHF")).isEqualTo("1500 chf");
        assertThat(GermanSalesInput.money("1’500.50 CHF")).isEqualTo("1500.50 chf");
        assertThat(GermanSalesInput.money("1 500 EUR")).isEqualTo("1500 eur");
        assertThat(GermanSalesInput.money("20 €")).isEqualTo("20 eur");
        assertThat(GermanSalesInput.money("20 Euro")).isEqualTo("20 eur");
        assertThat(GermanSalesInput.money("25 Euros")).isEqualTo("25 eur");
        assertThat(GermanSalesInput.money("50 SFr.")).isEqualTo("50 chf");
        assertThat(GermanSalesInput.money("50 Schweizer Franken")).isEqualTo("50 chf");
        assertThat(GermanSalesInput.money("50 Franken")).isEqualTo("50 chf");
        assertThat(GermanSalesInput.money("15 US-Dollar")).isEqualTo("15 usd");
        assertThat(GermanSalesInput.money("15 US-Dollars")).isEqualTo("15 usd");
        assertThat(GermanSalesInput.money("15 Dollar")).isEqualTo("15 usd");
        assertThat(GermanSalesInput.money("30 Pfund")).isEqualTo("30 gbp");
        assertThat(GermanSalesInput.money("Pfund")).isEqualTo("gbp");
        assertThat(GermanSalesInput.money("Währung Pfund bitte")).isEqualTo("Währung gbp bitte");
        assertThat(GermanSalesInput.money("ein Pfund Kaffee")).isEqualTo("ein Pfund Kaffee");

        var eurGrouped = parser.parse("eSIM für Japan 7 Tage, Budget 1.500 €", List.of(), null);
        assertThat(eurGrouped.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("1500"), "EUR"));

        var chfGrouped = parser.parse("eSIM für die Schweiz 7 Tage, Budget 1'500 CHF", List.of(), null);
        assertThat(chfGrouped.countries()).containsExactly("CH");
        assertThat(chfGrouped.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("1500"), "CHF"));

        var chfDecimal = parser.parse("eSIM für Japan 7 Tage, maximal 1’500.50 SFr.", List.of(), null);
        assertThat(chfDecimal.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("1500.50"), "CHF"));

        var gbpBudget = parser.parse("eSIM für Großbritannien 7 Tage, höchstens 30 Pfund", List.of(), null);
        assertThat(gbpBudget.countries()).containsExactly("GB");
        assertThat(gbpBudget.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("30"), "GBP"));

        var deferred = new ProductBudgetInput.State();
        deferred.apply("Budget 1.500");
        assertThat(deferred.amount).isEqualByComparingTo("1500");
        assertThat(deferred.pending).isTrue();
        deferred.apply("in CHF bitte");
        assertThat(deferred.value()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("1500"), "CHF"));

        var nonMoney = parser.parse("eSIM für Japan 7 Tage, Budget 15 Euro, 2 Personen", List.of(), null);
        assertThat(nonMoney.budget()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("15"), "EUR"));
        assertThat(nonMoney.details()).contains(ProductAdvisor.Detail.BUDGET_SCOPE);
    }

    @Test
    void masksGermanLanguageMentionsWithoutBreakingGermanyAustriaOrSwitzerland() {
        assertThat(ProductCountryMatcher.countryCodes("Antworten Sie auf Deutsch")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("In Deutsch bitte")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Deutsch")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("deutsche Sprache")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Ich bin Deutscher")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Ich bin Deutsche")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Ich bin Österreicher")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Ich bin Schweizer")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Answer in German")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("En allemand")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Trả lời bằng tiếng Đức nhé")).isEmpty();
        assertThat(ProductCountryMatcher.countryCodes("Auf Deutsch bitte, ich brauche eine eSIM für Japan"))
                .containsExactly("JP");
        assertThat(ProductCountryMatcher.countryCodes("Ich bin Deutscher und brauche eine eSIM für Deutschland"))
                .containsExactly("DE");
        assertThat(ProductCountryMatcher.countryCodes("Ich bin Schweizer und reise nach Österreich"))
                .containsExactly("AT");
        assertThat(ProductCountryMatcher.countryCodes("eSIM für die Schweiz 7 Tage"))
                .containsExactly("CH");
        assertThat(ProductCountryMatcher.countryCodes("Ich brauche eine eSIM für meine Oma in Japan"))
                .containsExactly("JP");

        assertThat(parser.parse("Antworten Sie auf Deutsch.", List.of(), null).intent()).isFalse();
        assertThat(parser.parse("Deutsch bitte.", List.of(), null).intent()).isFalse();

        assertThat(ProductCountryMatcher.countryCodes(
                "Deutschland, Österreich, Oesterreich, Schweiz, Frankreich, Spanien, Italien, Vereinigtes Königreich, Großbritannien, Vereinigte Staaten, Niederlande, Belgien, Neuseeland, Australien, Kanada, Mexiko, Brasilien, Südkorea, Suedkorea, Hongkong, Singapur, Indonesien, Philippinen, Kambodscha, Indien, Türkei, Tuerkei, Griechenland, Russland, Polen, Schweden, Norwegen, Dänemark, Daenemark, Finnland, Irland, Tschechien, Ungarn, Kroatien, Ägypten, Aegypten, Südafrika, Suedafrika, Vereinigte Arabische Emirate, VAE, Saudi-Arabien"))
                .containsExactlyInAnyOrder(
                        "DE", "AT", "CH", "FR", "ES", "IT", "GB", "US", "NL", "BE", "NZ", "AU",
                        "CA", "MX", "BR", "KR", "HK", "SG", "ID", "PH", "KH", "IN", "TR", "GR",
                        "RU", "PL", "SE", "NO", "DK", "FI", "IE", "CZ", "HU", "HR", "EG", "ZA",
                        "AE", "SA");

        assertThat(ProductCountryMatcher.countryInput("nicht Japan, sondern Korea", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("statt Japan, Korea", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("anstatt Japan, Korea", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("ohne Japan, nur Korea", true, false).included())
                .containsExactly("KR");
        assertThat(ProductCountryMatcher.countryInput("alle außer Japan", true, false).excluded())
                .containsExactly("JP");
        assertThat(ProductCountryMatcher.countryInput("nicht nur Japan, sondern auch Korea", true, false).included())
                .containsExactlyInAnyOrder("JP", "KR");

        assertThat(parser.parse("eSIM Europa 7 Tage", List.of(), null).region()).isEqualTo("Europe");
        assertThat(parser.parse("eSIM Asien 7 Tage", List.of(), null).region()).isEqualTo("Asia");
        assertThat(parser.parse("eSIM Nordamerika 7 Tage", List.of(), null).region()).isEqualTo("North America");
        assertThat(parser.parse("eSIM Südamerika 7 Tage", List.of(), null).region()).isEqualTo("South America");
        assertThat(parser.parse("eSIM weltweit 7 Tage", List.of(), null).region()).isEqualTo("Global");

        assertThat(parser.parse("Japan oder Korea eSIM 7 Tage", List.of(), null).details())
                .contains(ProductAdvisor.Detail.ALTERNATIVES);
        assertThat(parser.parse("eSIM dùng ở Mỹ và Canada 7 ngày", List.of(), null).details())
                .doesNotContain(ProductAdvisor.Detail.ALTERNATIVES);
        assertThat(GermanSalesInput.alternatives("Japan oder Korea", "japan oder korea")).isTrue();
        assertThat(GermanSalesInput.alternatives("eSIM dùng ở Mỹ và Nhật", "esim dung o my va nhat")).isFalse();
    }

    @Test
    void parsesGermanDataUnitsTravelDatesAndRoutesSupportOutOfSales() {
        var fiveGigs = ProductDataRequirement.parse("fünf Gigabyte");
        assertThat(fiveGigs.requirement()).isNotNull();
        assertThat(fiveGigs.requirement().minimumMb()).isEqualByComparingTo("5120");
        assertThat(fiveGigs.requirement().period()).isEqualTo(ProductFacts.DataAllowance.Period.TOTAL);

        var dailyGigas = ProductDataRequirement.parse("1,5 GB pro Tag");
        assertThat(dailyGigas.requirement()).isNotNull();
        assertThat(dailyGigas.requirement().minimumMb()).isEqualByComparingTo("1536");
        assertThat(dailyGigas.requirement().period()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);

        var dailyTaeglich = ProductDataRequirement.parse("2 GB täglich");
        assertThat(dailyTaeglich.requirement()).isNotNull();
        assertThat(dailyTaeglich.requirement().minimumMb()).isEqualByComparingTo("2048");
        assertThat(dailyTaeglich.requirement().period()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);

        var fiveHundredMegas = ProductDataRequirement.parse("500 Megabyte");
        assertThat(fiveHundredMegas.requirement()).isNotNull();
        assertThat(fiveHundredMegas.requirement().minimumMb()).isEqualByComparingTo("500");

        for (String unlimited : List.of("unbegrenzte Daten", "unbegrenztes Datenvolumen", "unlimitiertes Datenvolumen", "ohne Datenlimit")) {
            var parsed = ProductDataRequirement.parse(unlimited);
            assertThat(parsed.requirement()).as(unlimited).isNotNull();
            assertThat(parsed.requirement().unlimited()).as(unlimited).isTrue();
        }
        assertThat(ProductDataRequirement.parse("unbegrenztes Budget").mentioned()).isFalse();
        assertThat(ProductDataRequirement.parse("unbegrenzte Dauer").mentioned()).isFalse();

        // German dates: full dates, relative dates, Mai collision guard, departure/return
        var range = ProductTravelDates.parse("Abflug 15. Mai 2026, Rückflug 22. Mai 2026");
        assertThat(range.invalid()).isFalse();
        assertThat(range.range().elapsedDays()).isEqualTo(7);

        var spaceDate = ProductTravelDates.parse("Hinflug 15 Mai 2026");
        assertThat(spaceDate.single()).isEqualTo(java.time.LocalDate.of(2026, 5, 15));
        assertThat(spaceDate.endpoint()).isEqualTo(ProductTravelDates.Endpoint.DEPARTURE);

        var returnDate = ProductTravelDates.parse("Rückreise 22. Mai 2026");
        assertThat(returnDate.single()).isEqualTo(java.time.LocalDate.of(2026, 5, 22));
        assertThat(returnDate.endpoint()).isEqualTo(ProductTravelDates.Endpoint.RETURN);

        assertThat(ProductTravelDates.parse("Ich reise morgen").invalid()).isTrue();
        assertThat(ProductTravelDates.parse("nächste Woche").invalid()).isTrue();
        assertThat(ProductTravelDates.parse("Guten Morgen, ich brauche eine eSIM für Japan 7 Tage").mentioned()).isFalse();
        assertThat(ProductTravelDates.parse("ngày mai đi Nhật").mentioned()).isTrue();
        assertThat(ProductTravelDates.parse("mai đi chơi nhé").mentioned()).isFalse();
        assertThat(ProductTravelDates.parse("im Mai").mentioned()).isTrue();
        assertThat(ProductTravelDates.parse("Anfang Mai").mentioned()).isTrue();
        assertThat(ProductTravelDates.parse("Mai 2026").mentioned()).isTrue();

        var reqs = ProductSalesRequirements.update(ProductSalesRequirements.empty(), "2 Personen, 5G, aufladbar", true);
        assertThat(reqs.quantity()).isEqualTo(2);
        assertThat(reqs.networks()).containsExactly("5G");
        assertThat(reqs.topUpRequired()).isTrue();

        assertThat(ProductSalesFlow.browse("Alle Tarife anzeigen")).isTrue();
        assertThat(ProductSalesFlow.next("nächste Seite")).isTrue();
        assertThat(ProductSalesFlow.quantityChange("auf 10 Tage ändern")).isTrue();

        for (String support : List.of(
                "Wie installiere ich meine eSIM auf dem iPhone?",
                "Datenroaming funktioniert nicht und ich habe kein Netz",
                "Ist mein Handy mit eSIM kompatibel?")) {
            assertThat(parser.parse(support, List.of(), null).intent()).as(support).isFalse();
        }
        assertThat(parser.parse("Meine Bestellung bezahlen", List.of(), null).details())
                .contains(ProductAdvisor.Detail.TRANSACTION);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Ich nehme den ersten|1|NONE",
            "Ich wähle die erste Option|1|NONE",
            "Ich nehme das zweite Paket|2|NONE",
            "Ich nehme den zweiten Tarif|2|NONE",
            "Ich möchte das dritte Paket|3|NONE",
            "Ich wähle den vierten|4|NONE",
            "Die fünfte Option, bitte|5|NONE",
            "Das sechste Paket, bitte|6|NONE",
            "Ich wähle Option 2|2|NONE",
            "Ich nehme Tarif Nr. 3|3|NONE",
            "Paket 1, bitte|1|NONE",
            "Ich nehme den günstigsten|0|CHEAPEST",
            "Ich wähle das billigste Paket|0|CHEAPEST",
            "Ich nehme den teuersten|0|HIGHEST_PRICE",
            "Ich nehme das Paket mit dem meisten Datenvolumen|0|HIGHEST_DATA"
    })
    void recognizesGermanOrderSelectionOrdinalsAndPreferences(
            String text, int expectedOrdinal, ProductSelection.Preference expectedPref) {
        assertThat(ProductSelection.ordinal("Der vierte")).isEqualTo(4);
        assertThat(ProductSelection.ordinal("Die fünfte Option")).isEqualTo(5);
        assertThat(ProductSelection.ordinal("Das sechste Paket")).isEqualTo(6);
        assertThat(ProductSelection.isOrderSelection(text)).as(text).isTrue();
        if (expectedOrdinal > 0) {
            assertThat(ProductSelection.ordinal(text)).isEqualTo(expectedOrdinal);
        }
        assertThat(ProductSelection.preference(text)).isEqualTo(expectedPref);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Welcher Tarif ist der günstigste?",
            "Wie viel kostet das erste Paket?",
            "Kann ich das erste Paket bestellen?",
            "Ich nehme nicht den ersten Tarif.",
            "Ich kaufe diesen Tarif nicht.",
            "Ich nehme den ersten oder den zweiten Tarif.",
            "Ich nehme das erste und das zweite Paket.",
            "Vergleiche die zwei ersten Optionen.",
            "Ich brauche eine eSIM für den ersten Reisetag."
    })
    void rejectsGermanQuestionsRefusalsAndPluralOrAmbiguousChoices(String text) {
        assertThat(ProductSelection.isOrderSelection(text)).as(text).isFalse();
    }

    @Test
    void localizesLabelsSandboxNoticeAndDeterministicRepliesForDeDe() {
        assertThat(ProductLabels.locale("de")).isEqualTo(Locale.GERMANY);
        assertThat(ProductLabels.locale("de-DE")).isEqualTo(Locale.GERMANY);
        assertThat(ProductLabels.locale("de-AT")).isEqualTo(Locale.GERMANY);
        assertThat(ProductLabels.locale("de-CH")).isEqualTo(Locale.GERMANY);

        var de = new ReplyLanguagePolicy.State("de-DE", true);
        String notice = ProductCatalogToolAgent.sandboxNotice(de);
        assertThat(notice).contains("SANDBOX");
        assertThat(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("de", false))).isEqualTo(notice);
        assertThat(ProductCatalogToolAgent.sandboxNotice(new ReplyLanguagePolicy.State("de-CH", false))).isEqualTo(notice);
        assertThat(OutputLanguageAssessment.assess(notice, de, List.of("SANDBOX")))
                .isEqualTo(OutputLanguageAssessment.Result.MATCH);

        ProductFacts jpFact = new ProductFacts(
                "JP-DE-7D",
                "Japan 5GB 7D",
                Set.of("JP"),
                7,
                new ProductFacts.DataAllowance(BigDecimal.valueOf(5120), "MB", ProductFacts.DataAllowance.Period.TOTAL, false),
                new BigDecimal("12.50"),
                "EUR",
                new ProductFacts.Provenance("https://sandbox.example/api", "SANDBOX", "snap-1", Instant.now()),
                new ProductFacts.Conditions(Set.of("4G", "5G"), false)
        );
        assertThat(ProductLabels.name(jpFact, "de-DE")).isEqualTo("Japan · 5 GB gesamt · 7 Tage");
        assertThat(ProductLabels.data(jpFact.data(), "de-DE")).isEqualTo("5 GB gesamt");

        var listGrounding = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.MATCHES,
                List.of(jpFact), Set.of(), new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null), null);
        String listReply = listGrounding.deterministicReply(de).orElseThrow();
        assertThat(listReply).contains("Tarife aus dem synchronisierten Katalog", "12,5 EUR", "SANDBOX", "4G/5G");
        assertThat(ProductSelection.displayedSkus(listReply)).containsExactly("JP-DE-7D");

        var orderGrounding = new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.MATCHES,
                List.of(jpFact), Set.of(ProductAdvisor.Detail.ORDER_SELECTION),
                new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null), null);
        String orderReply = orderGrounding.deterministicReply(de).orElseThrow();
        assertThat(orderReply).contains("Sie haben folgenden eSIM-Tarif aus dem synchronisierten Katalog ausgewählt:",
                "Der SKU-Code des ausgewählten Pakets lautet JP-DE-7D");
        assertThat(ProductSelection.displayedSkus(orderReply)).containsExactly("JP-DE-7D");
        assertThat(OutputLanguageAssessment.assess(
                ProductLabels.label("de-DE", "reply.orderSelected") + " "
                        + ProductLabels.label("de-DE", "reply.orderNextStep").replace("{0}", "JP-DE-7D"),
                de, List.of("JP-DE-7D"))).isEqualTo(OutputLanguageAssessment.Result.MATCH);
    }

    @Test
    void labelsDeHasUtf8NoBomExactKeyAndPlaceholderParityWithFrenchAndPassesGermanAssessment() throws Exception {
        String targetPath = "/com/blueai/product/labels_de.properties";
        try (InputStream stream = getClass().getResourceAsStream(targetPath)) {
            assertThat(stream).as(targetPath).isNotNull();
            byte[] bytes = stream.readAllBytes();
            assertThat(bytes.length).isGreaterThan(0);
            assertThat(bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF)
                    .as("No UTF-8 BOM in %s", targetPath).isFalse();
        }

        Properties fr = loadProps("/com/blueai/product/labels_fr.properties");
        Properties de = loadProps(targetPath);
        assertThat(de.keySet()).containsExactlyInAnyOrderElementsOf(fr.keySet()).hasSize(63);

        var deState = new ReplyLanguagePolicy.State("de-DE", true);
        for (String key : fr.stringPropertyNames()) {
            String frVal = fr.getProperty(key);
            String deVal = de.getProperty(key);
            assertThat(deVal).as("Non-blank %s", key).isNotBlank();
            assertThat(placeholders(deVal)).as("Placeholders for %s", key)
                    .containsExactlyInAnyOrderElementsOf(placeholders(frVal));
            if (frVal.startsWith(" ")) {
                assertThat(deVal).as("Leading space preserved for %s", key).startsWith(" ");
            }
            if (frVal.endsWith(" ")) {
                assertThat(deVal).as("Trailing space preserved for %s", key).endsWith(" ");
            }
            String sample = deVal
                    .replace("{0}", "Japan")
                    .replace("{1}", "7")
                    .replace("{2}", "10")
                    .replace("{3}", "11");
            assertThat(OutputLanguageAssessment.assess(sample, deState, List.of("Japan", "SANDBOX")))
                    .as("German assessment for %s=%s", key, sample)
                    .isNotEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        }
    }

    private static Properties loadProps(String path) throws Exception {
        Properties props = new Properties();
        try (InputStream stream = GermanSalesInputTest.class.getResourceAsStream(path)) {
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
