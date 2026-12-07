package com.blueai.rag.chat.locale.languages;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** Thai script and explicit requests, independent of the Latin word tokenizer. */
public final class ThaiLanguage {
    private static final String LANGUAGE_LIST = "(ไทย|อังกฤษ|เวียดนาม|จีน|ญี่ปุ่น|เกาหลี|ฝรั่งเศส|รัสเซีย|สเปน|โปรตุเกส|เยอรมัน|อิตาลี|ฮินดี|อินเดีย|ลาว|เขมร|กัมพูชา|อาหรับ)";
    private static final String POLITE_SUFFIX = "(?:\\s*(?:ให้หน่อย|ได้ไหม))?(?:\\s*(?:นะ(?:ครับ|ค่ะ|คะ)?|ครับ|ค่ะ|คะ))*[.!?？]*";
    private static final Pattern COMMAND_PREFIX = Pattern.compile(
            "^(?:ช่วย|กรุณา|โปรด)?\\s*(?:ตอบ|พูด|อธิบาย|เปลี่ยน|เขียน)\\s*(?:เป็น|ด้วย|ใช้)?\\s*ภาษา\\s*"
                    + LANGUAGE_LIST + POLITE_SUFFIX);
    private static final Pattern COMMAND = Pattern.compile(COMMAND_PREFIX.pattern() + "$");
    private static final Pattern LATIN_COMMAND = Pattern.compile(
            "(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|speak|write|continue|switch)(?: to| in| using)? thai\\b"
                    + "|(?:vui long |hay )?(?:tra loi|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng thai\\b"
                    + "|(?:thai\\s+(?:please|nhe)|tieng thai(?:\\s+(?:please|nhe))?)$");
    private static final Pattern QUANTITY_SLOT = Pattern.compile(
            "(?:[0-9๐-๙]{1,4}(?:[.,][0-9๐-๙]+)?|(?:(?:ยี่|สาม|สี่|ห้า|หก|เจ็ด|แปด|เก้า)?สิบ)(?:เอ็ด|สอง|สาม|สี่|ห้า|หก|เจ็ด|แปด|เก้า)?|สองสาม|หนึ่ง|สอง|สาม|สี่|ห้า|หก|เจ็ด|แปด|เก้า)"
                    + "\\s*(?:วัน|สัปดาห์|อาทิตย์|เดือน|GB|MB|TB|กิกะไบต์|เมกะไบต์)?(?:\\s*(?:นะ(?:ครับ|ค่ะ|คะ)?|ครับ|ค่ะ|คะ|จ้า|จ๊ะ))*[.!?？]*",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private ThaiLanguage() { }

    public static boolean hasScript(String text) {
        return text != null && text.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.THAI && Character.isLetter(cp));
    }

    public static long letterCount(String text) {
        if (text == null) return 0;
        return text.codePoints()
                .filter(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.THAI && Character.isLetter(cp))
                .count();
    }

    public static String text(String input) {
        if (input == null) return "";
        return Normalizer.normalize(input, Normalizer.Form.NFC).replace("\u0e4d\u0e32", "ำ");
    }

    public static boolean isQuantitySlot(String input) {
        return input != null && QUANTITY_SLOT.matcher(text(input).strip()).matches();
    }

    public static String request(String input, String latinCommand) {
        String normalized = text(input).strip();
        if (latinCommand != null && LATIN_COMMAND.matcher(latinCommand).matches()
                || normalized.matches("ภาษาไทย(?:\\s*(?:นะ(?:ครับ|ค่ะ|คะ)?|ครับ|ค่ะ|คะ))*[.!?？]*")) {
            return "th-TH";
        }
        var match = COMMAND.matcher(normalized);
        return match.matches() ? mapLanguage(match.group(1)) : null;
    }

    public static String requestedLanguage(String input, String latinCommand) {
        String exact = request(input, latinCommand);
        if (exact != null) return exact;
        if (latinCommand != null && LATIN_COMMAND.matcher(latinCommand).lookingAt()
                && !latinCommand.matches(".*(?:^| )(?:not|don t|dont|do not|never|khong|dung|pas)(?: |$).*")) {
            return "th-TH";
        }
        String normalized = text(input).strip();
        if (normalized.matches("^(?:ไม่|ไม่ต้อง|อย่า|ห้าม).*")) return null;
        var match = COMMAND_PREFIX.matcher(normalized);
        return match.lookingAt() ? mapLanguage(match.group(1)) : null;
    }

    private static String mapLanguage(String name) {
        return switch (name) {
            case "ไทย" -> "th-TH";
            case "อังกฤษ" -> "en";
            case "เวียดนาม" -> "vi";
            case "จีน" -> "zh-CN";
            case "ญี่ปุ่น" -> "ja-JP";
            case "เกาหลี" -> "ko-KR";
            case "ฝรั่งเศส" -> "fr-FR";
            case "รัสเซีย" -> "ru-RU";
            case "สเปน" -> "es-ES";
            case "โปรตุเกส" -> "pt-PT";
            case "เยอรมัน" -> "de-DE";
            case "อิตาลี" -> "it-IT";
            case "ฮินดี", "อินเดีย" -> "hi-IN";
            case "ลาว" -> "lo-LA";
            case "เขมร", "กัมพูชา" -> "km-KH";
            case "อาหรับ" -> "ar-SA";
            default -> null;
        };
    }
}
