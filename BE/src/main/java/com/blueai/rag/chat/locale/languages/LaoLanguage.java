package com.blueai.rag.chat.locale.languages;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Lao script normalization, slot checks, and explicit language-switch requests without Lingua. */
public final class LaoLanguage {
    private static final Pattern LAO_SCRIPT = Pattern.compile("\\p{IsLao}+");
    private static final String LANGUAGE_LIST =
            "(ລາວ|ອັງກິດ|ຫວຽດນາມ|ຈີນ|ຍີ່ປຸ່ນ|ເກົາຫຼີ|ຝຣັ່ງ|ຣັດເຊຍ|ໄທ|ຂະເໝນ|ກຳປູເຈຍ|ຮິນດີ|ອິນເດຍ|ແອັດສະປາຍ|ປອກຕຸຍການ|ເຢຍລະມັນ|ອີຕາລີ|ອາຣັບ)";
    private static final String POLITE_SUFFIX =
            "(?:\\s*(?:ໃຫ້ແນ່|ໄດ້ບໍ່|ໄດ້ບໍ))?(?:\\s*(?:ເຈົ້າ|ໂດຍ|ນະ))*[.!?？]*";
    private static final Pattern COMMAND_PREFIX = Pattern.compile(
            "^(?:ຊ່ວຍ|ກະລຸນາ|ໂປຣດ)?\\s*(?:ຕອບ|ເວົ້າ|ອະທິບາຍ|ປ່ຽນ|ຂຽນ|ໃຊ້|ສືບຕໍ່)\\s*(?:ເປັນ|ດ້ວຍ|ໃຊ້|ເປັນພາສາ)?\\s*ພາສາ\\s*"
                    + LANGUAGE_LIST + POLITE_SUFFIX);
    private static final Pattern COMMAND = Pattern.compile(COMMAND_PREFIX.pattern() + "$");
    private static final Pattern STANDALONE_LAO = Pattern.compile(
            "ພາສາລາວ(?:\\s*(?:ເຈົ້າ|ໂດຍ|ນະ))*[.!?？]*");
    private static final Pattern LATIN_COMMAND = Pattern.compile(
            "(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|speak|write|continue|switch)(?: to me| me)?(?: back)?(?: to| in| using)? lao(?:tian)?\\b"
                    + "|(?:vui long |lam on |hay |xin )?(?:tra loi|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng lao\\b"
                    + "|(?:lao(?:tian)?\\s+(?:please|nhe)|tieng lao(?:\\s+(?:please|nhe))?)$");
    private static final Pattern LATIN_COMMAND_ONLY = Pattern.compile(
            "(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|speak|write|continue|switch)(?: to me| me)?(?: back)?(?: to| in| using)? lao(?:tian)?(?:\\s+(?:please|thanks))?$"
                    + "|(?:vui long |lam on |hay |xin )?(?:tra loi|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng lao(?:\\s+(?:please|nhe))?$"
                    + "|(?:lao(?:tian)?\\s+(?:please|nhe)|tieng lao(?:\\s+(?:please|nhe))?)$");
    private static final Pattern LATIN_NEGATION = Pattern.compile(
            "(?:^| )(?:not|don t|dont|do not|never|khong|dung|pas)(?: |$)");
    private static final Pattern LAO_NEGATION = Pattern.compile(
            "^(?:ບໍ່|ບໍ່ຕ້ອງ|ຢ່າ|ຫ້າມ).*");
    private static final Pattern GREETING = Pattern.compile(
            "^(?:ສະບາຍດີ(?:\\s*(?:ຕອນເຊົ້າ|ຕອນສວາຍ|ຕອນແລງ|ທ່ານ))?)(?:\\s*(?:ເຈົ້າ|ໂດຍ))?[.!?？\\s]*$");
    private static final Pattern QUANTITY_SLOT = Pattern.compile(
            "(?:[0-9໐-໙]{1,4}(?:[.,][0-9໐-໙]+)?|(?:ຊາວ(?:ເອັດ|ໜຶ່ງ|ສອງ|ສາມ|ສີ່|ຫ້າ|ຫົກ|ເຈັດ|ແປດ|ເກົ້າ)?|(?:ສາມ|ສີ່|ຫ້າ|ຫົກ|ເຈັດ|ແປດ|ເກົ້າ)?ສິບ(?:ເອັດ|ໜຶ່ງ|ສອງ|ສາມ|ສີ່|ຫ້າ|ຫົກ|ເຈັດ|ແປດ|ເກົ້າ)?|ສອງສາມ|ໜຶ່ງ|ສອງ|ສາມ|ສີ່|ຫ້າ|ຫົກ|ເຈັດ|ແປດ|ເກົ້າ))"
                    + "\\s*(?:ມື້|ວັນ|ອາທິດ|ສັບປະດາ|ເດືອນ|GB|MB|TB|ກິກະໄບ|ກິກາໄບຕ໌|ກິກ|ເມກະໄບ|ເມກາໄບຕ໌|ເມກ)?(?:\\s*(?:ເຈົ້າ|ໂດຍ|ນະ))*[.!?？]*",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern NEUTRAL_SLOT = Pattern.compile(
            "^(?:ໂອເຄ|ໄດ້(?:ເລີຍ)?|ເຈົ້າ|ໂດຍ|ແມ່ນ(?:ແລ້ວ)?|ຖືກຕ້ອງ|ບໍ່(?:ແມ່ນ)?|ຂອບໃຈ(?:ຫຼາຍໆ|ຫລາຍໆ)?|ຮັບຊາບ|ຕໍ່ໄປ|ໜ້າຕໍ່ໄປ|ໜ້າຖັດໄປ"
                    + "|(?:(?:ໄປ|ຢູ່)\\s*)?(?:ປະເທດ\\s*)?(?:ຫວຽດນາມ|ຍີ່ປຸ່ນ|ເກົາຫຼີໃຕ້|ເກົາຫຼີ|ຈີນ(?:ແຜ່ນດິນໃຫຍ່)?|ສະຫະລັດ(?:ອາເມຣິກາ|ອາເມລິກາ)?|ອາເມຣິກາ|ອາເມລິກາ|ໄທ|ໄຕ້ຫວັນ|ຮົງກົງ|ສິງກະໂປ|ມາເລເຊຍ|ອິນໂດເນເຊຍ|ອິນເດຍ|ຟິລິບປິນ|ກຳປູເຈຍ|ລາວ|ອົດສະຕຣາລີ|ນິວຊີແລນ|ການາດາ|ຝຣັ່ງ|ເຢຍລະມັນ|ສະເປນ|ອີຕາລີ|ສະວິດເຊີແລນ|ຣັດເຊຍ|ສະຫະລາຊະອານາຈັກ|ອັງກິດ|ເອີຣົບ|ອາຊີ|ທົ່ວໂລກ)"
                    + "|(?:ອັນ|ແພັກເກັດ|ແພັກ|ຕົວເລືອກ|ລາຍການ)\\s*(?:ທຳອິດ|ແຮກ|(?:ທີ|ເລກ|#)\\s*[1-9][0-9]?)"
                    + "|[0-9໐-໙]+(?:[.,][0-9໐-໙]+)*\\s*(?:ກີບ|lak|kip|vnd|usd|eur|gbp|cny|jpy|krw|ໂດລາ(?:ສະຫະລັດ)?|ດົງ|ເອີໂຣ)"
                    + "|(?:iphone|android)(?:\\s*[0-9]{1,2})?)(?:\\s*(?:ເຈົ້າ|ໂດຍ|ນະ))*[.!?？\\s]*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private LaoLanguage() { }

    public static boolean hasScript(String text) {
        return text != null && text.codePoints()
                .anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.LAO && Character.isLetter(cp));
    }

    public static long letterCount(String text) {
        if (text == null) return 0;
        return text.codePoints()
                .filter(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.LAO && Character.isLetter(cp))
                .count();
    }

    public static String withoutScript(String text) {
        return text == null ? "" : LAO_SCRIPT.matcher(text).replaceAll(" ");
    }

    public static String text(String input) {
        if (input == null) return "";
        return Normalizer.normalize(input, Normalizer.Form.NFC)
                .replace("\u0ecd\u0eb2", "\u0eb3")
                .replace("\u0eab\u0e99", "\u0edc")
                .replace("\u0eab\u0ea1", "\u0edd");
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
        if (LAO_NEGATION.matcher(normalized).matches()) return null;
        if ((latinCommand != null && LATIN_COMMAND_ONLY.matcher(latinCommand).matches())
                || STANDALONE_LAO.matcher(normalized).matches()) {
            return "lo-LA";
        }
        var match = COMMAND.matcher(normalized);
        return match.matches() ? mapLanguage(match.group(1)) : null;
    }

    public static String requestedLanguage(String input, String latinCommand) {
        if (latinCommand != null && LATIN_NEGATION.matcher(latinCommand).find()) return null;
        String normalized = text(input).strip();
        if (LAO_NEGATION.matcher(normalized).matches()) return null;
        String exact = request(input, latinCommand);
        if (exact != null) return exact;
        if (latinCommand != null && LATIN_COMMAND.matcher(latinCommand).lookingAt()) {
            return "lo-LA";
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
            case "ລາວ" -> "lo-LA";
            case "ອັງກິດ" -> "en";
            case "ຫວຽດນາມ" -> "vi";
            case "ຈີນ" -> "zh-CN";
            case "ຍີ່ປຸ່ນ" -> "ja-JP";
            case "ເກົາຫຼີ" -> "ko-KR";
            case "ຝຣັ່ງ" -> "fr-FR";
            case "ຣັດເຊຍ" -> "ru-RU";
            case "ໄທ" -> "th-TH";
            case "ຂະເໝນ", "ກຳປູເຈຍ" -> "km-KH";
            case "ຮິນດີ", "ອິນເດຍ" -> "hi-IN";
            case "ແອັດສະປາຍ" -> "es-ES";
            case "ປອກຕຸຍການ" -> "pt-PT";
            case "ເຢຍລະມັນ" -> "de-DE";
            case "ອີຕາລີ" -> "it-IT";
            case "ອາຣັບ" -> "ar-SA";
            default -> null;
        };
    }
}
