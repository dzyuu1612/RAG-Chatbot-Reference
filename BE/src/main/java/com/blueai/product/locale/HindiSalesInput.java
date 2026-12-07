package com.blueai.product.locale;

import com.blueai.product.pipeline.tier1.ProductBudgetInput;
import com.blueai.product.pipeline.tier1.ProductSelection;
import com.blueai.rag.chat.locale.languages.HindiLanguage;
import com.blueai.rag.chat.locale.ReplyLanguages;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Recognizes Hindi (hi-IN) sales fields, Indian numbering (1,00,000 / lakh / crore), and calendar guards. */
public final class HindiSalesInput {
    public static final String UNCONFIRMED_CURRENCY = " blueai_unconfirmed_hindi_currency ";

    private static final String WB_START = "(?<![\\p{L}\\p{M}\\p{N}])";
    private static final String WB_END = "(?![\\p{L}\\p{M}\\p{N}])";
    private static final String PLAN = "(?:प्लान|पैकेज|विकल्प|ऑप्शन)";
    private static final String POLITE = "(?:जी|कृपया|सर|मैम)";

    private static final Map<String, Integer> CARDINALS = Map.ofEntries(
            Map.entry("शून्य", 0),
            Map.entry("एक", 1), Map.entry("दो", 2), Map.entry("तीन", 3), Map.entry("चार", 4),
            Map.entry("पाँच", 5), Map.entry("पांच", 5),
            Map.entry("छह", 6), Map.entry("छः", 6), Map.entry("छे", 6),
            Map.entry("सात", 7), Map.entry("आठ", 8), Map.entry("नौ", 9), Map.entry("दस", 10),
            Map.entry("ग्यारह", 11), Map.entry("बारह", 12), Map.entry("तेरह", 13), Map.entry("चौदह", 14),
            Map.entry("पंद्रह", 15), Map.entry("पन्द्रह", 15),
            Map.entry("सोलह", 16), Map.entry("सत्रह", 17), Map.entry("अठारह", 18), Map.entry("उन्नीस", 19),
            Map.entry("बीस", 20), Map.entry("इक्कीस", 21), Map.entry("बाईस", 22), Map.entry("तेईस", 23),
            Map.entry("चौबीस", 24), Map.entry("पच्चीस", 25), Map.entry("छब्बीस", 26), Map.entry("सत्ताईस", 27),
            Map.entry("अट्ठाईस", 28), Map.entry("उन्तीस", 29), Map.entry("उनतीस", 29),
            Map.entry("तीस", 30), Map.entry("इकतीस", 31),
            Map.entry("सौ", 100), Map.entry("हज\u093Cार", 1000), Map.entry("हजार", 1000),
            Map.entry("लाख", 100_000), Map.entry("lakh", 100_000), Map.entry("lac", 100_000),
            Map.entry("करोड\u093C", 10_000_000), Map.entry("crore", 10_000_000), Map.entry("cr", 10_000_000)
    );

    private static final String CARDINAL_1_TO_31 =
            "इकतीस|तीस|उन्तीस|उनतीस|अट्ठाईस|सत्ताईस|छब्बीस|पच्चीस|चौबीस|तेईस|बाईस|इक्कीस|बीस"
                    + "|उन्नीस|अठारह|सत्रह|सोलह|पंद्रह|पन्द्रह|चौदह|तेरह|बारह|ग्यारह"
                    + "|दस|नौ|आठ|सात|छह|छः|छे|पाँच|पांच|चार|तीन|दो|एक";

    private static final String DAY_NUMBER = "(?:" + CARDINAL_1_TO_31 + "|[0-9]{1,4})";

    private static final Pattern DURATION = Pattern.compile(
            "(?<![\\p{L}\\p{M}\\p{N}.,/-])(" + DAY_NUMBER + ")\\s*(दिन(?:ों)?|हफ\u093C्त[ाे]|हफ्त[ाे]|सप्ताह|महीन[ाे]|माह)" + WB_END);

    private static final Pattern AMBIGUOUS_DURATION = Pattern.compile(
            "(?<![\\p{L}\\p{M}\\p{N}.,/-])" + DAY_NUMBER + "\\s*(?:दिन(?:ों)?|हफ\u093C्त[ाे]|हफ्त[ाे]|सप्ताह|महीन[ाे]|माह)?\\s*(?:से|या|अथवा|[-–—~])\\s*"
                    + DAY_NUMBER + "\\s*(?:दिन(?:ों)?|हफ\u093C्त[ाे]|हफ्त[ाे]|सप्ताह|महीन[ाे]|माह)" + WB_END
                    + "|" + WB_START + "(?:लगभग|करीब|क\u093Cरीब|तकरीबन)\\s*" + DAY_NUMBER + "\\s*(?:दिन(?:ों)?|हफ\u093C्त[ाे]|हफ्त[ाे]|सप्ताह|महीन[ाे]|माह)" + WB_END
                    + "|" + WB_START + "(?:आधा|आधे|डेढ\u093C|ढाई)\\s*(?:दिन|हफ\u093C्ता|हफ्ता|सप्ताह|महीना|माह)" + WB_END
                    + "|" + WB_START + "(?:कुछ|दो[\\s-]तीन|दो\\s+चार|थोड\u093Cे)\\s*(?:दिन(?:ों)?|हफ\u093C्त[ाे]|हफ्त[ाे]|सप्ताह|महीन[ाे]|माह)" + WB_END);

    private static final Pattern NON_GREGORIAN_CALENDAR = Pattern.compile(
            WB_START + "(?:वि\\.?\\s*सं\\.?|विक्रम\\s*संवत(?:्)?|शक\\s*संवत(?:्)?|हिजरी)" + WB_END);

    private static final Pattern DATE = Pattern.compile(
            WB_START + "(?:तारीख\u093C?\\s*[0-9]+|दिनांक\\s*[0-9]+|कल|परसों|अगले\\s*(?:हफ\u093C्ते|हफ्ते|सप्ताह|महीने)"
                    + "|जनवरी|फ\u093Cरवरी|फरवरी|मार्च|अप्रैल|मई|जून|जुलाई|अगस्त|सितंबर|सितम्बर|अक्टूबर|अक्तूबर|नवंबर|नवम्बर|दिसंबर|दिसम्बर)" + WB_END);

    private static final String NON_MONEY_UNITS =
            "(?:दिन(?:ों)?|हफ\u093C्त[ाे]|हफ्त[ाे]|सप्ताह|महीन[ाे]|माह|जीबी|एमबी|टीबी|gb|mb|tb|लोग(?:ों)?|व्यक्ति|यात्री|ई-?सिम|सिम)";

    private static final Pattern INDIAN_GROUPING = Pattern.compile(
            "(?<![\\d.,])\\d{1,2}(?:,\\d{2})+,\\d{3}(?:\\.\\d{1,4})?(?!\\s*" + NON_MONEY_UNITS + ")(?![\\d.,])");

    private static final Pattern WESTERN_GROUPING_MONEY = Pattern.compile(
            "(?<![\\d.,])\\d{1,3}(?:,\\d{3})+(?:\\.\\d{1,4})?(?=\\s*(?:₹|inr|usd|eur|gbp|jpy|krw|cny|vnd|रुपये|रुपए|रुपया|रु\\.?|डॉलर|यूरो|पाउंड|येन|वॉन|वोन|युआन|दोंग))");

    private static final Pattern MULTIPLIER = Pattern.compile(
            "(?<![\\p{L}\\p{M}\\p{N}.,])(?:(\\d+(?:\\.\\d+)?)|(" + CARDINAL_1_TO_31 + "))\\s*"
                    + "(करोड\u093C|crore|cr|लाख|lakh|lac|हज\u093Cार|हजार|सौ)" + WB_END
                    + "(?!\\s*(?:दिन(?:ों)?|हफ\u093C्त[ाे]|हफ्त[ाे]|सप्ताह|महीन[ाे]|माह|जीबी|एमबी|टीबी|gb|mb|tb|लोग(?:ों)?|व्यक्ति|यात्री|ई-?सिम|सिम))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern NON_INR_RUPEE = Pattern.compile(
            WB_START + "(?:(?:नेपाली|पाकिस्तानी|श्रीलंकाई|मॉरीशस|सेशेल्स)\\s*(?:रुपये|रुपए|रुपया)|रुपिया)" + WB_END);

    private static final Pattern POSTFIX_LIMIT = Pattern.compile(
            "(\\d+(?:\\.\\d+)?\\s*(?:inr|usd|eur|gbp|jpy|krw|cny|vnd|dollars))\\s*(?:से\\s*कम|से\\s*नीचे|के\\s*अंदर|के\\s*भीतर|तक)" + WB_END);

    private static final Pattern SUPPORT = Pattern.compile(
            WB_START + "(?:इंस्टॉल|सेटअप|एक्टिवेट|सक्रिय|रोमिंग|डेटा\\s*रोमिंग|स्कैन|क्यूआर|रिफंड|कंपैटिबल|सपोर्ट\\s*करता"
                    + "|सिग्नल\\s*नहीं|नेटवर्क\\s*नहीं|काम\\s*नहीं\\s*कर|कनेक्ट\\s*नहीं|इंटरनेट\\s*नहीं"
                    + "|लॉक|करियर\\s*लॉक|सिम\\s*लॉक)" + WB_END
                    + "|(?:आइफ\u093Cोन|आइफोन|फ\u093Cोन|फोन|मोबाइल|डिवाइस).{0,24}(?:सपोर्ट|कंपैटिबल|लॉक|चलेगा)");

    private static final Pattern SALES = Pattern.compile(
            WB_START + "(?:खरीदना|खरीदें|खरीदूं|खरीदूँ|लेना|सुझाएं|सुझाव|बताएं|बताइए|ढूँढ|यात्रा|घूमने|जाना|जा\\s*रहा|जा\\s*रहे"
                    + "|कीमत|किफ\u093Cायती|सस्ता|सस्ते|सस्ती|ऑफ\u093Cर|ऑफर|" + PLAN + "|चाहिए)" + WB_END);

    private static final Pattern HYBRID_SIGNAL = Pattern.compile(
            WB_START + "(?:प्लान|पैकेज|कीमत|महंगा|सस्ता|डेटा|इंटरनेट|खरीद|चुन|ऑर्डर|सुझाव|यात्रा|विदेश|जीबी|ई-?सिम)" + WB_END);

    private static final Pattern AVAILABILITY = Pattern.compile(
            "(?:क्या\\s+)?(?:आपके\\s+पास\\s+)?(?:e-?sim|ई-?सिम|सिम|" + PLAN + ").{0,35}(?:उपलब्ध\\s*है|मिल(?:ता|ती|ेगा|ेगी|ते)?\\s*है?|चलेगा|काम\\s*करेगा)(?:\\s*क्या)?"
                    + "|" + WB_START + "(?:उपलब्ध\\s*है|मिल\\s*सकता\\s*है|है\\s*क्या)" + WB_END);

    private static final Pattern PRODUCT = Pattern.compile(
            "(?<![\\p{L}\\p{M}\\p{N}])(?:e-?sim|ई-?सिम|सिम|" + PLAN + ")" + WB_END);

    private static final Pattern CHOICE = Pattern.compile(
            WB_START + "(?:ऑर्डर\\s*(?:करता\\s*हूँ|करती\\s*हूँ|करें|कर\\s*दें|करना\\s*चाहता\\s*हूँ|करना\\s*चाहती\\s*हूँ|कन्फ\u093Cर्म\\s*करें|कन्फर्म\\s*करें)"
                    + "|खरीदना\\s*चाहता\\s*हूँ|खरीदना\\s*चाहती\\s*हूँ|खरीदूँगा|खरीदूँगी"
                    + "|लेना\\s*चाहता\\s*हूँ|लेना\\s*चाहती\\s*हूँ|चुनता\\s*हूँ|चुनती\\s*हूँ|चुनें|लेता\\s*हूँ|लेती\\s*हूँ|लूँगा|लूँगी"
                    + "|बुक\\s*करें|कन्फ\u093Cर्म\\s*करें|कन्फर्म\\s*करें|चाहिए|लें)" + WB_END);

    private static final Pattern UNCONFIRMED = Pattern.compile(
            "[?？]|" + WB_START + "(?:नहीं|नही|मत|रद्द|अगर|यदि|मान\\s*लीजिए|या|अथवा|कितना|कितने|कितनी|क्या|कैसे|तुलना|जानकारी|देखना|चाहता\\s*था|चाहती\\s*थी)" + WB_END
                    + "|(?:और|तथा|दोनों)\\s*(?:पहला|दूसरा|तीसरा|चौथा|" + PLAN + ")");

    private static final String ORDINAL_WORDS =
            "पहला|पहली|पहले|दूसरा|दूसरी|दूसरे|तीसरा|तीसरी|तीसरे|चौथा|चौथी|चौथे|पाँचवाँ|पांचवां|पाँचवा|पांचवा|छठा|छठी|छठे";

    private static final Pattern ORDINAL = Pattern.compile(
            WB_START + "(?:(" + ORDINAL_WORDS + ")|(?:" + PLAN + "|नंबर|#)\\s*(?:नंबर\\s*)?([1-9][0-9]?|एक|दो|तीन|चार|पाँच|पांच|छह))"
                    + "(?![0-9.,]|\\s*(?:दिन(?:ों)?|हफ\u093C्त|हफ्त|सप्ताह|महीन|लोग|व्यक्ति|सिम|gb|mb|tb|जीबी|एमबी|टीबी|inr|usd|eur|vnd|रुपये|रुपए|रुपया))" + WB_END);

    private static final Pattern THIS = Pattern.compile(
            WB_START + "(?:यह|ये|वह|वो|यही|इसी|उसी)\\s*(?:" + PLAN + "|ई-?सिम|सिम|एक)" + WB_END);

    private static final Pattern PRICE_CLAUSE = Pattern.compile(
            "((?:₹|inr|usd|eur|gbp|cny|jpy|krw|vnd|\\$|€|¥|£)\\s*[0-9]+(?:[.,][0-9]+)*(?:\\s*(?:करोड\u093C|crore|cr|लाख|lakh|lac|हज\u093Cार|हजार|सौ))?"
                    + "|(?:[0-9]+(?:[.,][0-9]+)*|" + CARDINAL_1_TO_31 + ")(?:\\s*(?:करोड\u093C|crore|cr|लाख|lakh|lac|हज\u093Cार|हजार|सौ))?\\s*"
                    + "(?:₹|inr|usd|eur|gbp|cny|jpy|krw|vnd|\\$|€|¥|£|(?:भारतीय\\s*)?(?:रुपये|रुपए|रुपया)|रु\\.?|(?:अमेरिकी|अमरीकी|यूएस)\\s*डॉलर|डॉलर|यूरो|पाउंड|येन|वॉन|वोन|युआन|दोंग))");

    private static final Pattern REPEAT = Pattern.compile(
            "(?:लिस्ट|सूची|विकल्प|" + PLAN + ").{0,24}(?:दोबारा|फिर\\s*से|पुनः|दिखाएं|दिखाइए)"
                    + "|(?:दोबारा|फिर\\s*से)\\s*(?:लिस्ट|सूची|" + PLAN + "|विकल्प)\\s*(?:दिखाएं|दिखाइए|देखना)");

    private static final Pattern LANGUAGE_MENTIONS = Pattern.compile(
            "(?:(?:कृपया|प्लीज|प्लीज\u093C)\\s*)?"
                    + "(?:हिंदी|हिन्दी|अंग्रेजी|अंग्रेज\u093Cी|इंग्लिश|वियतनामी|चीनी|जापानी|कोरियाई|फ\u093C्रेंच|फ्रेंच|स्पेनिश|पुर्तगाली|जर्मन|इतालवी|रूसी|थाई|लाओ|खमेर|अरबी)"
                    + "(?:\\s*भाषा)?\\s*में(?:\\s*(?:जवाब|उत्तर|बात|लिखें|बताएं|बोलें|समझाएं|करें|दें))?"
                    + "|(?<![a-z])(?:in\\s+hindi|tieng\\s+(?:an\\s+do|hindi))(?![a-z])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    public static final Map<String, String> PLACES = Map.ofEntries(
            Map.entry("वियतनाम", "vietnam"),
            Map.entry("जापान", "japan"),
            Map.entry("दक्षिण कोरिया", "south korea"),
            Map.entry("कोरिया", "south korea"),
            Map.entry("चीन", "china"),
            Map.entry("संयुक्त राज्य अमेरिका", "united states"),
            Map.entry("अमेरिका", "united states"),
            Map.entry("यूएसए", "united states"),
            Map.entry("थाईलैंड", "thailand"),
            Map.entry("ताइवान", "taiwan"),
            Map.entry("हांगकांग", "hong kong"),
            Map.entry("हाँगकाँग", "hong kong"),
            Map.entry("सिंगापुर", "singapore"),
            Map.entry("मलेशिया", "malaysia"),
            Map.entry("इंडोनेशिया", "indonesia"),
            Map.entry("भारत", "india"),
            Map.entry("इंडिया", "india"),
            Map.entry("फ\u093Cिलीपींस", "philippines"),
            Map.entry("फिलीपींस", "philippines"),
            Map.entry("कंबोडिया", "cambodia"),
            Map.entry("लाओस", "laos"),
            Map.entry("ऑस्ट्रेलिया", "australia"),
            Map.entry("न्यूज\u093Cीलैंड", "new zealand"),
            Map.entry("न्यूजीलैंड", "new zealand"),
            Map.entry("कनाडा", "canada"),
            Map.entry("फ\u093C्रांस", "france"),
            Map.entry("फ्रांस", "france"),
            Map.entry("जर्मनी", "germany"),
            Map.entry("यूनाइटेड किंगडम", "united kingdom"),
            Map.entry("ब्रिटेन", "united kingdom"),
            Map.entry("इंग्लैंड", "united kingdom"),
            Map.entry("स्पेन", "spain"),
            Map.entry("इटली", "italy"),
            Map.entry("स्विट्ज\u093Cरलैंड", "switzerland"),
            Map.entry("स्विट्जरलैंड", "switzerland"),
            Map.entry("रूस", "russia"),
            Map.entry("संयुक्त अरब अमीरात", "united arab emirates"),
            Map.entry("यूएई", "united arab emirates"),
            Map.entry("तुर्की", "turkey"),
            Map.entry("तुर्किये", "turkey"),
            Map.entry("नीदरलैंड", "netherlands"),
            Map.entry("ब्राज\u093Cील", "brazil"),
            Map.entry("ब्राजील", "brazil"),
            Map.entry("मिस्र", "egypt")
    );

    private static final Pattern PLACES_PATTERN = Pattern.compile(
            WB_START + "(?:"
                    + PLACES.keySet().stream()
                    .sorted(Comparator.comparingInt(String::length).reversed())
                    .map(Pattern::quote)
                    .collect(Collectors.joining("|"))
                    + ")" + WB_END);

    private HindiSalesInput() { }

    public static boolean enabled(String text) {
        return ReplyLanguages.hindiEnabled() && HindiLanguage.hasScript(text);
    }

    public static String normalizeDigits(String text) {
        String nfc = HindiLanguage.text(text);
        StringBuilder normalized = new StringBuilder(nfc.length());
        for (int i = 0; i < nfc.length(); i++) {
            char ch = nfc.charAt(i);
            normalized.append(ch >= '०' && ch <= '९' ? (char) ('0' + ch - '०') : ch);
        }
        return normalized.toString();
    }

    public static String input(String text) {
        return normalizeDigits(text).toLowerCase(Locale.ROOT);
    }

    public static boolean isProduct(String text) {
        return enabled(text) && PRODUCT.matcher(input(text)).find();
    }

    public static boolean wantsAdvice(String text) {
        return enabled(text) && SALES.matcher(input(text)).find();
    }

    public static boolean hybridSignal(String normalized) {
        return enabled(normalized) && (HYBRID_SIGNAL.matcher(input(normalized)).find() || wantsAdvice(normalized));
    }

    public static boolean availability(String text) {
        return isProduct(text) && AVAILABILITY.matcher(input(text)).find();
    }

    public static boolean support(String text) {
        return enabled(text) && SUPPORT.matcher(input(text)).find();
    }

    public static boolean asksToListAgain(String text) {
        return enabled(text) && REPEAT.matcher(input(text)).find();
    }

    public static boolean greeting(String text) {
        return enabled(text) && HindiLanguage.isGreeting(text);
    }

    public static boolean yes(String text) {
        return enabled(text) && input(text).strip().matches(
                "(?:हाँ|हां|जी(?:\\s*हाँ)?|सही|ठीक\\s*है|कन्फ\u093Cर्म|कन्फर्म|सहमत|बिल्कुल)(?:\\s*" + POLITE + ")?(?=$|[ ,.!?;।॥])(?:.*)");
    }

    public static boolean no(String text) {
        return enabled(text) && input(text).strip().matches(
                "(?:नहीं|जी\\s*नहीं|गलत|मत|नही)(?:\\s*(?:जी|धन्यवाद|शुक्रिया))?[.!।॥ ]*");
    }

    public static boolean acknowledgement(String text) {
        return enabled(text) && input(text).strip().matches(
                "(?:धन्यवाद|शुक्रिया|समझ\\s*गया|समझ\\s*गई|समझ\\s*आ\\s*गया|ठीक\\s*है|बढ\u093Cिया|ओके)(?:\\s*(?:जी|बहुत))?[.!।॥ ]*");
    }

    public static String dataUnits(String text) {
        if (!enabled(text)) return text;
        return input(text)
                .replaceAll("(?<=\\d)\\s*(?:जीबी|गीगाबाइट(?:्स)?|गब)" + WB_END, " gb ")
                .replaceAll("(?<=\\d)\\s*(?:एमबी|मेगाबाइट(?:्स)?|मब)" + WB_END, " mb ")
                .replaceAll("(?<=\\d)\\s*(?:टीबी|टेराबाइट(?:्स)?)" + WB_END, " tb ")
                .replaceAll(WB_START + "(?:प्रति\\s*दिन|हर\\s*दिन|हर\\s*रोज\u093C?|रोज\u093Cाना|रोजाना|दैनिक|प्रत्येक\\s*दिन)" + WB_END, " daily ")
                .replaceAll(WB_START + "(?:अनलिमिटेड\\s*(?:डेटा|इंटरनेट)?|असीमित\\s*(?:डेटा|इंटरनेट)?)" + WB_END, " unlimited data ");
    }

    public static String maskLanguageMentions(String text) {
        if (text == null || text.isEmpty()) return text;
        return LANGUAGE_MENTIONS.matcher(HindiLanguage.text(text))
                .replaceAll(m -> " ".repeat(m.group().length()));
    }

    public static boolean ambiguousDuration(String text) {
        return enabled(text) && AMBIGUOUS_DURATION.matcher(input(text)).find();
    }

    public static boolean hasNonGregorianCalendar(String text) {
        return enabled(text) && NON_GREGORIAN_CALENDAR.matcher(input(text)).find();
    }

    public static boolean mentionsDate(String text) {
        return enabled(text) && (hasNonGregorianCalendar(text) || DATE.matcher(input(text)).find());
    }

    public static String durations(String text) {
        if (!enabled(text)) return text;
        return DURATION.matcher(input(text)).replaceAll(m -> {
            String unitRaw = m.group(2);
            String unit;
            if (unitRaw.startsWith("दिन")) {
                unit = "days";
            } else if (unitRaw.startsWith("महीन") || unitRaw.equals("माह")) {
                unit = "months";
            } else {
                unit = "weeks";
            }
            Integer count = number(m.group(1));
            if (count == null) return m.group();
            if ("months".equals(unit)) return count == 1 ? " 1 month " : " " + count + " months ";
            if ("days".equals(unit)) return count == 1 ? " 1 day " : " " + count + " days ";
            return " " + count + " weeks ";
        });
    }

    public static Integer bareDays(String text) {
        if (!ReplyLanguages.hindiEnabled() || text == null
                || (!HindiLanguage.hasScript(text) && !text.matches(".*[०-९].*"))) {
            return null;
        }
        String value = input(text)
                .replaceFirst("^(?:हाँ|हां|ठीक\\s*है|ओके)[ ,.!।॥]+", "")
                .replaceFirst("\\s*" + POLITE + "?[.!।॥ ]*$", "")
                .strip();
        return value.matches(DAY_NUMBER) ? number(value) : null;
    }

    public static boolean destinationOnly(String text) {
        if (!enabled(text)) return false;
        String stripped = input(text).strip();
        var match = Pattern.compile("(?:जाने\\s+के\\s+लिए\\s+|यात्रा\\s+के\\s+लिए\\s+|देश\\s+)?("
                        + PLACES_PATTERN.pattern() + ")(?:\\s*(?:के\\s*लिए|जाना\\s*है|में))?\\s*" + POLITE + "?[.!।॥ ]*")
                .matcher(stripped);
        return match.matches() && !isGuardedPlace(stripped, match.start(1), match.end(1), match.group(1));
    }

    private static boolean isGuardedPlace(String text, int start, int end, String place) {
        String before = text.substring(0, start);
        String after = text.substring(end);
        if (after.matches("(?s)^\\s*(?:भाषा|रुपये|रुपए|रुपया|डॉलर).*")) {
            return true;
        }
        if ("अमेरिका".equals(place) && before.matches("(?s).*(?:उत्तरी|दक्षिण|लैटिन|मध्य)\\s*$")) {
            return true;
        }
        return false;
    }

    public static String destinations(String text) {
        if (!enabled(text)) return text;
        String normalized = normalizeDigits(text);
        Matcher matcher = PLACES_PATTERN.matcher(normalized);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String place = matcher.group();
            String before = normalized.substring(0, matcher.start());
            String after = normalized.substring(matcher.end());
            boolean negated = before.matches("(?s).*(?:^|[\\s,])(?:बिना|के\\s+बजाय|के\\s+अलावा|नहीं\\s+जाना)\\s*$")
                    || after.matches("(?s)^[\\s,]*(?:नहीं(?:\\s+जा\\s+रहा|\\s+जाना)?|छोड\u093Cकर|सिवाय|के\\s+बजाय|के\\s+अलावा)(?![\\p{L}\\p{M}\\p{N}]).*");
            String replacement;
            if (isGuardedPlace(normalized, matcher.start(), matcher.end(), place)) {
                replacement = place;
            } else {
                replacement = (negated ? " not " : " ") + PLACES.get(place) + " ";
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    public static String money(String text) {
        if (text == null || text.isBlank() || !ReplyLanguages.hindiEnabled()) return text;
        if (!HindiLanguage.hasScript(text) && !text.contains("₹") && !INDIAN_GROUPING.matcher(text).find()) {
            return text;
        }
        String normalized = input(text);
        if (NON_INR_RUPEE.matcher(normalized).find()) {
            return UNCONFIRMED_CURRENCY;
        }
        // Collapse Indian 2-2-3 grouping (e.g. 1,00,000 -> 100000) and Western 3-3 grouping beside currencies.
        normalized = INDIAN_GROUPING.matcher(normalized)
                .replaceAll(m -> Matcher.quoteReplacement(m.group().replace(",", "")));
        normalized = WESTERN_GROUPING_MONEY.matcher(normalized)
                .replaceAll(m -> Matcher.quoteReplacement(m.group().replace(",", "")));
        // Expand Hindi multipliers (सौ, हज़ार, लाख, करोड़) into plain numeric values.
        normalized = MULTIPLIER.matcher(normalized).replaceAll(m -> {
            BigDecimal base = m.group(1) != null
                    ? new BigDecimal(m.group(1))
                    : BigDecimal.valueOf(CARDINALS.get(m.group(2)));
            long factor = switch (m.group(3).toLowerCase(Locale.ROOT)) {
                case "करोड\u093C", "crore", "cr" -> 10_000_000L;
                case "लाख", "lakh", "lac" -> 100_000L;
                case "हज\u093Cार", "हजार" -> 1_000L;
                default -> 100L;
            };
            return Matcher.quoteReplacement(base.multiply(BigDecimal.valueOf(factor)).stripTrailingZeros().toPlainString());
        });
        normalized = normalized
                .replace("₹", " inr ")
                .replaceAll(WB_START + "(?:मेरा\\s*बजट|बजट)\\s*(?:लगभग)?" + WB_END, " budget ")
                .replaceAll(WB_START + "(?:भारतीय\\s*)?(?:रुपये|रुपए|रुपया)" + WB_END, " inr ")
                .replaceAll(WB_START + "रु\\.?" + WB_END, " inr ")
                .replaceAll(WB_START + "(?:अमेरिकी|अमरीकी|यूएस|यू\\.एस\\.)\\s*डॉलर" + WB_END, " usd ")
                .replaceAll(WB_START + "डॉलर" + WB_END, " dollars ")
                .replaceAll(WB_START + "यूरो" + WB_END, " eur ")
                .replaceAll(WB_START + "पाउंड" + WB_END, " gbp ")
                .replaceAll(WB_START + "येन" + WB_END, " jpy ")
                .replaceAll(WB_START + "(?:वॉन|वोन)" + WB_END, " krw ")
                .replaceAll(WB_START + "युआन" + WB_END, " cny ")
                .replaceAll(WB_START + "दोंग" + WB_END, " vnd ")
                .replaceAll("\\s+", " ")
                .strip();
        normalized = POSTFIX_LIMIT.matcher(normalized).replaceAll("under $1");
        return normalized
                .replaceAll(WB_START + "(?:से\\s*कम|से\\s*नीचे|के\\s*अंदर|के\\s*भीतर|अधिकतम|ज\u093C्यादा\\s*से\\s*ज\u093C्यादा|ज्यादा\\s*से\\s*ज्यादा)" + WB_END, " under ")
                .replaceAll("\\s*" + POLITE + "[.!।॥ ]*$", "")
                .replaceAll("\\s+", " ")
                .strip();
    }

    public static boolean isUnconfirmed(String text) {
        return enabled(text) && UNCONFIRMED.matcher(input(text).strip()).find();
    }

    public static boolean hasChoiceVerb(String text) {
        return enabled(text) && CHOICE.matcher(input(text).strip()).find();
    }

    public static boolean confirmedChoice(String text) {
        if (!enabled(text)) return false;
        String normalized = input(text).strip();
        return CHOICE.matcher(normalized).find()
                && !UNCONFIRMED.matcher(normalized).find()
                && ORDINAL.matcher(normalized).results().limit(2).count() < 2;
    }

    public static boolean bareOrder(String text) {
        return confirmedChoice(text) && input(text).strip().matches(
                "(?:(?:ठीक\\s*है|ओके|तो|चलिए)\\s*)?(?:(?:मैं|हम|मुझे|हमें)\\s*)?(?:कृपया\\s*)?"
                        + "(?:ऑर्डर\\s*(?:करें|कर\\s*दें|कन्फ\u093Cर्म\\s*करें|कन्फर्म\\s*करें|करता\\s*हूँ|करती\\s*हूँ|करना\\s*चाहता\\s*हूँ|करना\\s*चाहती\\s*हूँ)"
                        + "|खरीदना\\s*चाहता\\s*हूँ|खरीदना\\s*चाहती\\s*हूँ|कन्फ\u093Cर्म\\s*करें|कन्फर्म\\s*करें)"
                        + "(?:\\s*(?:कृपया|जी|अभी))?[.!।॥ ]*");
    }

    public static Integer ordinal(String text) {
        if (!enabled(text)) return null;
        Matcher match = ORDINAL.matcher(input(text));
        if (!match.find()) return null;
        if (match.group(2) != null) return number(match.group(2));
        String word = match.group(1);
        if (word.startsWith("पहल")) return 1;
        if (word.startsWith("दूसर")) return 2;
        if (word.startsWith("तीसर")) return 3;
        if (word.startsWith("चौथ")) return 4;
        if (word.startsWith("पाँच") || word.startsWith("पांच")) return 5;
        return 6;
    }

    public static boolean thisPlan(String text) {
        return enabled(text) && THIS.matcher(input(text)).find();
    }

    public static ProductSelection.PriceChoice priceChoice(String text) {
        if (!confirmedChoice(text)) return null;
        String lowered = input(text);
        Matcher match = PRICE_CLAUSE.matcher(lowered);
        if (!match.find()) return null;
        String firstSpan = match.group(1);
        if (match.find()) return new ProductSelection.PriceChoice(null, null);
        String converted = money(firstSpan);
        if (UNCONFIRMED_CURRENCY.equals(converted)) {
            return new ProductSelection.PriceChoice(null, null);
        }
        // Handle INR directly until ProductBudgetInput adds INR in Wave 3.
        Matcher inr = Pattern.compile("^(?:inr\\s*(\\d+(?:\\.\\d+)?)|(\\d+(?:\\.\\d+)?)\\s*inr)$").matcher(converted.strip());
        if (inr.matches()) {
            String amount = inr.group(1) != null ? inr.group(1) : inr.group(2);
            return new ProductSelection.PriceChoice(new BigDecimal(amount), "INR");
        }
        var state = new ProductBudgetInput.State();
        state.apply(converted);
        var budget = state.value();
        return budget == null
                ? new ProductSelection.PriceChoice(null, null)
                : new ProductSelection.PriceChoice(budget.amount(), budget.currencyCode());
    }

    public static Integer number(String token) {
        if (token == null || token.isBlank()) return null;
        String normalized = input(token).strip().replaceAll("\\s+", " ");
        if (normalized.matches("[0-9]{1,9}")) {
            return Integer.valueOf(normalized);
        }
        Integer exact = CARDINALS.get(normalized);
        if (exact != null) return exact;
        String[] parts = normalized.split(" ");
        if (parts.length == 2) {
            Integer base = parts[0].matches("[0-9]{1,6}") ? Integer.valueOf(parts[0]) : CARDINALS.get(parts[0]);
            Integer mult = CARDINALS.get(parts[1]);
            if (base != null && mult != null && mult >= 100) {
                long product = (long) base * mult;
                return product <= Integer.MAX_VALUE ? (int) product : null;
            }
        }
        return null;
    }
}
