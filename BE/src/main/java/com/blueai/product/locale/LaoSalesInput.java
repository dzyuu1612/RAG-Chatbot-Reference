package com.blueai.product.locale;

import com.blueai.product.pipeline.tier1.ProductBudgetInput;
import com.blueai.product.pipeline.tier1.ProductSelection;
import com.blueai.rag.chat.locale.languages.LaoLanguage;
import com.blueai.rag.chat.locale.ReplyLanguages;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Recognizes Lao sales fields before the shared catalogue rules validate them. */
public final class LaoSalesInput {
    public static final String UNCONFIRMED_CURRENCY = " blueai_unconfirmed_lao_currency ";
    private static final String PLAN = "(?:ແພັກເກັດ|ແພັກ|ແຜນ|ລາຍການ)";
    private static final String POLITE = "(?:ເຈົ້າ|ໂດຍ|ນະ)";
    private static final Map<String, Integer> NUMBERS = Map.ofEntries(
            Map.entry("ໜຶ່ງ", 1), Map.entry("ເອັດ", 1), Map.entry("ສອງ", 2), Map.entry("ສາມ", 3),
            Map.entry("ສີ່", 4), Map.entry("ຫ້າ", 5), Map.entry("ຫົກ", 6), Map.entry("ເຈັດ", 7),
            Map.entry("ແປດ", 8), Map.entry("ເກົ້າ", 9), Map.entry("ສິບ", 10), Map.entry("ຊາວ", 20),
            Map.entry("ສາມສິບ", 30), Map.entry("ສາມສິບເອັດ", 31));
    private static final String DAY_NUMBER =
            "(?:ຊາວ(?:ເອັດ|ໜຶ່ງ|ສອງ|ສາມ|ສີ່|ຫ້າ|ຫົກ|ເຈັດ|ແປດ|ເກົ້າ)?"
                    + "|(?:ສາມ|ສີ່|ຫ້າ|ຫົກ|ເຈັດ|ແປດ|ເກົ້າ)?ສິບ(?:ເອັດ|ໜຶ່ງ|ສອງ|ສາມ|ສີ່|ຫ້າ|ຫົກ|ເຈັດ|ແປດ|ເກົ້າ)?"
                    + "|ໜຶ່ງ|ສອງ|ສາມ|ສີ່|ຫ້າ|ຫົກ|ເຈັດ|ແປດ|ເກົ້າ|[0-9]{1,4})";
    private static final Pattern DURATION = Pattern.compile(
            "(?<![0-9.,/-]|ໜຶ່ງ|ສອງ|ສາມ|ສີ່|ຫ້າ|ຫົກ|ເຈັດ|ແປດ|ເກົ້າ|ຊາວ|ສິບ|ເອັດ|ບໍ່ເທົ່າໃດ|ຮ້ອຍ|ພັນ)("
                    + DAY_NUMBER + ")\\s*(ມື້|ວັນ(?!ທີ\\s*[0-9])|ອາທິດ|ສັບປະດາ|ເດືອນ)");
    private static final Pattern AMBIGUOUS_DURATION = Pattern.compile(
            "(?<![0-9.,/-])" + DAY_NUMBER + "\\s*(?:ມື້|ວັນ|ອາທິດ|ສັບປະດາ|ເດືອນ)?\\s*(?:ຫາ|ຫຼື|ຫລື|[-–—~])\\s*"
                    + DAY_NUMBER + "\\s*(?:ມື້|ວັນ|ອາທິດ|ສັບປະດາ|ເດືອນ)"
                    + "|(?:ປະມານ|ລາວໆ?)\\s*" + DAY_NUMBER + "\\s*(?:ມື້|ວັນ|ອາທິດ|ສັບປະດາ|ເດືອນ)"
                    + "|(?:ມື້|ອາທິດ|ເດືອນ)ເຄິ່ງ|ເຄິ່ງ(?:ມື້|ເດືອນ)"
                    + "|ສອງສາມ\\s*(?:ມື້|ວັນ|ອາທິດ|ສັບປະດາ|ເດືອນ)|ບໍ່ເທົ່າໃດ\\s*(?:ມື້|ວັນ|ອາທິດ|ສັບປະດາ|ເດືອນ)|ຈັກໜ່ອຍ\\s*(?:ມື້|ວັນ)");
    private static final Pattern NON_GREGORIAN_CALENDAR = Pattern.compile("ພ\\.\\s*ສ\\.");
    private static final Pattern DATE = Pattern.compile(
            "ວັນທີ\\s*[0-9]|ມື້ອື່ນ|ມື້ຮື|ອາທິດໜ້າ|ເດືອນໜ້າ|ພ\\.\\s*ສ\\."
                    + "|(?:ມັງກອນ|ກຸມພາ|ມີນາ|ເມສາ|ພຶດສະພາ|ມິຖຸນາ|ກໍລະກົດ|ສິງຫາ|ກັນຍາ|ຕຸລາ|ພະຈິກ|ທັນວາ)");
    private static final Pattern SUPPORT = Pattern.compile(
            "ຕິດຕັ້ງ|ເປີດໃຊ້ງານ|ເປີດໂຣມມິງ|ໂຣມມິງຂໍ້ມູນ|ໃຊ້ງານບໍ່ໄດ້|ໃຊ້ບໍ່ໄດ້|ບໍ່ມີສັນຍານ|ບໍ່ມີເນັດ|ເນັດບໍ່ຂຶ້ນ|ເຊື່ອມຕໍ່ບໍ່ໄດ້|ສະແກນ"
                    + "|ຮອງຮັບ\\s*e-?sim\\s*(?:ບໍ່|ບໍ|ຫຼືບໍ່|ຫລືບໍ່)"
                    + "|(?:iphone|ເຄື່ອງ|ມືຖື|ໂທລະສັບ).{0,18}(?:ຮອງຮັບ|ໃຊ້ໄດ້ບໍ່|ໃຊ້ໄດ້ບໍ)"
                    + "|ລັອກເຄືອຂ່າຍ|ລັອກຊິມ|ລັອກເຄື່ອງ|ເຄື່ອງລັອກ");
    private static final Pattern SALES = Pattern.compile(
            "ຢາກ(?:ໄດ້|ຊື້)|ຕ້ອງການ(?:ຫາ|ຊື້|ໃຊ້)|ຂໍ\\s*(?:ຊື້|e-?sim|ອີ-?ຊິມ|ຊິມ)|ຊື້|ແນະນຳ|ຫາ(?:ຊິມ|ແພັກ)"
                    + "|ເດີນທາງ|ທ່ຽວ|ໄປ(?:ປະເທດ|ຕ່າງປະເທດ)|(?:ຂໍ|ມີ|ລາຄາ|ເບິ່ງ|ປ່ຽນ)\\s*" + PLAN);
    private static final Pattern HYBRID_SIGNAL = Pattern.compile(
            "ແພັກເກັດ|ແພັກ|ລາຄາ|ແພງ|ຖືກ|ເນັດ|ອິນເຕີເນັດ|ດາຕ້າ|ຂໍ້ມູນ|ຊື້|ເລືອກ|ສັ່ງຊື້|ແນະນຳ|ທ່ອງທ່ຽວ|ຕ່າງປະເທດ|ກິກະໄບ|ກິກາໄບຕ໌");
    private static final Pattern AVAILABILITY = Pattern.compile(
            "(?:ມີ|ຮອງຮັບ).{0,45}(?:ບໍ່|ບໍ|ຫຼືບໍ່|ຫລືບໍ່)|(?:e-?sim|ອີ-?ຊິມ|ຊິມ|" + PLAN + ").{0,24}(?:ໃຊ້ໄດ້ບໍ່|ໃຊ້ໄດ້ບໍ|ມີບໍ່|ມີບໍ)");
    private static final Pattern PRODUCT = Pattern.compile("e-?sim|ອີ-?ຊິມ|ຊິມ|" + PLAN);
    private static final Pattern CHOICE = Pattern.compile(
            "^(?:(?:ຕົກລົງ|ໂອເຄ|ຖ້າຊັ້ນ)\\s*)?(?:(?:ຂ້ອຍ|ຂ້າພະເຈົ້າ|ຜົມ|ເຮົາ)\\s*)?(?:ຂໍ\\s*)?"
                    + "(?:ສັ່ງຊື້|ສັ່ງ|ເລືອກ|ເອົາ|ຊື້|ຮັບ(?!ຊາບ|ປະກັນ|ຮອງ|ຜິດ)|ຢືນຢັນ(?:ການ)?ສັ່ງຊື້"
                    + "|ຂໍ(?=\\s*(?:" + PLAN + "|ອັນ|ໂຕ))|ຢາກ\\s*(?:ສັ່ງຊື້|ເລືອກ|ຊື້)|ຕ້ອງການ\\s*(?:ສັ່ງຊື້|ເລືອກ|ຊື້))");
    private static final Pattern UNCONFIRMED = Pattern.compile(
            "[?？]|ບໍ່(?:ເອົາ|ຊື້|ສັ່ງ|ເລືອກ|ຕ້ອງການ|ແມ່ນ)|ຢ່າ(?!ງ)|ຍົກເລີກ|ຖ້າ(?!ຊັ້ນ)|ສົມມຸດ|ຫຼື|ຫລື|ເທົ່າໃດ|ຈັກກີບ|ຈັກບາດ|ແນວໃດ"
                    + "|ໄດ້ບໍ່|ໄດ້ບໍ|(?:^|\\s)ບໍ່(?:\\s*" + POLITE + ")?[.! ]*$|ບໍ(?:\\s*" + POLITE + ")?[.! ]*$"
                    + "|ປຽບທຽບ|ຂໍຊາບ|ສອບຖາມ|ຂໍເບິ່ງ|(?:ແລະ|ກັບ|ລວມ)\\s*(?:" + PLAN + "|ອັນທີ|ໂຕທີ|ທີ\\s*[1-9])");
    private static final Pattern ORDINAL = Pattern.compile(
            "(?:" + PLAN + "|ອັນ|ໂຕ|ລາຍການ|ຕົວເລືອກ)\\s*(?:ທຳອິດ|ທໍາອິດ|ແຮກ"
                    + "|(?:ທີ|ໝາຍເລກ|ເລກ|#)\\s*([1-9][0-9]?|ໜຶ່ງ|ສອງ|ສາມ|ສີ່|ຫ້າ|ຫົກ)"
                    + "(?![0-9.,]|\\s*(?:ມື້|ວັນ|ອາທິດ|ສັບປະດາ|ເດືອນ|ຄົນ|ທ່ານ|ຊິມ|gb|mb|tb|ກິກ|ເມກ|vnd|usd|eur|gbp|cny|jpy|krw|lak|kip|ກີບ|ດົງ|ບາດ|ໂດລາ|ເອີໂຣ)))");
    private static final Pattern THIS = Pattern.compile("(?:" + PLAN + "|ອັນ|ໂຕ)\\s*(?:ນີ້|ນັ້ນ)");
    private static final Pattern MULTIPLIER = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(ພັນ|ໝື່ນ|ແສນ|ລ້ານ)");
    private static final Map<String, Long> MULTIPLIER_FACTORS = Map.of(
            "ພັນ", 1_000L,
            "ໝື່ນ", 10_000L,
            "ແສນ", 100_000L,
            "ລ້ານ", 1_000_000L);
    private static final Pattern PRICE = Pattern.compile(
            "ລາຄາ\\s*((?:vnd|usd|eur|gbp|cny|jpy|krw|lak|₭|\\$|€|¥|£)\\s*)?([0-9]+(?:[.,][0-9]+)*)(?:\\s*(ພັນ|ໝື່ນ|ແສນ|ລ້ານ))?\\s*"
                    + "(vnd|usd|eur|gbp|cny|jpy|krw|lak|₭|\\$|€|¥|£|ດົງ|ກີບ|ບາດ|thb|ໂດລາ(?:ສະຫະລັດ|ອາເມຣິກາ)?|ເອີໂຣ|ປອນ|ເຢັນ|ວອນ|ຢວນ)?");
    private static final Pattern REPEAT = Pattern.compile(
            "(?:ຂໍເບິ່ງ|ສະແດງ|ຂໍ)\\s*(?:ລາຍການ|ລິດສ໌|ແພັກເກັດ).{0,20}(?:ອີກຄັ້ງ|ອີກເທື່ອ|ໃໝ່)");
    private static final Pattern LANGUAGE_MENTION = Pattern.compile(
            "ພາສາ\\s*(?:ລາວ|ອັງກິດ|ຫວຽດນາມ|ຈີນ|ຍີ່ປຸ່ນ|ເກົາຫຼີ|ຝຣັ່ງ|ຣັດເຊຍ|ໄທ|ຂະເໝນ|ກຳປູເຈຍ|ຮິນດີ|ອິນເດຍ|ແອັດສະປາຍ|ປອກຕຸຍການ|ເຢຍລະມັນ|ອີຕາລີ|ອາຣັບ)");

    public static final Map<String, String> PLACES = Map.ofEntries(
            Map.entry("ຫວຽດນາມ", "vietnam"),
            Map.entry("ຍີ່ປຸ່ນ", "japan"),
            Map.entry("ເກົາຫຼີໃຕ້", "south korea"),
            Map.entry("ເກົາຫຼີ", "south korea"),
            Map.entry("ຈີນແຜ່ນດິນໃຫຍ່", "china"),
            Map.entry("ຈີນ", "china"),
            Map.entry("ສະຫະລັດອາເມຣິກາ", "united states"),
            Map.entry("ສະຫະລັດອາເມລິກາ", "united states"),
            Map.entry("ສະຫະລັດ", "united states"),
            Map.entry("ອາເມຣິກາ", "united states"),
            Map.entry("ອາເມລິກາ", "united states"),
            Map.entry("ປະເທດໄທ", "thailand"),
            Map.entry("ໄທ", "thailand"),
            Map.entry("ໄຕ້ຫວັນ", "taiwan"),
            Map.entry("ຮົງກົງ", "hong kong"),
            Map.entry("ສິງກະໂປ", "singapore"),
            Map.entry("ມາເລເຊຍ", "malaysia"),
            Map.entry("ອິນໂດເນເຊຍ", "indonesia"),
            Map.entry("ອິນເດຍ", "india"),
            Map.entry("ຟິລິບປິນ", "philippines"),
            Map.entry("ກຳປູເຈຍ", "cambodia"),
            Map.entry("ປະເທດລາວ", "laos"),
            Map.entry("ລາວ", "laos"),
            Map.entry("ອົດສະຕຣາລີ", "australia"),
            Map.entry("ອົດສະຕາລີ", "australia"),
            Map.entry("ນິວຊີແລນ", "new zealand"),
            Map.entry("ການາດາ", "canada"),
            Map.entry("ຝຣັ່ງ", "france"),
            Map.entry("ເຢຍລະມັນ", "germany"),
            Map.entry("ສະຫະລາຊະອານາຈັກ", "united kingdom"),
            Map.entry("ອັງກິດ", "united kingdom"),
            Map.entry("ສະເປນ", "spain"),
            Map.entry("ອີຕາລີ", "italy"),
            Map.entry("ສະວິດເຊີແລນ", "switzerland"),
            Map.entry("ຣັດເຊຍ", "russia"),
            Map.entry("ລັດເຊຍ", "russia"),
            Map.entry("ສະຫະລັດອາຣັບເອມິເຣດ", "united arab emirates"),
            Map.entry("ຕວກກີ", "turkey"),
            Map.entry("ເນເທີແລນ", "netherlands"),
            Map.entry("ບຣາຊິລ", "brazil"),
            Map.entry("ເອຢິບ", "egypt"));
    private static final Pattern PLACES_PATTERN = Pattern.compile("(?<!ພາສາ)(?:"
            + PLACES.keySet().stream().sorted(Comparator.comparingInt(String::length).reversed())
                    .map(Pattern::quote).collect(Collectors.joining("|")) + ")");

    private LaoSalesInput() { }

    public static boolean enabled(String text) {
        return ReplyLanguages.laoEnabled() && LaoLanguage.hasScript(text);
    }

    public static String normalizeDigits(String text) {
        if (text == null) return "";
        StringBuilder normalized = new StringBuilder();
        for (char ch : LaoLanguage.text(text).toCharArray()) {
            normalized.append(ch >= '\u0ed0' && ch <= '\u0ed9' ? (char) ('0' + ch - '\u0ed0') : ch);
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
    public static boolean greeting(String text) { return enabled(text) && LaoLanguage.isGreeting(text); }

    public static boolean yes(String text) {
        return enabled(text) && input(text).strip().matches(
                "(?:ເຈົ້າ|ໂດຍ|ແມ່ນ(?:ແລ້ວ)?|ຖືກຕ້ອງ|ຢືນຢັນ|ຕົກລົງ|ໂອເຄ)(?:\\s*" + POLITE + "|\\s*ເລີຍ)?(?=$|[ ,.!?;])(?:.*)");
    }

    public static boolean no(String text) {
        return enabled(text) && input(text).strip().matches(
                "(?:ບໍ່(?:ແມ່ນ|ເອົາ|ຕົກລົງ)?|ບໍ)\\s*" + POLITE + "?[.! ]*");
    }

    public static boolean acknowledgement(String text) {
        return enabled(text) && input(text).strip().matches(
                "(?:ຂອບໃຈ(?:ຫຼາຍໆ|ຫລາຍໆ)?|ຮັບຊາບ|ເຂົ້າໃຈແລ້ວ|ໂອເຄ|ໄດ້(?:ເລີຍ)?)\\s*" + POLITE + "?[.! ]*");
    }

    public static String dataUnits(String text) {
        if (!enabled(text)) return text;
        return input(text)
                .replaceAll("(?<=\\d)\\s*(?:ກິກາໄບຕ໌|ກິກະໄບ|ກິກ)", " gb ")
                .replaceAll("(?<=\\d)\\s*(?:ເມກາໄບຕ໌|ເມກະໄບ|ເມກ)", " mb ")
                .replaceAll("(?<=\\d)\\s*(?:ເທຣາໄບຕ໌|ເທຣາໄບ)", " tb ")
                .replaceAll("ຕໍ່ມື້|ມື້ລະ|/ມື້|ທຸກມື້|ແຕ່ລະມື້|ລາຍວັນ", " daily ")
                .replaceAll("ເນັດບໍ່ຈຳກັດ|ອິນເຕີເນັດບໍ່ຈຳກັດ|ຂໍ້ມູນບໍ່ຈຳກັດ|ດາຕ້າບໍ່ຈຳກັດ|ບໍ່ອັ້ນ", " unlimited data ");
    }

    public static boolean ambiguousDuration(String text) { return enabled(text) && AMBIGUOUS_DURATION.matcher(input(text)).find(); }
    public static boolean mentionsDate(String text) { return enabled(text) && DATE.matcher(input(text)).find(); }
    public static boolean hasNonGregorianCalendar(String text) { return enabled(text) && NON_GREGORIAN_CALENDAR.matcher(input(text)).find(); }

    public static String durations(String text) {
        if (!enabled(text)) return text;
        return DURATION.matcher(input(text)).replaceAll(m -> {
            String unit = switch (m.group(2)) {
                case "ມື້", "ວັນ" -> "days";
                case "ເດືອນ" -> "months";
                default -> "weeks";
            };
            int count = number(m.group(1));
            if (unit.equals("months")) return count == 1 ? " 1 month " : " " + count + " months ";
            return " " + count + " " + unit + " ";
        });
    }

    public static Integer bareDays(String text) {
        if (!ReplyLanguages.laoEnabled() || text == null || !text.matches(".*[\u0ed0-\u0ed9\\p{IsLao}].*")) return null;
        String value = input(text).replaceFirst("^(?:ເຈົ້າ|ໂດຍ|ຕົກລົງ|ໂອເຄ)[ ,.!]+", "")
                .replaceFirst("\\s*" + POLITE + "[.! ]*$", "").strip();
        return value.matches(DAY_NUMBER) ? number(value) : null;
    }

    public static String maskLanguageMentions(String text) {
        if (text == null) return "";
        return LANGUAGE_MENTION.matcher(LaoLanguage.text(text)).replaceAll(" ");
    }

    public static boolean destinationOnly(String text) {
        if (!enabled(text)) return false;
        String stripped = input(text).strip();
        var match = Pattern.compile("(?:ໄປ\\s*)?(?:ປະເທດ\\s*)?(" + PLACES_PATTERN.pattern() + ")\\s*" + POLITE + "?[.! ]*")
                .matcher(stripped);
        return match.matches() && !isGuardedPlace(stripped, match.start(1), match.end(1), match.group(1));
    }

    private static boolean isGuardedPlace(String text, int start, int end, String place) {
        String before = text.substring(0, start);
        String after = text.substring(end);
        return switch (place) {
            case "ລາວ" -> before.matches("(?s).*(?:ຄົນ|ຊິມ|ເບີ|ເວລາ|ພາສາ|ຊາວ|ເງິນ|ສັນຊາດ)\\s*$") || after.startsWith("ໆ");
            case "ໄທ", "ຫວຽດນາມ", "ຈີນ", "ຍີ່ປຸ່ນ", "ເກົາຫຼີ", "ອັງກິດ", "ຝຣັ່ງ" ->
                    before.matches("(?s).*(?:ພາສາ|ຕົວ|ຄົນ|ຊາວ|ອັກສອນ|ເງິນ|ສັນຊາດ)\\s*$");
            case "ອາເມຣິກາ", "ອາເມລິກາ" -> after.matches("(?s)^(?:ເໜືອ|ໃຕ້|ກາງ|ລາຕິນ).*");
            default -> false;
        };
    }

    public static String destinations(String text) {
        if (!enabled(text)) return text;
        String normalized = normalizeDigits(text).replaceAll("ບໍ່ໄດ້ໄປ\\s*|ບໍ່ເອົາ\\s*|ບໍ່ແມ່ນ\\s*|ບໍ່ລວມ\\s*|ບໍ່ໄປ\\s*|ຍົກເວັ້ນ\\s*", " not ");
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
        if (!enabled(text) && !(ReplyLanguages.laoEnabled() && text != null && text.indexOf('\u20ad') >= 0)) {
            return text;
        }
        String normalized = input(text);
        if (normalized.contains("ບາດ") || normalized.matches(".*(?<![a-z])thb(?![a-z]).*")) {
            return UNCONFIRMED_CURRENCY;
        }
        String expanded = expandMultipliers(normalized);
        return expanded
                .replaceAll("ງົບ(?:ປະມານ)?\\s*(?:ບໍ່ເກີນ|ບໍ່ຄວນເກີນ)?", " budget ")
                .replaceAll("ບໍ່ເກີນ|ຕ່ຳກວ່າ", " under ")
                .replaceAll("₭|ກີບ|(?<![a-z])(?:lak|kip)(?![a-z])", " lak ")
                .replaceAll("ດົງ", " vnd ")
                .replaceAll("ໂດລາສະຫະລັດ|ໂດລາອາເມຣິກາ", " usd ")
                .replaceAll("ໂດລາ", " dollars ")
                .replaceAll("ເອີໂຣ", " eur ")
                .replaceAll("ປອນ", " gbp ")
                .replaceAll("ເຢັນ", " jpy ")
                .replaceAll("ວອນ", " krw ")
                .replaceAll("ຢວນ", " cny ")
                .replaceAll("\\s*" + POLITE + "[.! ]*$", "")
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
                "(?:(?:ຕົກລົງ|ໂອເຄ|ຖ້າຊັ້ນ)\\s*)?(?:(?:ຂ້ອຍ|ຂ້າພະເຈົ້າ|ຜົມ|ເຮົາ)\\s*)?(?:ຂໍ\\s*)?"
                        + "(?:ສັ່ງຊື້(?:ເລີຍ)?|ສັ່ງເລີຍ|ຢືນຢັນ(?:ການ)?ສັ່ງຊື້|ດຳເນີນການສັ່ງຊື້)\\s*" + POLITE + "?[.! ]*");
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
        if ("₭".equals(prefix)) prefix = "lak";
        String amountText = match.group(2);
        String multiplier = match.group(3);
        if (multiplier != null) {
            amountText = expandMultipliers(amountText + " " + multiplier);
        }
        String suffix = match.group(4);
        String value = (prefix.isEmpty() ? "" : prefix + " ") + amountText;
        if (suffix != null) {
            String mapped = switch (suffix) {
                case "₭", "ກີບ" -> "lak";
                case "ດົງ" -> "vnd";
                case "ໂດລາສະຫະລັດ", "ໂດລາອາເມຣິກາ" -> "usd";
                case "ໂດລາ" -> "dollars";
                case "ເອີໂຣ" -> "eur";
                case "ປອນ" -> "gbp";
                case "ເຢັນ" -> "jpy";
                case "ວອນ" -> "krw";
                case "ຢວນ" -> "cny";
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
        if (token.startsWith("ຊາວ")) {
            String onesPart = token.substring("ຊາວ".length());
            if (onesPart.isEmpty()) return 20;
            int ones = ("ເອັດ".equals(onesPart) || "ໜຶ່ງ".equals(onesPart)) ? 1 : NUMBERS.getOrDefault(onesPart, -1);
            return ones < 0 ? null : 20 + ones;
        }
        int idx = token.indexOf("ສິບ");
        if (idx >= 0) {
            String tensPart = token.substring(0, idx);
            String onesPart = token.substring(idx + "ສິບ".length());
            int tens = tensPart.isEmpty() ? 1 : NUMBERS.getOrDefault(tensPart, -1);
            if (tens < 1) return null;
            int ones = onesPart.isEmpty() ? 0 : (("ເອັດ".equals(onesPart) || "ໜຶ່ງ".equals(onesPart)) ? 1 : NUMBERS.getOrDefault(onesPart, -1));
            if (ones < 0) return null;
            return tens * 10 + ones;
        }
        return null;
    }
}
