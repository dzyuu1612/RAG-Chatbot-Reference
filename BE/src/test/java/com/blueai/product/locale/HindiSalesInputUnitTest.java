package com.blueai.product.locale;

import com.blueai.product.pipeline.tier1.ProductBudgetInput;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.pipeline.tier1.ProductSelection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class HindiSalesInputUnitTest {
    private static final String FLAG = "blueai.chat.hindi-enabled";
    private String previous;

    @BeforeEach
    void enableHindi() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @Test
    void respectsFeatureFlagAndNormalizesDevanagariDigitsAndCardinals() {
        assertThat(HindiSalesInput.enabled("मुझे जापान का eSIM चाहिए")).isTrue();
        assertThat(HindiSalesInput.enabled("७")).isFalse();
        assertThat(HindiSalesInput.normalizeDigits("७ दिन १० जीबी १,००,०००")).isEqualTo("7 दिन 10 जीबी 1,00,000");

        assertThat(HindiSalesInput.number("एक")).isEqualTo(1);
        assertThat(HindiSalesInput.number("पाँच")).isEqualTo(5);
        assertThat(HindiSalesInput.number("पांच")).isEqualTo(5);
        assertThat(HindiSalesInput.number("पंद्रह")).isEqualTo(15);
        assertThat(HindiSalesInput.number("इकतीस")).isEqualTo(31);
        assertThat(HindiSalesInput.number("सौ")).isEqualTo(100);
        assertThat(HindiSalesInput.number("हज़ार")).isEqualTo(1000);
        assertThat(HindiSalesInput.number("लाख")).isEqualTo(100_000);
        assertThat(HindiSalesInput.number("करोड़")).isEqualTo(10_000_000);
        assertThat(HindiSalesInput.number("दो सौ")).isEqualTo(200);

        System.setProperty(FLAG, "false");
        assertThat(HindiSalesInput.enabled("मुझे जापान का eSIM चाहिए")).isFalse();
        assertThat(HindiSalesInput.money("500 ₹")).isEqualTo("500 ₹");
    }

    @Test
    void parsesDurationsAmbiguousDurationsAndNonGregorianDatesSafely() {
        assertThat(HindiSalesInput.durations("७ दिन")).contains("7 days");
        assertThat(HindiSalesInput.durations("एक दिन")).contains("1 day");
        assertThat(HindiSalesInput.durations("दो हफ़्ते")).contains("2 weeks");
        assertThat(HindiSalesInput.durations("दो हफ्ते")).contains("2 weeks");
        assertThat(HindiSalesInput.durations("1 महीना")).contains("1 month");
        assertThat(HindiSalesInput.durations("इकतीस दिन")).contains("31 days");
        // Word boundary must inspect combining mark \p{M}: दिनांक must never match दिन!
        assertThat(HindiSalesInput.durations("दिनांक 15")).isEqualTo("दिनांक 15");

        for (String ambiguous : List.of(
                "7 से 10 दिन",
                "7-10 दिन",
                "लगभग 7 दिन",
                "करीब 5 दिन",
                "आधा दिन",
                "डेढ़ महीना",
                "ढाई सप्ताह",
                "कुछ दिन",
                "दो-तीन दिन"
        )) {
            assertThat(HindiSalesInput.ambiguousDuration(ambiguous)).as("ambiguous: %s", ambiguous).isTrue();
        }
        assertThat(HindiSalesInput.ambiguousDuration("7 दिन")).isFalse();

        for (String nonGregorian : List.of("वि.सं. 2083", "विक्रम संवत 2083", "शक संवत 1948")) {
            assertThat(HindiSalesInput.hasNonGregorianCalendar(nonGregorian)).as("cal: %s", nonGregorian).isTrue();
            assertThat(HindiSalesInput.mentionsDate(nonGregorian)).as("date: %s", nonGregorian).isTrue();
        }
        assertThat(HindiSalesInput.mentionsDate("15 फ़रवरी 2027")).isTrue();
        assertThat(HindiSalesInput.mentionsDate("तारीख 15 को यात्रा")).isTrue();
        assertThat(HindiSalesInput.mentionsDate("जापान 7 दिन")).isFalse();
    }

    @Test
    void parsesIndianNumberGroupingMultipliersAndCurrencyAmbiguity() {
        assertThat(HindiSalesInput.money("500 ₹")).isEqualTo("500 inr");
        assertThat(HindiSalesInput.money("₹500")).isEqualTo("inr 500");
        assertThat(HindiSalesInput.money("1,00,000 INR")).isEqualTo("100000 inr");
        assertThat(HindiSalesInput.money("1,25,000 भारतीय रुपये")).isEqualTo("125000 inr");
        assertThat(HindiSalesInput.money("1 लाख रुपये")).isEqualTo("100000 inr");
        assertThat(HindiSalesInput.money("2.5 लाख")).isEqualTo("250000");
        assertThat(HindiSalesInput.money("1 करोड़ रुपये")).isEqualTo("10000000 inr");
        assertThat(HindiSalesInput.money("5 हज़ार रुपये")).isEqualTo("5000 inr");

        String ambiguousDollar = HindiSalesInput.money("बजट 500 डॉलर");
        assertThat(ambiguousDollar).contains("dollars");
        var dollarState = new ProductBudgetInput.State();
        dollarState.apply(ambiguousDollar);
        assertThat(dollarState.pending).isTrue();
        assertThat(dollarState.value()).isNull();

        String usd = HindiSalesInput.money("बजट 500 अमेरिकी डॉलर");
        var usdState = new ProductBudgetInput.State();
        usdState.apply(usd);
        assertThat(usdState.value()).isEqualTo(new ProductCatalogService.Budget(new BigDecimal("500"), "USD"));

        assertThat(HindiSalesInput.money("500 नेपाली रुपये")).isEqualTo(HindiSalesInput.UNCONFIRMED_CURRENCY);
    }

    @Test
    void parsesDataUnitsDestinationsLanguageMaskingAndSalesSignals() {
        assertThat(HindiSalesInput.dataUnits("२ जीबी प्रति दिन")).contains("2 gb", "daily");
        assertThat(HindiSalesInput.dataUnits("500 एमबी रोज़ाना")).contains("500 mb", "daily");
        assertThat(HindiSalesInput.dataUnits("अनलिमिटेड डेटा")).contains("unlimited data");

        String raw = "हिंदी में जवाब दें जापान 7 दिन";
        String masked = HindiSalesInput.maskLanguageMentions(raw);
        assertThat(masked).hasSameSizeAs(raw).contains("जापान 7 दिन").doesNotContain("हिंदी");

        assertThat(HindiSalesInput.destinations("मुझे जापान और वियतनाम जाना है")).contains("japan", "vietnam");
        assertThat(HindiSalesInput.destinations("जापान नहीं वियतनाम जाना है")).contains("not japan", "vietnam");
        assertThat(HindiSalesInput.destinations("भारतीय रुपये में 500")).doesNotContain("india");
        assertThat(HindiSalesInput.destinations("उत्तरी अमेरिका और जापानी भाषा")).doesNotContain("united states", "japan");

        assertThat(HindiSalesInput.destinationOnly("जापान")).isTrue();
        assertThat(HindiSalesInput.destinationOnly("वियतनाम के लिए")).isTrue();
        assertThat(HindiSalesInput.destinationOnly("जापान 7 दिन")).isFalse();

        assertThat(HindiSalesInput.isProduct("मुझे जापान का eSIM चाहिए")).isTrue();
        assertThat(HindiSalesInput.wantsAdvice("मुझे जापान जाने के लिए प्लान बताएं")).isTrue();
        assertThat(HindiSalesInput.hybridSignal("सबसे सस्ता डेटा पैकेज")).isTrue();
        assertThat(HindiSalesInput.availability("क्या आपके पास जापान के लिए eSIM उपलब्ध है?")).isTrue();
        assertThat(HindiSalesInput.support("iPhone पर eSIM इंस्टॉल कैसे करें?")).isTrue();
        assertThat(HindiSalesInput.asksToListAgain("कृपया सूची फिर से दिखाएं")).isTrue();

        assertThat(HindiSalesInput.greeting("नमस्ते!")).isTrue();
        assertThat(HindiSalesInput.yes("हाँ जी")).isTrue();
        assertThat(HindiSalesInput.no("नहीं धन्यवाद")).isTrue();
        assertThat(HindiSalesInput.acknowledgement("धन्यवाद")).isTrue();
        assertThat(HindiSalesInput.bareDays("७ जी")).isEqualTo(7);
        assertThat(HindiSalesInput.bareDays("सात")).isEqualTo(7);
        assertThat(HindiSalesInput.bareDays("हाँ, १५")).isEqualTo(15);
        assertThat(HindiSalesInput.bareDays("10 जीबी")).isNull();
    }

    @Test
    void handlesOrdinalsConfirmedChoicesAndPriceChoicesSafely() {
        assertThat(HindiSalesInput.ordinal("मुझे पहला प्लान चाहिए")).isEqualTo(1);
        assertThat(HindiSalesInput.ordinal("मैं विकल्प 2 चुनता हूँ")).isEqualTo(2);
        assertThat(HindiSalesInput.ordinal("प्लान 7 दिन")).isNull();

        assertThat(HindiSalesInput.confirmedChoice("मुझे पहला प्लान चाहिए")).isTrue();
        assertThat(HindiSalesInput.confirmedChoice("मैं विकल्प 2 ऑर्डर करना चाहता हूँ")).isTrue();
        assertThat(HindiSalesInput.hasChoiceVerb("मैं ऑर्डर करना चाहता हूँ")).isTrue();
        assertThat(HindiSalesInput.bareOrder("ऑर्डर करें")).isTrue();
        assertThat(HindiSalesInput.thisPlan("मैं यह प्लान लेना चाहता हूँ")).isTrue();

        for (String unconfirmed : List.of(
                "पहला प्लान कितने का है?",
                "पहला प्लान नहीं चाहिए",
                "पहला या दूसरा प्लान",
                "पहला और दूसरा प्लान"
        )) {
            assertThat(HindiSalesInput.isUnconfirmed(unconfirmed)).as("unconfirmed: %s", unconfirmed).isTrue();
            assertThat(HindiSalesInput.confirmedChoice(unconfirmed)).as("not-confirmed: %s", unconfirmed).isFalse();
        }

        assertThat(HindiSalesInput.priceChoice("मुझे 500 ₹ वाला प्लान चाहिए"))
                .isEqualTo(new ProductSelection.PriceChoice(new BigDecimal("500"), "INR"));
        assertThat(HindiSalesInput.priceChoice("मैं 1,00,000 INR वाला पैकेज खरीदना चाहता हूँ"))
                .isEqualTo(new ProductSelection.PriceChoice(new BigDecimal("100000"), "INR"));
        assertThat(HindiSalesInput.priceChoice("मुझे €12.50 वाला प्लान चाहिए"))
                .isEqualTo(new ProductSelection.PriceChoice(new BigDecimal("12.50"), "EUR"));
        assertThat(HindiSalesInput.priceChoice("मुझे 20 डॉलर वाला प्लान चाहिए"))
                .isEqualTo(new ProductSelection.PriceChoice(null, null));
    }
}
