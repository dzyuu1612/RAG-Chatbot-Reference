package com.blueai.product.pipeline.tier1;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.locale.ArabicSalesInput;
import com.blueai.product.locale.HindiSalesInput;
import com.blueai.product.locale.KhmerSalesInput;
import com.blueai.product.locale.LaoSalesInput;
import com.blueai.product.locale.ThaiSalesInput;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Diacritic-safe Vietnamese, English travel-plan, connectivity, and trip-planning cue filter.
 */
public final class ProductCueFilter {

    private static final Pattern ACCENTED_GOI = Pattern.compile("(?iu)(?<!\\p{L})gói(?!\\p{L})");
    private static final Pattern ACCENTED_NON_PRODUCT_GOI = Pattern.compile(
            "(?iu)(?<!\\p{L})(?:gợi|gọi|gội|gối)(?!\\p{L})");
    private static final Pattern COLLOQUIAL_GOI = Pattern.compile(
            "(?iu)(?<!\\p{L})(?:cuoc\\s+goi|goi\\s+(?:y|mo|dien|thoai|mon|do\\s+an|nuoc|xe|taxi|grab|"
                    + "cap\\s+cuu|canh\\s+sat|cuu\\s+hoa|so|la|ten|dau|om))(?!\\p{L})");
    private static final Pattern COLLOQUIAL_GOI_MIXED = Pattern.compile(
            "(?iu)(?<!\\p{L})(?:(?:cuoc|cuộc)\\s+goi|goi\\s+(?:y|ý|mo|mở|dien|điện|thoai|thoại|mon|món|"
                    + "do\\s+an|đồ\\s+ăn|nuoc|nước|xe|taxi|grab|cap\\s+cuu|cấp\\s+cứu|canh\\s+sat|cảnh\\s+sát|"
                    + "cuu\\s+hoa|cứu\\s+hỏa|so|số|la|là|ten|tên|dau|đầu|om|ôm))(?!\\p{L})");
    private static final Pattern SAFE_GOI = Pattern.compile("(?<!\\p{L})goi(?!\\p{L})");

    private static final Pattern NON_PRODUCT_PLAN_PHRASES = Pattern.compile(
            "\\b(?:(?:travel|trip|vacation|holiday|tour|itinerary|weekend|sightseeing|day|daily)\\s+plans?"
                    + "|plan(?:ning)?\\s+(?:a|my|our|the)\\s+(?:trip|travel|vacation|holiday|tour|itinerary))\\b");
    private static final Pattern SAFE_PLAN = Pattern.compile("\\bplans?\\b");

    private static final Pattern ACCENTED_NON_PRICE_GIA = Pattern.compile(
            "(?iu)(?<!\\p{L})(?:giả|già|giã|giạ)(?!\\p{L})");
    private static final Pattern NON_PRICE_GIA_PHRASES = Pattern.compile(
            "(?<!\\p{L})(?:quoc\\s+gia|gia\\s+dinh|tham\\s+gia|chuyen\\s+gia|tac\\s+gia|"
                    + "khan\\s+gia|doc\\s+gia|dien\\s+gia|hanh\\s+gia|gia\\s+su|gia\\s+tri|"
                    + "hang\\s+gia|dong\\s+ho\\s+gia|do\\s+gia)(?!\\p{L})");
    private static final Pattern SAFE_GIA = Pattern.compile("(?<!\\p{L})gia(?!\\p{L})");

    private static final Pattern HAS_VIETNAMESE_DIACRITIC = Pattern.compile(
            "[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ]");
    private static final Pattern ACCENTED_MANG = Pattern.compile("(?iu)(?<!\\p{L})mạng(?!\\p{L})");
    private static final Pattern ACCENTED_NON_NETWORK_MANG = Pattern.compile(
            "(?iu)(?<!\\p{L})(?:máng|mảng|mãng|mắng)(?!\\p{L})");
    private static final Pattern COLLOQUIAL_MANG = Pattern.compile(
            "(?<!\\p{L})mang\\s+(?:theo|sang|vao|di|qua|thuoc|vape|thit|tien|hanh\\s+ly|pin)(?!\\p{L})");
    private static final Pattern SAFE_MANG = Pattern.compile("(?<!\\p{L})mang(?!\\p{L})");

    private static final Pattern ACCENTED_CUOC = Pattern.compile("(?iu)(?<!\\p{L})cước(?!\\p{L})");
    private static final Pattern ACCENTED_NON_FEE_CUOC = Pattern.compile(
            "(?iu)(?<!\\p{L})(?:cuộc|cược)(?!\\p{L})");
    private static final Pattern COLLOQUIAL_CUOC = Pattern.compile(
            "(?<!\\p{L})(?:cuoc\\s+(?:song|goi|tro\\s+chuyen|hen)|ca\\s+cuoc)(?!\\p{L})");
    private static final Pattern SAFE_CUOC = Pattern.compile("(?<!\\p{L})cuoc(?!\\p{L})");

    private static final Pattern EXPLICIT_CONNECTIVITY_LATIN = Pattern.compile(
            "\\b(?:esims?|e-sim|sim|data|internet|roaming|connectivity|network|wifi|wi-fi|hotspot|"
                    + "4g|5g|lte|unlimited|sku)\\b"
                    + "|(?<!\\p{L})(?:gb|mb|tb|gigas?|megas?)(?!\\p{L})"
                    + "|\\b(?:dung\\s+luong|ket\\s+noi|san\\s+pham)\\b"
                    + "|(?<![a-z0-9])blu-esim-[a-z0-9._-]{1,140}");
    private static final Pattern EXPLICIT_CONNECTIVITY_CJK = Pattern.compile(
            "流量|上網|上网|漫游|漫遊|데이터|로밍|データ|通信|回線|ローミング");
    private static final Pattern EXPLICIT_CONNECTIVITY_CYRILLIC = Pattern.compile(
            "(?<!\\p{L})(?:сим(?:ка|ку|ки|ке|кой)?|тариф\\p{L}*|пакет\\p{L}*|"
                    + "интернет\\p{L}*|трафик\\p{L}*|роуминг\\p{L}*)(?!\\p{L})");
    private static final Pattern EXPLICIT_CONNECTIVITY_NATIVE = Pattern.compile(
            "แพ็กเกจ|ซิม|เน็ต|सिम|प्लान|डेटा|ຊິມ|ແພັກເກດ|ແພັກເກັດ|ស៊ីម|កញ្ចប់|شريح[ةه]|باق[ةه]|بيانات");

    private static final Pattern SAFE_CATALOG_LATIN = Pattern.compile(
            "\\b(?:cheapest|re\\s+nhat|dat\\s+nhat)\\b");
    private static final Pattern SAFE_CATALOG_CJK = Pattern.compile(
            "价格|價格|多少錢|多少钱|购买|購買|가격|얼마|구매|料金|価格|いくら|購入");
    private static final Pattern SAFE_CATALOG_CYRILLIC = Pattern.compile(
            "(?<!\\p{L})(?:цен[ауы]|сколько\\s+стоит|купить)(?!\\p{L})");

    private static final Pattern TRIP_PLANNING_CUE = Pattern.compile(
            "\\b(?:lich\\s+trinh|ke\\s+hoach\\s+du\\s+lich|di\\s+choi|khuay\\s+khoa|xa\\s+stress|"
                    + "nghi\\s+duong|goi\\s+y\\s+(?:(?:cho|giup)\\s+(?:minh|toi|em|anh|chi|ban|to)\\s+)?"
                    + "(?:mot\\s+|vai\\s+|nhung\\s+|cac\\s+)?(?:nuoc|quoc\\s+gia|diem\\s+den|noi|cho|dia\\s+diem)|"
                    + "di\\s+dau|choi\\s+gi|an\\s+gi|o\\s+dau|tham\\s+quan|khach\\s+san|resort|homestay|"
                    + "ve\\s+may\\s+bay|chi\\s+phi\\s+du\\s+lich|ngan\\s+sach\\s+du\\s+lich|du\\s+lich\\s+tu\\s+tuc|"
                    + "mua\\s+nao\\s+dep|may\\s+ngay\\s+hop\\s+ly)\\b"
                    + "|\\b(?:itinerar(?:y|ies)|trip\\s+plans?|travel\\s+plans?|vacation\\s+plans?|holiday\\s+plans?|"
                    + "things\\s+to\\s+do|where\\s+to\\s+(?:go|stay|visit|eat)|places\\s+to\\s+visit|sightseeing|"
                    + "travel\\s+guide|travel\\s+budget|trip\\s+budget|suggest\\s+(?:a\\s+)?(?:destination|country|place)|"
                    + "recommend\\s+(?:a\\s+)?(?:destination|country|place)|relaxing\\s+trip|getaway|"
                    + "itineraires?|reisepl[aä]ne?|reiseplaene|itinerarios?)\\b"
                    + "|여행\\s*일정|여행\\s*코스|여행지\\s*추천|旅行プラン|旅程|スケジュール|行程|攻略|旅游推荐|旅遊推薦");

    private ProductCueFilter() {
    }

    public static boolean hasProductCue(String rawTurn, String normalizedText) {
        String rawLower = nfkcLower(rawTurn);
        String norm = resolveNormalized(rawTurn, normalizedText);
        if (rawLower.isEmpty() && norm.isEmpty()) return false;
        if (ProductIntentPatterns.PRODUCT_CORE.matcher(norm).find()) return true;
        if (!rawLower.isEmpty() && ACCENTED_GOI.matcher(rawLower).find()) return true;
        String goiCandidate = stripAccentedAndNormalize(rawLower, norm, ACCENTED_NON_PRODUCT_GOI);
        goiCandidate = COLLOQUIAL_GOI.matcher(goiCandidate).replaceAll(" ");
        if (SAFE_GOI.matcher(goiCandidate).find()) return true;
        return SAFE_PLAN.matcher(NON_PRODUCT_PLAN_PHRASES.matcher(norm).replaceAll(" ")).find();
    }

    public static boolean hasSalesCue(String rawTurn, String normalizedText) {
        String rawLower = nfkcLower(rawTurn);
        String norm = resolveNormalized(rawTurn, normalizedText);
        if (rawLower.isEmpty() && norm.isEmpty()) return false;
        String salesCandidate = NON_PRODUCT_PLAN_PHRASES.matcher(norm).replaceAll(" ");
        if (ProductIntentPatterns.SALES_CORE.matcher(salesCandidate).find()) return true;
        String giaCandidate = stripAccentedAndNormalize(rawLower, norm, ACCENTED_NON_PRICE_GIA);
        return SAFE_GIA.matcher(NON_PRICE_GIA_PHRASES.matcher(giaCandidate).replaceAll(" ")).find();
    }

    public static boolean hasExplicitConnectivityCue(String rawQuestion) {
        if (rawQuestion == null || rawQuestion.isBlank()) return false;
        String rawLower = nfkcLower(rawQuestion);
        String norm = ProductCatalogService.normalize(rawQuestion);
        if (hasProductCue(rawQuestion, norm)
                || EXPLICIT_CONNECTIVITY_LATIN.matcher(norm).find()
                || EXPLICIT_CONNECTIVITY_CJK.matcher(norm).find()
                || EXPLICIT_CONNECTIVITY_CYRILLIC.matcher(norm).find()
                || EXPLICIT_CONNECTIVITY_NATIVE.matcher(norm).find()
                || ThaiSalesInput.isProduct(norm)
                || HindiSalesInput.isProduct(rawQuestion)
                || LaoSalesInput.isProduct(rawQuestion)
                || KhmerSalesInput.isProduct(rawQuestion)
                || ArabicSalesInput.isProduct(rawQuestion)) {
            return true;
        }
        return hasSafeMang(rawLower) || hasSafeCuoc(rawLower);
    }

    public static boolean hasCatalogOrConnectivityCue(String rawQuestion) {
        if (rawQuestion == null || rawQuestion.isBlank()) return false;
        if (hasExplicitConnectivityCue(rawQuestion)) return true;
        String norm = ProductCatalogService.normalize(rawQuestion);
        return SAFE_CATALOG_LATIN.matcher(norm).find()
                || SAFE_CATALOG_CJK.matcher(norm).find()
                || SAFE_CATALOG_CYRILLIC.matcher(norm).find();
    }

    public static boolean hasTripPlanningCue(String rawQuestion) {
        if (rawQuestion == null || rawQuestion.isBlank()) return false;
        return TRIP_PLANNING_CUE.matcher(ProductCatalogService.normalize(rawQuestion)).find();
    }

    public static String maskNonProductGoi(String text) {
        if (text == null || text.isBlank()) return "";
        String masked = ACCENTED_NON_PRODUCT_GOI
                .matcher(Normalizer.normalize(text, Normalizer.Form.NFKC))
                .replaceAll(" ");
        return COLLOQUIAL_GOI_MIXED.matcher(masked).replaceAll(" ");
    }

    private static boolean hasSafeMang(String rawLower) {
        if (ACCENTED_MANG.matcher(rawLower).find()) return true;
        if (HAS_VIETNAMESE_DIACRITIC.matcher(rawLower).find()) return false;
        String candidate = stripAccentedAndNormalize(rawLower, "", ACCENTED_NON_NETWORK_MANG);
        return SAFE_MANG.matcher(COLLOQUIAL_MANG.matcher(candidate).replaceAll(" ")).find();
    }

    private static boolean hasSafeCuoc(String rawLower) {
        if (ACCENTED_CUOC.matcher(rawLower).find()) return true;
        String candidate = stripAccentedAndNormalize(rawLower, "", ACCENTED_NON_FEE_CUOC);
        return SAFE_CUOC.matcher(COLLOQUIAL_CUOC.matcher(candidate).replaceAll(" ")).find();
    }

    private static String stripAccentedAndNormalize(String rawLower, String fallbackNorm, Pattern rejectPattern) {
        return rawLower.isEmpty()
                ? fallbackNorm
                : ProductCatalogService.normalize(rejectPattern.matcher(rawLower).replaceAll(" "));
    }

    private static String nfkcLower(String raw) {
        return raw == null || raw.isBlank()
                ? ""
                : Normalizer.normalize(raw, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    private static String resolveNormalized(String rawTurn, String normalizedText) {
        if (normalizedText != null) return normalizedText;
        return rawTurn == null ? "" : ProductCatalogService.normalize(rawTurn);
    }
}
