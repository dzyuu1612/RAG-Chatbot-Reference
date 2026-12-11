package com.blueai.customer.service;

import com.blueai.auth.exception.ApiException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class CustomerJsonCodec {

    public static final int MAX_CUSTOM_ATTRIBUTES_BYTES = 16 * 1024;

    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};
    private static final TypeReference<Map<String, Object>> OBJECT_MAP_TYPE = new TypeReference<>() {};
    private static final TypeReference<Map<String, String>> STRING_MAP_TYPE = new TypeReference<>() {};

    private final ObjectMapper objectMapper;

    public CustomerJsonCodec(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String writeTags(List<String> tags) {
        List<String> normalized = normalizeTags(tags);
        if (normalized.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(normalized);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize customer tags.", ex);
        }
    }

    public List<String> readTags(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(json, STRING_LIST_TYPE);
            return normalizeTags(parsed);
        } catch (Exception ex) {
            return List.of();
        }
    }

    public void validateCustomAttributesSize(Map<String, Object> attributes) {
        Map<String, Object> normalized = normalizeObjectMap(attributes);
        if (normalized.isEmpty()) {
            return;
        }
        String serialized = serializeObjectMap(normalized);
        if (serialized.getBytes(StandardCharsets.UTF_8).length > MAX_CUSTOM_ATTRIBUTES_BYTES) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "CUSTOM_ATTRIBUTES_TOO_LARGE",
                    "customAttributes must not exceed 16 KB."
            );
        }
    }

    public String writeObjectMap(Map<String, Object> attributes) {
        Map<String, Object> normalized = normalizeObjectMap(attributes);
        if (normalized.isEmpty()) {
            return null;
        }
        String serialized = serializeObjectMap(normalized);
        if (serialized.getBytes(StandardCharsets.UTF_8).length > MAX_CUSTOM_ATTRIBUTES_BYTES) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "CUSTOM_ATTRIBUTES_TOO_LARGE",
                    "customAttributes must not exceed 16 KB."
            );
        }
        return serialized;
    }

    public String writeObjectMapBounded(Map<String, Object> attributes, String fallbackExistingJson) {
        Map<String, Object> normalized = normalizeObjectMap(attributes);
        if (normalized.isEmpty()) {
            return fallbackExistingJson;
        }
        String serialized = serializeObjectMap(normalized);
        if (serialized.getBytes(StandardCharsets.UTF_8).length > MAX_CUSTOM_ATTRIBUTES_BYTES) {
            return fallbackExistingJson;
        }
        return serialized;
    }

    private String serializeObjectMap(Map<String, Object> normalized) {
        try {
            return objectMapper.writeValueAsString(normalized);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize customer custom attributes.", ex);
        }
    }

    public Map<String, Object> readObjectMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(json, OBJECT_MAP_TYPE);
            return normalizeObjectMap(parsed);
        } catch (Exception ex) {
            return Map.of();
        }
    }

    public String writeStringMap(Map<String, String> fields) {
        if (fields == null || fields.isEmpty()) {
            return null;
        }
        Map<String, String> cleaned = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : fields.entrySet()) {
            if (entry.getKey() != null && !entry.getKey().isBlank()
                    && entry.getValue() != null && !entry.getValue().isBlank()) {
                cleaned.put(entry.getKey().trim(), entry.getValue().trim());
            }
        }
        if (cleaned.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(cleaned);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize extracted customer fields.", ex);
        }
    }

    public Map<String, String> readStringMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, String> parsed = objectMapper.readValue(json, STRING_MAP_TYPE);
            if (parsed == null || parsed.isEmpty()) {
                return Map.of();
            }
            return Map.copyOf(parsed);
        } catch (Exception ex) {
            return Map.of();
        }
    }

    public static List<String> normalizeTags(List<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return List.of();
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String tag : tags) {
            if (tag != null) {
                String trimmed = tag.trim();
                if (!trimmed.isEmpty()) {
                    unique.add(trimmed.length() > 64 ? trimmed.substring(0, 64) : trimmed);
                }
            }
        }
        return List.copyOf(new ArrayList<>(unique));
    }

    public static Map<String, Object> normalizeObjectMap(Map<String, Object> attributes) {
        if (attributes == null || attributes.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> cleaned = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : attributes.entrySet()) {
            if (entry.getKey() != null && !entry.getKey().isBlank() && entry.getValue() != null) {
                cleaned.put(entry.getKey().trim(), entry.getValue());
            }
        }
        return cleaned;
    }
}
