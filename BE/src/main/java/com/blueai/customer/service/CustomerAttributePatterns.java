package com.blueai.customer.service;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Regex patterns, country rules, and candidate cleaners for customer attribute extraction. */
final class CustomerAttributePatterns {

    private CustomerAttributePatterns() {
    }

    static final Pattern EMAIL_PATTERN = Pattern.compile(
            "(?i)(?<![\\w.+%\\-])([a-z0-9][a-z0-9._%+\\-]{0,63}@[a-z0-9](?:[a-z0-9\\-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9\\-]{0,61}[a-z0-9])?)+)(?![\\w\\-])"
    );

    static final Pattern URL_PATTERN = Pattern.compile("(?i)https?://\\S+");
    static final Pattern DATE_LIKE_PATTERN = Pattern.compile(
            "\\b(?:\\d{4}[/\\-.]\\d{1,2}[/\\-.]\\d{1,2}|\\d{1,2}[/\\-.]\\d{1,2}[/\\-.]\\d{2,4}|(?:19|20)\\d{2}\\s*[\\-–]\\s*(?:19|20)\\d{2})\\b"
    );
    static final Pattern CURRENCY_OR_UNIT_NUMBER_PATTERN = Pattern.compile(
            "(?iu)\\b\\d{1,3}(?:[.,]\\d{3})+\\s*(?:đ|vnd|vnđ|usd|eur|\\$|gb|mb|tb|ngày|days?)\\b"
    );

    static final Pattern LABELED_PHONE_PATTERN = Pattern.compile(
            "(?iu)(?:sđt|sdt|số\\s+điện\\s+thoại|điện\\s+thoại|phone(?:\\s+number)?|tel|mobile|hotline|zalo|whatsapp)\\s*[:\\-]?\\s*(\\+?\\d[\\d\\s.\\-()]{6,18}\\d)"
    );
    static final Pattern VN_PHONE_PATTERN = Pattern.compile(
            "(?<![\\w+\\d])((?:\\+84|84)[\\s.\\-]?0?[235789](?:[\\s.\\-]?\\d){8,9}|0[235789](?:[\\s.\\-]?\\d){8,9})(?!\\d)"
    );
    static final Pattern INTL_E164_PHONE_PATTERN = Pattern.compile(
            "(?<![\\w+\\d])(\\+[1-9]\\d(?:[\\s.\\-()]?\\d){6,13})(?!\\d)"
    );

    static final List<Pattern> EXPLICIT_NAME_PATTERNS = List.of(
            Pattern.compile("(?iu)(?:họ\\s+và\\s+tên|họ\\s+tên|tên\\s+tôi\\s+là|tôi\\s+tên\\s+là|tôi\\s+tên|mình\\s+tên\\s+là|mình\\s+tên|em\\s+tên\\s+là|em\\s+tên|anh\\s+tên\\s+là|chị\\s+tên\\s+là|full\\s+name|my\\s+full\\s+name\\s+is|my\\s+name\\s+is)\\s*[:\\-]?\\s*([^\\n,;.!?()0-9@]{2,64})"),
            Pattern.compile("(?iu)(?:^|[.,;!?\\n]\\s*)(?:tên|name)\\s*[:\\-]\\s*([^\\n,;.!?()0-9@]{2,64})"),
            Pattern.compile("(?iu)(?:mình\\s+là|tôi\\s+là|em\\s+là)\\s+([^\\n,;.!?()0-9@]{2,56})"),
            Pattern.compile("(?:\\bI\\s+am|\\bI'm|\\bIm)\\s+([A-ZÀ-Ỹ][A-Za-zÀ-ỹ'\\-]+(?:\\s+[A-ZÀ-Ỹ][A-Za-zÀ-ỹ'\\-]+){0,4})")
    );

    static final Pattern NAME_STOP_CONNECTOR_PATTERN = Pattern.compile(
            "(?iu)\\s+(?:đến\\s+từ|từ\\s+công\\s+ty|bên\\s+công\\s+ty|thuộc\\s+công\\s+ty|ở\\s+công\\s+ty|tại\\s+công\\s+ty|của\\s+công\\s+ty|công\\s+ty|cty|làm\\s+ở|làm\\s+tại|ở\\s+tại|sđt|sdt|số\\s+điện\\s+thoại|điện\\s+thoại|email|mail|phone|tel|zalo|cần|muốn|đang|quan\\s+tâm|hỏi|nhờ|from|at|with|working\\s+at|works?\\s+at|of\\s+company|company|looking|interested|inquiring|need|want|and\\s+(?:my|i|we|our)|who)\\b.*$"
    );

    static final Set<String> NON_NAME_FIRST_WORDS = Set.of(
            "khách", "người", "nhân", "chủ", "quản", "bên", "công", "đang", "muốn", "cần", "hiện", "rất",
            "looking", "interested", "inquiring", "asking", "trying", "wondering", "writing", "calling",
            "contacting", "checking", "planning", "going", "traveling", "travelling", "visiting", "buying",
            "ordering", "using", "having", "facing", "experiencing", "here", "ready", "fine", "good",
            "new", "happy", "glad", "sorry", "not", "very", "a", "an", "the", "in", "from", "on", "at", "customer"
    );

    static final List<Pattern> COMPANY_PATTERNS = List.of(
            Pattern.compile("(?iu)(?:từ\\s+công\\s+ty|bên\\s+công\\s+ty|thuộc\\s+công\\s+ty|ở\\s+công\\s+ty|tại\\s+công\\s+ty|làm\\s+(?:việc\\s+)?tại\\s+công\\s+ty|làm\\s+(?:việc\\s+)?ở\\s+công\\s+ty)\\s+([^\\n,;.!?@]{2,90})"),
            Pattern.compile("(?iu)\\b(công\\s+ty\\s+(?:tnhh|cổ\\s+phần|cp|tập\\s+đoàn)\\s+[^\\n,;.!?@]{2,80})"),
            Pattern.compile("(?iu)(?:công\\s+ty|cty|doanh\\s+nghiệp)\\s*[:\\-]\\s*([^\\n,;.!?@]{2,90})"),
            Pattern.compile("(?iu)\\bcông\\s+ty\\s+([A-ZÀ-Ỹ0-9][^\\n,;.!?@]{1,80})"),
            Pattern.compile("(?iu)(?:company\\s+name|company|organization|organisation)\\s*[:\\-]\\s*([^\\n,;.!?@]{2,90})"),
            Pattern.compile("(?i)(?:working\\s+at|work\\s+at|from\\s+company|at\\s+company)\\s+([A-Z0-9][A-Za-z0-9&.'\\-\\s]{1,80})"),
            Pattern.compile("(?-i)\\b(?:from|at)\\s+([A-Z][A-Za-z0-9&'\\-]+(?:\\s+[A-Z][A-Za-z0-9&'\\-]+){0,4}\\s+(?:Corp|Corporation|Inc|LLC|Ltd|Co|Company|Group|Tech|Technologies|Solutions|Labs|Studio|Ventures|JSC|PLC))\\b")
    );

    static final Pattern COMPANY_STOP_CONNECTOR_PATTERN = Pattern.compile(
            "(?iu)(?:\\.\\s+.*$|\\s+(?:sđt|sdt|số\\s+điện\\s+thoại|điện\\s+thoại|email|mail|phone|tel|zalo|cần|muốn|đang|quan\\s+tâm|với\\s+email|với\\s+sđt|my\\s+email|my\\s+phone|email\\s+is|phone\\s+is|looking\\s+for|interested\\s+in|we\\s+are|we\\s+need|we\\s+want|i\\s+am|i\\s+need|i\\s+want)\\b.*$)"
    );

    static final Set<String> NON_COMPANY_STARTERS = Set.of(
            "bạn", "anh", "chị", "em", "mình", "tôi", "các bạn", "bên bạn", "quý công ty", "có", "đang", "nào",
            "your", "our", "the", "a", "an", "policy", "pricing", "website", "support", "service", "services", "team"
    );

    static final Pattern EXPLICIT_COUNTRY_PATTERN = Pattern.compile(
            "(?iu)(?:quốc\\s+gia|country|destination)\\s*[:\\-]\\s*([^\\n,;.!?0-9@]{2,60})"
    );

    record CountryRule(Pattern pattern, String canonicalCountry) {}

    static final List<CountryRule> COUNTRY_RULES = List.of(
            new CountryRule(Pattern.compile("(?iu)\\b(?:nhật\\s+bản|japan|tokyo|osaka)\\b|(?iu)(?:đi|sang|tới|đến|du\\s+lịch|esim|sim|gói)\\s+nhật\\b"), "Japan"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:hàn\\s+quốc|south\\s+korea|korea|seoul)\\b|(?iu)(?:đi|sang|tới|đến|du\\s+lịch|esim|sim|gói)\\s+hàn\\b"), "South Korea"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:thái\\s+lan|thailand|bangkok)\\b"), "Thailand"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:singapore)\\b"), "Singapore"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:việt\\s+nam|vietnam)\\b"), "Vietnam"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:hoa\\s+kỳ|united\\s+states|u\\.s\\.a\\.|usa)\\b|(?iu)(?:nước|đi|sang|tới|đến|du\\s+lịch|esim|sim|gói)\\s+mỹ\\b"), "United States"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:anh\\s+quốc|vương\\s+quốc\\s+anh|united\\s+kingdom|great\\s+britain|england)\\b|\\bUK\\b|(?-i)\\b(?:nước|đi|sang|esim|sim)\\s+Anh\\b"), "United Kingdom"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:france|paris)\\b|(?iu)(?:nước|đi|sang|tới|đến|du\\s+lịch|esim|sim|gói)\\s+pháp\\b"), "France"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:germany|berlin)\\b|(?iu)(?:nước|đi|sang|tới|đến|du\\s+lịch|esim|sim|gói)\\s+đức\\b"), "Germany"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:australia|sydney|melbourne)\\b|(?iu)(?:nước|đi|sang|tới|đến|du\\s+lịch|esim|sim|gói)\\s+úc\\b"), "Australia"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:canada|toronto|vancouver)\\b"), "Canada"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:trung\\s+quốc|china|beijing|shanghai)\\b"), "China"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:đài\\s+loan|taiwan|taipei)\\b"), "Taiwan"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:hồng\\s+kông|hong\\s+kong)\\b"), "Hong Kong"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:malaysia|kuala\\s+lumpur)\\b"), "Malaysia"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:indonesia|bali|jakarta)\\b"), "Indonesia"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:philippines|manila)\\b"), "Philippines"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:ấn\\s+độ|india)\\b"), "India"),
            new CountryRule(Pattern.compile("(?iu)\\b(?:châu\\s+âu|europe|schengen)\\b"), "Europe")
    );

    static final List<Pattern> INTEREST_PATTERNS = List.of(
            Pattern.compile("(?iu)(?:quan\\s+tâm(?:\\s+đến|\\s+tới|\\s+về)?|cần\\s+tư\\s+vấn(?:\\s+về)?|muốn\\s+(?:tư\\s+vấn|mua|tìm\\s+hiểu|đặt|đăng\\s+ký|thuê|báo\\s+giá|hỏi\\s+về)|cần\\s+(?:mua|báo\\s+giá|đặt|hỗ\\s+trợ|tìm|thuê)|hỏi\\s+về|báo\\s+giá(?:\\s+cho|\\s+gói)?|tư\\s+vấn\\s+(?:giúp(?:\\s+mình|\\s+tôi|\\s+em)?|cho\\s+(?:mình|tôi|em)))\\s+([^\\n]{4,260})"),
            Pattern.compile("(?iu)(?:interested\\s+in|looking\\s+for|inquiring\\s+about|enquiry\\s+about|would\\s+like\\s+to\\s+(?:buy|order|purchase|get|ask\\s+about|learn\\s+about)|want\\s+to\\s+(?:buy|order|purchase|get|integrate|upgrade)|need\\s+(?:a\\s+quote\\s+for|pricing\\s+for|information\\s+on|help\\s+with|to\\s+buy|to\\s+order|an?\\s+)|asking\\s+about|quote\\s+for)\\s+([^\\n]{4,260})")
    );

    static final Pattern PRODUCT_TOPIC_FALLBACK_PATTERN = Pattern.compile(
            "(?iu)\\b(?:esim|sim|gói\\s+cước|gói\\s+data|data\\s+plan|enterprise|bảng\\s+giá|pricing|api|webhook|crm|chatbot|tích\\s+hợp|đơn\\s+hàng|order|subscription|license|demo)\\b"
    );

    static final Pattern TRAILING_CONTACT_CLAUSE_PATTERN = Pattern.compile(
            "(?iu)[,;.]?\\s*(?:email(?:\\s+của\\s+(?:mình|tôi|em))?\\s*(?:là|:)|my\\s+email\\s+is|sđt(?:\\s+của\\s+(?:mình|tôi|em))?\\s*(?:là|:)?|số\\s+điện\\s+thoại\\s*(?:là|:)?|my\\s+phone\\s*(?:number)?\\s+is|liên\\s+hệ\\s+qua|reach\\s+me\\s+at)\\b.*$"
    );

    static final Set<String> STANDARD_CONTEXT_KEYS = Set.of(
            "externalid", "customerid", "id", "userid",
            "fullname", "name", "customername",
            "email", "customeremail",
            "phone", "phonenumber", "customerphone", "mobile",
            "company", "organization", "customercompany",
            "country", "location",
            "interestssummary", "interest", "interests",
            "tags", "customattributes", "sourceurl", "pageurl", "url"
    );

    static String cleanNameCandidate(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = NAME_STOP_CONNECTOR_PATTERN.matcher(raw.trim()).replaceFirst("").trim();
        cleaned = cleaned.replaceAll("^[\\s:\\-\"']+|[,;.!?\\s:\\-\"']+$", "").trim();
        cleaned = cleaned.replaceAll("\\s{2,}", " ");
        if (cleaned.length() < 2 || cleaned.length() > 80) {
            return null;
        }
        String[] words = cleaned.split("\\s+");
        if (words.length > 6) {
            return null;
        }
        String firstWordLower = words[0].toLowerCase(Locale.ROOT);
        if (NON_NAME_FIRST_WORDS.contains(firstWordLower)) {
            return null;
        }
        String fullLower = cleaned.toLowerCase(Locale.ROOT);
        if (fullLower.startsWith("khách hàng") || fullLower.startsWith("nhân viên")
                || fullLower.startsWith("người mua") || fullLower.contains("esim")
                || fullLower.contains("http")) {
            return null;
        }
        for (String word : words) {
            if (!word.matches("[\\p{L}'\\-.]+")) {
                return null;
            }
        }
        return cleaned;
    }

    static String cleanCompanyCandidate(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = COMPANY_STOP_CONNECTOR_PATTERN.matcher(raw.trim()).replaceFirst("").trim();
        cleaned = cleaned.replaceAll("^[\\s:\\-\"']+|[,;.!?\\s:\\-\"']+$", "").trim();
        cleaned = cleaned.replaceAll("\\s{2,}", " ");
        if (cleaned.length() < 2 || cleaned.length() > 120) {
            return null;
        }
        String lower = cleaned.toLowerCase(Locale.ROOT);
        for (String disallowed : NON_COMPANY_STARTERS) {
            if (lower.equals(disallowed) || lower.startsWith(disallowed + " ")) {
                return null;
            }
        }
        return cleaned;
    }

    static String cleanInterestClause(String rawClause) {
        if (rawClause == null) {
            return null;
        }
        String cleaned = TRAILING_CONTACT_CLAUSE_PATTERN.matcher(rawClause.trim()).replaceFirst("").trim();
        cleaned = EMAIL_PATTERN.matcher(cleaned).replaceAll("").trim();
        cleaned = VN_PHONE_PATTERN.matcher(cleaned).replaceAll("").trim();
        cleaned = INTL_E164_PHONE_PATTERN.matcher(cleaned).replaceAll("").trim();
        cleaned = cleaned.replaceAll("\\s{2,}", " ").replaceAll("^[,;:\\-\\s]+|[,;.!?\\s]+$", "").trim();
        if (cleaned.length() < 3) {
            return null;
        }
        return truncate(cleaned, 240);
    }

    static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    static String truncate(String value, int maxLen) {
        if (!hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }
}
