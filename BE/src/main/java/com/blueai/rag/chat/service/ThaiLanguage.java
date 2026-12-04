package com.blueai.rag.chat.service;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** Thai script and explicit requests, independent of the Latin word tokenizer. */
public final class ThaiLanguage {
    private static final Pattern COMMAND = Pattern.compile(
            "^(?:ช่วย|กรุณา|โปรด)?\\s*(?:ตอบ|พูด|อธิบาย|เปลี่ยน)\\s*(?:เป็น|ด้วย|ใช้)?\\s*ภาษา\\s*(ไทย|อังกฤษ|เวียดนาม|จีน|ญี่ปุ่น|เกาหลี|ฝรั่งเศส|รัสเซีย)(?:\\s*(?:ให้หน่อย|ได้ไหม))?(?:\\s*(?:ครับ|ค่ะ|คะ|นะ))?[.!?？]*$");
    private static final Pattern LATIN_COMMAND = Pattern.compile(
            "(?:(?:please )?(?:answer|reply|respond|speak) in thai|(?:vui long |hay )?(?:tra loi|noi) bang tieng thai|thai|tieng thai)(?: please| nhe)?");
    private static final Pattern QUANTITY_SLOT = Pattern.compile(
            "(?:[0-9๐-๙]{1,4}|หนึ่ง|สอง|สาม|สี่|ห้า|หก|เจ็ด|แปด|เก้า|สิบ|สามสิบ(?:เอ็ด)?)\\s*(?:วัน|สัปดาห์|เดือน)?\\s*(?:ครับ|ค่ะ|คะ|นะ)?[.!?？]*");

    private ThaiLanguage() { }

    public static boolean hasScript(String text) {
        return text != null && text.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.THAI && Character.isLetter(cp));
    }

    public static String text(String input) {
        return Normalizer.normalize(input, Normalizer.Form.NFC).replace("\u0e4d\u0e32", "ำ");
    }

    static boolean isQuantitySlot(String input) {
        return QUANTITY_SLOT.matcher(text(input).strip()).matches();
    }

    static String request(String input, String latinCommand) {
        if (LATIN_COMMAND.matcher(latinCommand).matches() || text(input).strip().matches("ภาษาไทย(?:\\s*(?:ครับ|ค่ะ|คะ))?")) return "th-TH";
        var match = COMMAND.matcher(text(input).strip());
        if (!match.matches()) return null;
        return switch (match.group(1)) {
            case "ไทย" -> "th-TH";
            case "อังกฤษ" -> "en";
            case "เวียดนาม" -> "vi";
            case "จีน" -> "zh-CN";
            case "ญี่ปุ่น" -> "ja-JP";
            case "เกาหลี" -> "ko-KR";
            case "ฝรั่งเศส" -> "fr-FR";
            case "รัสเซีย" -> "ru-RU";
            default -> null;
        };
    }
}
