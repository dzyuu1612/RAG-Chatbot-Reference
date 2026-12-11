package com.blueai.customer.service;

import com.blueai.customer.model.CustomerLeadStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.Matcher;

@Service
public class CustomerAttributeExtractorService {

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
            return CustomerAttributePatterns.hasText(email) || CustomerAttributePatterns.hasText(phone);
        }

        public boolean hasContactOrLeadAttributes() {
            return CustomerAttributePatterns.hasText(externalId)
                    || CustomerAttributePatterns.hasText(email)
                    || CustomerAttributePatterns.hasText(phone)
                    || CustomerAttributePatterns.hasText(fullName)
                    || CustomerAttributePatterns.hasText(company);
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

        String finalExternalId = CustomerAttributePatterns.truncate(ctxExternalId, 128);
        String finalName = CustomerAttributePatterns.truncate(firstNonBlank(ctxName, textName), 160);
        String finalEmail = CustomerAttributePatterns.truncate(firstNonBlank(ctxEmail, textEmail), 190);
        String finalPhone = CustomerAttributePatterns.truncate(firstNonBlank(ctxPhone, textPhone), 64);
        String finalCompany = CustomerAttributePatterns.truncate(firstNonBlank(ctxCompany, textCompany), 160);
        String finalCountry = CustomerAttributePatterns.truncate(firstNonBlank(ctxCountry, textCountry), 120);
        String finalInterests = CustomerAttributePatterns.truncate(firstNonBlank(ctxInterests, textInterests), 500);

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
        if (base == CustomerLeadStatus.NEW && (CustomerAttributePatterns.hasText(email) || CustomerAttributePatterns.hasText(phone))) {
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
        if (CustomerAttributePatterns.DATE_LIKE_PATTERN.matcher(trimmed).matches()) {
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
        Matcher matcher = CustomerAttributePatterns.EMAIL_PATTERN.matcher(text);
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
        String scrubbed = CustomerAttributePatterns.URL_PATTERN.matcher(text).replaceAll(" ");
        scrubbed = CustomerAttributePatterns.EMAIL_PATTERN.matcher(scrubbed).replaceAll(" ");
        scrubbed = CustomerAttributePatterns.DATE_LIKE_PATTERN.matcher(scrubbed).replaceAll(" ");
        scrubbed = CustomerAttributePatterns.CURRENCY_OR_UNIT_NUMBER_PATTERN.matcher(scrubbed).replaceAll(" ");

        Matcher vnMatcher = CustomerAttributePatterns.VN_PHONE_PATTERN.matcher(scrubbed);
        while (vnMatcher.find()) {
            String candidate = vnMatcher.group(1);
            String normalized = normalizeVnCandidate(candidate);
            if (normalized != null) {
                return normalized;
            }
        }

        Matcher intlMatcher = CustomerAttributePatterns.INTL_E164_PHONE_PATTERN.matcher(scrubbed);
        while (intlMatcher.find()) {
            String candidate = intlMatcher.group(1);
            if (!CustomerAttributePatterns.DATE_LIKE_PATTERN.matcher(candidate).find()) {
                String normalized = normalizePhone(candidate);
                if (normalized != null) {
                    return normalized;
                }
            }
        }

        Matcher labeledMatcher = CustomerAttributePatterns.LABELED_PHONE_PATTERN.matcher(scrubbed);
        while (labeledMatcher.find()) {
            String candidate = labeledMatcher.group(1);
            if (!CustomerAttributePatterns.DATE_LIKE_PATTERN.matcher(candidate).find()) {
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
        for (Pattern pattern : CustomerAttributePatterns.EXPLICIT_NAME_PATTERNS) {
            Matcher matcher = pattern.matcher(text);
            while (matcher.find()) {
                String candidate = CustomerAttributePatterns.cleanNameCandidate(matcher.group(1));
                if (candidate != null) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private String extractCompany(String text) {
        if (text.isEmpty()) {
            return null;
        }
        for (Pattern pattern : CustomerAttributePatterns.COMPANY_PATTERNS) {
            Matcher matcher = pattern.matcher(text);
            while (matcher.find()) {
                String candidate = CustomerAttributePatterns.cleanCompanyCandidate(matcher.group(1));
                if (candidate != null) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private String extractCountry(String text) {
        if (text.isEmpty()) {
            return null;
        }
        Matcher explicit = CustomerAttributePatterns.EXPLICIT_COUNTRY_PATTERN.matcher(text);
        if (explicit.find()) {
            String rawCountry = explicit.group(1).trim().replaceAll("[,;.!?\\s]+$", "");
            for (CustomerAttributePatterns.CountryRule rule : CustomerAttributePatterns.COUNTRY_RULES) {
                if (rule.pattern().matcher(rawCountry).find()) {
                    return rule.canonicalCountry();
                }
            }
            if (rawCountry.length() >= 2 && rawCountry.length() <= 80) {
                return rawCountry;
            }
        }
        for (CustomerAttributePatterns.CountryRule rule : CustomerAttributePatterns.COUNTRY_RULES) {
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
        for (Pattern pattern : CustomerAttributePatterns.INTEREST_PATTERNS) {
            Matcher matcher = pattern.matcher(text);
            if (matcher.find()) {
                String clause = CustomerAttributePatterns.cleanInterestClause(matcher.group(1));
                if (clause != null) {
                    return clause;
                }
            }
        }
        if (CustomerAttributePatterns.PRODUCT_TOPIC_FALLBACK_PATTERN.matcher(text).find()) {
            String scrubbed = CustomerAttributePatterns.TRAILING_CONTACT_CLAUSE_PATTERN.matcher(text).replaceFirst("").trim();
            scrubbed = CustomerAttributePatterns.EMAIL_PATTERN.matcher(scrubbed).replaceAll("").trim();
            scrubbed = scrubbed.replaceAll("\\s{2,}", " ").replaceAll("^[,;.\\s]+|[,;.\\s]+$", "");
            if (scrubbed.length() >= 6) {
                return CustomerAttributePatterns.truncate(scrubbed, 240);
            }
        }
        return null;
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
            if (!key.isEmpty() && !CustomerAttributePatterns.STANDARD_CONTEXT_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
                merged.put(key, entry.getValue());
            }
        }
        return merged;
    }

    private static String firstNonBlank(String primary, String fallback) {
        return CustomerAttributePatterns.hasText(primary) ? primary.trim() : (CustomerAttributePatterns.hasText(fallback) ? fallback.trim() : null);
    }

    private static void putIfPresent(Map<String, String> map, String key, String value) {
        if (CustomerAttributePatterns.hasText(value)) {
            map.put(key, value);
        }
    }

}
