package com.blueai.rag.chat.locale.languages;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Khmer script normalization, slot checks, and explicit language-switch requests without Lingua. */
public final class KhmerLanguage {
    private static final int REPETITION_SIGN_LEK_TOO = 0x17D7;
    private static final Pattern KHMER_SCRIPT = Pattern.compile("\\p{IsKhmer}+");
    private static final Pattern ZERO_WIDTH = Pattern.compile("[\\u200B\\u200C\\u200D\\uFEFF]");
    private static final String LANGUAGE_LIST =
            "(ខ្មែរ|អង់គ្លេស|វៀតណាម|ចិន|ជប៉ុន|កូរ៉េ|បារាំង|រុស្ស៊ី|ថៃ|ឡាវ|ហិណ្ឌី|ហ៊ីនឌី|អេស្ប៉ាញ|ព័រទុយហ្គាល់|អាល្លឺម៉ង់|អ៊ីតាលី|អារ៉ាប់)";
    private static final String POLITE_SUFFIX =
            "(?:\\s*(?:បានទេ|ផង))?(?:\\s*(?:បាទ|ចាស|ចា៎|ណា))*[.!?？។៕]*";
    private static final Pattern COMMAND_PREFIX = Pattern.compile(
            "^(?:សូម|ជួយ|មេត្តា)?\\s*(?:ឆ្លើយ|និយាយ|ពន្យល់|ប្តូរ|ប្ដូរ|សរសេរ|ប្រើ|បន្ត)\\s*(?:ជា|ដោយ|ប្រើ|មកជា)?\\s*ភាសា\\s*"
                    + LANGUAGE_LIST + POLITE_SUFFIX);
    private static final Pattern COMMAND = Pattern.compile(COMMAND_PREFIX.pattern() + "$");
    private static final Pattern STANDALONE_KHMER = Pattern.compile(
            "ភាសាខ្មែរ(?:\\s*(?:បាទ|ចាស|ចា៎|ផង))*[.!?？។៕]*");
    private static final Pattern LATIN_COMMAND = Pattern.compile(
            "(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|speak|write|continue|switch)(?: to me| me)?(?: back)?(?: to| in| using)? (?:khmer|cambodian)\\b"
                    + "|(?:vui long |lam on |hay |xin )?(?:tra loi|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng (?:khmer|khome|campuchia)\\b"
                    + "|(?:(?:khmer|cambodian)\\s+(?:please|nhe)|tieng (?:khmer|khome|campuchia)(?:\\s+(?:please|nhe))?)$");
    private static final Pattern LATIN_COMMAND_ONLY = Pattern.compile(
            "(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|speak|write|continue|switch)(?: to me| me)?(?: back)?(?: to| in| using)? (?:khmer|cambodian)(?:\\s+(?:please|thanks))?$"
                    + "|(?:vui long |lam on |hay |xin )?(?:tra loi|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng (?:khmer|khome|campuchia)(?:\\s+(?:please|nhe))?$"
                    + "|(?:(?:khmer|cambodian)\\s+(?:please|nhe)|tieng (?:khmer|khome|campuchia)(?:\\s+(?:please|nhe))?)$");
    private static final Pattern LATIN_NEGATION = Pattern.compile(
            "(?:^| )(?:not|don t|dont|do not|never|khong|dung|pas)(?: |$)");
    private static final Pattern KHMER_NEGATION = Pattern.compile(
            "^(?:មិន|មិនបាច់|កុំ|ហាម).*");
    private static final Pattern GREETING = Pattern.compile(
            "^(?:សួស(?:្ត|្ដ)ី(?:\\s*(?:ពេលព្រឹក|ពេលរសៀល|ពេលល្ងាច|លោកអ្នក))?|ជម្រាបសួរ(?:\\s*លោកអ្នក)?)(?:\\s*(?:បាទ|ចាស|ចា៎))?[.!?？។៕\\s]*$");
    private static final String ONES = "(?:ប្រាំមួយ|ប្រាំពីរ|ប្រាំបី|ប្រាំបួន|មួយ|ពីរ|បី|បួន|ប្រាំ)";
    private static final String TENS = "(?:ដប់|ម្ភៃ|សាមសិប|សែសិប|ហាសិប|ហុកសិប|ចិតសិប|ប៉ែតសិប|កៅសិប)";
    private static final Pattern QUANTITY_SLOT = Pattern.compile(
            "(?:[0-9០-៩]{1,4}(?:[.,][0-9០-៩]+)?|" + TENS + ONES + "?|" + ONES + "|ពីរបី)"
                    + "\\s*(?:ថ្ងៃ|សប្តាហ៍|សប្ដាហ៍|អាទិត្យ|ខែ|GB|MB|TB|ជីហ្គាបៃ|ហ្គីហ្គាបៃ|មេហ្គាបៃ|តេរ៉ាបៃ)?(?:\\s*(?:បាទ|ចាស|ចា៎|ណា))*[.!?？។៕]*",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern NEUTRAL_SLOT = Pattern.compile(
            "^(?:អូខេ|បាន(?:ហើយ)?|បាទ|ចាស|ចា៎|ទេ|មែន|ត្រូវហើយ|អរគុណ(?:ច្រើន)?|ទទួលជ្រាប|ទំព័របន្ទាប់"
                    + "|(?:(?:ទៅ|នៅ)\\s*)?(?:ប្រទេស\\s*)?(?:វៀតណាម|ជប៉ុន|កូរ៉េខាងត្បូង|កូរ៉េ|ចិន(?:ដីគោក)?|សហរដ្ឋអាមេរិក|អាមេរិក|ថៃ|តៃវ៉ាន់|ហុងកុង|សិង្ហបុរី|ម៉ាឡេស៊ី|ឥណ្ឌូនេស៊ី|ឥណ្ឌា|ហ្វីលីពីន|កម្ពុជា|ឡាវ|អូស្ត្រាលី|នូវែលសេឡង់|កាណាដា|បារាំង|អាល្លឺម៉ង់|អេស្ប៉ាញ|អ៊ីតាលី|ស្វីស|រុស្ស៊ី|ចក្រភពអង់គ្លេស|អង់គ្លេស|អឺរ៉ុប|អាស៊ី|ទូទាំងពិភពលោក)"
                    + "|(?:កញ្ចប់|ជម្រើស|មួយ)\\s*(?:ដំបូង|ទី\\s*[1-9][0-9]?)"
                    + "|[0-9០-៩]+(?:[.,][0-9០-៩]+)*\\s*(?:រៀល|khr|riel|vnd|usd|eur|gbp|cny|jpy|krw|ដុល្លារ(?:អាមេរិក)?|ដុង|អឺរ៉ូ)"
                    + "|(?:iphone|android)(?:\\s*[0-9]{1,2})?)(?:\\s*(?:បាទ|ចាស|ចា៎|ណា))*[.!?？។៕\\s]*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private KhmerLanguage() { }

    private static boolean isKhmerLetter(int cp) {
        return Character.UnicodeScript.of(cp) == Character.UnicodeScript.KHMER
                && Character.isLetter(cp)
                && cp != REPETITION_SIGN_LEK_TOO;
    }

    public static boolean hasScript(String text) {
        return text != null && text.codePoints().anyMatch(KhmerLanguage::isKhmerLetter);
    }

    public static long letterCount(String text) {
        return text == null ? 0 : text.codePoints().filter(KhmerLanguage::isKhmerLetter).count();
    }

    public static String withoutScript(String text) {
        return text == null ? "" : KHMER_SCRIPT.matcher(ZERO_WIDTH.matcher(text).replaceAll("")).replaceAll(" ");
    }

    public static String text(String input) {
        if (input == null) return "";
        return ZERO_WIDTH.matcher(Normalizer.normalize(input, Normalizer.Form.NFC)).replaceAll("");
    }

    public static boolean isGreeting(String input) {
        return input != null && GREETING.matcher(text(input).strip()).matches();
    }

    public static boolean isQuantitySlot(String input) {
        return input != null && QUANTITY_SLOT.matcher(text(input).strip()).matches();
    }

    public static boolean isNeutralSlot(String input) {
        if (input == null) return false;
        String normalized = text(input).strip();
        return !normalized.isEmpty() && (isQuantitySlot(normalized) || NEUTRAL_SLOT.matcher(normalized).matches());
    }

    public static String request(String input, String latinCommand) {
        if (latinCommand != null && LATIN_NEGATION.matcher(latinCommand).find()) return null;
        String normalized = text(input).strip();
        if (KHMER_NEGATION.matcher(normalized).matches()) return null;
        if ((latinCommand != null && LATIN_COMMAND_ONLY.matcher(latinCommand).matches())
                || STANDALONE_KHMER.matcher(normalized).matches()) {
            return "km-KH";
        }
        var match = COMMAND.matcher(normalized);
        return match.matches() ? mapLanguage(match.group(1)) : null;
    }

    public static String requestedLanguage(String input, String latinCommand) {
        if (latinCommand != null && LATIN_NEGATION.matcher(latinCommand).find()) return null;
        String normalized = text(input).strip();
        if (KHMER_NEGATION.matcher(normalized).matches()) return null;
        String exact = request(input, latinCommand);
        if (exact != null) return exact;
        if (latinCommand != null && LATIN_COMMAND.matcher(latinCommand).lookingAt()) {
            return "km-KH";
        }
        var match = COMMAND_PREFIX.matcher(normalized);
        return match.lookingAt() ? mapLanguage(match.group(1)) : null;
    }

    public static boolean isLanguageOnlyRequest(String input) {
        if (input == null || input.isBlank()) return false;
        String latin = Normalizer.normalize(input, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").strip();
        return request(input, latin) != null;
    }

    private static String mapLanguage(String name) {
        return switch (name) {
            case "ខ្មែរ" -> "km-KH";
            case "អង់គ្លេស" -> "en";
            case "វៀតណាម" -> "vi";
            case "ចិន" -> "zh-CN";
            case "ជប៉ុន" -> "ja-JP";
            case "កូរ៉េ" -> "ko-KR";
            case "បារាំង" -> "fr-FR";
            case "រុស្ស៊ី" -> "ru-RU";
            case "ថៃ" -> "th-TH";
            case "ឡាវ" -> "lo-LA";
            case "ហិណ្ឌី", "ហ៊ីនឌី" -> "hi-IN";
            case "អេស្ប៉ាញ" -> "es-ES";
            case "ព័រទុយហ្គាល់" -> "pt-PT";
            case "អាល្លឺម៉ង់" -> "de-DE";
            case "អ៊ីតាលី" -> "it-IT";
            case "អារ៉ាប់" -> "ar-SA";
            default -> null;
        };
    }
}
