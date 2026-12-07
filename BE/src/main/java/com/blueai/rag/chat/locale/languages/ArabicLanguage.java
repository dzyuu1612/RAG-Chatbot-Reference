package com.blueai.rag.chat.locale.languages;

import com.github.pemistahl.lingua.api.Language;
import com.github.pemistahl.lingua.api.LanguageDetector;
import com.github.pemistahl.lingua.api.LanguageDetectorBuilder;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Arabic (ar-SA) script detection, sister-language exclusion, two-level normalization, and switch helpers. */
public final class ArabicLanguage {
    private static final Pattern ARABIC_CHARS = Pattern.compile("[\\p{IsArabic}\\u0640\\u0610-\\u061A\\u064B-\\u065F\\u0670\\u06D6-\\u06ED]+");
    private static final Pattern TATWEEL = Pattern.compile("\\u0640+");
    private static final Pattern TASHKEEL = Pattern.compile("[\\u0610-\\u061A\\u064B-\\u065F\\u0670\\u06D6-\\u06ED]+");
    private static final Pattern ALEF_VARIANTS = Pattern.compile("[\\u0623\\u0625\\u0622\\u0671]");
    // Exclusive Persian, Urdu, Pashto, Sindhi, Sorani Kurdish, and Uyghur letters.
    // Intentionally excludes U+06A4 (ڤ) because Arabic users write ڤودافون / ڤيزا for /v/.
    private static final Pattern EXCLUSIVE_NON_ARABIC = Pattern.compile(
            "[\\u067E\\u0686\\u0698\\u06AF\\u06A9\\u06CC"
                    + "\\u0679\\u0688\\u0691\\u06BA\\u06D2\\u06C1\\u06BE\\u06C2\\u06C3"
                    + "\\u06B5\\u0695\\u06C6\\u06CE\\u06D0\\u06D5"
                    + "\\u067C\\u0681\\u0685\\u0689\\u0693\\u0696\\u069A\\u06AB\\u06BC\\u06C0]");
    private static final Pattern NON_ARABIC_LETTER_NOISE = Pattern.compile("[^\\p{IsArabic}\\s]|[\\u0660-\\u0669\\u06F0-\\u06F9\\u066B\\u066C]+");
    private static final Pattern WORD_SEPARATOR = Pattern.compile("[^\\p{L}]+");
    private static final Pattern TRAILING_PUNCT = Pattern.compile("[.!؟?،,؛;\\s]+$");

    private static final Set<String> GREETINGS = Set.of(
            "مرحبا", "مرحبا بكم", "اهلا", "اهلا بك", "اهلا وسهلا",
            "السلام عليكم", "السلام عليكم ورحمه الله", "وعليكم السلام",
            "صباح الخير", "مساء الخير");

    private static final Set<String> NEUTRAL_SLOTS = Set.of(
            "نعم", "لا", "اجل", "ايوه", "موافق", "تم", "شكرا", "شكرا جزيلا", "حسنا", "مفهوم", "فهمت",
            "التالي", "الصفحه التاليه", "الغاء", "تاكيد",
            "اليابان", "فيتنام", "كوريا", "كوريا الجنوبيه", "تايلاند", "الصين", "تايوان", "سنغافوره",
            "ماليزيا", "اندونيسيا", "الهند", "الفلبين", "كمبوديا", "لاوس", "استراليا", "نيوزيلندا",
            "كندا", "امريكا", "الولايات المتحده", "فرنسا", "المانيا", "ايطاليا", "اسبانيا",
            "المملكه المتحده", "بريطانيا", "سويسرا", "روسيا", "تركيا", "اوروبا", "اسيا", "العالم",
            "السعوديه", "المملكه العربيه السعوديه", "الامارات", "قطر", "الكويت", "مصر", "المغرب",
            "البحرين", "عمان", "الاردن", "طوكيو", "سيول", "بانكوك", "باريس", "لندن", "دبي", "الرياض",
            "القاهره", "الدوحه");

    private static final Pattern QUANTITY_SLOT = Pattern.compile(
            "^(?:من فضلك|لو سمحت)?\\s*(?:لـ?\\s*|لمده\\s+)?"
                    + "(?:[0-9\\u0660-\\u0669\\u06F0-\\u06F9]{1,4}(?:[.,\\u066B\\u066C][0-9\\u0660-\\u0669\\u06F0-\\u06F9]+)?"
                    + "|(?:يومان|يومين|اسبوعان|اسبوعين|شهران|شهرين|ساعتان|ساعتين)(?:\\s+(?:اثنان|اثنين))?"
                    + "|(?:واحد|واحده|اثنان|اثنين|ثلاثه?|اربعه?|خمسه?|سته?|سبعه?|ثماني?ه?|تسعه?|عشره?|احد عشر|احدى عشره|اثنا عشر|اثني عشر"
                    + "|ثلاثه عشر|اربعه عشر|خمسه عشر|سته عشر|سبعه عشر|ثمانيه عشر|تسعه عشر|عشرون|عشرين|ثلاثون|ثلاثين))"
                    + "\\s*(?:يوما?|ايام|اسبوعا?|اسابيع|شهرا?|اشهر|شهور|ساعه|ساعات|gb|mb|tb|جيجابايت|جيجا\\s*بايت|غيغابايت|جيجا|غيغا|ميجابايت|ميجا\\s*بايت|ميغابايت|ميجا|ميغا|تيرابايت"
                    + "|ريال(?:\\s+(?:سعودي|قطري))?|درهم(?:\\s+(?:اماراتي|مغربي))?|دينار(?:\\s+كويتي)?|جنيه(?:\\s+مصري)?|دولار(?:\\s+امريكي)?|يورو|usd|eur|vnd|sar|aed|qar|kwd|egp|mad)?"
                    + "(?:\\s*(?:من فضلك|لو سمحت|شكرا))?[.!؟?،,\\s]*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Set<String> WORDS = Set.of(
            "كيف", "هل", "ما", "ماذا", "كم", "اين", "متى", "لماذا", "اريد", "احتاج", "ابحث",
            "شراء", "اشتري", "باقه", "باقات", "شريحه", "شرائح", "خطه", "سفر", "السفر", "رحله",
            "ايام", "يوم", "يومان", "يومين", "اسبوع", "اسبوعين", "اسابيع", "شهر", "شهرين", "اشهر", "شهور",
            "سعر", "السعر", "اسعار", "تكلفه", "ميزانيه", "تثبيت", "تفعيل", "تجوال", "البيانات", "بيانات",
            "انترنت", "الانترنت", "اعدادات", "الاعدادات", "دعم", "الدعم", "مساعده", "شكرا", "فضلك", "سمحت",
            "نعم", "اجل", "موافق", "تاكيد", "الغاء", "التالي", "الصفحه", "ارخص", "الارخص", "اغلى", "الاغلى",
            "محدود", "محدوده", "غير", "دوله", "بلد", "وجهه", "جهاز", "هاتف", "ايفون", "تغطيه",
            "رصيد", "شحن", "استرداد", "اشاره", "شبكه", "تعمل", "يعمل", "متوافق", "عذرا", "مرحبا",
            "اهلا", "صباح", "مساء", "الخير", "السلام", "عليكم", "جيجا", "جيجابايت", "ميجا", "ميجابايت",
            "دولار", "ريال", "درهم", "دينار", "جنيه", "يورو", "دونغ", "سعودي", "اماراتي", "قطري",
            "كويتي", "مصري", "مغربي", "الطلب", "اختيار", "اختر", "اختار", "الباقه", "الخيار", "الشريحه",
            "الاول", "الاولى", "الثاني", "الثانيه", "الثالث", "الثالثه", "خلوي", "الخلويه", "نمط", "الطيران");

    private static final Pattern NEGATION = Pattern.compile(
            "(?<![\\p{L}\\d])(?:لا|بدون|لست|عدم|مش|ما)(?![\\p{L}\\d])"
                    + "|(?:^| )(?:not|don t|dont|do not|never|khong|dung|pas|no|non|nao|nein|ohne)(?: |$)");

    private static final String ARABIC_LANGUAGE_NAMES =
            "(العربيه|العربي|عربي|عربى|الانجليزيه|انجليزي|الفيتناميه|فيتنامي"
                    + "|الصينيه المبسطه|الصينيه التقليديه|الصينيه|صيني|الكوريه|كوري|اليابانيه|ياباني"
                    + "|الفرنسيه|فرنسي|الاسبانيه|اسباني|البرتغاليه|برتغالي|الالمانيه|الماني"
                    + "|الايطاليه|ايطالي|الروسيه|روسي|التايلانديه|تايلاندي|الهنديه|هندي|اللاويه|لاو|لاوس|الخميريه|خمير|الكمبوديه|كمبوديا)";

    private static final String ARABIC_VERBS =
            "(?:(?:من فضلك|لو سمحت|رجاء|ارجوك|هل يمكنك|ممكن)\\s+)*"
                    + "(?:اجب|اجبني|رد|رد علي|تحدث|تكلم|اكتب|اشرح|وضح|واصل|اكمل|استمر|حول|غير|استخدم)";

    private static final String ARABIC_POLITE_END = "(?:\\s*(?:من فضلك|لو سمحت|رجاء|شكرا))*[.!؟?،,\\s]*";

    private static final Pattern ARABIC_COMMAND_ONLY = Pattern.compile(
            "^" + ARABIC_VERBS + "\\s*(?:ب|بال|الى|ل)?\\s*(?:اللغه\\s+|لغه\\s+)?" + ARABIC_LANGUAGE_NAMES + ARABIC_POLITE_END + "$"
                    + "|^(?:من فضلك\\s+|لو سمحت\\s+)?(?:بال|ب)?(?:اللغه\\s+|لغه\\s+)?(العربيه|العربي|عربي|عربى)" + ARABIC_POLITE_END + "$");

    private static final Pattern ARABIC_COMMAND_PREFIX = Pattern.compile(
            "^" + ARABIC_VERBS + "\\s*(?:ب|بال|الى|ل)?\\s*(?:اللغه\\s+|لغه\\s+)?" + ARABIC_LANGUAGE_NAMES + "(?![\\p{L}])"
                    + "|^(?:من فضلك\\s+|لو سمحت\\s+)?(?:بال|ب)(?:اللغه\\s+|لغه\\s+)?(العربيه|العربي|عربي|عربى)(?![\\p{L}])");

    private static final Pattern LATIN_ONLY_COMMAND = Pattern.compile(
            "^(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|explain|speak|continue|write|switch)(?: to me| me)?(?: back)?(?: to| in| using)? arabic(?: (?:please|thanks))?$"
                    + "|^(?:(?:vui long|lam on|hay|xin) )*(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng a rap(?: (?:please|nhe|nha|giup minh))?$"
                    + "|^(?:(?:pouvez vous|pourriez vous|merci de) )?(?:reponds|repondez|repondre|parle|parlez|parler|ecris|ecrivez|ecrire|continue|continuez|continuer|explique|expliquez|expliquer|passez) (?:en|a l) arabe(?: (?:s il vous plait|svp|merci))?$"
                    + "|^(?:arabic(?: please| thanks)?|tieng a rap(?: (?:please|nhe|nha|giup minh))?|(?:en )?arabe(?: (?:s il vous plait|svp|merci))?)$");

    private static final Pattern LATIN_PREFIX_COMMAND = Pattern.compile(
            "^(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|explain|speak|continue|write|switch)(?: to me| me)?(?: back)?(?: to| in| using)? arabic\\b"
                    + "|^(?:(?:vui long|lam on|hay|xin) )*(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng a rap\\b"
                    + "|^(?:(?:pouvez vous|pourriez vous|merci de) )?(?:reponds|repondez|repondre|parle|parlez|parler|ecris|ecrivez|ecrire|continue|continuez|continuer|explique|expliquez|expliquer|passez) (?:en|a l) arabe\\b");

    private ArabicLanguage() { }

    private static final class Detector {
        private static final LanguageDetector ARABIC_SCRIPTS = LanguageDetectorBuilder
                .fromLanguages(Language.ARABIC, Language.PERSIAN, Language.URDU)
                .withMinimumRelativeDistance(0.15)
                .build();
    }

    /** True only when at least one UnicodeScript.ARABIC letter is present (digits/separators/tatweel alone return false). */
    public static boolean hasScript(String text) {
        return text != null && text.codePoints().anyMatch(
                cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.ARABIC && Character.isLetter(cp));
    }

    public static long letterCount(String text) {
        if (text == null || text.isEmpty()) return 0;
        return text.codePoints()
                .filter(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.ARABIC && Character.isLetter(cp))
                .count();
    }

    public static String withoutScript(String text) {
        if (text == null || text.isEmpty()) return "";
        return ARABIC_CHARS.matcher(text).replaceAll(" ");
    }

    /** Level-1 normalization: NFKC, strips Tatweel and Tashkeel while preserving Hamza and non-Arabic letters. */
    public static String cleanText(String input) {
        if (input == null) return "";
        String nfkc = Normalizer.normalize(input, Normalizer.Form.NFKC);
        String noTatweel = TATWEEL.matcher(nfkc).replaceAll("");
        return TASHKEEL.matcher(noTatweel).replaceAll("");
    }

    public static String text(String input) {
        return cleanText(input);
    }

    /** Level-2 normalization: cleanText + Alef variants -> ا and Alef Maksura ى -> ي. */
    public static String foldForMatching(String input) {
        String cleaned = cleanText(input);
        return ALEF_VARIANTS.matcher(cleaned).replaceAll("\u0627").replace('\u0649', '\u064A');
    }

    /** Closed-set lookup folding: foldForMatching + Ta-Marbuta ة -> ه (only for closed tables). */
    public static String foldClosedKey(String input) {
        return foldForMatching(input).replace('\u0629', '\u0647');
    }

    /** Runs BEFORE any character folding so exclusive Persian/Urdu/Kurdish/Pashto letters are never lost. */
    public static boolean isOtherArabicScriptLanguage(String text) {
        if (!hasScript(text)) return false;
        String cleaned = cleanText(text);
        if (EXCLUSIVE_NON_ARABIC.matcher(cleaned).find()) return true;
        if (isGreeting(cleaned) || isNeutralSlot(cleaned) || isQuantitySlot(cleaned)) return false;
        String sample = NON_ARABIC_LETTER_NOISE.matcher(cleaned).replaceAll(" ").trim();
        if (letterCount(sample) <= 2) return false;
        Language detected = detect(sample);
        return detected != Language.UNKNOWN && detected != Language.ARABIC;
    }

    public static boolean isArabic(String text) {
        if (!hasScript(text) || isOtherArabicScriptLanguage(text)) return false;
        String cleaned = cleanText(text);
        if (isGreeting(cleaned) || isNeutralSlot(cleaned) || isQuantitySlot(cleaned)) return true;
        String folded = foldForMatching(cleaned).strip();
        if (TRAILING_PUNCT.matcher(folded).replaceAll("").matches("(?:اريد|احتاج)\\s+e-?sim")) return true;
        Language detected = detect(cleaned);
        if (detected != Language.UNKNOWN) return detected == Language.ARABIC;
        List<String> arabicWords = WORD_SEPARATOR.splitAsStream(foldClosedKey(cleaned))
                .filter(word -> !word.isBlank() && hasScript(word))
                .toList();
        long hints = arabicWords.stream().distinct().filter(WORDS::contains).limit(2).count();
        return hints >= 2 || (arabicWords.size() == 1 && hints == 1);
    }

    public static boolean isPureArabicScript(String text) {
        if (!hasScript(text) || isOtherArabicScriptLanguage(text)) return false;
        long arabicWords = WORD_SEPARATOR.splitAsStream(cleanText(text))
                .filter(word -> !word.isBlank() && hasScript(word))
                .count();
        return arabicWords >= 1 && arabicWords <= 2;
    }

    public static boolean isGreeting(String text) {
        if (text == null || text.isBlank()) return false;
        String key = TRAILING_PUNCT.matcher(foldClosedKey(text).strip()).replaceAll("").replaceAll("\\s+", " ");
        return GREETINGS.contains(key);
    }

    public static boolean isNeutralSlot(String text) {
        if (text == null || text.isBlank()) return false;
        String key = TRAILING_PUNCT.matcher(foldClosedKey(text).strip()).replaceAll("").replaceAll("\\s+", " ");
        return NEUTRAL_SLOTS.contains(key) || isQuantitySlot(text);
    }

    public static boolean isQuantitySlot(String text) {
        if (text == null || text.isBlank()) return false;
        String folded = foldClosedKey(text).strip().replaceAll("\\s+", " ");
        return QUANTITY_SLOT.matcher(folded).matches();
    }

    public static String request(String input, String latinCommand) {
        if (input == null || input.isBlank()) return null;
        String closed = foldClosedKey(input).strip().replaceAll("\\s+", " ");
        String latin = latinCommand == null ? "" : latinCommand.strip();
        if (NEGATION.matcher(closed).find() || (!latin.isEmpty() && NEGATION.matcher(latin).find())) {
            return null;
        }
        if (!latin.isEmpty() && LATIN_ONLY_COMMAND.matcher(latin).matches()) {
            return "ar-SA";
        }
        var match = ARABIC_COMMAND_ONLY.matcher(closed);
        if (match.matches()) {
            String lang = match.group(1) != null ? match.group(1) : match.group(2);
            return mapLanguage(lang);
        }
        return null;
    }

    public static String requestedLanguage(String input, String latinCommand) {
        if (input == null || input.isBlank()) return null;
        String closed = foldClosedKey(input).strip().replaceAll("\\s+", " ");
        String latin = latinCommand == null ? "" : latinCommand.strip();
        if (NEGATION.matcher(closed).find() || (!latin.isEmpty() && NEGATION.matcher(latin).find())) {
            return null;
        }
        String exact = request(input, latinCommand);
        if (exact != null) return exact;
        if (!latin.isEmpty() && LATIN_PREFIX_COMMAND.matcher(latin).lookingAt()) {
            return "ar-SA";
        }
        var match = ARABIC_COMMAND_PREFIX.matcher(closed);
        if (match.lookingAt()) {
            String lang = match.group(1) != null ? match.group(1) : match.group(2);
            return mapLanguage(lang);
        }
        return null;
    }

    public static boolean isLanguageOnlyRequest(String text) {
        if (text == null || text.isBlank()) return false;
        String latin = normalizeLatinForCommand(text);
        return request(text, latin) != null;
    }

    private static String normalizeLatinForCommand(String text) {
        String nfd = Normalizer.normalize(Normalizer.normalize(text, Normalizer.Form.NFKC), Normalizer.Form.NFD);
        return nfd.replaceAll("\\p{M}+", "")
                .replace('đ', 'd').replace('Đ', 'D')
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9\\s]", " ")
                .replaceAll("\\s+", " ")
                .strip();
    }

    private static Language detect(String cleaned) {
        String bounded = cleaned.substring(0, Math.min(1000, cleaned.length()));
        String sample = NON_ARABIC_LETTER_NOISE.matcher(bounded).replaceAll(" ").replaceAll("\\s+", " ").trim();
        if (sample.isEmpty()) return Language.UNKNOWN;
        return Detector.ARABIC_SCRIPTS.detectLanguageOf(sample);
    }

    private static String mapLanguage(String name) {
        if (name == null) return null;
        return switch (name) {
            case "العربيه", "العربي", "عربي", "عربى" -> "ar-SA";
            case "الانجليزيه", "انجليزي" -> "en";
            case "الفيتناميه", "فيتنامي" -> "vi";
            case "الصينيه", "صيني", "الصينيه المبسطه" -> "zh-CN";
            case "الصينيه التقليديه" -> "zh-TW";
            case "الكوريه", "كوري" -> "ko-KR";
            case "اليابانيه", "ياباني" -> "ja-JP";
            case "الفرنسيه", "فرنسي" -> "fr-FR";
            case "الاسبانيه", "اسباني" -> "es-ES";
            case "البرتغاليه", "برتغالي" -> "pt-PT";
            case "الالمانيه", "الماني" -> "de-DE";
            case "الايطاليه", "ايطالي" -> "it-IT";
            case "الروسيه", "روسي" -> "ru-RU";
            case "التايلانديه", "تايلاندي" -> "th-TH";
            case "الهنديه", "هندي" -> "hi-IN";
            case "اللاويه", "لاو", "لاوس" -> "lo-LA";
            case "الخميريه", "خمير", "الكمبوديه", "كمبوديا" -> "km-KH";
            default -> null;
        };
    }
}
