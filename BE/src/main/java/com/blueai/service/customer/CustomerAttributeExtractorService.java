package com.blueai.service.customer;

import com.blueai.model.customer.CustomerLeadStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class CustomerAttributeExtractorService {

    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "(?i)(?<![\\w.+%\\-])([a-z0-9][a-z0-9._%+\\-]{0,63}@[a-z0-9](?:[a-z0-9\\-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9\\-]{0,61}[a-z0-9])?)+)(?![\\w\\-])"
    );

    private static final Pattern URL_PATTERN = Pattern.compile("(?i)https?://\\S+");
    private static final Pattern DATE_LIKE_PATTERN = Pattern.compile(
            "\\b(?:\\d{4}[/\\-.]\\d{1,2}[/\\-.]\\d{1,2}|\\d{1,2}[/\\-.]\\d{1,2}[/\\-.]\\d{2,4}|(?:19|20)\\d{2}\\s*[\\-–]\\s*(?:19|20)\\d{2})\\b"
    );
    private static final Pattern CURRENCY_OR_UNIT_NUMBER_PATTERN = Pattern.compile(
            "(?iu)\\b\\d{1,3}(?:[.,]\\d{3})+\\s*(?:đ|vnd|vnđ|usd|eur|\\$|gb|mb|tb|ngày|days?)\\b"
    );

    private static final Pattern LABELED_PHONE_PATTERN = Pattern.compile(
            "(?iu)(?:sđt|sdt|số\\s+điện\\s+thoại|điện\\s+thoại|phone(?:\\s+number)?|tel|mobile|hotline|zalo|whatsapp)\\s*[:\\-]?\\s*(\\+?\\d[\\d\\s.\\-()]{6,18}\\d)"
    );
    private static final Pattern VN_PHONE_PATTERN = Pattern.compile(
            "(?<![\\w+\\d])((?:\\+84|84)[\\s.\\-]?0?[235789](?:[\\s.\\-]?\\d){8,9}|0[235789](?:[\\s.\\-]?\\d){8,9})(?!\\d)"
    );
    private static final Pattern INTL_E164_PHONE_PATTERN = Pattern.compile(
            "(?<![\\w+\\d])(\\+[1-9]\\d(?:[\\s.\\-()]?\\d){6,13})(?!\\d)"
    );

    private static final List<Pattern> EXPLICIT_NAME_PATTERNS = List.of(
            Pattern.compile("(?iu)(?:họ\\s+và\\s+tên|họ\\s+tên|tên\\s+tôi\\s+là|tôi\\s+tên\\s+là|tôi\\s+tên|mình\\s+tên\\s+là|mình\\s+tên|em\\s+tên\\s+là|em\\s+tên|anh\\s+tên\\s+là|chị\\s+tên\\s+là|full\\s+name|my\\s+full\\s+name\\s+is|my\\s+name\\s+is)\\s*[:\\-]?\\s*([^\\n,;.!?()0-9@]{2,64})"),
            Pattern.compile("(?iu)(?:^|[.,;!?\\n]\\s*)(?:tên|name)\\s*[:\\-]\\s*([^\\n,;.!?()0-9@]{2,64})"),
            Pattern.compile("(?iu)(?:mình\\s+là|tôi\\s+là|em\\s+là)\\s+([^\\n,;.!?()0-9@]{2,56})"),
            Pattern.compile("(?:\\bI\\s+am|\\bI'm|\\bIm)\\s+([A-ZÀ-Ỹ][A-Za-zÀ-ỹ'\\-]+(?:\\s+[A-ZÀ-Ỹ][A-Za-zÀ-ỹ'\\-]+){0,4})")
    );

    private static final Pattern NAME_STOP_CONNECTOR_PATTERN = Pattern.compile(
            "(?iu)\\s+(?:đến\\s+từ|từ\\s+công\\s+ty|bên\\s+công\\s+ty|thuộc\\s+công\\s+ty|ở\\s+công\\s+ty|tại\\s+công\\s+ty|của\\s+công\\s+ty|công\\s+ty|cty|làm\\s+ở|làm\\s+tại|ở\\s+tại|sđt|sdt|số\\s+điện\\s+thoại|điện\\s+thoại|email|mail|phone|tel|zalo|cần|muốn|đang|quan\\s+tâm|hỏi|nhờ|from|at|with|working\\s+at|works?\\s+at|of\\s+company|company|looking|interested|inquiring|need|want|and\\s+(?:my|i|we|our)|who)\\b.*$"
    );

    private static final Set<String> NON_NAME_FIRST_WORDS = Set.of(
            "khách", "người", "nhân", "chủ", "quản", "bên", "công", "đang", "muốn", "cần", "hiện", "rất",
            "looking", "interested", "inquiring", "asking", "trying", "wondering", "writing", "calling",
            "contacting", "checking", "planning", "going", "traveling", "travelling", "visiting", "buying",
            "ordering", "using", "having", "facing", "experiencing", "here", "ready", "fine", "good",
            "new", "happy", "glad", "sorry", "not", "very", "a", "an", "the", "in", "from", "on", "at", "customer"
    );

    private static final List<Pattern> COMPANY_PATTERNS = List.of(
            Pattern.compile("(?iu)(?:từ\\s+công\\s+ty|bên\\s+công\\s+ty|thuộc\\s+công\\s+ty|ở\\s+công\\s+ty|tại\\s+công\\s+ty|làm\\s+(?:việc\\s+)?tại\\s+công\\s+ty|làm\\s+(?:việc\\s+)?ở\\s+công\\s+ty)\\s+([^\\n,;.!?@]{2,90})"),
            Pattern.compile("(?iu)\\b(công\\s+ty\\s+(?:tnhh|cổ\\s+phần|cp|tập\\s+đoàn)\\s+[^\\n,;.!?@]{2,80})"),
            Pattern.compile("(?iu)(?:công\\s+ty|cty|doanh\\s+nghiệp)\\s*[:\\-]\\s*([^\\n,;.!?@]{2,90})"),
            Pattern.compile("(?iu)\\bcông\\s+ty\\s+([A-ZÀ-Ỹ0-9][^\\n,;.!?@]{1,80})"),
            Pattern.compile("(?iu)(?:company\\s+name|company|organization|organisation)\\s*[:\\-]\\s*([^\\n,;.!?@]{2,90})"),
            Pattern.compile("(?i)(?:working\\s+at|work\\s+at|from\\s+company|at\\s+company)\\s+([A-Z0-9][A-Za-z0-9&.'\\-\\s]{1,80})"),
            Pattern.compile("(?-i)\\b(?:from|at)\\s+([A-Z][A-Za-z0-9&'\\-]+(?:\\s+[A-Z][A-Za-z0-9&'\\-]+){0,4}\\s+(?:Corp|Corporation|Inc|LLC|Ltd|Co|Company|Group|Tech|Technologies|Solutions|Labs|Studio|Ventures|JSC|PLC))\\b")
    );

    private static final Pattern COMPANY_STOP_CONNECTOR_PATTERN = Pattern.compile(
            "(?iu)(?:\\.\\s+.*$|\\s+(?:sđt|sdt|số\\s+điện\\s+thoại|điện\\s+thoại|email|mail|phone|tel|zalo|cần|muốn|đang|quan\\s+tâm|với\\s+email|với\\s+sđt|my\\s+email|my\\s+phone|email\\s+is|phone\\s+is|looking\\s+for|interested\\s+in|we\\s+are|we\\s+need|we\\s+want|i\\s+am|i\\s+need|i\\s+want)\\b.*$)"
    );

    private static final Set<String> NON_COMPANY_STARTERS = Set.of(
            "bạn", "anh", "chị", "em", "mình", "tôi", "các bạn", "bên bạn", "quý công ty", "có", "đang", "nào",
            "your", "our", "the", "a", "an", "policy", "pricing", "website", "support", "service", "services", "team"
    );

    private static final Pattern EXPLICIT_COUNTRY_PATTERN = Pattern.compile(
            "(?iu)(?:quốc\\s+gia|country|destination)\\s*[:\\-]\\s*([^\\n,;.!?0-9@]{2,60})"
    );

    private record CountryRule(Pattern pattern, String canonicalCountry) {}

    private static final List<CountryRule> COUNTRY_RULES = List.of(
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

    private static final List<Pattern> INTEREST_PATTERNS = List.of(
            Pattern.compile("(?iu)(?:quan\\s+tâm(?:\\s+đến|\\s+tới|\\s+về)?|cần\\s+tư\\s+vấn(?:\\s+về)?|muốn\\s+(?:tư\\s+vấn|mua|tìm\\s+hiểu|đặt|đăng\\s+ký|thuê|báo\\s+giá|hỏi\\s+về)|cần\\s+(?:mua|báo\\s+giá|đặt|hỗ\\s+trợ|tìm|thuê)|hỏi\\s+về|báo\\s+giá(?:\\s+cho|\\s+gói)?|tư\\s+vấn\\s+(?:giúp(?:\\s+mình|\\s+tôi|\\s+em)?|cho\\s+(?:mình|tôi|em)))\\s+([^\\n]{4,260})"),
            Pattern.compile("(?iu)(?:interested\\s+in|looking\\s+for|inquiring\\s+about|enquiry\\s+about|would\\s+like\\s+to\\s+(?:buy|order|purchase|get|ask\\s+about|learn\\s+about)|want\\s+to\\s+(?:buy|order|purchase|get|integrate|upgrade)|need\\s+(?:a\\s+quote\\s+for|pricing\\s+for|information\\s+on|help\\s+with|to\\s+buy|to\\s+order|an?\\s+)|asking\\s+about|quote\\s+for)\\s+([^\\n]{4,260})")
    );

    private static final Pattern PRODUCT_TOPIC_FALLBACK_PATTERN = Pattern.compile(
            "(?iu)\\b(?:esim|sim|gói\\s+cước|gói\\s+data|data\\s+plan|enterprise|bảng\\s+giá|pricing|api|webhook|crm|chatbot|tích\\s+hợp|đơn\\s+hàng|order|subscription|license|demo)\\b"
    );

    private static final Pattern TRAILING_CONTACT_CLAUSE_PATTERN = Pattern.compile(
            "(?iu)[,;.]?\\s*(?:email(?:\\s+của\\s+(?:mình|tôi|em))?\\s*(?:là|:)|my\\s+email\\s+is|sđt(?:\\s+của\\s+(?:mình|tôi|em))?\\s*(?:là|:)?|số\\s+điện\\s+thoại\\s*(?:là|:)?|my\\s+phone\\s*(?:number)?\\s+is|liên\\s+hệ\\s+qua|reach\\s+me\\s+at)\\b.*$"
    );

    private static final Set<String> STANDARD_CONTEXT_KEYS = Set.of(
            "externalid", "customerid", "id", "userid",
            "fullname", "name", "customername",
            "email", "customeremail",
            "phone", "phonenumber", "customerphone", "mobile",
            "company", "organization", "customercompany",
            "country", "location",
            "interestssummary", "interest", "interests",
            "tags", "customattributes", "sourceurl", "pageurl", "url"
    );

    public record ExtractedCustomerAttributes(
            String externalId,
            String fullName,
            String email,
            String phone,
            String company,
            String country,
            String interestsSummary,
            List<String> tags,
            Map<String, Object> customAttributes,
            Map<String, String> extractedFields
    ) {
        public ExtractedCustomerAttributes {
            tags = tags == null ? List.of() : List.copyOf(tags);
            customAttributes = customAttributes == null ? Map.of() : Map.copyOf(customAttributes);
            extractedFields = extractedFields == null ? Map.of() : Map.copyOf(extractedFields);
        }

        public boolean hasVerifiedContact() {
            return hasText(email) || hasText(phone);
        }

        public boolean hasContactOrLeadAttributes() {
            return hasText(externalId)
                    || hasText(email)
                    || hasText(phone)
                    || hasText(fullName)
                    || hasText(company);
        }
    }

    public ExtractedCustomerAttributes extract(String text) {
        return extract(text, null);
    }

    public ExtractedCustomerAttributes extract(String text, Map<String, Object> customerContext) {
        String normalizedText = text == null ? "" : text.trim();

        String textEmail = extractEmail(normalizedText);
        String textPhone = extractPhone(normalizedText);
        String textName = extractFullName(normalizedText);
        String textCompany = extractCompany(normalizedText);
        String textCountry = extractCountry(normalizedText);
        String textInterests = extractInterestsSummary(normalizedText);

        String ctxExternalId = firstContextString(customerContext, "externalId", "customerId", "userId", "id");
        String ctxName = firstContextString(customerContext, "fullName", "name", "customerName");
        String ctxEmailRaw = firstContextString(customerContext, "email", "customerEmail");
        String ctxEmail = ctxEmailRaw != null ? normalizeEmail(ctxEmailRaw) : null;
        String ctxPhoneRaw = firstContextString(customerContext, "phone", "phoneNumber", "customerPhone", "mobile");
        String ctxPhone = ctxPhoneRaw != null ? normalizePhone(ctxPhoneRaw) : null;
        String ctxCompany = firstContextString(customerContext, "company", "organization", "customerCompany");
        String ctxCountry = firstContextString(customerContext, "country", "location");
        String ctxInterests = firstContextString(customerContext, "interestsSummary", "interest", "interests");

        String finalExternalId = truncate(ctxExternalId, 128);
        String finalName = truncate(firstNonBlank(ctxName, textName), 160);
        String finalEmail = truncate(firstNonBlank(ctxEmail, textEmail), 190);
        String finalPhone = truncate(firstNonBlank(ctxPhone, textPhone), 64);
        String finalCompany = truncate(firstNonBlank(ctxCompany, textCompany), 160);
        String finalCountry = truncate(firstNonBlank(ctxCountry, textCountry), 120);
        String finalInterests = truncate(firstNonBlank(ctxInterests, textInterests), 500);

        List<String> tags = extractContextTags(customerContext);
        Map<String, Object> customAttributes = extractContextCustomAttributes(customerContext);

        Map<String, String> extractedFields = new LinkedHashMap<>();
        putIfPresent(extractedFields, "externalId", finalExternalId);
        putIfPresent(extractedFields, "fullName", finalName);
        putIfPresent(extractedFields, "email", finalEmail);
        putIfPresent(extractedFields, "phone", finalPhone);
        putIfPresent(extractedFields, "company", finalCompany);
        putIfPresent(extractedFields, "country", finalCountry);
        putIfPresent(extractedFields, "interestsSummary", finalInterests);

        return new ExtractedCustomerAttributes(
                finalExternalId,
                finalName,
                finalEmail,
                finalPhone,
                finalCompany,
                finalCountry,
                finalInterests,
                tags,
                customAttributes,
                extractedFields
        );
    }

    public CustomerLeadStatus resolveAutoPromotedLeadStatus(
            CustomerLeadStatus existingStatus,
            CustomerLeadStatus requestedStatus,
            String email,
            String phone
    ) {
        if (requestedStatus != null && requestedStatus != CustomerLeadStatus.NEW) {
            return requestedStatus;
        }
        CustomerLeadStatus base = existingStatus != null ? existingStatus : CustomerLeadStatus.NEW;
        if (base == CustomerLeadStatus.NEW && (hasText(email) || hasText(phone))) {
            return CustomerLeadStatus.QUALIFIED;
        }
        return base;
    }

    public String normalizeEmail(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String extracted = extractEmail(raw.trim());
        return extracted != null ? extracted : null;
    }

    public String normalizePhone(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (DATE_LIKE_PATTERN.matcher(trimmed).matches()) {
            return null;
        }
        boolean hasPlus = trimmed.startsWith("+");
        String digits = trimmed.replaceAll("\\D+", "");
        if (digits.length() < 8 || digits.length() > 15) {
            return null;
        }
        if (hasPlus) {
            if (digits.startsWith("840") && digits.length() >= 11 && digits.length() <= 12) {
                return "+84" + digits.substring(3);
            }
            return "+" + digits;
        }
        if (digits.startsWith("84") && digits.length() == 11 && "235789".indexOf(digits.charAt(2)) >= 0) {
            return "+84" + digits.substring(2);
        }
        if (digits.startsWith("0") && (digits.length() == 10 || (digits.startsWith("02") && digits.length() == 11))) {
            return digits;
        }
        if (digits.length() >= 9 && digits.length() <= 15) {
            return digits;
        }
        return null;
    }

    public List<String> phoneLookupCandidates(String rawOrNormalizedPhone) {
        String normalized = normalizePhone(rawOrNormalizedPhone);
        if (normalized == null) {
            return List.of();
        }
        Set<String> candidates = new LinkedHashSet<>();
        candidates.add(normalized);
        if (normalized.startsWith("0") && normalized.length() >= 10) {
            candidates.add("+84" + normalized.substring(1));
            candidates.add("84" + normalized.substring(1));
        } else if (normalized.startsWith("+84") && normalized.length() >= 11) {
            candidates.add("0" + normalized.substring(3));
            candidates.add(normalized.substring(1));
        } else if (normalized.startsWith("84") && normalized.length() == 11) {
            candidates.add("0" + normalized.substring(2));
            candidates.add("+" + normalized);
        }
        return List.copyOf(candidates);
    }

    private String extractEmail(String text) {
        if (text.isEmpty()) {
            return null;
        }
        Matcher matcher = EMAIL_PATTERN.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        String email = matcher.group(1).toLowerCase(Locale.ROOT).replaceAll("[.,;:!?]+$", "");
        return email.length() <= 190 ? email : null;
    }

    private String extractPhone(String text) {
        if (text.isEmpty()) {
            return null;
        }
        String scrubbed = URL_PATTERN.matcher(text).replaceAll(" ");
        scrubbed = EMAIL_PATTERN.matcher(scrubbed).replaceAll(" ");
        scrubbed = DATE_LIKE_PATTERN.matcher(scrubbed).replaceAll(" ");
        scrubbed = CURRENCY_OR_UNIT_NUMBER_PATTERN.matcher(scrubbed).replaceAll(" ");

        Matcher vnMatcher = VN_PHONE_PATTERN.matcher(scrubbed);
        while (vnMatcher.find()) {
            String candidate = vnMatcher.group(1);
            String normalized = normalizeVnCandidate(candidate);
            if (normalized != null) {
                return normalized;
            }
        }

        Matcher intlMatcher = INTL_E164_PHONE_PATTERN.matcher(scrubbed);
        while (intlMatcher.find()) {
            String candidate = intlMatcher.group(1);
            if (!DATE_LIKE_PATTERN.matcher(candidate).find()) {
                String normalized = normalizePhone(candidate);
                if (normalized != null) {
                    return normalized;
                }
            }
        }

        Matcher labeledMatcher = LABELED_PHONE_PATTERN.matcher(scrubbed);
        while (labeledMatcher.find()) {
            String candidate = labeledMatcher.group(1);
            if (!DATE_LIKE_PATTERN.matcher(candidate).find()) {
                String normalized = normalizePhone(candidate);
                if (normalized != null) {
                    return normalized;
                }
            }
        }

        return null;
    }

    private String normalizeVnCandidate(String rawCandidate) {
        boolean hasPlus = rawCandidate.trim().startsWith("+");
        String digits = rawCandidate.replaceAll("\\D+", "");
        if (digits.startsWith("0")) {
            if ((digits.startsWith("03") || digits.startsWith("05") || digits.startsWith("07")
                    || digits.startsWith("08") || digits.startsWith("09")) && digits.length() == 10) {
                return digits;
            }
            if (digits.startsWith("02") && (digits.length() == 10 || digits.length() == 11)) {
                return digits;
            }
            return null;
        }
        if (digits.startsWith("84")) {
            String national = digits.substring(2);
            if (national.startsWith("0")) {
                national = national.substring(1);
            }
            if (national.length() == 9 && "35789".indexOf(national.charAt(0)) >= 0) {
                return hasPlus ? "+84" + national : "+84" + national;
            }
            if ((national.length() == 9 || national.length() == 10) && national.startsWith("2")) {
                return "+84" + national;
            }
        }
        return null;
    }

    private String extractFullName(String text) {
        if (text.isEmpty()) {
            return null;
        }
        for (Pattern pattern : EXPLICIT_NAME_PATTERNS) {
            Matcher matcher = pattern.matcher(text);
            while (matcher.find()) {
                String candidate = cleanNameCandidate(matcher.group(1));
                if (candidate != null) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private String cleanNameCandidate(String raw) {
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

    private String extractCompany(String text) {
        if (text.isEmpty()) {
            return null;
        }
        for (Pattern pattern : COMPANY_PATTERNS) {
            Matcher matcher = pattern.matcher(text);
            while (matcher.find()) {
                String candidate = cleanCompanyCandidate(matcher.group(1));
                if (candidate != null) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private String cleanCompanyCandidate(String raw) {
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

    private String extractCountry(String text) {
        if (text.isEmpty()) {
            return null;
        }
        Matcher explicit = EXPLICIT_COUNTRY_PATTERN.matcher(text);
        if (explicit.find()) {
            String rawCountry = explicit.group(1).trim().replaceAll("[,;.!?\\s]+$", "");
            for (CountryRule rule : COUNTRY_RULES) {
                if (rule.pattern().matcher(rawCountry).find()) {
                    return rule.canonicalCountry();
                }
            }
            if (rawCountry.length() >= 2 && rawCountry.length() <= 80) {
                return rawCountry;
            }
        }
        for (CountryRule rule : COUNTRY_RULES) {
            if (rule.pattern().matcher(text).find()) {
                return rule.canonicalCountry();
            }
        }
        return null;
    }

    private String extractInterestsSummary(String text) {
        if (text.isEmpty()) {
            return null;
        }
        for (Pattern pattern : INTEREST_PATTERNS) {
            Matcher matcher = pattern.matcher(text);
            if (matcher.find()) {
                String clause = cleanInterestClause(matcher.group(1));
                if (clause != null) {
                    return clause;
                }
            }
        }
        if (PRODUCT_TOPIC_FALLBACK_PATTERN.matcher(text).find()) {
            String scrubbed = TRAILING_CONTACT_CLAUSE_PATTERN.matcher(text).replaceFirst("").trim();
            scrubbed = EMAIL_PATTERN.matcher(scrubbed).replaceAll("").trim();
            scrubbed = scrubbed.replaceAll("\\s{2,}", " ").replaceAll("^[,;.\\s]+|[,;.\\s]+$", "");
            if (scrubbed.length() >= 6) {
                return truncate(scrubbed, 240);
            }
        }
        return null;
    }

    private String cleanInterestClause(String rawClause) {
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

    private static String firstContextString(Map<String, Object> context, String... keys) {
        if (context == null || context.isEmpty()) {
            return null;
        }
        for (String key : keys) {
            for (Map.Entry<String, Object> entry : context.entrySet()) {
                if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(key) && entry.getValue() != null) {
                    String value = entry.getValue().toString().trim();
                    if (!value.isEmpty()) {
                        return value;
                    }
                }
            }
        }
        return null;
    }

    private static List<String> extractContextTags(Map<String, Object> context) {
        if (context == null || context.isEmpty()) {
            return List.of();
        }
        Object rawTags = context.get("tags");
        if (rawTags instanceof Collection<?> collection) {
            List<String> list = new ArrayList<>();
            for (Object item : collection) {
                if (item != null && !item.toString().isBlank()) {
                    list.add(item.toString().trim());
                }
            }
            return CustomerJsonCodec.normalizeTags(list);
        }
        if (rawTags instanceof String csv && !csv.isBlank()) {
            List<String> split = new ArrayList<>();
            for (String part : csv.split(",")) {
                if (!part.isBlank()) {
                    split.add(part.trim());
                }
            }
            return CustomerJsonCodec.normalizeTags(split);
        }
        return List.of();
    }

    private static Map<String, Object> extractContextCustomAttributes(Map<String, Object> context) {
        if (context == null || context.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> merged = new LinkedHashMap<>();
        Object nested = context.get("customAttributes");
        if (nested instanceof Map<?, ?> nestedMap) {
            for (Map.Entry<?, ?> entry : nestedMap.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    String key = entry.getKey().toString().trim();
                    if (!key.isEmpty()) {
                        merged.put(key, entry.getValue());
                    }
                }
            }
        }
        for (Map.Entry<String, Object> entry : context.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            String key = entry.getKey().trim();
            if (!key.isEmpty() && !STANDARD_CONTEXT_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
                merged.put(key, entry.getValue());
            }
        }
        return merged;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String firstNonBlank(String primary, String fallback) {
        return hasText(primary) ? primary.trim() : (hasText(fallback) ? fallback.trim() : null);
    }

    private static void putIfPresent(Map<String, String> map, String key, String value) {
        if (hasText(value)) {
            map.put(key, value);
        }
    }

    private static String truncate(String value, int maxLen) {
        if (!hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }
}
