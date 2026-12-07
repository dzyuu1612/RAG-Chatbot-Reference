package com.blueai.product.locale;

import com.blueai.product.pipeline.tier1.ProductBudgetInput;
import com.blueai.product.pipeline.tier1.ProductSelection;
import com.blueai.rag.chat.locale.languages.KhmerLanguage;
import com.blueai.rag.chat.locale.ReplyLanguages;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Recognizes Khmer sales fields before the shared catalogue rules validate them. */
public final class KhmerSalesInput {
    public static final String UNCONFIRMED_CURRENCY = " blueai_unconfirmed_khmer_currency ";
    private static final String PLAN = "(?:កញ្ចប់|គម្រោង|ផែនការ)";
    private static final String POLITE = "(?:បាទ|ចាស|ចា៎|ណា)";
    private static final Map<String, Integer> NUMBERS = Map.ofEntries(
            Map.entry("មួយ", 1), Map.entry("ពីរ", 2), Map.entry("បី", 3), Map.entry("បួន", 4),
            Map.entry("ប្រាំ", 5), Map.entry("ប្រាំមួយ", 6), Map.entry("ប្រាំពីរ", 7),
            Map.entry("ប្រាំបី", 8), Map.entry("ប្រាំបួន", 9));
    private static final Map<String, Integer> TENS_MAP = Map.of(
            "ដប់", 10, "ម្ភៃ", 20, "សាមសិប", 30, "សែសិប", 40, "ហាសិប", 50,
            "ហុកសិប", 60, "ចិតសិប", 70, "ប៉ែតសិប", 80, "កៅសិប", 90);
    private static final String ONES = "(?:ប្រាំមួយ|ប្រាំពីរ|ប្រាំបី|ប្រាំបួន|មួយ|ពីរ|បី|បួន|ប្រាំ)";
    private static final String TENS = "(?:ដប់|ម្ភៃ|សាមសិប|សែសិប|ហាសិប|ហុកសិប|ចិតសិប|ប៉ែតសិប|កៅសិប)";
    private static final String DAY_NUMBER = "(?:" + TENS + ONES + "?|" + ONES + "|[0-9]{1,4})";
    private static final Pattern DURATION = Pattern.compile(
            "(?<![0-9.,/-]|មួយ|ពីរ|បី|បួន|ប្រាំ|ដប់|ម្ភៃ|សាមសិប|សែសិប|ហាសិប|ហុកសិប|ចិតសិប|ប៉ែតសិប|កៅសិប|ប៉ុន្មាន|រយ|ពាន់)("
                    + DAY_NUMBER + ")\\s*(ថ្ងៃ(?!ទី\\s*[0-9])|សប្តាហ៍|សប្ដាហ៍|អាទិត្យ|ខែ)");
    private static final Pattern AMBIGUOUS_DURATION = Pattern.compile(
            "(?<![0-9.,/-])" + DAY_NUMBER + "\\s*(?:ថ្ងៃ|សប្តាហ៍|សប្ដាហ៍|អាទិត្យ|ខែ)?\\s*(?:ទៅ|ដល់|ឬ|[-–—~])\\s*"
                    + DAY_NUMBER + "\\s*(?:ថ្ងៃ|សប្តាហ៍|សប្ដាហ៍|អាទិត្យ|ខែ)"
                    + "|(?:ប្រហែល|ប្រមាណ(?:ជា)?)\\s*" + DAY_NUMBER + "\\s*(?:ថ្ងៃ|សប្តាហ៍|សប្ដាហ៍|អាទិត្យ|ខែ)"
                    + "|(?:មួយ)?(?:ថ្ងៃ|សប្តាហ៍|សប្ដាហ៍|ខែ)កន្លះ|កន្លះ(?:ថ្ងៃ|សប្តាហ៍|សប្ដាហ៍|ខែ)"
                    + "|(?:ពីរបី|ប៉ុន្មាន)\\s*(?:ថ្ងៃ|សប្តាហ៍|សប្ដាហ៍|អាទិត្យ|ខែ)");
    private static final Pattern NON_GREGORIAN_CALENDAR = Pattern.compile("ព\\.\\s*ស\\.");
    private static final Pattern DATE = Pattern.compile(
            "ថ្ងៃទី\\s*[0-9]|ស្អែក|ថ្ងៃស្អែក|ខានស្អែក|សប្តាហ៍ក្រោយ|សប្ដាហ៍ក្រោយ|ខែក្រោយ|ព\\.\\s*ស\\."
                    + "|(?:មករា|កុម្ភៈ|មីនា|មេសា|ឧសភា|មិថុនា|កក្កដា|សីហា|កញ្ញា|តុលា|វិច្ឆិកា|ធ្នូ)");
    private static final Pattern SUPPORT = Pattern.compile(
            "ដំឡើង|បើកដំណើរការ|បើករ៉ូមីង|រ៉ូមីងទិន្នន័យ|ប្រើមិនបាន|គ្មានសេវា|គ្មានអ៊ីនធឺណិត|អ៊ីនធឺណិតមិនដើរ|ភ្ជាប់មិនបាន|ស្កេន"
                    + "|គាំទ្រ\\s*e-?sim\\s*(?:ទេ|ឬទេ)"
                    + "|(?:iphone|ទូរសព្ទ|ទូរស័ព្ទ|ឧបករណ៍).{0,18}(?:គាំទ្រ|ប្រើបានទេ)"
                    + "|ចាក់សោបណ្តាញ|ចាក់សោបណ្ដាញ|ចាក់សោស៊ីម|ចាក់សោទូរសព្ទ|ចាក់សោទូរស័ព្ទ|ទូរសព្ទជាប់សោ|ទូរស័ព្ទជាប់សោ");
    private static final Pattern SALES = Pattern.compile(
            "ចង់(?:បាន|ទិញ)|ត្រូវការ(?:រក|ទិញ|ប្រើ)|សុំ\\s*(?:ទិញ|e-?sim|អ៊ី-?ស៊ីម|ស៊ីម)|ទិញ|ណែនាំ|រក(?:ស៊ីម|កញ្ចប់)"
                    + "|ធ្វើដំណើរ|ដើរលេង|ទៅ(?:ប្រទេស|ក្រៅប្រទេស)|(?:សុំ|មាន|តម្លៃ|មើល|ប្តូរ|ប្ដូរ)\\s*" + PLAN);
    private static final Pattern HYBRID_SIGNAL = Pattern.compile(
            "កញ្ចប់|គម្រោង|តម្លៃ|ថ្លៃ|ថោក|អ៊ីនធឺណិត|ទិន្នន័យ|ទិញ|ជ្រើសរើស|បញ្ជាទិញ|ណែនាំ|ទេសចរណ៍|ក្រៅប្រទេស|ជីហ្គាបៃ|ហ្គីហ្គាបៃ");
    private static final Pattern AVAILABILITY = Pattern.compile(
            "(?:មាន|គាំទ្រ|ប្រើ).{0,45}(?:ទេ|ឬទេ)|(?:e-?sim|អ៊ី-?ស៊ីម|ស៊ីម|" + PLAN + ").{0,24}(?:ប្រើបានទេ|មានទេ)");
    private static final Pattern PRODUCT = Pattern.compile("e-?sim|អ៊ី-?ស៊ីម|ស៊ីម|" + PLAN);
    private static final Pattern CHOICE = Pattern.compile(
            "^(?:(?:យល់ព្រម|អូខេ|បើអញ្ចឹង|អញ្ចឹង)\\s*)?(?:(?:ខ្ញុំ|ពួកយើង)\\s*)?(?:សុំ\\s*)?"
                    + "(?:បញ្ជាទិញ|កម្ម៉ង់|ជ្រើសរើស|រើស|យក|ទិញ|បញ្ជាក់(?:ការ)?បញ្ជាទិញ"
                    + "|សុំ(?=\\s*(?:" + PLAN + "|មួយ|អា))|ចង់\\s*(?:បញ្ជាទិញ|ជ្រើសរើស|ទិញ)|ត្រូវការ\\s*(?:បញ្ជាទិញ|ជ្រើសរើស|ទិញ))");
    private static final Pattern UNCONFIRMED = Pattern.compile(
            "[?？]|មិន(?:យក|ទិញ|បញ្ជាទិញ|ជ្រើសរើស|ត្រូវការ|មែន)|អត់(?:យក|ទិញ)|កុំ|បោះបង់|ប្រសិនបើ|បើ(?!អញ្ចឹង)|ឧបមា|ឬ"
                    + "|ថ្លៃប៉ុន្មាន|តម្លៃប៉ុន្មាន|ប៉ុន្មាន|យ៉ាងម៉េច|ដូចម្តេច|ដូចម្ដេច|បានទេ"
                    + "|(?:^|\\s)ទេ(?:\\s*" + POLITE + ")?[.!។៕ ]*$"
                    + "|ប្រៀបធៀប|សុំសួរ|សុំមើល|(?:និង|ជាមួយ|រួមទាំង)\\s*(?:" + PLAN + "|ទី\\s*[1-9])");
    private static final Pattern ORDINAL = Pattern.compile(
            "(?:" + PLAN + "|ជម្រើស|មួយ|លេខ)\\s*(?:ដំបូង"
                    + "|ទី\\s*([1-9][0-9]?|ប្រាំមួយ|មួយ|ពីរ|បី|បួន|ប្រាំ)"
                    + "(?![0-9.,]|\\s*(?:ថ្ងៃ|សប្តាហ៍|សប្ដាហ៍|អាទិត្យ|ខែ|នាក់|មនុស្ស|ស៊ីម|gb|mb|tb|ជី|មេ|vnd|usd|eur|gbp|cny|jpy|krw|khr|riel|រៀល|ដុង|ដុល្លារ|អឺរ៉ូ)))");
    private static final Pattern THIS = Pattern.compile("(?:" + PLAN + "|មួយ|ជម្រើស)\\s*(?:នេះ|នោះ)");
    private static final Pattern MULTIPLIER = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(ពាន់|ម៉ឺន|សែន|លាន)");
    private static final Map<String, Long> MULTIPLIER_FACTORS = Map.of(
            "ពាន់", 1_000L,
            "ម៉ឺន", 10_000L,
            "សែន", 100_000L,
            "លាន", 1_000_000L);
    private static final Pattern PRICE = Pattern.compile(
            "តម្លៃ\\s*((?:vnd|usd|eur|gbp|cny|jpy|krw|khr|៛|\\$|€|¥|£)\\s*)?([0-9]+(?:[.,][0-9]+)*)(?:\\s*(ពាន់|ម៉ឺន|សែន|លាន))?\\s*"
                    + "(vnd|usd|eur|gbp|cny|jpy|krw|khr|៛|\\$|€|¥|£|ដុង|រៀល|បាត|thb|ដុល្លារ(?:អាមេរិក|សហរដ្ឋអាមេរិក)?|អឺរ៉ូ|ផោន|យ៉េន|វ៉ុន|យ័ន)?");
    private static final Pattern REPEAT = Pattern.compile(
            "(?:សុំមើល|បង្ហាញ|សុំ)\\s*(?:បញ្ជី|តារាង|កញ្ចប់).{0,20}(?:ម្តងទៀត|ម្ដងទៀត|ឡើងវិញ|ថ្មី)");
    private static final Pattern LANGUAGE_MENTION = Pattern.compile(
            "ភាសា\\s*(?:ខ្មែរ|អង់គ្លេស|វៀតណាម|ចិន|ជប៉ុន|កូរ៉េ|បារាំង|រុស្ស៊ី|ថៃ|ឡាវ|ហិណ្ឌី|ហ៊ីនឌី|អេស្ប៉ាញ|ព័រទុយហ្គាល់|អាល្លឺម៉ង់|អ៊ីតាលី|អារ៉ាប់)");

    public static final Map<String, String> PLACES = Map.ofEntries(
            Map.entry("វៀតណាម", "vietnam"),
            Map.entry("ជប៉ុន", "japan"),
            Map.entry("កូរ៉េខាងត្បូង", "south korea"),
            Map.entry("កូរ៉េ", "south korea"),
            Map.entry("ចិនដីគោក", "china"),
            Map.entry("ចិន", "china"),
            Map.entry("សហរដ្ឋអាមេរិក", "united states"),
            Map.entry("អាមេរិក", "united states"),
            Map.entry("ព្រះរាជាណាចក្រថៃ", "thailand"),
            Map.entry("ថៃ", "thailand"),
            Map.entry("តៃវ៉ាន់", "taiwan"),
            Map.entry("ហុងកុង", "hong kong"),
            Map.entry("សិង្ហបុរី", "singapore"),
            Map.entry("ម៉ាឡេស៊ី", "malaysia"),
            Map.entry("ឥណ្ឌូនេស៊ី", "indonesia"),
            Map.entry("ឥណ្ឌា", "india"),
            Map.entry("ហ្វីលីពីន", "philippines"),
            Map.entry("ព្រះរាជាណាចក្រកម្ពុជា", "cambodia"),
            Map.entry("កម្ពុជា", "cambodia"),
            Map.entry("ឡាវ", "laos"),
            Map.entry("អូស្ត្រាលី", "australia"),
            Map.entry("នូវែលសេឡង់", "new zealand"),
            Map.entry("កាណាដា", "canada"),
            Map.entry("បារាំង", "france"),
            Map.entry("អាល្លឺម៉ង់", "germany"),
            Map.entry("ចក្រភពអង់គ្លេស", "united kingdom"),
            Map.entry("អង់គ្លេស", "united kingdom"),
            Map.entry("អេស្ប៉ាញ", "spain"),
            Map.entry("អ៊ីតាលី", "italy"),
            Map.entry("ស្វីស", "switzerland"),
            Map.entry("រុស្ស៊ី", "russia"),
            Map.entry("អេមីរ៉ាតអារ៉ាប់រួម", "united arab emirates"),
            Map.entry("តួកគី", "turkey"),
            Map.entry("ហូឡង់", "netherlands"),
            Map.entry("ប្រេស៊ីល", "brazil"),
            Map.entry("អេហ្ស៊ីប", "egypt"));
    private static final Pattern PLACES_PATTERN = Pattern.compile("(?<!ភាសា)(?:"
            + PLACES.keySet().stream().sorted(Comparator.comparingInt(String::length).reversed())
                    .map(Pattern::quote).collect(Collectors.joining("|")) + ")");

    private KhmerSalesInput() { }

    public static boolean enabled(String text) {
        return ReplyLanguages.khmerEnabled() && KhmerLanguage.hasScript(text);
    }

    public static String normalizeDigits(String text) {
        if (text == null) return "";
        StringBuilder normalized = new StringBuilder();
        for (char ch : KhmerLanguage.text(text).toCharArray()) {
            normalized.append(ch >= '\u17e0' && ch <= '\u17e9' ? (char) ('0' + ch - '\u17e0') : ch);
        }
        return normalized.toString();
    }

    public static String input(String text) {
        return normalizeDigits(text).toLowerCase(Locale.ROOT);
    }

    public static boolean isProduct(String text) { return enabled(text) && PRODUCT.matcher(input(text)).find(); }
    public static boolean wantsAdvice(String text) { return enabled(text) && SALES.matcher(input(text)).find(); }

    public static boolean hybridSignal(String normalized) {
        return enabled(normalized) && (HYBRID_SIGNAL.matcher(input(normalized)).find() || wantsAdvice(normalized));
    }

    public static boolean availability(String text) { return isProduct(text) && AVAILABILITY.matcher(input(text)).find(); }
    public static boolean support(String text) { return enabled(text) && SUPPORT.matcher(input(text)).find(); }
    public static boolean asksToListAgain(String text) { return enabled(text) && REPEAT.matcher(input(text)).find(); }
    public static boolean greeting(String text) { return enabled(text) && KhmerLanguage.isGreeting(text); }

    public static boolean yes(String text) {
        return enabled(text) && input(text).strip().matches(
                "(?:បាទ|ចាស|ចា៎|ត្រូវហើយ|បញ្ជាក់|យល់ព្រម|ព្រម|អូខេ)(?:\\s*" + POLITE + "|\\s*(?:តែម្ដង|តែម្តង))?(?=$|[ ,.!?;។៕])(?:.*)");
    }

    public static boolean no(String text) {
        return enabled(text) && input(text).strip().matches(
                "(?:ទេ|មិន(?:មែន|យក|យល់ព្រម)?(?:\\s*ទេ)?|អត់(?:យក)?(?:\\s*ទេ)?)\\s*" + POLITE + "?[.!។៕ ]*");
    }

    public static boolean acknowledgement(String text) {
        return enabled(text) && input(text).strip().matches(
                "(?:អរគុណ(?:ច្រើន)?|ទទួលជ្រាប|យល់ហើយ|អូខេ|បាន(?:ហើយ)?)\\s*" + POLITE + "?[.!។៕ ]*");
    }

    public static String dataUnits(String text) {
        if (!enabled(text)) return text;
        return input(text)
                .replaceAll("(?<=\\d)\\s*(?:ជីហ្គាបៃ|ហ្គីហ្គាបៃ|ជីហ្គា|ជី)", " gb ")
                .replaceAll("(?<=\\d)\\s*(?:មេហ្គាបៃ|មេហ្គា|មេ)", " mb ")
                .replaceAll("(?<=\\d)\\s*(?:តេរ៉ាបៃ|តេរ៉ា)", " tb ")
                .replaceAll("ក្នុងមួយថ្ងៃ|មួយថ្ងៃ|/ថ្ងៃ|រាល់ថ្ងៃ|ប្រចាំថ្ងៃ", " daily ")
                .replaceAll("អ៊ីនធឺណិតគ្មានដែនកំណត់|ទិន្នន័យគ្មានដែនកំណត់|គ្មានដែនកំណត់|មិនកំណត់", " unlimited data ");
    }

    public static boolean ambiguousDuration(String text) { return enabled(text) && AMBIGUOUS_DURATION.matcher(input(text)).find(); }
    public static boolean mentionsDate(String text) { return enabled(text) && DATE.matcher(input(text)).find(); }
    public static boolean hasNonGregorianCalendar(String text) { return enabled(text) && NON_GREGORIAN_CALENDAR.matcher(input(text)).find(); }

    public static String durations(String text) {
        if (!enabled(text)) return text;
        return DURATION.matcher(input(text)).replaceAll(m -> {
            String unit = switch (m.group(2)) {
                case "ថ្ងៃ" -> "days";
                case "ខែ" -> "months";
                default -> "weeks";
            };
            int count = number(m.group(1));
            if (unit.equals("months")) return count == 1 ? " 1 month " : " " + count + " months ";
            return " " + count + " " + unit + " ";
        });
    }

    public static Integer bareDays(String text) {
        if (!ReplyLanguages.khmerEnabled() || text == null || !text.matches(".*[\u17e0-\u17e9\\p{IsKhmer}].*")) return null;
        String value = input(text).replaceFirst("^(?:បាទ|ចាស|ចា៎|អូខេ|បាន)[ ,.!។៕]+", "")
                .replaceFirst("\\s*" + POLITE + "[.!។៕ ]*$", "").strip();
        return value.matches(DAY_NUMBER) ? number(value) : null;
    }

    public static String maskLanguageMentions(String text) {
        if (text == null) return "";
        return LANGUAGE_MENTION.matcher(KhmerLanguage.text(text)).replaceAll(" ");
    }

    public static boolean destinationOnly(String text) {
        if (!enabled(text)) return false;
        String stripped = input(text).strip();
        var match = Pattern.compile("(?:ទៅ\\s*)?(?:ប្រទេស\\s*)?(" + PLACES_PATTERN.pattern() + ")\\s*" + POLITE + "?[.!។៕ ]*")
                .matcher(stripped);
        return match.matches() && !isGuardedPlace(stripped, match.start(1), match.end(1), match.group(1));
    }

    private static boolean isGuardedPlace(String text, int start, int end, String place) {
        String before = text.substring(0, start);
        String after = text.substring(end);
        return switch (place) {
            case "កម្ពុជា" -> before.matches("(?s).*(?:ជនជាតិ|មនុស្ស|ស៊ីម|លេខ|ម៉ោង|ភាសា|ប្រជាជន|លុយ|សញ្ជាតិ)\\s*$");
            case "ថៃ", "វៀតណាម", "ចិន", "ជប៉ុន", "កូរ៉េ", "ឡាវ", "អង់គ្លេស", "បារាំង" ->
                    before.matches("(?s).*(?:ភាសា|អក្សរ|ជនជាតិ|ប្រជាជន|លុយ|សញ្ជាតិ)\\s*$");
            case "អាមេរិក" -> after.matches("(?s)^(?:ខាងជើង|ខាងត្បូង|កណ្តាល|កណ្ដាល|ឡាទីន).*");
            default -> false;
        };
    }

    public static String destinations(String text) {
        if (!enabled(text)) return text;
        String normalized = normalizeDigits(text).replaceAll("មិនបានទៅ\\s*|មិនយក\\s*|មិនមែន\\s*|មិនរួមបញ្ចូល\\s*|មិនទៅ\\s*|លើកលែងតែ\\s*", " not ");
        var matcher = PLACES_PATTERN.matcher(normalized);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String place = matcher.group();
            String replacement = isGuardedPlace(normalized, matcher.start(), matcher.end(), place)
                    ? place
                    : " " + PLACES.get(place) + " ";
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(result);
        return result.toString().replaceAll("\\s+", " ").strip();
    }

    public static String money(String text) {
        if (!enabled(text) && !(ReplyLanguages.khmerEnabled() && text != null && text.indexOf('\u17db') >= 0)) {
            return text;
        }
        String normalized = input(text);
        if (normalized.matches(".*(?:(?:\\d\\s*|ប្រាក់\\s*)បាត|(?<![\\p{IsKhmer}])បាត(?![\\p{IsKhmer}])).*")
                || normalized.matches(".*(?<![a-z])thb(?![a-z]).*")) {
            return UNCONFIRMED_CURRENCY;
        }
        String expanded = expandMultipliers(normalized);
        return expanded
                .replaceAll("ថវិកា(?:\\s*(?:មិនលើស|មិនគួរលើស))?", " budget ")
                .replaceAll("មិនលើស(?:ពី)?|ក្រោម|តិចជាង", " under ")
                .replaceAll("៛|រៀល|(?<![a-z])(?:khr|riel)(?![a-z])", " khr ")
                .replaceAll("ដុង", " vnd ")
                .replaceAll("ដុល្លារអាមេរិក|ដុល្លារសហរដ្ឋអាមេរិក", " usd ")
                .replaceAll("ដុល្លារ", " dollars ")
                .replaceAll("អឺរ៉ូ", " eur ")
                .replaceAll("ផោន", " gbp ")
                .replaceAll("យ៉េន", " jpy ")
                .replaceAll("វ៉ុន", " krw ")
                .replaceAll("យ័ន", " cny ")
                .replaceAll("\\s*" + POLITE + "[.!។៕ ]*$", "")
                .replaceAll("\\s+", " ").strip();
    }

    private static String expandMultipliers(String text) {
        var matcher = MULTIPLIER.matcher(text);
        if (!matcher.find()) return text;
        matcher.reset();
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String rawNum = matcher.group(1);
            long factor = MULTIPLIER_FACTORS.get(matcher.group(2));
            String normalizedNum = (rawNum.matches("\\d{1,3}(?:,\\d{3})+") || rawNum.matches("\\d{1,3}(?:\\.\\d{3})+"))
                    ? rawNum.replace(",", "").replace(".", "")
                    : rawNum.replace(',', '.');
            BigDecimal scaled = new BigDecimal(normalizedNum).multiply(BigDecimal.valueOf(factor));
            matcher.appendReplacement(out, Matcher.quoteReplacement(scaled.stripTrailingZeros().toPlainString()));
        }
        matcher.appendTail(out);
        return out.toString();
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
        return CHOICE.matcher(normalized).find() && !UNCONFIRMED.matcher(normalized).find()
                && ORDINAL.matcher(normalized).results().limit(2).count() < 2;
    }

    public static boolean bareOrder(String text) {
        return confirmedChoice(text) && input(text).strip().matches(
                "(?:(?:យល់ព្រម|អូខេ|បើអញ្ចឹង|អញ្ចឹង)\\s*)?(?:(?:ខ្ញុំ|ពួកយើង)\\s*)?(?:សុំ\\s*)?"
                        + "(?:បញ្ជាទិញ(?:តែម្ដង|តែម្តង)?|កម្ម៉ង់(?:តែម្ដង|តែម្តង)?|បញ្ជាក់(?:ការ)?បញ្ជាទិញ)\\s*" + POLITE + "?[.!។៕ ]*");
    }

    public static Integer ordinal(String text) {
        if (!enabled(text)) return null;
        var match = ORDINAL.matcher(input(text));
        if (!match.find()) return null;
        return match.group(1) == null ? 1 : number(match.group(1));
    }

    public static boolean thisPlan(String text) { return enabled(text) && THIS.matcher(input(text)).find(); }

    public static ProductSelection.PriceChoice priceChoice(String text) {
        if (!confirmedChoice(text)) return null;
        var match = PRICE.matcher(input(text));
        if (!match.find()) return null;
        String prefix = match.group(1) == null ? "" : match.group(1).strip();
        if ("៛".equals(prefix)) prefix = "khr";
        String amountText = match.group(2);
        String multiplier = match.group(3);
        if (multiplier != null) {
            amountText = expandMultipliers(amountText + " " + multiplier);
        }
        String suffix = match.group(4);
        String value = (prefix.isEmpty() ? "" : prefix + " ") + amountText;
        if (suffix != null) {
            String mapped = switch (suffix) {
                case "៛", "រៀល" -> "khr";
                case "ដុង" -> "vnd";
                case "ដុល្លារអាមេរិក", "ដុល្លារសហរដ្ឋអាមេរិក" -> "usd";
                case "ដុល្លារ" -> "dollars";
                case "អឺរ៉ូ" -> "eur";
                case "ផោន" -> "gbp";
                case "យ៉េន" -> "jpy";
                case "វ៉ុន" -> "krw";
                case "យ័ន" -> "cny";
                default -> suffix;
            };
            value += " " + mapped;
        }
        if (match.find()) return new ProductSelection.PriceChoice(null, null);
        var state = new ProductBudgetInput.State();
        state.apply(value);
        var budget = state.value();
        return budget == null ? new ProductSelection.PriceChoice(null, null)
                : new ProductSelection.PriceChoice(budget.amount(), budget.currencyCode());
    }

    public static Integer number(String token) {
        if (token == null || token.isEmpty()) return null;
        if (Character.isDigit(token.charAt(0))) return Integer.valueOf(token);
        Integer exact = NUMBERS.get(token);
        if (exact != null) return exact;
        for (var entry : TENS_MAP.entrySet()) {
            String prefix = entry.getKey();
            if (token.startsWith(prefix)) {
                String rest = token.substring(prefix.length());
                if (rest.isEmpty()) return entry.getValue();
                Integer ones = NUMBERS.get(rest);
                return ones == null ? null : entry.getValue() + ones;
            }
        }
        return null;
    }
}
