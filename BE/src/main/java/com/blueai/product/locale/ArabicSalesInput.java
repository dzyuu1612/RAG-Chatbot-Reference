package com.blueai.product.locale;

import com.blueai.product.pipeline.tier1.ProductSelection;
import com.blueai.rag.chat.locale.languages.ArabicLanguage;
import com.blueai.rag.chat.locale.ReplyLanguages;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Recognizes Arabic (ar-SA) numerals, dual morphology, Hijri guards, GCC/MENA currencies, and sales fields. */
public final class ArabicSalesInput {
    public static final String UNCONFIRMED_CURRENCY = " blueai_unconfirmed_arabic_currency ";

    private static final Pattern ARABIC_INDIC_DIGIT = Pattern.compile("[\\u0660-\\u0669\\u06F0-\\u06F9]");
    private static final Pattern ARABIC_DECIMAL_BETWEEN_DIGITS = Pattern.compile("(?<=\\d)\\u066B(?=\\d)");
    private static final Pattern ARABIC_THOUSANDS_BETWEEN_DIGITS = Pattern.compile("(?<=\\d)\\u066C(?=\\d)");

    private static final Map<String, Integer> NUMBERS = numbers();
    private static final String NUMBER_WORDS_PATTERN = NUMBERS.keySet().stream()
            .sorted(Comparator.comparingInt(String::length).reversed())
            .map(Pattern::quote)
            .collect(Collectors.joining("|"));
    private static final String NUM_OR_WORD = "(?:\\d{1,4}|" + NUMBER_WORDS_PATTERN + ")";
    private static final String UNIT_PATTERN = "(?:يوما?|ايام|اسبوعا?|اسابيع|شهرا?|اشهر|شهور)";
    private static final String PROCLITIC_DURATION_PREFIX = "(?:(?:لـ?\\s*|لمده\\s+))?";

    private static final Pattern AMBIGUOUS_RANGE = Pattern.compile(
            "(?<![\\p{L}\\d])(?:من\\s+)?(" + NUM_OR_WORD + ")\\s*" + UNIT_PATTERN + "?\\s*(?:الي|او|[-–—~])\\s*(" + NUM_OR_WORD + ")\\s*(" + UNIT_PATTERN + ")(?![\\p{L}\\d])");
    private static final Pattern AMBIGUOUS_DUAL_RANGE = Pattern.compile(
            "(?<![\\p{L}\\d])(?:يومان|يومين|يوم)\\s+او\\s+(?:يومان|يومين|ثلاثه\\s+ايام)(?![\\p{L}\\d])"
                    + "|(?<![\\p{L}\\d])(?:اسبوعان|اسبوعين|اسبوع)\\s+او\\s+(?:اسبوعان|اسبوعين|ثلاثه\\s+اسابيع)(?![\\p{L}\\d])"
                    + "|(?<![\\p{L}\\d])(?:شهران|شهرين|شهر)\\s+او\\s+(?:شهران|شهرين|ثلاثه\\s+اشهر)(?![\\p{L}\\d])");
    private static final Pattern AMBIGUOUS_HALF = Pattern.compile(
            "(?<![\\p{L}\\d])(?:نصف\\s+(يوم|اسبوع|شهر)|(يوم|اسبوع|شهر)\\s+و\\s*نصف)(?![\\p{L}\\d])");
    private static final Pattern AMBIGUOUS_VAGUE = Pattern.compile(
            "(?<![\\p{L}\\d])(?:عده|بضعه|بضع)\\s+(ايام|اسابيع|اشهر|شهور)(?![\\p{L}\\d])"
                    + "|(?<![\\p{L}\\d])(?:حوالي|تقريبا|نحو|قرابه)\\s+(?:" + NUM_OR_WORD + "\\s*" + UNIT_PATTERN + "|يومان|يومين|اسبوعان|اسبوعين|شهران|شهرين)(?![\\p{L}\\d])");

    private static final Pattern DUAL_DURATION = Pattern.compile(
            "(?<![\\p{L}\\d])" + PROCLITIC_DURATION_PREFIX + "(يومان|يومين|اسبوعان|اسبوعين|شهران|شهرين)(?:\\s+(?:اثنان|اثنين))?(?![\\p{L}\\d])");
    private static final Pattern SINGULAR_DURATION = Pattern.compile(
            "(?<![\\p{L}\\d])(?<!في\\s)(?<!كل\\s)(?<!لكل\\s)" + PROCLITIC_DURATION_PREFIX
                    + "(يوم|اسبوع|شهر)(?:\\s+(واحد|واحده|واحدا))?(?!\\s*(?:ونصف|و\\s*نصف|او|الي|[-–—~]|السفر|المغادره|العوده|الرجوع|الذهاب|القادم|الجاي|الماضي|\\d))(?![\\p{L}\\d])");
    private static final Pattern EXPLICIT_DURATION = Pattern.compile(
            "(?<![\\p{L}\\d.,\\-])" + PROCLITIC_DURATION_PREFIX + "(" + NUM_OR_WORD + ")\\s*(" + UNIT_PATTERN + ")(?![\\p{L}\\d])");

    private static final Pattern HIJRI_MARKERS = Pattern.compile(
            "(?<![\\p{L}\\d])(?:"
                    + "محرم|صفر"
                    + "|ربيع\\s+(?:الاول|الثاني|الاخر)"
                    + "|جمادي\\s+(?:الاولي|الاخره|الثانيه)"
                    + "|رجب|شعبان|رمضان|شوال"
                    + "|ذو\\s+(?:القعده|الحجه)|ذي\\s+(?:القعده|الحجه)"
                    + "|هجري(?:ه)?|التقويم\\s+الهجري"
                    + ")(?![\\p{L}\\d])"
                    + "|\\d{3,4}\\s*ه(?![\\p{L}\\d])");
    private static final Pattern HIJRI_TATWEEL_HA = Pattern.compile("(?:^|[\\s\\d])هـ(?=$|[\\s.!؟?،,؛;])");

    private static final List<String> GREGORIAN_MSA_MONTHS = List.of(
            "يناير", "فبراير", "مارس", "ابريل", "مايو", "يونيو",
            "يوليو", "اغسطس", "سبتمبر", "اكتوبر", "نوفمبر", "ديسمبر");
    private static final List<String> GREGORIAN_MSA_ALT_MONTHS = List.of(
            "يناير", "فبراير", "مارس", "ابريل", "مايو", "يونيه",
            "يوليه", "اغسطس", "سبتمبر", "اكتوبر", "نوفمبر", "ديسمبر");
    private static final List<String> GREGORIAN_LEVANTINE_MONTHS = List.of(
            "كانون الثاني", "شباط", "اذار", "نيسان", "ايار", "حزيران",
            "تموز", "اب", "ايلول", "تشرين الاول", "تشرين الثاني", "كانون الاول");
    private static final Pattern GREGORIAN_FULL_DATE = Pattern.compile(
            "(?<![\\p{L}\\d])(\\d{1,2})\\s+("
                    + String.join("|", GREGORIAN_MSA_MONTHS) + "|يونيه|يوليه|"
                    + String.join("|", GREGORIAN_LEVANTINE_MONTHS)
                    + ")\\s+(\\d{4})(?![\\p{L}\\d])");
    private static final Pattern GREGORIAN_PARTIAL_OR_VAGUE_DATE = Pattern.compile(
            "(?<![\\p{L}\\d])(?:"
                    + "\\d{1,2}\\s+(?:يناير|فبراير|مارس|ابريل|مايو|يونيو|يونيه|يوليو|يوليه|اغسطس|سبتمبر|اكتوبر|نوفمبر|ديسمبر|كانون الثاني|شباط|اذار|نيسان|ايار|حزيران|تموز|ايلول|تشرين الاول|تشرين الثاني|كانون الاول)(?!\\s+\\d{4})"
                    + "|\\d{1,2}\\s+اب\\b"
                    + "|غدا|بعد\\s+غد|الاسبوع\\s+(?:القادم|الجاي|المقبل)|الشهر\\s+(?:القادم|الجاي|المقبل)|نهايه\\s+الاسبوع|عيد\\s+(?:الفطر|الاضحي)|موسم\\s+الحج|العمره"
                    + ")(?![\\p{L}\\d])");

    private static final Pattern CURRENCY_SAR = Pattern.compile(
            "(?<![\\p{L}\\d])(?:ريال(?:ا|ان|ين|ات)?\\s+سعودي(?:ا|ه|ين)?|ر\\.\\s*س\\.?)(?![\\p{L}\\d])");
    private static final Pattern CURRENCY_AED = Pattern.compile(
            "(?<![\\p{L}\\d])(?:(?:درهم(?:ا|ان|ين)?|دراهم)\\s+اماراتي(?:ا|ه)?|د\\.\\s*[إا]\\.?)(?![\\p{L}\\d])");
    private static final Pattern CURRENCY_QAR = Pattern.compile(
            "(?<![\\p{L}\\d])(?:ريال(?:ا|ان|ين|ات)?\\s+قطري(?:ا|ه)?|ر\\.\\s*ق\\.?)(?![\\p{L}\\d])");
    private static final Pattern CURRENCY_KWD = Pattern.compile(
            "(?<![\\p{L}\\d])(?:(?:دينار(?:ا|ان|ين)?|دنانير)\\s+كويتي(?:ا|ه)?|د\\.\\s*ك\\.?)(?![\\p{L}\\d])");
    private static final Pattern CURRENCY_EGP = Pattern.compile(
            "(?<![\\p{L}\\d])(?:جنيه(?:ا|ان|ين|ات)?\\s+مصري(?:ا|ه)?|ج\\.\\s*م\\.?)(?![\\p{L}\\d])");
    private static final Pattern CURRENCY_MAD = Pattern.compile(
            "(?<![\\p{L}\\d])(?:(?:درهم(?:ا|ان|ين)?|دراهم)\\s+مغربي(?:ا|ه)?|د\\.\\s*م\\.?)(?![\\p{L}\\d])");
    private static final Pattern CURRENCY_USD = Pattern.compile(
            "(?<![\\p{L}\\d])دولار(?:ا|ان|ين|ات)?\\s+امريكي(?:ا|ه)?(?![\\p{L}\\d])");
    private static final Pattern CURRENCY_EUR = Pattern.compile("(?<![\\p{L}\\d])يورو(?![\\p{L}\\d])");
    private static final Pattern CURRENCY_GBP = Pattern.compile("(?<![\\p{L}\\d])جنيه(?:ات)?\\s+استرليني(?:ا|ه)?(?![\\p{L}\\d])");
    private static final Pattern CURRENCY_VND = Pattern.compile("(?<![\\p{L}\\d])دونغ(?:\\s+فيتنامي(?:ا)?)?(?![\\p{L}\\d])");
    private static final Pattern CURRENCY_JPY = Pattern.compile("(?<![\\p{L}\\d])(?:ين(?:ا)?\\s+ياباني(?:ا)?|الين\\s+الياباني)(?![\\p{L}\\d])|(?<=\\d)\\s*ين(?![\\p{L}\\d])");
    private static final Pattern CURRENCY_KRW = Pattern.compile("(?<![\\p{L}\\d])وون(?:ا)?(?:\\s+كوري(?:ا)?)?(?![\\p{L}\\d])");
    private static final Pattern CURRENCY_CNY = Pattern.compile("(?<![\\p{L}\\d])يوان(?:ا)?(?:\\s+صيني(?:ا)?)?(?![\\p{L}\\d])");
    private static final Pattern BARE_AMBIGUOUS_CURRENCY = Pattern.compile(
            "(?<![\\p{L}\\d])(?:ريال(?:ا|ات|ان|ين)?|درهم(?:ا|ان|ين)?|دراهم|دينار(?:ا|ان|ين)?|دنانير|جنيه(?:ا|ات|ان|ين)?)(?![\\p{L}\\d])|\\uFDFC");
    private static final Pattern BARE_DOLLAR = Pattern.compile("(?<![\\p{L}\\d])دولار(?:ا|ان|ين|ات)?(?![\\p{L}\\d])");

    private static final Pattern DATA_WORD_QUANTITY = Pattern.compile(
            "(?<![\\p{L}\\d])(" + NUMBER_WORDS_PATTERN + ")\\s*(?=جيجابايت|جيجا\\s*بايت|غيغابايت|غيغا\\s*بايت|جيجا|غيغا|ميجابايت|ميجا\\s*بايت|ميغابايت|ميغا\\s*بايت|ميجا|ميغا|تيرابايت|gb|mb|tb)");
    private static final Pattern DATA_UNIT = Pattern.compile(
            "(?<=\\d)\\s*(جيجابايت|جيجا\\s*بايت|غيغابايت|غيغا\\s*بايت|جيجا|غيغا|ميجابايت|ميجا\\s*بايت|ميغابايت|ميغا\\s*بايت|ميجا|ميغا|تيرابايت|تيرا)(?![\\p{L}\\d])");
    private static final Pattern DATA_DAILY = Pattern.compile(
            "(?<![\\p{L}\\d])(?:في\\s+اليوم|باليوم|لكل\\s+يوم|كل\\s+يوم|يوميا)(?![\\p{L}\\d])|/\\s*يوم(?![\\p{L}\\d])");
    private static final Pattern DATA_UNLIMITED = Pattern.compile(
            "(?<![\\p{L}\\d])(?:(?:بيانات|انترنت|النت|نت)\\s*(?:غير\\s+محدود[ه]?|لا\\s+محدود[ه]?|بلا\\s+حدود|مفتوح[ه]?)|غير\\s+محدود[ه]?\\s+(?:من\\s+)?(?:البيانات|الانترنت))(?![\\p{L}\\d])");

    private static final Pattern LANGUAGE_MENTIONS = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(?:"
                    + "(?:ب|بال|في|عن|الي|علي)?\\s*(?:اللغ[ةه]\\s+|لغ[ةه]\\s+)?(?:العربي[ةه]|الانجليزي[ةه]|الفرنسي[ةه]|الاسپاني[ةه]|الاسباني[ةه]|الالماني[ةه]|الايطالي[ةه]|البرتغالي[ةه]|الروسي[ةه]|الصيني[ةه]|الياباني[ةه]|الكوري[ةه]|التايلاندي[ةه]|الفيتنامي[ةه])"
                    + "|(?:مواطن|جواز\\s+سفر|جنسيه|الجنسيه)\\s+(?:سعودي[ةه]?|اماراتي[ةه]?|مصري[ةه]?|قطري[ةه]?|كويتي[ةه]?|مغربي[ةه]?|عماني[ةه]?|اردني[ةه]?|بحريني[ةه]?|ياباني[ةه]?|كوري[ةه]?|صيني[ةه]?|فيتنامي[ةه]?|امريكي[ةه]?|بريطاني[ةه]?|فرنسي[ةه]?|الماني[ةه]?)"
                    + "|(?:in|to|answer\\s+in|reply\\s+in|speak)\\s+arabic"
                    + "|ti[eế]ng\\s+[aả]\\s*r[aậ]p"
                    + "|(?:en|au)\\s+arabe"
                    + ")(?![\\p{L}\\d])");

    private static final String PLAN_WORDS = "(?:باق[هة]|باقات|خط[هة]|خطط|شريح[هة]|شرائح|خيار|خيارات|عرض|عروض)";
    private static final Pattern PRODUCT = Pattern.compile(
            "e-?sim|(?<![\\p{L}\\d])(?:[وفبلك]?ال)?" + PLAN_WORDS + "(?![\\p{L}\\d])");
    private static final Pattern SALES = Pattern.compile(
            "(?<![\\p{L}\\d])(?:"
                    + "اريد|احتاج|ابحث\\s+عن|اشتري|شراء|اقترح|رشح|تنصح|توصي|مساعده\\s+في\\s+اختيار"
                    + "|مسافر|سفر|رحله|عطله|سياحه|اسعار|سعر|كم\\s+(?:سعر|تكلف|تكلفه)"
                    + "|(?:ال)?باقه|(?:ال)?باقات|(?:ال)?عروض"
                    + ")(?![\\p{L}\\d])");
    private static final Pattern HYBRID_SIGNAL = Pattern.compile(
            "(?<![\\p{L}\\d])(?:"
                    + "باقه|باقات|شريحه|سعر|اسعار|رخيص|ارخص|غالي|بيانات|انترنت|جيجا|جيجابايت"
                    + "|شراء|اشتري|اختيار|اختر|طلب|اطلب|توصيه|اقتراح|سفر|سياحه|خارج"
                    + ")(?![\\p{L}\\d])");
    private static final Pattern AVAILABILITY = Pattern.compile(
            "(?<![\\p{L}\\d])(?:هل\\s+(?:يوجد|توجد|يتوفر|تتوفر|لديكم|عندكم|متاح|متوفر)|متوفر|متاح|تغطي|تدعم)(?![\\p{L}\\d])");
    private static final Pattern SUPPORT = Pattern.compile(
            "(?<![\\p{L}\\d])(?:"
                    + "تثبيت|تنصيب|تفعيل|تشغيل\\s+(?:الشريحه|الخط|e-?sim)|اعدادات|تجوال(?:\\s+البيانات)?"
                    + "|لا\\s+(?:يعمل|تعمل|يوجد\\s+(?:انترنت|اتصال|اشاره|شبكه)|توجد\\s+(?:اشاره|شبكه|خدمه))"
                    + "|بدون\\s+(?:اشاره|انترنت|شبكه)|مشكله|خطا|مسح\\s+(?:رمز|qr)|باركود"
                    + "|متوافق|يدعم\\s+e-?sim|تدعم\\s+e-?sim|مقفل|مقفول|قفل\\s+(?:الشبكه|الجهاز|الشريحه)|استرداد"
                    + ")(?![\\p{L}\\d])");
    private static final Pattern REPEAT = Pattern.compile(
            "(?<![\\p{L}\\d])(?:عرض|اعاده\\s+عرض|ارني|اظهر)\\s+(?:القائمه|الباقات|الخيارات).{0,25}(?:مره\\s+اخري|مجددا|من\\s+جديد)(?![\\p{L}\\d])"
                    + "|(?<![\\p{L}\\d])اعد\\s+عرض\\s+(?:القائمه|الباقات)(?![\\p{L}\\d])");
    private static final Pattern YES = Pattern.compile(
            "^(?:نعم|اجل|ايوه|صحيح|موافق|تمام|حسنا|بالتاكيد|اؤكد|مؤكد)(?:\\s*(?:من فضلك|لو سمحت|شكرا))?(?:$|[ ,.!؟?;].*)");
    private static final Pattern NO = Pattern.compile(
            "^(?:لا|كلا|غير\\s+صحيح|لا\\s+اريد|لا\\s+اوافق|الغاء)(?:\\s*(?:من فضلك|لو سمحت|شكرا))?[.!؟?،,\\s]*$");
    private static final Pattern ACKNOWLEDGEMENT = Pattern.compile(
            "^(?:شكرا(?:\\s+جزيلا)?|فهمت|مفهوم|حسنا|تم|ممتاز|يعطيك\\s+العافيه|جزاك\\s+الله\\s+خيرا)[.!؟?،,\\s]*$");

    private static final Pattern PLURAL_CHOICE = Pattern.compile(
            "(?<![\\p{L}\\d])(?:(?:ال)?باقتين|(?:ال)?خيارين|(?:ال)?خطتين|(?:ال)?شريحتين|اول\\s+(?:باقتين|خيارين)|(?:2|اثنتين|اثنين|ثلاث)\\s+(?:باقات|خيارات|خطط))(?![\\p{L}\\d])");
    private static final Pattern CHOICE_VERB = Pattern.compile(
            "^(?:(?:حسنا|تمام|موافق|نعم|اذن|اذا|من\\s+فضلك|لو\\s+سمحت)[،,\\s]+)*"
                    + "(?:اختار|اخترت|اريد|اطلب|ساشتري|اشتري|ساخذ|اخذ|اؤكد|اكد|اعتمد|اعتماد|احجز|موافق\\s+علي)(?![\\p{L}])");
    private static final Pattern UNCONFIRMED = Pattern.compile(
            "[?؟]"
                    + "|(?<![\\p{L}\\d])(?:لا\\s+(?:اريد|اختار|اطلب|اشتري|اخذ)|ليس|ليست|الغاء|لو|اذا|او|كم\\s+(?:سعر|تكلفه)|بكم|ما\\s+سعر|كيف|هل|مقارنه|قارن|تفاصيل)(?![\\p{L}\\d])"
                    + "|(?<![\\p{L}\\d])(?:و|مع)\\s*(?:الباقه|الخيار|الثاني|الثانيه|الثالث|الثالثه|رقم\\s*[1-6])(?![\\p{L}\\d])");

    private static final String ORDINAL_WORD = "(?:الاولي|الاول|اولي|اول|الثانيه|الثاني|ثانيه|ثاني|الثالثه|الثالث|ثالثه|ثالث|الرابعه|الرابع|رابعه|رابع|الخامسه|الخامس|خامسه|خامس|السادسه|السادس|سادسه|سادس)";
    private static final Pattern ORDINAL = Pattern.compile(
            "(?<![\\p{L}\\d])(?:(?:ال)?(?:" + PLAN_WORDS + ")\\s*)?(" + ORDINAL_WORD + ")(?=\\s*(?:$|[,.;!؟?]|" + PLAN_WORDS + "|بسعر|بقيمه|بمبلغ|من\\s+فضلك|لو\\s+سمحت))"
                    + "|(?<![\\p{L}\\d])(?:ال)?(?:" + PLAN_WORDS + ")\\s*(?:رقم|#)?\\s*([1-6])(?!\\d|\\s*(?:يوما?|ايام|اسبوع|اسابيع|شهر|اشهر|شهور|جيجا|ميجا|gb|mb|tb|ريال|درهم|دينار|جنيه|دولار|يورو|usd|eur|vnd|sar|aed|qar|kwd|egp|mad))");
    private static final Pattern THIS_PLAN = Pattern.compile(
            "(?<![\\p{L}\\d])(?:هذه|تلك|هذا|ذلك)\\s*(?:الباقه|الخطه|الشريحه|الخيار|العرض)(?![\\p{L}\\d])");
    private static final Pattern BARE_ORDER = Pattern.compile(
            "^(?:(?:حسنا|تمام|موافق|نعم|اذن|من\\s+فضلك|لو\\s+سمحت)[،,\\s]+)*"
                    + "(?:اؤكد\\s+(?:الطلب|الشراء)|اريد\\s+(?:الطلب|الشراء)(?:\\s+الان)?|اطلب(?:ها)?\\s+الان|اعتماد\\s+الطلب|موافق\\s+علي\\s+الطلب|اتمام\\s+الطلب)"
                    + "(?:\\s*(?:من\\s+فضلك|لو\\s+سمحت|الان))?[.!؟?،,\\s]*$");
    private static final Pattern PRICE_CHOICE = Pattern.compile(
            "(?<![\\p{L}\\d])(?:بسعر|بقيمه|بمبلغ|سعر|ب)\\s*((?:vnd|usd|eur|gbp|cny|jpy|krw|sar|aed|qar|kwd|egp|mad|\\$|€|¥|£)\\s*)?([0-9]+(?:[.,][0-9]+)*)\\s*(dollars?|[a-z]{3}|[$€¥£])?(?![\\p{L}\\d])");

    private static final Set<String> SUPPORTED_CURRENCIES = Set.of(
            "VND", "USD", "EUR", "CHF", "BRL", "GBP", "CNY", "JPY", "KRW", "TWD", "HKD", "MXN",
            "SAR", "AED", "QAR", "KWD", "EGP", "MAD");

    public static final Map<String, String> PLACES = places();
    private static final Pattern PLACES_PATTERN = buildPlacesPattern();
    private static final Pattern DESTINATION_NEGATIONS = Pattern.compile(
            "(?<![\\p{L}\\d])(?:لا\\s+اريد|ليس\\s+الي|ليست\\s+الي|عدا|ما\\s+عدا|باستثناء|بدون|غير|دون)(?![\\p{L}\\d])");

    private ArabicSalesInput() { }

    public static boolean enabled(String text) {
        return text != null && ReplyLanguages.arabicEnabled() && ArabicLanguage.hasScript(text);
    }

    public static String normalizeDigits(String text) {
        if (text == null) return null;
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch >= '\u0660' && ch <= '\u0669') {
                out.append((char) ('0' + (ch - '\u0660')));
            } else if (ch >= '\u06F0' && ch <= '\u06F9') {
                out.append((char) ('0' + (ch - '\u06F0')));
            } else {
                out.append(ch);
            }
        }
        String digits = ARABIC_DECIMAL_BETWEEN_DIGITS.matcher(out.toString()).replaceAll(".");
        return ARABIC_THOUSANDS_BETWEEN_DIGITS.matcher(digits).replaceAll(",");
    }

    public static String digitsAndSeparators(String text) {
        if (text == null) return null;
        String cleaned = ArabicLanguage.cleanText(text);
        String normalized = normalizeDigits(cleaned);
        return normalized.replace('\u060C', ',')
                .replace('\u061B', ';')
                .replace('\u061F', '?')
                .replace('\u066A', '%');
    }

    public static String formatDays(int days) {
        if (days == 1) return "يوم واحد";
        if (days == 2) return "يومان";
        if (days >= 3 && days <= 10) return days + " أيام";
        return days + " يوماً";
    }

    public static boolean hasHijriDate(String text) {
        if (text == null || text.isBlank() || !ReplyLanguages.arabicEnabled()) return false;
        String preTatweel = normalizeDigits(Normalizer.normalize(text, Normalizer.Form.NFKC));
        if (HIJRI_TATWEEL_HA.matcher(preTatweel).find()) return true;
        String closed = closedKey(text);
        return HIJRI_MARKERS.matcher(closed).find();
    }

    public static boolean hasNonGregorianCalendar(String text) {
        return hasHijriDate(text);
    }

    public static boolean mentionsDate(String text) {
        if (!enabled(text) && !hasHijriDate(text)) return false;
        if (hasHijriDate(text)) return true;
        String closed = closedKey(text);
        return GREGORIAN_FULL_DATE.matcher(closed).find() || GREGORIAN_PARTIAL_OR_VAGUE_DATE.matcher(closed).find();
    }

    public static String dates(String text) {
        if (!enabled(text)) return text;
        if (hasHijriDate(text)) return text;
        String closed = closedKey(text);
        String converted = GREGORIAN_FULL_DATE.matcher(closed).replaceAll(match -> {
            int month = gregorianMonth(match.group(2));
            if (month < 1) return match.group();
            return "%s-%02d-%02d".formatted(match.group(3), month, Integer.parseInt(match.group(1)));
        });
        return converted
                .replaceAll("(?<![\\p{L}\\d])[وف]?(?:تاريخ\\s+(?:السفر|المغادره|الذهاب|الانطلاق)|اسافر|اغادر|السفر|المغادره|الذهاب|الانطلاق)(?![\\p{L}\\d])", " depart ")
                .replaceAll("(?<![\\p{L}\\d])[وف]?(?:تاريخ\\s+(?:العوده|الرجوع|الاياب)|اعود|ارجع|العوده|الرجوع|الاياب)(?![\\p{L}\\d])", " return ")
                .replaceAll("(?<![\\p{L}\\d])(?:غدا|بعد\\s+غد|الاسبوع\\s+(?:القادم|الجاي|المقبل)|الشهر\\s+(?:القادم|الجاي|المقبل)|نهايه\\s+الاسبوع)(?![\\p{L}\\d])", " tomorrow ");
    }

    public static boolean ambiguousDuration(String text) {
        if (!enabled(text)) return false;
        String closed = closedKey(text);
        return AMBIGUOUS_RANGE.matcher(closed).find()
                || AMBIGUOUS_DUAL_RANGE.matcher(closed).find()
                || AMBIGUOUS_HALF.matcher(closed).find()
                || AMBIGUOUS_VAGUE.matcher(closed).find();
    }

    public static String durations(String text) {
        if (!enabled(text)) return text;
        String value = closedKey(text);
        value = AMBIGUOUS_RANGE.matcher(value).replaceAll(m -> {
            Integer left = number(m.group(1));
            Integer right = number(m.group(2));
            if (left == null || right == null) return m.group();
            return " " + left + "-" + right + " " + englishUnit(m.group(3), 2) + " ";
        });
        value = AMBIGUOUS_DUAL_RANGE.matcher(value).replaceAll(m -> {
            String grp = m.group();
            String unit = grp.contains("اسبوع") ? "weeks" : grp.contains("شهر") ? "months" : "days";
            return " 1-2 " + unit + " ";
        });
        value = AMBIGUOUS_HALF.matcher(value).replaceAll(m -> {
            String unit = m.group(1) != null ? m.group(1) : m.group(2);
            String en = englishUnit(unit, 1);
            return m.group(1) != null ? " half a " + en + " " : " " + en + " and a half ";
        });
        value = AMBIGUOUS_VAGUE.matcher(value).replaceAll(m -> {
            String grp = m.group();
            if (grp.contains("اسبوع") || grp.contains("اسابيع")) return " several weeks ";
            if (grp.contains("شهر") || grp.contains("اشهر") || grp.contains("شهور")) return " several months ";
            return " several days ";
        });
        value = DUAL_DURATION.matcher(value).replaceAll(m -> switch (m.group(1)) {
            case "اسبوعان", "اسبوعين" -> " 2 weeks ";
            case "شهران", "شهرين" -> " 2 months ";
            default -> " 2 days ";
        });
        value = EXPLICIT_DURATION.matcher(value).replaceAll(m -> {
            Integer count = number(m.group(1));
            if (count == null) return m.group();
            return " " + count + " " + englishUnit(m.group(2), count) + " ";
        });
        value = SINGULAR_DURATION.matcher(value).replaceAll(m -> " 1 " + englishUnit(m.group(1), 1) + " ");
        return value.replaceAll("\\s+", " ").strip();
    }

    public static String dataUnits(String text) {
        if (text == null || !ReplyLanguages.arabicEnabled()) return text;
        if (!ArabicLanguage.hasScript(text) && !ARABIC_INDIC_DIGIT.matcher(text).find()) return text;
        String value = closedKey(text);
        value = DATA_WORD_QUANTITY.matcher(value).replaceAll(m -> {
            Integer n = number(m.group(1));
            return n == null ? m.group() : n + " ";
        });
        value = DATA_UNIT.matcher(value).replaceAll(m -> {
            String u = m.group(1);
            if (u.startsWith("جيجا") || u.startsWith("غيغا")) return " gb ";
            if (u.startsWith("ميجا") || u.startsWith("ميغا")) return " mb ";
            return " tb ";
        });
        value = DATA_DAILY.matcher(value).replaceAll(" daily ");
        return DATA_UNLIMITED.matcher(value).replaceAll(" unlimited data ");
    }

    public static String maskLanguageMentions(String text) {
        if (text == null || text.isEmpty()) return text;
        return LANGUAGE_MENTIONS.matcher(text).replaceAll(m -> " ".repeat(m.group().length()));
    }

    public static String destinations(String text) {
        if (!enabled(text)) return text;
        String masked = maskLanguageMentions(digitsAndSeparators(text));
        String closed = ArabicLanguage.foldClosedKey(masked).toLowerCase(Locale.ROOT);
        closed = DESTINATION_NEGATIONS.matcher(closed).replaceAll(" not ");
        var matcher = PLACES_PATTERN.matcher(closed);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String rawMatch = matcher.group();
            String prefix = matcher.group(1) == null ? "" : matcher.group(1);
            String key = matcher.group(2);
            String code = PLACES.get(key);
            if (code == null && key.startsWith("لل")) {
                code = PLACES.get("ا" + key.substring(1));
            }
            if (code == null || isGuardedPlace(closed, matcher.start(), matcher.end(), key)) {
                matcher.appendReplacement(result, Matcher.quoteReplacement(rawMatch));
            } else {
                String keptPrefix = prefix.isEmpty() ? "" : prefix + " ";
                matcher.appendReplacement(result, Matcher.quoteReplacement(" " + keptPrefix + code + " "));
            }
        }
        matcher.appendTail(result);
        return result.toString().replaceAll("\\s+", " ").strip();
    }

    public static String money(String text) {
        if (text == null || !ReplyLanguages.arabicEnabled()) return text;
        if (text.indexOf('\uFDFC') >= 0) {
            return UNCONFIRMED_CURRENCY;
        }
        if (!ArabicLanguage.hasScript(text) && !ARABIC_INDIC_DIGIT.matcher(text).find()) {
            return text;
        }
        String value = closedKey(text);
        value = CURRENCY_SAR.matcher(value).replaceAll(" sar ");
        value = CURRENCY_AED.matcher(value).replaceAll(" aed ");
        value = CURRENCY_QAR.matcher(value).replaceAll(" qar ");
        value = CURRENCY_KWD.matcher(value).replaceAll(" kwd ");
        value = CURRENCY_EGP.matcher(value).replaceAll(" egp ");
        value = CURRENCY_MAD.matcher(value).replaceAll(" mad ");
        value = CURRENCY_USD.matcher(value).replaceAll(" usd ");
        value = CURRENCY_EUR.matcher(value).replaceAll(" eur ");
        value = CURRENCY_GBP.matcher(value).replaceAll(" gbp ");
        value = CURRENCY_VND.matcher(value).replaceAll(" vnd ");
        value = CURRENCY_JPY.matcher(value).replaceAll(" jpy ");
        value = CURRENCY_KRW.matcher(value).replaceAll(" krw ");
        value = CURRENCY_CNY.matcher(value).replaceAll(" cny ");
        if (BARE_AMBIGUOUS_CURRENCY.matcher(value).find()) {
            return UNCONFIRMED_CURRENCY;
        }
        value = BARE_DOLLAR.matcher(value).replaceAll(" dollars ");
        value = value
                .replaceAll("(?<![\\p{L}\\d])(?:ب?ميزانيه(?:\\s+(?:لا\\s+(?:تتجاوز|تزيد\\s+عن)|اقل\\s+من|تحت|بحد\\s+اقصي|حتي))?)(?![\\p{L}\\d])", " budget ")
                .replaceAll("(?<![\\p{L}\\d])(?:لا\\s+(?:يتجاوز|تتجاوز|يزيد|تزيد)\\s+عن|بحد\\s+اقصي|حد\\s+اقصي|اقل\\s+من|تحت|حتي)(?![\\p{L}\\d])", " under ");
        return value.replaceAll("\\s+", " ").strip();
    }

    public static boolean isProduct(String text) {
        return enabled(text) && PRODUCT.matcher(closedKey(text)).find();
    }

    public static boolean wantsAdvice(String text) {
        return enabled(text) && SALES.matcher(closedKey(text)).find();
    }

    public static boolean hybridSignal(String text) {
        return enabled(text) && (HYBRID_SIGNAL.matcher(closedKey(text)).find() || wantsAdvice(text));
    }

    public static boolean availability(String text) {
        return isProduct(text) && AVAILABILITY.matcher(closedKey(text)).find();
    }

    public static boolean support(String text) {
        return enabled(text) && SUPPORT.matcher(closedKey(text)).find();
    }

    public static boolean asksToListAgain(String text) {
        return enabled(text) && REPEAT.matcher(closedKey(text)).find();
    }

    public static boolean greeting(String text) {
        return enabled(text) && ArabicLanguage.isGreeting(text);
    }

    public static boolean yes(String text) {
        return enabled(text) && YES.matcher(closedKey(text).strip()).matches();
    }

    public static boolean no(String text) {
        return enabled(text) && NO.matcher(closedKey(text).strip()).matches();
    }

    public static boolean acknowledgement(String text) {
        return enabled(text) && ACKNOWLEDGEMENT.matcher(closedKey(text).strip()).matches();
    }

    public static Integer bareDays(String text) {
        if (text == null || !ReplyLanguages.arabicEnabled()) return null;
        if (!ArabicLanguage.hasScript(text) && !ARABIC_INDIC_DIGIT.matcher(text).find()) return null;
        String value = closedKey(text).strip()
                .replaceFirst("^(?:نعم|اجل|موافق|تمام|حسنا)[،,.!\\s]+", "")
                .replaceFirst("\\s*(?:من فضلك|لو سمحت|شكرا)[.!؟?،,\\s]*$", "")
                .replaceAll("[.!؟?،,\\s]+$", "")
                .strip();
        if (value.equals("يومان") || value.equals("يومين")) return 2;
        return value.matches(NUM_OR_WORD) ? number(value) : null;
    }

    public static boolean destinationOnly(String text) {
        if (!enabled(text)) return false;
        String closed = closedKey(maskLanguageMentions(digitsAndSeparators(text))).strip();
        if (closed.isEmpty()) return false;
        var match = Pattern.compile(
                "^(?:(?:الي|ل|في)\\s+)?(?:دوله\\s+|بلد\\s+)?" + PLACES_PATTERN.pattern()
                        + "(?:\\s*(?:من فضلك|لو سمحت|شكرا))?[.!؟?،,\\s]*$")
                .matcher(closed);
        if (!match.matches()) return false;
        String key = match.group(2);
        return !isGuardedPlace(closed, match.start(2), match.end(2), key);
    }

    public static Integer ordinal(String text) {
        if (!enabled(text)) return null;
        String closed = closedKey(text);
        if (PLURAL_CHOICE.matcher(closed).find()) return null;
        var match = ORDINAL.matcher(closed);
        if (!match.find()) return null;
        if (match.group(2) != null) return Integer.valueOf(match.group(2));
        return switch (match.group(1)) {
            case "الاول", "الاولي", "اول", "اولي" -> 1;
            case "الثاني", "الثانيه", "ثاني", "ثانيه" -> 2;
            case "الثالث", "الثالثه", "ثالث", "ثالثه" -> 3;
            case "الرابع", "الرابعه", "رابع", "رابعه" -> 4;
            case "الخامس", "الخامسه", "خامس", "خامسه" -> 5;
            default -> 6;
        };
    }

    public static boolean hasChoiceVerb(String text) {
        return enabled(text) && CHOICE_VERB.matcher(closedKey(text).strip()).find();
    }

    public static boolean isUnconfirmed(String text) {
        return enabled(text) && UNCONFIRMED.matcher(closedKey(text).strip()).find();
    }

    public static boolean confirmedChoice(String text) {
        if (!enabled(text)) return false;
        String closed = closedKey(text).strip();
        return CHOICE_VERB.matcher(closed).find()
                && !UNCONFIRMED.matcher(closed).find()
                && !PLURAL_CHOICE.matcher(closed).find()
                && ORDINAL.matcher(closed).results().limit(2).count() < 2;
    }

    public static boolean bareOrder(String text) {
        return confirmedChoice(text) && BARE_ORDER.matcher(closedKey(text).strip()).matches();
    }

    public static boolean thisPlan(String text) {
        return enabled(text) && THIS_PLAN.matcher(closedKey(text)).find();
    }

    public static ProductSelection.PriceChoice priceChoice(String text) {
        if (!confirmedChoice(text)) return null;
        String converted = money(text);
        if (UNCONFIRMED_CURRENCY.equals(converted) || converted.contains(UNCONFIRMED_CURRENCY)) {
            return new ProductSelection.PriceChoice(null, null);
        }
        var match = PRICE_CHOICE.matcher(converted);
        if (!match.find()) return null;
        String prefix = match.group(1) == null ? null : match.group(1).strip();
        String numberToken = match.group(2);
        String suffix = match.group(3) == null ? null : match.group(3).strip();
        if (match.find()) return new ProductSelection.PriceChoice(null, null);
        String rawCurrency = suffix != null ? suffix : prefix;
        String currency = mapPriceCurrency(rawCurrency);
        BigDecimal amount = parseAmount(numberToken);
        if (amount == null || currency == null) {
            return new ProductSelection.PriceChoice(null, null);
        }
        return new ProductSelection.PriceChoice(amount, currency);
    }

    public static Integer number(String token) {
        if (token == null || token.isBlank()) return null;
        String cleaned = closedKey(token).strip().replaceAll("\\s+", " ");
        if (cleaned.matches("\\d{1,4}")) return Integer.valueOf(cleaned);
        return NUMBERS.get(cleaned);
    }

    private static String closedKey(String text) {
        return ArabicLanguage.foldClosedKey(digitsAndSeparators(text == null ? "" : text)).toLowerCase(Locale.ROOT);
    }

    private static String englishUnit(String unit, int count) {
        if (unit.startsWith("اسبوع") || unit.startsWith("اسابيع")) {
            return count == 1 ? "week" : "weeks";
        }
        if (unit.startsWith("شهر") || unit.startsWith("اشهر") || unit.startsWith("شهور")) {
            return count == 1 ? "month" : "months";
        }
        return count == 1 ? "day" : "days";
    }

    private static int gregorianMonth(String token) {
        int idx = GREGORIAN_MSA_MONTHS.indexOf(token);
        if (idx >= 0) return idx + 1;
        idx = GREGORIAN_MSA_ALT_MONTHS.indexOf(token);
        if (idx >= 0) return idx + 1;
        idx = GREGORIAN_LEVANTINE_MONTHS.indexOf(token);
        return idx >= 0 ? idx + 1 : -1;
    }

    private static boolean isGuardedPlace(String text, int start, int end, String key) {
        String before = text.substring(0, start);
        String after = text.substring(end);
        if ("قطر".equals(key)) {
            return before.matches("(?s).*نصف\\s+$") || after.matches("(?s)^\\s+(?:الدائره|الاطار).*");
        }
        if ("عمان".equals(key)) {
            return before.matches("(?s).*ريال\\s+$");
        }
        return false;
    }

    private static String mapPriceCurrency(String token) {
        if (token == null || token.isBlank()) return null;
        String lower = token.toLowerCase(Locale.ROOT);
        if ("€".equals(lower)) return "EUR";
        if ("¥".equals(lower)) return "JPY";
        if ("£".equals(lower)) return "GBP";
        String upper = lower.toUpperCase(Locale.ROOT);
        return SUPPORTED_CURRENCIES.contains(upper) ? upper : null;
    }

    private static BigDecimal parseAmount(String token) {
        if (token == null || token.isBlank()) return null;
        try {
            String number = token;
            if (number.matches("\\d{1,3}(,\\d{3})+(\\.\\d{1,4})?")) number = number.replace(",", "");
            else if (number.matches("\\d{1,3}(\\.\\d{3})+(,\\d{1,2})?")) number = number.replace(".", "").replace(',', '.');
            else if (number.matches("\\d+,\\d{1,2}")) number = number.replace(',', '.');
            else if (number.indexOf(',') >= 0) return null;
            BigDecimal amount = new BigDecimal(number);
            return amount.signum() < 0 || amount.precision() > 30 ? null : amount;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static Pattern buildPlacesPattern() {
        List<String> keys = PLACES.keySet().stream()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList();
        StringBuilder alternations = new StringBuilder();
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) alternations.append('|');
            String key = keys.get(i);
            alternations.append(Pattern.quote(key));
            if (key.startsWith("ال")) {
                alternations.append('|').append(Pattern.quote("ل" + key.substring(1)));
            }
        }
        return Pattern.compile("(?<![\\p{L}\\d])([وفبلك])?(" + alternations + ")(?![\\p{L}\\d])");
    }

    private static Map<String, Integer> numbers() {
        Map<String, Integer> map = new LinkedHashMap<>();
        map.put("صفر", 0);
        map.put("واحد", 1); map.put("واحده", 1);
        map.put("اثنان", 2); map.put("اثنين", 2); map.put("اثنتان", 2); map.put("اثنتين", 2);
        map.put("ثلاث", 3); map.put("ثلاثه", 3);
        map.put("اربع", 4); map.put("اربعه", 4);
        map.put("خمس", 5); map.put("خمسه", 5);
        map.put("ست", 6); map.put("سته", 6);
        map.put("سبع", 7); map.put("سبعه", 7);
        map.put("ثمان", 8); map.put("ثماني", 8); map.put("ثمانيه", 8);
        map.put("تسع", 9); map.put("تسعه", 9);
        map.put("عشر", 10); map.put("عشره", 10);
        map.put("احد عشر", 11); map.put("احدي عشره", 11);
        map.put("اثنا عشر", 12); map.put("اثني عشر", 12); map.put("اثنتا عشره", 12); map.put("اثنتي عشره", 12);
        map.put("ثلاثه عشر", 13); map.put("ثلاث عشره", 13);
        map.put("اربعه عشر", 14); map.put("اربع عشره", 14);
        map.put("خمسه عشر", 15); map.put("خمس عشره", 15);
        map.put("سته عشر", 16); map.put("ست عشره", 16);
        map.put("سبعه عشر", 17); map.put("سبع عشره", 17);
        map.put("ثمانيه عشر", 18); map.put("ثماني عشره", 18);
        map.put("تسعه عشر", 19); map.put("تسع عشره", 19);
        map.put("عشرون", 20); map.put("عشرين", 20);
        String[] unitsMasculine = {"", "واحد", "اثنان", "ثلاثه", "اربعه", "خمسه", "سته", "سبعه", "ثمانيه", "تسعه"};
        String[] unitsOblique = {"", "واحد", "اثنين", "ثلاث", "اربع", "خمس", "ست", "سبع", "ثمان", "تسع"};
        String[] unitsFem = {"", "احدي", "اثنتان", "ثلاث", "اربع", "خمس", "ست", "سبع", "ثمان", "تسع"};
        for (int u = 1; u <= 9; u++) {
            map.put(unitsMasculine[u] + " وعشرون", 20 + u);
            map.put(unitsMasculine[u] + " وعشرين", 20 + u);
            map.put(unitsOblique[u] + " وعشرون", 20 + u);
            map.put(unitsOblique[u] + " وعشرين", 20 + u);
            map.put(unitsFem[u] + " وعشرون", 20 + u);
            map.put(unitsFem[u] + " وعشرين", 20 + u);
        }
        map.put("واحده وعشرون", 21); map.put("واحده وعشرين", 21);
        map.put("اثنتين وعشرون", 22); map.put("اثنتين وعشرين", 22);
        map.put("ثلاثون", 30); map.put("ثلاثين", 30);
        map.put("واحد وثلاثون", 31); map.put("واحد وثلاثين", 31);
        map.put("احدي وثلاثون", 31); map.put("احدي وثلاثين", 31);
        map.put("واحده وثلاثون", 31); map.put("واحده وثلاثين", 31);
        return Map.copyOf(map);
    }

    private static Map<String, String> places() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("فيتنام", "vietnam");
        map.put("اليابان", "japan");
        map.put("كوريا الجنوبيه", "south korea");
        map.put("كوريا", "south korea");
        map.put("الصين", "china");
        map.put("الولايات المتحده الامريكيه", "united states");
        map.put("الولايات المتحده", "united states");
        map.put("امريكا", "united states");
        map.put("تايلاند", "thailand");
        map.put("تايلند", "thailand");
        map.put("تايوان", "taiwan");
        map.put("هونغ كونغ", "hong kong");
        map.put("هونج كونج", "hong kong");
        map.put("سنغافوره", "singapore");
        map.put("ماليزيا", "malaysia");
        map.put("اندونيسيا", "indonesia");
        map.put("الهند", "india");
        map.put("الفلبين", "philippines");
        map.put("كمبوديا", "cambodia");
        map.put("لاوس", "laos");
        map.put("استراليا", "australia");
        map.put("نيوزيلندا", "new zealand");
        map.put("كندا", "canada");
        map.put("فرنسا", "france");
        map.put("المانيا", "germany");
        map.put("المملكه المتحده", "united kingdom");
        map.put("بريطانيا", "united kingdom");
        map.put("انجلترا", "united kingdom");
        map.put("اسبانيا", "spain");
        map.put("ايطاليا", "italy");
        map.put("سويسرا", "switzerland");
        map.put("روسيا", "russia");
        map.put("تركيا", "turkey");
        map.put("هولندا", "netherlands");
        map.put("البرتغال", "portugal");
        map.put("اليونان", "greece");
        map.put("النمسا", "austria");
        map.put("بلجيكا", "belgium");
        map.put("الامارات العربيه المتحده", "united arab emirates");
        map.put("الامارات", "united arab emirates");
        map.put("المملكه العربيه السعوديه", "saudi arabia");
        map.put("السعوديه", "saudi arabia");
        map.put("قطر", "qatar");
        map.put("الكويت", "kuwait");
        map.put("مصر", "egypt");
        map.put("المغرب", "morocco");
        map.put("البحرين", "bahrain");
        map.put("سلطنه عمان", "oman");
        map.put("عمان", "oman");
        map.put("الاردن", "jordan");
        return Map.copyOf(map);
    }
}
