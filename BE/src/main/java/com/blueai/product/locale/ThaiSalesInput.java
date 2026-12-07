package com.blueai.product.locale;

import com.blueai.product.pipeline.tier1.ProductBudgetInput;
import com.blueai.product.pipeline.tier1.ProductSelection;
import com.blueai.rag.chat.locale.ReplyLanguages;
import com.blueai.rag.chat.locale.languages.ThaiLanguage;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recognizes Thai sales fields before the shared catalogue rules validate them. */
public final class ThaiSalesInput {
    public static final String UNCONFIRMED_CURRENCY = " blueai_unconfirmed_thai_currency ";
    private static final String PLAN = "(?:แพ็กเกจ|แพคเกจ|แพ็คเกจ|แพ็ก|แพค|แพ็ค|แผน)";
    private static final String POLITE = "(?:ครับ|ค่ะ|คะ|นะ)";
    private static final Map<String, Integer> NUMBERS = Map.ofEntries(
            Map.entry("หนึ่ง", 1), Map.entry("สอง", 2), Map.entry("สาม", 3), Map.entry("สี่", 4),
            Map.entry("ห้า", 5), Map.entry("หก", 6), Map.entry("เจ็ด", 7), Map.entry("แปด", 8),
            Map.entry("เก้า", 9), Map.entry("สิบ", 10), Map.entry("สามสิบ", 30), Map.entry("สามสิบเอ็ด", 31));
    private static final String DAY_NUMBER = "(?:(?:ยี่|สาม|สี่|ห้า|หก|เจ็ด|แปด|เก้า)?สิบ(?:เอ็ด|สอง|สาม|สี่|ห้า|หก|เจ็ด|แปด|เก้า)?|หนึ่ง|สอง|สาม|สี่|ห้า|หก|เจ็ด|แปด|เก้า|[0-9]{1,4})";
    private static final Pattern DURATION = Pattern.compile("(?<![0-9.,/-]|หนึ่ง|สอง|สาม|สี่|ห้า|หก|เจ็ด|แปด|เก้า|ยี่|สิบ|เอ็ด|ไม่กี่|ร้อย|พัน)(" + DAY_NUMBER + ")\\s*(วัน(?!ที่\\s*[0-9])|สัปดาห์|อาทิตย์|เดือน)");
    private static final Pattern AMBIGUOUS_DURATION = Pattern.compile(
            "(?<![0-9.,/-])" + DAY_NUMBER + "\\s*(?:วัน|สัปดาห์|เดือน)?\\s*(?:ถึง|หรือ|[-–—~])\\s*" + DAY_NUMBER + "\\s*(?:วัน|สัปดาห์|เดือน)"
            + "|(?:ประมาณ|ราวๆ?)\\s*" + DAY_NUMBER + "\\s*(?:วัน|สัปดาห์|เดือน)"
            + "|(?:วัน|สัปดาห์|เดือน)ครึ่ง|ครึ่ง(?:วัน|เดือน)"
            + "|วันสองวัน|สองสาม\\s*(?:วัน|สัปดาห์|อาทิตย์|เดือน)|ไม่กี่\\s*(?:วัน|สัปดาห์|อาทิตย์|เดือน)");
    private static final Pattern DATE = Pattern.compile(
            "วันที่\\s*[0-9]|พรุ่งนี้|มะรืน|สัปดาห์หน้า|อาทิตย์หน้า|เดือนหน้า|พ\\.\\s*ศ\\.|(?:มกราคม|กุมภาพันธ์|มีนาคม|เมษายน|พฤษภาคม|มิถุนายน|กรกฎาคม|สิงหาคม|กันยายน|ตุลาคม|พฤศจิกายน|ธันวาคม)");
    private static final Pattern SUPPORT = Pattern.compile(
            "ติดตั้ง|เปิดใช้งาน|เปิดโรมมิ่ง|ดาต้าโรมมิ่ง|ใช้งานไม่ได้|ไม่มีสัญญาณ|ไม่มีเน็ต|เน็ตไม่ขึ้น|เชื่อมต่อไม่ได้|สแกน|รองรับ\\s*e-?sim\\s*(?:ไหม|หรือไม่)|(?:iphone|เครื่อง|มือถือ|โทรศัพท์).{0,18}(?:รองรับ|ใช้ได้ไหม)|ล็อกเครือข่าย|ล็อกซิม|ล็อกเครื่อง|เครื่องล็อก");
    private static final Pattern SALES = Pattern.compile(
            "อยาก(?:ได้|ซื้อ)|ต้องการ(?:หา|ซื้อ|ใช้)|ขอ\\s*(?:ซื้อ|e-?sim|ซิม)|ซื้อ|แนะนำ|หา(?:ซิม|แพ็ก)|เดินทาง|เที่ยว|ไป(?:ประเทศ|ต่างประเทศ)|(?:ขอ|มี|ราคา|ดู|เปลี่ยน)\\s*" + PLAN);
    private static final Pattern HYBRID_SIGNAL = Pattern.compile(
            "แพ็กเกจ|แพคเกจ|แพ็คเกจ|ราคา|แพง|ถูก|เน็ต|ดาต้า|ซื้อ|เลือก|สั่งซื้อ|แนะนำ|ท่องเที่ยว|ต่างประเทศ|กิกะไบต์");
    private static final Pattern AVAILABILITY = Pattern.compile(
            "(?:มี|รองรับ).{0,55}(?:ไหม|มั้ย|หรือไม่|หรือเปล่า)|(?:e-?sim|ซิม|" + PLAN + ").{0,24}(?:ใช้ได้ไหม|มีไหม)");
    private static final Pattern PRODUCT = Pattern.compile("e-?sim|ซิม|" + PLAN);
    private static final Pattern CHOICE = Pattern.compile(
            "^(?:(?:ตกลง|โอเค|งั้น)\\s*)?(?:(?:ผม|ฉัน|ดิฉัน|เรา|หนู)\\s*)?(?:ขอ\\s*)?"
            + "(?:สั่งซื้อ|สั่ง|เลือก|เอา|ซื้อ|รับ(?!ทราบ|ประกัน|รอง|ผิด)|ยืนยัน(?:การ)?สั่งซื้อ|ขอ(?=\\s*(?:" + PLAN + "|อัน|ตัว))|อยาก\\s*(?:สั่งซื้อ|เลือก|ซื้อ)|ต้องการ\\s*(?:สั่งซื้อ|เลือก|ซื้อ))");
    private static final Pattern UNCONFIRMED = Pattern.compile(
            "[?？]|ไม่(?:เอา|ซื้อ|สั่ง|เลือก|ต้องการ)|อย่า(?!ง)|ยกเลิก|ถ้า|สมมติ|หรือ|เท่าไหร่|เท่าไร|อย่างไร|ยังไง|ไหม|มั้ย|ได้เปล่า|เหรอ|หรอ|เปรียบเทียบ|ขอทราบ|สอบถาม|ขอดู"
            + "|(?:และ|กับ|รวม)\\s*(?:" + PLAN + "|อันที่|ตัวที่|ที่\\s*[1-9])");
    private static final Pattern ORDINAL = Pattern.compile(
            "(?:" + PLAN + "|อัน|ตัว|รายการ|ตัวเลือก)\\s*(?:แรก|(?:ที่|หมายเลข|เบอร์|#)\\s*([1-9][0-9]?|หนึ่ง|สอง|สาม|สี่|ห้า|หก)(?![0-9.,]|\\s*(?:วัน|สัปดาห์|อาทิตย์|เดือน|คน|ท่าน|ซิม|gb|mb|tb|กิก|เมก|vnd|usd|eur|gbp|cny|jpy|krw|บาท|ดอง|ดอลลาร์|ยูโร)))");
    private static final Pattern THIS = Pattern.compile("(?:" + PLAN + "|อัน|ตัว)\\s*(?:นี้|นั้น)");
    private static final Pattern PRICE = Pattern.compile(
            "ราคา\\s*((?:vnd|usd|eur|gbp|cny|jpy|krw|\\$|€|¥|£)\\s*)?([0-9]+(?:[.,][0-9]+)*)\\s*(vnd|usd|eur|gbp|cny|jpy|krw|\\$|€|¥|£|ดอง|บาท|thb|฿|ดอลลาร์(?:สหรัฐ)?|ยูโร|ปอนด์|เยน|วอน|หยวน)?");
    private static final Pattern REPEAT = Pattern.compile("(?:ขอดู|แสดง|ขอ)\\s*(?:รายการ|ลิสต์|แพ็กเกจ).{0,20}(?:อีกครั้ง|อีกที|ใหม่)");
    public static final Map<String, String> PLACES = Map.ofEntries(
            Map.entry("เวียดนาม", "vietnam"), Map.entry("ญี่ปุ่น", "japan"), Map.entry("เกาหลีใต้", "south korea"),
            Map.entry("เกาหลี", "south korea"), Map.entry("จีนแผ่นดินใหญ่", "china"), Map.entry("จีน", "china"),
            Map.entry("สหรัฐอเมริกา", "united states"), Map.entry("สหรัฐ", "united states"), Map.entry("อเมริกา", "united states"),
            Map.entry("ประเทศไทย", "thailand"), Map.entry("ไทยแลนด์", "thailand"), Map.entry("ไทย", "thailand"),
            Map.entry("ไต้หวัน", "taiwan"), Map.entry("ฮ่องกง", "hong kong"), Map.entry("สิงคโปร์", "singapore"),
            Map.entry("มาเลเซีย", "malaysia"), Map.entry("อินโดนีเซีย", "indonesia"), Map.entry("อินเดีย", "india"),
            Map.entry("ฟิลิปปินส์", "philippines"), Map.entry("กัมพูชา", "cambodia"), Map.entry("ลาว", "laos"),
            Map.entry("ออสเตรเลีย", "australia"), Map.entry("นิวซีแลนด์", "new zealand"), Map.entry("แคนาดา", "canada"),
            Map.entry("ฝรั่งเศส", "france"), Map.entry("เยอรมนี", "germany"), Map.entry("เยอรมัน", "germany"),
            Map.entry("สหราชอาณาจักร", "united kingdom"), Map.entry("อังกฤษ", "united kingdom"),
            Map.entry("สเปน", "spain"), Map.entry("อิตาลี", "italy"), Map.entry("สวิตเซอร์แลนด์", "switzerland"),
            Map.entry("รัสเซีย", "russia"), Map.entry("สหรัฐอาหรับเอมิเรตส์", "united arab emirates"));
    private static final Pattern PLACES_PATTERN = Pattern.compile("(?<!ภาษา)(?:"
            + PLACES.keySet().stream().sorted(java.util.Comparator.comparingInt(String::length).reversed())
                    .map(Pattern::quote).collect(java.util.stream.Collectors.joining("|")) + ")");

    private ThaiSalesInput() { }

    public static boolean enabled(String text) {
        return ReplyLanguages.thaiEnabled() && ThaiLanguage.hasScript(text);
    }

    private static String normalizeKeepCase(String text) {
        StringBuilder normalized = new StringBuilder();
        for (char ch : ThaiLanguage.text(text).toCharArray()) {
            normalized.append(ch >= '๐' && ch <= '๙' ? (char) ('0' + ch - '๐') : ch);
        }
        return normalized.toString();
    }

    public static String input(String text) {
        return normalizeKeepCase(text).toLowerCase(Locale.ROOT);
    }

    public static boolean isProduct(String text) { return enabled(text) && PRODUCT.matcher(input(text)).find(); }
    public static boolean wantsAdvice(String text) { return enabled(text) && SALES.matcher(input(text)).find(); }
    public static boolean hybridSignal(String normalized) {
        return enabled(normalized) && (HYBRID_SIGNAL.matcher(input(normalized)).find() || wantsAdvice(normalized));
    }
    public static boolean availability(String text) { return isProduct(text) && AVAILABILITY.matcher(input(text)).find(); }
    public static boolean support(String text) { return enabled(text) && SUPPORT.matcher(input(text)).find(); }
    public static boolean asksToListAgain(String text) { return enabled(text) && REPEAT.matcher(input(text)).find(); }
    public static boolean greeting(String text) {
        return enabled(text) && input(text).strip().matches("สวัสดี\\s*" + POLITE + "?[.! ]*");
    }

    public static boolean yes(String text) {
        return enabled(text) && input(text).strip().matches(
                "(?:ใช่|ถูกต้อง|ยืนยัน|ตกลง|โอเค)(?:\\s*" + POLITE + "|\\s*เลย)?(?=$|[ ,.!?;])(?:.*)");
    }

    public static boolean no(String text) {
        return enabled(text) && input(text).strip().matches(
                "(?:ไม่(?:ใช่|เอา|ตกลง)?|เปล่า)\\s*" + POLITE + "?[.! ]*");
    }

    public static boolean acknowledgement(String text) {
        return enabled(text) && input(text).strip().matches(
                "(?:ขอบคุณ(?:มาก)?|รับทราบ|เข้าใจแล้ว|โอเค|ได้(?:เลย)?)\\s*" + POLITE + "?[.! ]*");
    }

    public static String dataUnits(String text) {
        if (!enabled(text)) return text;
        return input(text).replaceAll("(?<=\\d)\\s*(?:กิกะไบต์|กิ๊ก|กิก)", " gb ")
                .replaceAll("(?<=\\d)\\s*(?:เมกะไบต์|เมก)", " mb ")
                .replaceAll("(?<=\\d)\\s*เทราไบต์", " tb ")
                .replaceAll("ต่อวัน|วันละ|/วัน|ทุกวัน|ในแต่ละวัน|รายวัน", " daily ")
                .replaceAll("เน็ตไม่จำกัด|อินเทอร์เน็ตไม่จำกัด|ข้อมูลไม่จำกัด|เน็ตไม่อั้น|ดาต้าไม่อั้น|อินเทอร์เน็ตไม่อั้น|ข้อมูลไม่อั้น", " unlimited data ");
    }

    public static boolean ambiguousDuration(String text) { return enabled(text) && AMBIGUOUS_DURATION.matcher(input(text)).find(); }
    public static boolean mentionsDate(String text) { return enabled(text) && DATE.matcher(input(text)).find(); }
    public static String durations(String text) {
        if (!enabled(text)) return text;
        return DURATION.matcher(input(text)).replaceAll(m -> {
            String unit = switch (m.group(2)) {
                case "วัน" -> "days";
                case "เดือน" -> "months";
                default -> "weeks";
            };
            int count = number(m.group(1));
            // Months are calendar lengths and must be confirmed rather than converted to 30 days.
            if (unit.equals("months")) return count == 1 ? " 1 month " : " " + count + " months ";
            return " " + count + " " + unit + " ";
        });
    }

    public static Integer bareDays(String text) {
        if (!ReplyLanguages.thaiEnabled() || !text.matches(".*[๐-๙\\p{IsThai}].*")) return null;
        String value = input(text).replaceFirst("^(?:ใช่|ตกลง|โอเค)[ ,.!]+", "")
                .replaceFirst("\\s*" + POLITE + "[.! ]*$", "").strip();
        return value.matches(DAY_NUMBER) ? number(value) : null;
    }

    public static boolean destinationOnly(String text) {
        if (!enabled(text)) return false;
        String stripped = input(text).strip();
        var match = Pattern.compile("(?:ไป\\s*)?(?:ประเทศ\\s*)?(" + PLACES_PATTERN.pattern() + ")\\s*" + POLITE + "?[.! ]*")
                .matcher(stripped);
        return match.matches() && !isGuardedPlace(stripped, match.start(1), match.end(1), match.group(1));
    }

    private static boolean isGuardedPlace(String text, int start, int end, String place) {
        String before = text.substring(0, start);
        String after = text.substring(end);
        return switch (place) {
            case "ไทย" -> before.matches("(?s).*(?:คน|ซิม|เบอร์|เวลา|ภาษา|ชาว|เงิน|สัญชาติ)\\s*$");
            case "ลาว" -> before.endsWith("ค") || after.startsWith("ด");
            case "อังกฤษ" -> before.matches("(?s).*(?:ภาษา|ตัว|คน|ชาว|อักษร|เงิน)\\s*$");
            case "อเมริกา" -> after.matches("(?s)^(?:เหนือ|ใต้|กลาง|ลาติน).*");
            default -> false;
        };
    }

    public static String destinations(String text) {
        if (!enabled(text)) return text;
        String normalized = normalizeKeepCase(text).replaceAll("ไม่ได้ไป\\s*|ไม่เอา\\s*|ไม่ใช่\\s*|ไม่รวม\\s*|ไม่ไป\\s*|ยกเว้น\\s*", " not ");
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
        return result.toString();
    }

    public static String money(String text) {
        if (!enabled(text)) return text;
        String normalized = input(text);
        if (normalized.contains("บาท") || normalized.contains("฿") || normalized.matches(".*(?<![a-z])thb(?![a-z]).*")) {
            return UNCONFIRMED_CURRENCY;
        }
        return normalized.replaceAll("งบ(?:ประมาณ)?\\s*(?:ไม่เกิน|ไม่ควรเกิน)?", " budget ")
                .replaceAll("ไม่เกิน|ต่ำกว่า", " under ")
                .replaceAll("ดอง", " vnd ")
                .replaceAll("ดอลลาร์สหรัฐ", " usd ")
                .replaceAll("ดอลลาร์", " dollars ")
                .replaceAll("ยูโร", " eur ")
                .replaceAll("ปอนด์", " gbp ")
                .replaceAll("เยน", " jpy ")
                .replaceAll("วอน", " krw ")
                .replaceAll("หยวน", " cny ")
                .replaceAll("\\s*" + POLITE + "[.! ]*$", "").strip();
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
                "(?:(?:ตกลง|โอเค|งั้น)\\s*)?(?:(?:ผม|ฉัน|ดิฉัน|เรา|หนู)\\s*)?(?:ขอ\\s*)?"
                + "(?:สั่งซื้อ(?:เลย)?|สั่งเลย|ยืนยัน(?:การ)?สั่งซื้อ|ดำเนินการสั่งซื้อ)\\s*" + POLITE + "?[.! ]*");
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
        String suffix = match.group(3);
        String value = (match.group(1) == null ? "" : match.group(1)) + match.group(2);
        if (suffix != null) {
            String mapped = switch (suffix) {
                case "ดอง" -> "vnd";
                case "ดอลลาร์สหรัฐ" -> "usd";
                case "ดอลลาร์" -> "dollars";
                case "ยูโร" -> "eur";
                case "ปอนด์" -> "gbp";
                case "เยน" -> "jpy";
                case "วอน" -> "krw";
                case "หยวน" -> "cny";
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

    private static Integer number(String token) {
        if (token == null || token.isEmpty()) return null;
        if (Character.isDigit(token.charAt(0))) return Integer.valueOf(token);
        Integer exact = NUMBERS.get(token);
        if (exact != null) return exact;
        int idx = token.indexOf("สิบ");
        if (idx >= 0) {
            String tensPart = token.substring(0, idx);
            String onesPart = token.substring(idx + "สิบ".length());
            int tens = tensPart.isEmpty() ? 1 : ("ยี่".equals(tensPart) ? 2 : NUMBERS.getOrDefault(tensPart, -1));
            if (tens < 1) return null;
            int ones = onesPart.isEmpty() ? 0 : ("เอ็ด".equals(onesPart) ? 1 : NUMBERS.getOrDefault(onesPart, -1));
            if (ones < 0) return null;
            return tens * 10 + ones;
        }
        return null;
    }
}
