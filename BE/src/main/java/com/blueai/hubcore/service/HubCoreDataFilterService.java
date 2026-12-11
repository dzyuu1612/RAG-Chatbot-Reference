package com.blueai.hubcore.service;

import com.blueai.hubcore.model.BotHubCoreConfig;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Enforces Data Governance on raw HubCore JSON responses before any data reaches Studio previews
 * or embedded AI Agent prompts.
 */
@Service
public class HubCoreDataFilterService {

    public static final int MIN_MAX_RECORDS = 1;
    public static final int MAX_MAX_RECORDS = 100;
    private static final int MAX_RAW_SCAN_LIMIT = 1_000;
    private static final int MAX_STRING_VALUE_LENGTH = 1_000;

    private static final List<String> STANDARD_ARRAY_KEYS = List.of(
            "items", "data", "records", "packageList", "results"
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
        if (root == null || root.isNull() || root.isMissingNode()) {
            return new FilterResult(0, 0, List.of(), List.of());
        }

        int effectiveMaxRecords = clampMaxRecords(maxRecords);
        Set<String> scopeSet = toLowerSet(normalizeTokenList(allowedScopes));
        Set<String> allowFieldSet = toLowerSet(normalizeTokenList(allowedFields));
        Set<String> blockFieldSet = new LinkedHashSet<>(BUILTIN_SENSITIVE_KEYS);
        blockFieldSet.addAll(toLowerSet(normalizeTokenList(blockedFields)));

        List<JsonNode> rawRecords = extractCandidateRecords(root, scopeSet);
        int totalRawRecords = rawRecords.size();

        LinkedHashSet<String> strippedFields = new LinkedHashSet<>();
        List<Map<String, Object>> filtered = new ArrayList<>();

        int scanLimit = Math.min(rawRecords.size(), MAX_RAW_SCAN_LIMIT);
        for (int i = 0; i < scanLimit; i++) {
            JsonNode recordNode = rawRecords.get(i);
            if (recordNode == null || !recordNode.isObject()) {
                continue;
            }
            Map<String, Object> sanitized = sanitizeRecordObject(
                    recordNode,
                    allowFieldSet,
                    blockFieldSet,
                    strippedFields,
                    true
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
            Set<String> allowFieldSet,
            Set<String> blockFieldSet,
            Set<String> strippedFields,
            boolean topLevel
    ) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : objectNode.properties()) {
            String fieldName = entry.getKey();
            String fieldLower = fieldName.toLowerCase(Locale.ROOT);
            String canonicalKey = fieldLower.replace("-", "").replace("_", "");

            // Blocked fields and built-in sensitive keys ALWAYS take precedence
            if (blockFieldSet.contains(fieldLower) || BUILTIN_SENSITIVE_KEYS.contains(canonicalKey)) {
                strippedFields.add(fieldName);
                continue;
            }
            if (topLevel && !allowFieldSet.isEmpty() && !allowFieldSet.contains(fieldLower)) {
                strippedFields.add(fieldName);
                continue;
            }

            Object sanitizedValue = sanitizeJsonValue(entry.getValue(), blockFieldSet, strippedFields, 0);
            if (sanitizedValue != null || (entry.getValue() != null && entry.getValue().isNull())) {
                result.put(fieldName, sanitizedValue);
            }
        }
        return result;
    }

    private Object sanitizeJsonValue(
            JsonNode value,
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
            List<Object> list = new ArrayList<>();
            int count = 0;
            for (JsonNode element : value) {
                if (count++ >= 50) {
                    break;
                }
                Object item = sanitizeJsonValue(element, blockFieldSet, strippedFields, depth + 1);
                if (item != null) {
                    list.add(item);
                }
            }
            return list;
        }
        if (value.isObject()) {
            return sanitizeRecordObject(value, Set.of(), blockFieldSet, strippedFields, false);
        }
        return value.asText();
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
}
