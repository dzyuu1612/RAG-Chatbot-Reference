package com.blueai.product.locale;

import com.blueai.product.pipeline.tier1.ProductSelection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class ArabicSalesInputUnitTest {
    private static final String FLAG = "blueai.chat.arabic-enabled";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\d+\\}");
    private String previous;

    @BeforeEach
    void enableArabic() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @Test
    void enablesOnlyWhenFlagIsTrueAndArabicLettersExist() {
        assertThat(ArabicSalesInput.enabled("أريد شريحة eSIM")).isTrue();
        assertThat(ArabicSalesInput.enabled("٧")).isFalse();
        assertThat(ArabicSalesInput.enabled("10 GB")).isFalse();

        System.setProperty(FLAG, "false");
        assertThat(ArabicSalesInput.enabled("أريد شريحة eSIM")).isFalse();
    }

    @Test
    void normalizesArabicIndicAndExtendedDigitsAndSeparators() {
        assertThat(ArabicSalesInput.normalizeDigits("١٬١٨٣٬٠٠٠")).isEqualTo("1,183,000");
        assertThat(ArabicSalesInput.normalizeDigits("۱٬۲۵۰٫۷۵")).isEqualTo("1,250.75");
        assertThat(ArabicSalesInput.digitsAndSeparators("كم السعر؟ ١٬٥٠٠٫٥٠، شكراً؛ ١٠٠٪"))
                .isEqualTo("كم السعر? 1,500.50, شكرا; 100%");
        assertThat(ArabicSalesInput.digitsAndSeparators("٫abc٬")).isEqualTo("٫abc٬");
    }

    @Test
    void handlesDualsSingularWithoutTodayTrapPluralsNumberWordsAndAmbiguity() {
        assertThat(ArabicSalesInput.durations("يومان")).isEqualTo("2 days");
        assertThat(ArabicSalesInput.durations("لمدة يومين")).isEqualTo("2 days");
        assertThat(ArabicSalesInput.durations("يومين اثنين")).isEqualTo("2 days");
        assertThat(ArabicSalesInput.durations("أسبوعان")).isEqualTo("2 weeks");
        assertThat(ArabicSalesInput.durations("أسبوعين")).isEqualTo("2 weeks");
        assertThat(ArabicSalesInput.durations("شهران")).isEqualTo("2 months");
        assertThat(ArabicSalesInput.durations("شهرين")).isEqualTo("2 months");

        assertThat(ArabicSalesInput.durations("يوم")).isEqualTo("1 day");
        assertThat(ArabicSalesInput.durations("يوم واحد")).isEqualTo("1 day");
        assertThat(ArabicSalesInput.durations("ليوم واحد")).isEqualTo("1 day");
        // Critical trap: "اليوم" means "today" and must NEVER become "1 day".
        assertThat(ArabicSalesInput.durations("أريد السفر اليوم")).isEqualTo("اريد السفر اليوم");
        assertThat(ArabicSalesInput.durations("10 جيجا في اليوم")).doesNotContain("1 day");

        assertThat(ArabicSalesInput.durations("٧ أيام")).isEqualTo("7 days");
        assertThat(ArabicSalesInput.durations("١٤ يوماً")).isEqualTo("14 days");
        assertThat(ArabicSalesInput.durations("ثلاثة أسابيع")).isEqualTo("3 weeks");
        assertThat(ArabicSalesInput.durations("ثلاثة أشهر")).isEqualTo("3 months");
        assertThat(ArabicSalesInput.durations("واحد وعشرين يوماً")).isEqualTo("21 days");
        assertThat(ArabicSalesInput.durations("ثلاثين يوماً")).isEqualTo("30 days");
        assertThat(ArabicSalesInput.durations("واحد وثلاثون يوماً")).isEqualTo("31 days");

        for (String ambiguous : List.of(
                "من 5 إلى 7 أيام", "5-7 أيام", "5 أو 7 أيام",
                "عدة أيام", "بضعة أيام", "يوم ونصف", "نصف شهر", "حوالي 5 أيام")) {
            assertThat(ArabicSalesInput.ambiguousDuration(ambiguous)).as("ambiguous: %s", ambiguous).isTrue();
            assertThat(ArabicSalesInput.durations(ambiguous))
                    .as("no single exact day token for: %s", ambiguous)
                    .doesNotMatch(".*(?<![\\d\\-])\\b[57]\\s+days\\b.*");
        }
    }

    @Test
    void detectsHijriDatesAndNonGregorianCalendarsWhileSupportingGregorianDates() {
        for (String hijri : List.of(
                "1 محرم 1447", "15 صفر 1447", "ربيع الأول", "ربيع الثاني", "ربيع الآخر",
                "جمادى الأولى", "جمادى الآخرة", "جمادى الثانية", "رجب", "شعبان",
                "15 رمضان 1447", "شوال", "ذو القعدة", "ذي القعدة", "ذو الحجة", "ذي الحجة",
                "1447 هـ", "التاريخ الهجري 1447 هجري")) {
            assertThat(ArabicSalesInput.hasHijriDate(hijri)).as("hijri: %s", hijri).isTrue();
            assertThat(ArabicSalesInput.hasNonGregorianCalendar(hijri)).as("non-gregorian: %s", hijri).isTrue();
            assertThat(ArabicSalesInput.mentionsDate(hijri)).as("mentionsDate: %s", hijri).isTrue();
        }

        assertThat(ArabicSalesInput.hasHijriDate("15 مايو 2026")).isFalse();
        assertThat(ArabicSalesInput.hasNonGregorianCalendar("15 نيسان 2026")).isFalse();
        assertThat(ArabicSalesInput.dates("السفر 15 مايو 2026 والعودة 22 نيسان 2026"))
                .contains("depart", "2026-05-15", "return", "2026-04-22");
    }

    @Test
    void mapsUnambiguousGccMenaCurrenciesAndFlagsBareAmbiguousCurrencies() {
        assertThat(ArabicSalesInput.money("٥٠ ريال سعودي")).isEqualTo("50 sar");
        assertThat(ArabicSalesInput.money("50 ر.س")).isEqualTo("50 sar");
        assertThat(ArabicSalesInput.money("100 درهم إماراتي")).isEqualTo("100 aed");
        assertThat(ArabicSalesInput.money("100 د.إ")).isEqualTo("100 aed");
        assertThat(ArabicSalesInput.money("75 ريال قطري")).isEqualTo("75 qar");
        assertThat(ArabicSalesInput.money("75 ر.ق")).isEqualTo("75 qar");
        assertThat(ArabicSalesInput.money("1.500 دينار كويتي")).isEqualTo("1.500 kwd");
        assertThat(ArabicSalesInput.money("10 د.ك")).isEqualTo("10 kwd");
        assertThat(ArabicSalesInput.money("500 جنيه مصري")).isEqualTo("500 egp");
        assertThat(ArabicSalesInput.money("500 ج.م")).isEqualTo("500 egp");
        assertThat(ArabicSalesInput.money("200 درهم مغربي")).isEqualTo("200 mad");
        assertThat(ArabicSalesInput.money("200 د.م")).isEqualTo("200 mad");
        assertThat(ArabicSalesInput.money("20 دولار أمريكي")).isEqualTo("20 usd");

        for (String bare : List.of("50 ريال", "50 درهم", "10 دينار", "500 جنيه", "50 ﷼")) {
            assertThat(ArabicSalesInput.money(bare)).as("bare currency: %s", bare)
                    .isEqualTo(ArabicSalesInput.UNCONFIRMED_CURRENCY);
        }
        assertThat(ArabicSalesInput.money("20 دولار")).isEqualTo("20 dollars");
    }

    @Test
    void formatsArabicDaysWithProperSingularDualAndPluralRules() {
        assertThat(ArabicSalesInput.formatDays(1)).isEqualTo("يوم واحد");
        assertThat(ArabicSalesInput.formatDays(2)).isEqualTo("يومان");
        assertThat(ArabicSalesInput.formatDays(3)).isEqualTo("3 أيام");
        assertThat(ArabicSalesInput.formatDays(10)).isEqualTo("10 أيام");
        assertThat(ArabicSalesInput.formatDays(11)).isEqualTo("11 يوماً");
        assertThat(ArabicSalesInput.formatDays(30)).isEqualTo("30 يوماً");
    }

    @Test
    void coversDestinationsDataUnitsIntentsSelectionAndOrdinalsWithDualPluralGuard() {
        assertThat(ArabicSalesInput.dataUnits("١٠ جيجابايت في اليوم")).contains("10", "gb", "daily");
        assertThat(ArabicSalesInput.dataUnits("500 ميجابايت")).contains("500", "mb");
        assertThat(ArabicSalesInput.dataUnits("بيانات غير محدودة")).contains("unlimited data");

        assertThat(ArabicSalesInput.destinations("أريد باقة لليابان والسعودية والإمارات"))
                .contains("japan", "saudi arabia", "united arab emirates");
        assertThat(ArabicSalesInput.destinations("لا أريد اليابان بل فيتنام"))
                .contains("not japan", "vietnam");
        assertThat(ArabicSalesInput.destinations("باللغة العربية")).doesNotContain("saudi arabia");
        assertThat(ArabicSalesInput.destinations("نصف قطر الدائرة")).doesNotContain("qatar");
        assertThat(ArabicSalesInput.destinations("ريال عماني")).doesNotContain("oman");

        assertThat(ArabicSalesInput.destinationOnly("إلى اليابان")).isTrue();
        assertThat(ArabicSalesInput.destinationOnly("لليابان")).isTrue();
        assertThat(ArabicSalesInput.destinationOnly("جنيه مصري")).isFalse();

        assertThat(ArabicSalesInput.isProduct("أريد شريحة eSIM")).isTrue();
        assertThat(ArabicSalesInput.wantsAdvice("أريد شراء باقة سفر إلى اليابان")).isTrue();
        assertThat(ArabicSalesInput.hybridSignal("أرخص باقة بيانات للسفر")).isTrue();
        assertThat(ArabicSalesInput.availability("هل تتوفر شريحة eSIM لليابان؟")).isTrue();
        assertThat(ArabicSalesInput.support("كيف يتم تثبيت وتفعيل eSIM؟")).isTrue();
        assertThat(ArabicSalesInput.asksToListAgain("أعد عرض الباقات مرة أخرى")).isTrue();

        assertThat(ArabicSalesInput.greeting("السلام عليكم")).isTrue();
        assertThat(ArabicSalesInput.yes("نعم، من فضلك")).isTrue();
        assertThat(ArabicSalesInput.no("لا")).isTrue();
        assertThat(ArabicSalesInput.acknowledgement("شكراً جزيلاً")).isTrue();
        assertThat(ArabicSalesInput.bareDays("٧")).isEqualTo(7);
        assertThat(ArabicSalesInput.bareDays("يومان")).isEqualTo(2);
        assertThat(ArabicSalesInput.number("خمسة عشر")).isEqualTo(15);

        assertThat(ArabicSalesInput.ordinal("أختار الباقة الأولى")).isEqualTo(1);
        assertThat(ArabicSalesInput.ordinal("الخيار الثاني")).isEqualTo(2);
        assertThat(ArabicSalesInput.ordinal("الباقة رقم 3")).isEqualTo(3);
        // Dual "two plans" must suppress single-ordinal checkout
        assertThat(ArabicSalesInput.ordinal("أريد الباقتين")).isNull();
        assertThat(ArabicSalesInput.ordinal("الخيارين")).isNull();

        assertThat(ArabicSalesInput.hasChoiceVerb("أختار الباقة الأولى")).isTrue();
        assertThat(ArabicSalesInput.isUnconfirmed("كم سعر الباقة الأولى؟")).isTrue();
        assertThat(ArabicSalesInput.confirmedChoice("أختار الباقة الأولى")).isTrue();
        assertThat(ArabicSalesInput.confirmedChoice("أريد الباقتين")).isFalse();
        assertThat(ArabicSalesInput.bareOrder("أؤكد الطلب الآن")).isTrue();
        assertThat(ArabicSalesInput.thisPlan("هذه الباقة")).isTrue();

        assertThat(ArabicSalesInput.priceChoice("أختار الباقة بسعر 50 ريال سعودي"))
                .isEqualTo(new ProductSelection.PriceChoice(new BigDecimal("50"), "SAR"));
        assertThat(ArabicSalesInput.priceChoice("أختار الباقة بسعر ١٢١٬٠٠٠ دونغ"))
                .isEqualTo(new ProductSelection.PriceChoice(new BigDecimal("121000"), "VND"));
        assertThat(ArabicSalesInput.priceChoice("أختار الباقة بسعر 50 ريال"))
                .isEqualTo(new ProductSelection.PriceChoice(null, null));
        assertThat(ArabicSalesInput.priceChoice("كم سعر الباقة بسعر 50 ريال سعودي؟")).isNull();
    }

    @Test
    void verifiesArabicProductLabelsBundleMatchesThaiKeysAndPlaceholders() {
        var control = ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_DEFAULT);
        ResourceBundle th = ResourceBundle.getBundle("com.blueai.product.labels", Locale.forLanguageTag("th-TH"), control);
        ResourceBundle ar = ResourceBundle.getBundle("com.blueai.product.labels", Locale.forLanguageTag("ar-SA-u-nu-latn"), control);

        assertThat(ar.keySet()).containsExactlyInAnyOrderElementsOf(th.keySet());
        assertThat(ar.keySet()).hasSize(63);
        assertThat(ar.getString("reply.sandbox")).contains("SANDBOX");

        for (String key : th.keySet()) {
            String thVal = th.getString(key);
            String arVal = ar.getString(key);
            assertThat(arVal).as("labels_ar[%s]", key).isNotBlank();
            assertThat(placeholders(arVal)).as("placeholders[%s]", key)
                    .containsExactlyInAnyOrderElementsOf(placeholders(thVal));
        }
    }

    private static List<String> placeholders(String text) {
        Matcher m = PLACEHOLDER.matcher(text);
        var list = new java.util.ArrayList<String>();
        while (m.find()) list.add(m.group());
        return list;
    }
}
