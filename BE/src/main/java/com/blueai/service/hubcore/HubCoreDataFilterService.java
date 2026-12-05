package com.blueai.service.hubcore;

import com.blueai.model.hubcore.BotHubCoreConfig;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Enforces Data Governance on raw HubCore JSON responses before any data reaches Studio previews
 * or embedded AI Agent prompts, recursively enforcing allowlists (including dot-paths) and blocklists.
 */
@Service
public class HubCoreDataFilterService {

    public static final int MIN_MAX_RECORDS = 1;
    public static final int MAX_MAX_RECORDS = 100;
    private static final int MAX_RAW_SCAN_LIMIT = 1_000;
    private static final int MAX_STRING_VALUE_LENGTH = 1_000;

    private static final List<String> STANDARD_ARRAY_KEYS = List.of(
            "items", "data", "records", "packageList", "results", "packages", "content", "list"
    );

    private static final Set<String> KNOWN_SCOPE_KEYS = Set.of(
            "products", "pricing", "inventory", "orders", "policies", "customer_tier", "faq"
    );

    private static final Set<String> BUILTIN_SENSITIVE_KEYS = Set.of(
            "password",
            "passwd",
            "pwd",
            "secret",
            "secretkey",
            "secret_key",
            "clientsecret",
            "client_secret",
            "apikey",
            "api_key",
            "x-api-key",
            "privatekey",
            "private_key",
            "token",
            "accesstoken",
            "access_token",
            "refreshtoken",
            "refresh_token",
            "authorization",
            "tokencipher",
            "token_cipher",
            "encryptedapikey",
            "encrypted_api_key",
            "credential",
            "credentials"
    );

    public record FilterResult(
            int totalRawRecords,
            int returnedRecords,
            List<String> strippedFields,
            List<Map<String, Object>> filteredRecords
    ) {
    }

    public int clampMaxRecords(Integer maxRecords) {
        if (maxRecords == null || maxRecords <= 0) {
            return BotHubCoreConfig.DEFAULT_MAX_RECORDS;
        }
        return Math.max(MIN_MAX_RECORDS, Math.min(MAX_MAX_RECORDS, maxRecords));
    }

    public List<String> normalizeTokenList(List<String> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String raw : values) {
            if (raw == null) {
                continue;
            }
            for (String part : raw.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty() && trimmed.length() <= 120) {
                    normalized.add(trimmed);
                }
            }
        }
        return List.copyOf(normalized);
    }

    public FilterResult filter(
            JsonNode root,
            List<String> allowedScopes,
            List<String> allowedFields,
            List<String> blockedFields,
            Integer maxRecords
    ) {
        return filter(root, allowedScopes, allowedFields, blockedFields, maxRecords, null);
    }

    public FilterResult filter(
            JsonNode root,
            List<String> allowedScopes,
            List<String> allowedFields,
            List<String> blockedFields,
            Integer maxRecords,
            String userQuery
    ) {
        if (root == null || root.isNull() || root.isMissingNode()) {
            return new FilterResult(0, 0, List.of(), List.of());
        }

        int effectiveMaxRecords = clampMaxRecords(maxRecords);
        Set<String> scopeSet = toLowerSet(normalizeTokenList(allowedScopes));
        Set<String> normalizedAllow = toLowerSet(normalizeTokenList(allowedFields));
        Set<String> plainAllowSet = new LinkedHashSet<>();
        Set<String> dotAllowSet = new LinkedHashSet<>();
        for (String token : normalizedAllow) {
            if (token.contains(".")) {
                dotAllowSet.add(token);
            } else {
                plainAllowSet.add(token);
            }
        }

        Set<String> blockFieldSet = new LinkedHashSet<>(BUILTIN_SENSITIVE_KEYS);
        blockFieldSet.addAll(toLowerSet(normalizeTokenList(blockedFields)));

        List<JsonNode> rawRecords = extractCandidateRecords(root, scopeSet);
        int totalRawRecords = rawRecords.size();
        int scanLimit = Math.min(rawRecords.size(), MAX_RAW_SCAN_LIMIT);
        List<JsonNode> orderedCandidates = rankCandidateRecords(rawRecords, scanLimit, userQuery, blockFieldSet);

        LinkedHashSet<String> strippedFields = new LinkedHashSet<>();
        List<Map<String, Object>> filtered = new ArrayList<>();

        for (JsonNode recordNode : orderedCandidates) {
            if (recordNode == null || !recordNode.isObject()) {
                continue;
            }
            Map<String, Object> sanitized = sanitizeRecordObject(
                    recordNode,
                    "",
                    plainAllowSet,
                    dotAllowSet,
                    blockFieldSet,
                    strippedFields,
                    0
            );
            if (!sanitized.isEmpty() && filtered.size() < effectiveMaxRecords) {
                filtered.add(sanitized);
            }
        }

        return new FilterResult(
                totalRawRecords,
                filtered.size(),
                List.copyOf(strippedFields),
                List.copyOf(filtered)
        );
    }

    private List<JsonNode> extractCandidateRecords(JsonNode node, Set<String> allowedScopesLower) {
        List<JsonNode> collected = new ArrayList<>();
        if (node == null || node.isNull() || node.isMissingNode()) {
            return collected;
        }
        if (node.isArray()) {
            appendArrayObjects(node, allowedScopesLower, collected);
            return collected;
        }
        if (!node.isObject()) {
            return collected;
        }

        // 1. Standard array wrapper keys (items, data, records, packageList, results)
        for (String key : STANDARD_ARRAY_KEYS) {
            JsonNode candidate = node.get(key);
            if (candidate != null && candidate.isArray()) {
                appendArrayObjects(candidate, allowedScopesLower, collected);
                return collected;
            }
        }

        // 1b. Nested object inside "data" (e.g. {"data": {"items": [...]}} or {"data": {"products": [...]}})
        JsonNode dataNode = node.get("data");
        if (dataNode != null && dataNode.isObject()) {
            List<JsonNode> nested = extractCandidateRecords(dataNode, allowedScopesLower);
            if (!nested.isEmpty() || hasScopeContainerKeys(dataNode, allowedScopesLower)) {
                return nested;
            }
        }

        // 2. Scoped top-level object keys (e.g. {"products": [...], "orders": [...]})
        if (hasScopeContainerKeys(node, allowedScopesLower)) {
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                if (collected.size() >= MAX_RAW_SCAN_LIMIT) {
                    break;
                }
                String keyLower = entry.getKey().toLowerCase(Locale.ROOT);
                if (!allowedScopesLower.isEmpty() && !allowedScopesLower.contains(keyLower)) {
                    continue;
                }
                JsonNode val = entry.getValue();
                if (val != null && val.isArray()) {
                    for (JsonNode item : val) {
                        if (collected.size() >= MAX_RAW_SCAN_LIMIT) {
                            break;
                        }
                        if (item != null && item.isObject()) {
                            collected.add(item);
                        }
                    }
                } else if (val != null && val.isObject()) {
                    collected.add(val);
                }
            }
            return collected;
        }

        // 3. Fallback: single flat object record
        if (matchesRecordScope(node, allowedScopesLower)) {
            collected.add(node);
        }
        return collected;
    }

    private boolean hasScopeContainerKeys(JsonNode objectNode, Set<String> allowedScopesLower) {
        boolean sawKnownOrRequestedScopeKey = false;
        for (Map.Entry<String, JsonNode> entry : objectNode.properties()) {
            String keyLower = entry.getKey().toLowerCase(Locale.ROOT);
            JsonNode value = entry.getValue();
            if (value != null && (value.isArray() || value.isObject())) {
                if (KNOWN_SCOPE_KEYS.contains(keyLower) || allowedScopesLower.contains(keyLower)) {
                    sawKnownOrRequestedScopeKey = true;
                    break;
                }
            }
        }
        return sawKnownOrRequestedScopeKey;
    }

    private void appendArrayObjects(JsonNode arrayNode, Set<String> allowedScopesLower, List<JsonNode> target) {
        for (JsonNode item : arrayNode) {
            if (target.size() >= MAX_RAW_SCAN_LIMIT) {
                break;
            }
            if (item != null && item.isObject() && matchesRecordScope(item, allowedScopesLower)) {
                target.add(item);
            }
        }
    }

    private boolean matchesRecordScope(JsonNode record, Set<String> allowedScopesLower) {
        if (allowedScopesLower.isEmpty()) {
            return true;
        }
        for (String scopeField : List.of("scope", "hubCoreScope", "dataScope")) {
            JsonNode scopeNode = record.get(scopeField);
            if (scopeNode != null && scopeNode.isTextual() && !scopeNode.asText().isBlank()) {
                return allowedScopesLower.contains(scopeNode.asText().trim().toLowerCase(Locale.ROOT));
            }
        }
        return true;
    }

    private Map<String, Object> sanitizeRecordObject(
            JsonNode objectNode,
            String currentPath,
            Set<String> plainAllowSet,
            Set<String> dotAllowSet,
            Set<String> blockFieldSet,
            Set<String> strippedFields,
            int depth
    ) {
        if (objectNode == null || !objectNode.isObject() || depth > 5) {
            return Map.of();
        }
        boolean hasAllowlist = !plainAllowSet.isEmpty() || !dotAllowSet.isEmpty();
        Map<String, Object> result = new LinkedHashMap<>();

        for (Map.Entry<String, JsonNode> entry : objectNode.properties()) {
            String fieldName = entry.getKey();
            String fieldLower = fieldName.toLowerCase(Locale.ROOT);
            String fullPath = currentPath.isEmpty() ? fieldLower : currentPath + "." + fieldLower;
            String canonicalKey = fieldLower.replace("-", "").replace("_", "");

            // Blocked fields (plain or dot-path) and built-in sensitive keys ALWAYS win at every depth
            if (blockFieldSet.contains(fieldLower)
                    || blockFieldSet.contains(fullPath)
                    || BUILTIN_SENSITIVE_KEYS.contains(canonicalKey)) {
                strippedFields.add(fieldName);
                continue;
            }

            JsonNode rawValue = entry.getValue();
            if (rawValue != null && rawValue.isObject()) {
                if (hasAllowlist && !hasDotDescendant(dotAllowSet, fullPath)) {
                    // Never pass whole nested sub-objects through when nested keys are unlisted
                    collectRedactedKeys(rawValue, strippedFields, depth + 1);
                    strippedFields.add(fieldName);
                    continue;
                }
                Map<String, Object> nestedMap = sanitizeRecordObject(
                        rawValue,
                        fullPath,
                        plainAllowSet,
                        dotAllowSet,
                        blockFieldSet,
                        strippedFields,
                        depth + 1
                );
                if (!nestedMap.isEmpty()) {
                    result.put(fieldName, nestedMap);
                }
                continue;
            }

            if (rawValue != null && rawValue.isArray()) {
                boolean hasObjectElements = arrayContainsObject(rawValue);
                if (hasObjectElements) {
                    if (hasAllowlist && !hasDotDescendant(dotAllowSet, fullPath)) {
                        collectRedactedKeys(rawValue, strippedFields, depth + 1);
                        strippedFields.add(fieldName);
                        continue;
                    }
                    List<Object> sanitizedArray = sanitizeArray(
                            rawValue,
                            fullPath,
                            plainAllowSet,
                            dotAllowSet,
                            blockFieldSet,
                            strippedFields,
                            depth + 1
                    );
                    if (!sanitizedArray.isEmpty()) {
                        result.put(fieldName, sanitizedArray);
                    }
                    continue;
                }
            }

            // Scalar or scalar-array value
            if (hasAllowlist) {
                boolean allowed = currentPath.isEmpty()
                        ? plainAllowSet.contains(fieldLower)
                        : dotAllowSet.contains(fullPath);
                if (!allowed) {
                    strippedFields.add(fieldName);
                    continue;
                }
            }

            Object sanitizedValue = sanitizeScalarOrScalarArray(
                    rawValue,
                    fullPath,
                    plainAllowSet,
                    dotAllowSet,
                    blockFieldSet,
                    strippedFields,
                    depth
            );
            if (sanitizedValue != null || (rawValue != null && rawValue.isNull())) {
                result.put(fieldName, sanitizedValue);
            }
        }
        return result;
    }

    private List<Object> sanitizeArray(
            JsonNode arrayNode,
            String currentPath,
            Set<String> plainAllowSet,
            Set<String> dotAllowSet,
            Set<String> blockFieldSet,
            Set<String> strippedFields,
            int depth
    ) {
        if (depth > 5) {
            return List.of();
        }
        List<Object> list = new ArrayList<>();
        int count = 0;
        for (JsonNode element : arrayNode) {
            if (count++ >= 50) {
                break;
            }
            if (element == null || element.isNull() || element.isMissingNode()) {
                continue;
            }
            if (element.isObject()) {
                Map<String, Object> nestedObj = sanitizeRecordObject(
                        element,
                        currentPath,
                        plainAllowSet,
                        dotAllowSet,
                        blockFieldSet,
                        strippedFields,
                        depth
                );
                if (!nestedObj.isEmpty()) {
                    list.add(nestedObj);
                }
            } else if (element.isArray()) {
                List<Object> nestedArr = sanitizeArray(
                        element,
                        currentPath,
                        plainAllowSet,
                        dotAllowSet,
                        blockFieldSet,
                        strippedFields,
                        depth + 1
                );
                if (!nestedArr.isEmpty()) {
                    list.add(nestedArr);
                }
            } else {
                Object scalar = sanitizeScalarOrScalarArray(
                        element,
                        currentPath,
                        plainAllowSet,
                        dotAllowSet,
                        blockFieldSet,
                        strippedFields,
                        depth
                );
                if (scalar != null) {
                    list.add(scalar);
                }
            }
        }
        return list;
    }

    private Object sanitizeScalarOrScalarArray(
            JsonNode value,
            String currentPath,
            Set<String> plainAllowSet,
            Set<String> dotAllowSet,
            Set<String> blockFieldSet,
            Set<String> strippedFields,
            int depth
    ) {
        if (value == null || value.isNull() || value.isMissingNode() || depth > 5) {
            return null;
        }
        if (value.isTextual()) {
            String text = value.asText();
            return text.length() <= MAX_STRING_VALUE_LENGTH
                    ? text
                    : text.substring(0, MAX_STRING_VALUE_LENGTH) + "...";
        }
        if (value.isIntegralNumber()) {
            if (value.canConvertToInt()) {
                return value.intValue();
            }
            return value.longValue();
        }
        if (value.isFloatingPointNumber() || value.isBigDecimal()) {
            return value.decimalValue();
        }
        if (value.isBoolean()) {
            return value.booleanValue();
        }
        if (value.isArray()) {
            return sanitizeArray(
                    value,
                    currentPath,
                    plainAllowSet,
                    dotAllowSet,
                    blockFieldSet,
                    strippedFields,
                    depth + 1
            );
        }
        return value.asText();
    }

    private static boolean hasDotDescendant(Set<String> dotAllowSet, String fullPath) {
        String prefix = fullPath + ".";
        for (String candidate : dotAllowSet) {
            if (candidate.startsWith(prefix) && candidate.length() > prefix.length()) {
                return true;
            }
        }
        return false;
    }

    private static boolean arrayContainsObject(JsonNode arrayNode) {
        for (JsonNode item : arrayNode) {
            if (item != null && item.isObject()) {
                return true;
            }
        }
        return false;
    }

    private static void collectRedactedKeys(JsonNode node, Set<String> strippedFields, int depth) {
        if (node == null || depth > 5) {
            return;
        }
        if (node.isObject()) {
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                strippedFields.add(entry.getKey());
                collectRedactedKeys(entry.getValue(), strippedFields, depth + 1);
            }
        } else if (node.isArray()) {
            int count = 0;
            for (JsonNode element : node) {
                if (count++ >= 20) {
                    break;
                }
                collectRedactedKeys(element, strippedFields, depth + 1);
            }
        }
    }

    private static Set<String> toLowerSet(List<String> items) {
        if (items == null || items.isEmpty()) {
            return Set.of();
        }
        return items.stream()
                .filter(Objects::nonNull)
                .map(item -> item.trim().toLowerCase(Locale.ROOT))
                .filter(item -> !item.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    // --- Query-Relevance Ranking & Bilingual Destination Alias Expansion ---

    private record DestinationAliasGroup(
            Pattern queryPattern,
            Set<String> isoCodes,
            Set<String> nameTokens
    ) {
    }

    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern TOKEN_SPLIT = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern SKU_SEGMENT_SPLIT = Pattern.compile("[-_./:\\s,;|]+");

    private static final Set<String> QUERY_STOPWORDS = Set.copyOf(List.of(
            "cho", "minh", "toi", "em", "anh", "chi", "ban", "shop", "ben", "hoi", "can", "muon",
            "tu", "van", "goi", "cuoc", "esim", "sim", "data", "du", "lich", "di", "sang",
            "den", "tai", "nuoc", "quoc", "gia", "bao", "nhieu", "tien", "ngay", "thang", "tuan",
            "khong", "gioi", "co", "la", "va", "voi", "cua", "nhe", "a", "ạ",
            "the", "for", "with", "what", "how", "much", "price", "plan", "plans", "package",
            "packages", "days", "day", "need", "want", "please", "about", "from", "my", "is", "are", "in", "to"
    ));

    private static final Set<String> LOCATION_CODE_FIELD_KEYS = Set.of(
            "locationcode", "locationcodes", "countrycode", "countrycodes",
            "country", "countries", "regioncode", "iso", "iso2", "iso3"
    );

    private static final Set<String> IDENTIFIER_FIELD_KEYS = Set.of(
            "sku", "packagecode", "packageid", "slug", "code", "id", "orderid"
    );

    private static final Set<String> PRIMARY_NAME_FIELD_KEYS = Set.of(
            "name", "planname", "packagename", "title", "location", "locations", "locationname",
            "countryname", "region", "destination", "question"
    );

    private static final List<DestinationAliasGroup> DESTINATION_ALIASES = List.of(
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:nhật(?:\\s+bản)?|nhat\\s+ban|(?:di|sang|toi|den|esim|sim|goi)\\s+nhat|japan|japanese|tokyo|osaka|kyoto|hokkaido|jp|jpn)\\b"),
                    Set.of("jp", "jpn"),
                    Set.of("japan", "japanese", "nhat", "tokyo", "osaka")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:hàn(?:\\s+quốc)?|han\\s+quoc|(?:di|sang|toi|den|esim|sim|goi)\\s+han|south\\s+korea|korea|korean|seoul|busan|jeju|kr|kor)\\b"),
                    Set.of("kr", "kor"),
                    Set.of("korea", "korean", "han quoc", "seoul", "busan")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:thái(?:\\s+lan)?|thai\\s+lan|(?:di|sang|toi|den|esim|sim|goi)\\s+thai|thailand|bangkok|phuket|pattaya|th|tha)\\b"),
                    Set.of("th", "tha"),
                    Set.of("thailand", "thai lan", "bangkok", "phuket")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:mỹ|hoa\\s+kỳ|hoa\\s+ky|(?:di|sang|toi|den|nuoc|esim|sim|goi)\\s+my|usa|u\\.s\\.a|united\\s+states|america|us)\\b"),
                    Set.of("us", "usa"),
                    Set.of("united states", "usa", "america", "hoa ky")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:trung\\s+quốc|trung\\s+quoc|(?:di|sang|toi|den|esim|sim|goi)\\s+trung|china|chinese|beijing|shanghai|shenzhen|guangzhou|cn|chn)\\b"),
                    Set.of("cn", "chn"),
                    Set.of("china", "mainland china", "trung quoc", "beijing", "shanghai")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:đài(?:\\s+loan)?|dai\\s+loan|(?:di|sang|toi|den|esim|sim|goi)\\s+dai|taiwan|taipei|kaohsiung|tw|twn)\\b"),
                    Set.of("tw", "twn"),
                    Set.of("taiwan", "dai loan", "taipei")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:hồng\\s+kông|hong\\s*kong|hk|hkg)\\b"),
                    Set.of("hk", "hkg"),
                    Set.of("hong kong", "hongkong")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:ma\\s+cao|macau|macao|mo|mac)\\b"),
                    Set.of("mo", "mac"),
                    Set.of("macau", "macao")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:singapore|sing|sg|sgp)\\b"),
                    Set.of("sg", "sgp"),
                    Set.of("singapore")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:úc|nuoc\\s+uc|(?:di|sang|toi|den|esim|sim|goi)\\s+uc|australia|australian|sydney|melbourne|au|aus)\\b"),
                    Set.of("au", "aus"),
                    Set.of("australia", "sydney", "melbourne")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:châu\\s+âu|chau\\s+au|europe|european|schengen|eu|eur)\\b"),
                    Set.of("eu", "eur"),
                    Set.of("europe", "european", "schengen", "chau au")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:anh\\s+quốc|anh\\s+quoc|vương\\s+quốc\\s+anh|(?:di|sang|toi|den|nuoc|esim|sim|goi)\\s+anh|united\\s+kingdom|great\\s+britain|england|london|uk|gb|gbr)\\b"),
                    Set.of("gb", "uk", "gbr"),
                    Set.of("united kingdom", "great britain", "england", "london", "anh quoc")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:pháp|nuoc\\s+phap|(?:di|sang|toi|den|esim|sim|goi)\\s+phap|france|french|paris|fr|fra)\\b"),
                    Set.of("fr", "fra"),
                    Set.of("france", "paris")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:đức|nuoc\\s+duc|(?:di|sang|toi|den|esim|sim|goi)\\s+duc|germany|german|berlin|munich|de|deu)\\b"),
                    Set.of("de", "deu"),
                    Set.of("germany", "berlin", "munich")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:malaysia|mã\\s+lai|ma\\s+lai|kuala\\s+lumpur|mys)\\b|(?-i)\\bMY\\b"),
                    Set.of("my", "mys"),
                    Set.of("malaysia", "ma lai", "kuala lumpur")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:indonesia|indo|bali|jakarta|idn)\\b|(?-i)\\bID\\b"),
                    Set.of("id", "idn"),
                    Set.of("indonesia", "bali", "jakarta")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:việt\\s+nam|viet\\s+nam|vietnam|vn|vnm)\\b"),
                    Set.of("vn", "vnm"),
                    Set.of("vietnam", "viet nam")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:philippines|philippine|manila|ph|phl)\\b"),
                    Set.of("ph", "phl"),
                    Set.of("philippines", "manila")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:campuchia|cambodia|phnom\\s+penh|kh|khm)\\b"),
                    Set.of("kh", "khm"),
                    Set.of("cambodia", "campuchia")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:lào|laos|vientiane|lao)\\b"),
                    Set.of("la", "lao"),
                    Set.of("laos")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:ấn\\s+độ|an\\s+do|india|indian|ind)\\b"),
                    Set.of("in", "ind"),
                    Set.of("india")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:canada|canadian|toronto|vancouver|ca|can)\\b"),
                    Set.of("ca", "can"),
                    Set.of("canada", "toronto", "vancouver")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:new\\s+zealand|auckland|nz|nzl)\\b"),
                    Set.of("nz", "nzl"),
                    Set.of("new zealand", "auckland")
            ),
            new DestinationAliasGroup(
                    Pattern.compile("(?iu)\\b(?:châu\\s+á|chau\\s+a|asia|asian|asean|đông\\s+nam\\s+á|dong\\s+nam\\s+a)\\b"),
                    Set.of("asia", "apac", "asean"),
                    Set.of("asia", "asian", "asean", "southeast asia", "chau a")
            )
    );

    private record ScoredRecord(JsonNode node, int score, int originalIndex) {
    }

    private List<JsonNode> rankCandidateRecords(
            List<JsonNode> rawRecords,
            int scanLimit,
            String userQuery,
            Set<String> blockFieldSet
    ) {
        List<JsonNode> slice = rawRecords.subList(0, scanLimit);
        if (slice.size() <= 1 || userQuery == null || userQuery.isBlank()) {
            return slice;
        }
        String trimmedQuery = userQuery.trim();
        String foldedQuery = foldVietnameseAscii(trimmedQuery);
        String combinedSearchInput = trimmedQuery + " | " + foldedQuery;

        List<DestinationAliasGroup> activeDestinations = new ArrayList<>();
        for (DestinationAliasGroup group : DESTINATION_ALIASES) {
            if (group.queryPattern().matcher(combinedSearchInput).find()) {
                activeDestinations.add(group);
            }
        }

        Set<String> queryTokens = extractSignificantQueryTokens(trimmedQuery, foldedQuery);
        if (activeDestinations.isEmpty() && queryTokens.isEmpty()) {
            return slice;
        }

        List<ScoredRecord> scored = new ArrayList<>(slice.size());
        boolean anyPositive = false;
        for (int i = 0; i < slice.size(); i++) {
            JsonNode candidate = slice.get(i);
            int score = (candidate != null && candidate.isObject())
                    ? scoreRecord(candidate, activeDestinations, queryTokens, blockFieldSet)
                    : 0;
            if (score > 0) {
                anyPositive = true;
            }
            scored.add(new ScoredRecord(candidate, score, i));
        }

        if (!anyPositive) {
            return slice;
        }

        scored.sort(Comparator.comparingInt(ScoredRecord::score).reversed()
                .thenComparingInt(ScoredRecord::originalIndex));
        List<JsonNode> ordered = new ArrayList<>(scored.size());
        for (ScoredRecord item : scored) {
            ordered.add(item.node());
        }
        return ordered;
    }

    private int scoreRecord(
            JsonNode record,
            List<DestinationAliasGroup> activeDestinations,
            Set<String> queryTokens,
            Set<String> blockFieldSet
    ) {
        Set<String> codeTokens = new LinkedHashSet<>();
        Set<String> identifierSegments = new LinkedHashSet<>();
        List<String> primaryTextsFolded = new ArrayList<>();
        List<String> otherTextsFolded = new ArrayList<>();

        collectSearchableFields(
                record,
                "",
                blockFieldSet,
                codeTokens,
                identifierSegments,
                primaryTextsFolded,
                otherTextsFolded,
                0
        );

        int score = 0;
        for (DestinationAliasGroup dest : activeDestinations) {
            boolean matchedIso = false;
            for (String iso : dest.isoCodes()) {
                if (codeTokens.contains(iso)) {
                    score += 60;
                    matchedIso = true;
                    break;
                }
            }
            if (!matchedIso) {
                for (String iso : dest.isoCodes()) {
                    if (identifierSegments.contains(iso)) {
                        score += 40;
                        break;
                    }
                }
            }
            for (String nameToken : dest.nameTokens()) {
                if (containsPhraseOrWord(primaryTextsFolded, nameToken)
                        || containsPhraseOrWord(codeTokens, nameToken)) {
                    score += 45;
                    break;
                }
                if (containsPhraseOrWord(otherTextsFolded, nameToken)) {
                    score += 20;
                    break;
                }
            }
        }

        for (String token : queryTokens) {
            if (identifierSegments.contains(token) || codeTokens.contains(token)) {
                score += 12;
            } else if (containsPhraseOrWord(primaryTextsFolded, token)) {
                score += 10;
            } else if (containsPhraseOrWord(otherTextsFolded, token)) {
                score += 4;
            }
        }
        return score;
    }

    private void collectSearchableFields(
            JsonNode node,
            String currentPath,
            Set<String> blockFieldSet,
            Set<String> codeTokens,
            Set<String> identifierSegments,
            List<String> primaryTextsFolded,
            List<String> otherTextsFolded,
            int depth
    ) {
        if (node == null || node.isNull() || depth > 3 || !node.isObject()) {
            return;
        }
        for (Map.Entry<String, JsonNode> entry : node.properties()) {
            String fieldLower = entry.getKey().toLowerCase(Locale.ROOT);
            String fullPath = currentPath.isEmpty() ? fieldLower : currentPath + "." + fieldLower;
            String canonicalKey = fieldLower.replace("-", "").replace("_", "");
            if (blockFieldSet.contains(fieldLower)
                    || blockFieldSet.contains(fullPath)
                    || BUILTIN_SENSITIVE_KEYS.contains(canonicalKey)) {
                continue;
            }
            JsonNode val = entry.getValue();
            if (val == null || val.isNull()) {
                continue;
            }
            if (val.isTextual() || val.isIntegralNumber()) {
                indexScalarField(canonicalKey, val.asText(), codeTokens, identifierSegments, primaryTextsFolded, otherTextsFolded);
            } else if (val.isArray()) {
                int count = 0;
                for (JsonNode elem : val) {
                    if (count++ >= 30 || elem == null || elem.isNull()) {
                        break;
                    }
                    if (elem.isTextual() || elem.isIntegralNumber()) {
                        indexScalarField(canonicalKey, elem.asText(), codeTokens, identifierSegments, primaryTextsFolded, otherTextsFolded);
                    } else if (elem.isObject()) {
                        collectSearchableFields(elem, fullPath, blockFieldSet, codeTokens, identifierSegments, primaryTextsFolded, otherTextsFolded, depth + 1);
                    }
                }
            } else if (val.isObject()) {
                collectSearchableFields(val, fullPath, blockFieldSet, codeTokens, identifierSegments, primaryTextsFolded, otherTextsFolded, depth + 1);
            }
        }
    }

    private static void indexScalarField(
            String canonicalKey,
            String rawValue,
            Set<String> codeTokens,
            Set<String> identifierSegments,
            List<String> primaryTextsFolded,
            List<String> otherTextsFolded
    ) {
        if (rawValue == null || rawValue.isBlank()) {
            return;
        }
        String folded = foldVietnameseAscii(rawValue);
        if (LOCATION_CODE_FIELD_KEYS.contains(canonicalKey)) {
            primaryTextsFolded.add(folded);
            for (String seg : SKU_SEGMENT_SPLIT.split(folded)) {
                if (!seg.isEmpty()) {
                    codeTokens.add(seg);
                }
            }
        } else if (IDENTIFIER_FIELD_KEYS.contains(canonicalKey)) {
            primaryTextsFolded.add(folded);
            for (String seg : SKU_SEGMENT_SPLIT.split(folded)) {
                if (!seg.isEmpty()) {
                    identifierSegments.add(seg);
                }
            }
        } else if (PRIMARY_NAME_FIELD_KEYS.contains(canonicalKey)) {
            primaryTextsFolded.add(folded);
        } else {
            otherTextsFolded.add(folded);
        }
    }

    private static Set<String> extractSignificantQueryTokens(String rawQuery, String foldedQuery) {
        Set<String> tokens = new LinkedHashSet<>();
        for (String source : List.of(foldedQuery, rawQuery.toLowerCase(Locale.ROOT))) {
            for (String part : TOKEN_SPLIT.split(source)) {
                String trimmed = part.trim();
                if (trimmed.isEmpty() || QUERY_STOPWORDS.contains(trimmed)) {
                    continue;
                }
                boolean isNumeric = trimmed.chars().allMatch(Character::isDigit);
                if (trimmed.length() >= 2 || isNumeric) {
                    tokens.add(trimmed);
                    if (isNumeric) {
                        tokens.add(trimmed + "d");
                        tokens.add(trimmed + "gb");
                    }
                }
            }
        }
        return tokens;
    }

    private static boolean containsPhraseOrWord(Iterable<String> haystacks, String needle) {
        if (needle == null || needle.isEmpty()) {
            return false;
        }
        for (String hay : haystacks) {
            if (hay == null || hay.isEmpty()) {
                continue;
            }
            if (hay.equals(needle)) {
                return true;
            }
            int idx = hay.indexOf(needle);
            while (idx >= 0) {
                boolean leftBoundary = idx == 0 || !Character.isLetterOrDigit(hay.charAt(idx - 1));
                int end = idx + needle.length();
                boolean rightBoundary = end == hay.length() || !Character.isLetterOrDigit(hay.charAt(end));
                if (leftBoundary && rightBoundary) {
                    return true;
                }
                idx = hay.indexOf(needle, idx + 1);
            }
        }
        return false;
    }

    static String foldVietnameseAscii(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        String decomposed = Normalizer.normalize(input, Normalizer.Form.NFD);
        String stripped = COMBINING_MARKS.matcher(decomposed).replaceAll("");
        return stripped
                .replace('đ', 'd')
                .replace('Đ', 'D')
                .toLowerCase(Locale.ROOT)
                .trim();
    }
}
