package com.blueai.ai.task.service;

import com.blueai.ai.task.dto.AiTaskRequestValidator;
import com.blueai.ai.task.dto.ExternalChatContext;
import com.blueai.ai.task.exception.AiTaskException;
import com.blueai.ai.task.security.CredentialHasher;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Parses, validates, canonicalizes, and digests AI task request/response payloads.
 */
final class AiTaskPayloadParser {

    private final ObjectMapper mapper;

    AiTaskPayloadParser(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    Parsed parse(JsonNode body) {
        String cap = AiTaskRequestValidator.requiredText(body, "capability", 20);
        if (!Set.of("CLASSIFY", "EXTRACT", "RAG_ANSWER").contains(cap)) {
            throw AiTaskRequestValidator.bad("INVALID_CAPABILITY", "Unsupported capability.");
        }
        JsonNode input = body.path("input");
        AiTaskRequestValidator.requireKeys(input, Set.of("text"));
        String text = AiTaskRequestValidator.requiredText(input, "text", 8000);
        List<Map<String, String>> history = parseHistory(body.path("history"));
        validateMetadata(body.path("metadata"));

        List<String> labels = List.of();
        List<Field> fields = List.of();
        Set<String> docs = Set.of();
        JsonNode config = body.path("configuration");
        if (config.isMissingNode() || config.isNull()) {
            throw AiTaskRequestValidator.bad(
                    "INVALID_CONFIGURATION",
                    cap.equals("RAG_ANSWER")
                            ? "RAG_ANSWER requires documentIds."
                            : cap.equals("CLASSIFY")
                                    ? "CLASSIFY requires allowedLabels."
                                    : "EXTRACT requires fields.");
        }
        if (cap.equals("CLASSIFY")) {
            labels = parseLabels(config);
        } else if (cap.equals("EXTRACT")) {
            fields = parseFields(config);
        } else {
            AiTaskRequestValidator.requireKeys(config, Set.of("documentIds"));
            docs = AiTaskRequestValidator.stringSet(config.path("documentIds"), null, 100);
        }
        return new Parsed(
                cap,
                text,
                history,
                labels,
                fields,
                docs,
                ExternalChatContext.parse(body.path("externalContext")));
    }

    private List<Map<String, String>> parseHistory(JsonNode h) {
        List<Map<String, String>> history = new ArrayList<>();
        if (h.isMissingNode() || h.isNull()) {
            return history;
        }
        if (!h.isArray() || h.size() > 8) {
            throw AiTaskRequestValidator.bad(
                    "INVALID_HISTORY", "History is limited to 8 messages.");
        }
        int total = 0;
        for (JsonNode m : h) {
            AiTaskRequestValidator.requireKeys(m, Set.of("role", "content"));
            String role = AiTaskRequestValidator.requiredText(m, "role", 10);
            String content = AiTaskRequestValidator.requiredText(m, "content", 1000);
            if (!Set.of("user", "assistant").contains(role)) {
                throw AiTaskRequestValidator.bad(
                        "INVALID_HISTORY", "History roles are user or assistant.");
            }
            total += content.length();
            if (total > 4000) {
                throw AiTaskRequestValidator.bad(
                        "INVALID_HISTORY", "History content is limited to 4000 characters.");
            }
            history.add(Map.of("role", role, "content", content));
        }
        return history;
    }

    private void validateMetadata(JsonNode meta) {
        if (meta.isMissingNode() || meta.isNull()) {
            return;
        }
        AiTaskRequestValidator.requireKeys(
                meta, Set.of("executionId", "nodeId", "conversationId", "channel"));
        meta.fields()
                .forEachRemaining(
                        e -> {
                            if (!e.getValue().isTextual()
                                    || e.getValue().asText().length() > 200) {
                                throw AiTaskRequestValidator.bad(
                                        "INVALID_METADATA",
                                        "Metadata values are short opaque strings.");
                            }
                        });
    }

    private List<String> parseLabels(JsonNode config) {
        AiTaskRequestValidator.requireKeys(config, Set.of("allowedLabels"));
        JsonNode arr = config.path("allowedLabels");
        if (!arr.isArray() || arr.isEmpty() || arr.size() > 30) {
            throw AiTaskRequestValidator.bad(
                    "INVALID_CONFIGURATION", "CLASSIFY requires 1..30 allowedLabels.");
        }
        List<String> labels = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode l : arr) {
            if (!l.isTextual()
                    || l.asText().isBlank()
                    || l.asText().length() > 80
                    || !seen.add(l.asText())) {
                throw AiTaskRequestValidator.bad(
                        "INVALID_CONFIGURATION",
                        "Labels must be unique non-empty strings up to 80 chars.");
            }
            labels.add(l.asText());
        }
        return labels;
    }

    private List<Field> parseFields(JsonNode config) {
        AiTaskRequestValidator.requireKeys(config, Set.of("fields"));
        JsonNode arr = config.path("fields");
        if (!arr.isArray() || arr.isEmpty() || arr.size() > 20) {
            throw AiTaskRequestValidator.bad(
                    "INVALID_CONFIGURATION", "EXTRACT requires 1..20 field definitions.");
        }
        List<Field> fields = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode x : arr) {
            AiTaskRequestValidator.requireKeys(x, Set.of("name", "type", "required"));
            String name = AiTaskRequestValidator.requiredText(x, "name", 40);
            String type = AiTaskRequestValidator.requiredText(x, "type", 10);
            if (!name.matches("[A-Za-z][A-Za-z0-9_]*")
                    || !seen.add(name)
                    || !Set.of("STRING", "NUMBER", "BOOLEAN").contains(type)
                    || !x.path("required").isBoolean()) {
                throw AiTaskRequestValidator.bad(
                        "INVALID_CONFIGURATION",
                        "Invalid flat extraction field definition.");
            }
            fields.add(new Field(name, type, x.path("required").asBoolean()));
        }
        return fields;
    }

    String serializeResult(Map<String, Object> result) {
        try {
            return mapper.writeValueAsString(result);
        } catch (Exception exception) {
            throw finalizeFailed();
        }
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> deserializeResponse(String responseJson) throws Exception {
        return mapper.readValue(responseJson, Map.class);
    }

    JsonNode readTree(String json) {
        try {
            return mapper.readTree(json);
        } catch (Exception exception) {
            throw finalizeFailed();
        }
    }

    void requireOutputKeys(JsonNode output, Set<String> keys) {
        if (!output.isObject() || output.size() != keys.size()) {
            throw invalidOutput();
        }
        output.fieldNames()
                .forEachRemaining(
                        k -> {
                            if (!keys.contains(k)) {
                                throw invalidOutput();
                            }
                        });
        for (String k : keys) {
            if (!output.has(k)) {
                throw invalidOutput();
            }
        }
    }

    static boolean matchesType(JsonNode n, String type) {
        return switch (type) {
            case "STRING" -> n.isTextual();
            case "NUMBER" -> n.isNumber();
            case "BOOLEAN" -> n.isBoolean();
            default -> false;
        };
    }

    JsonNode parseJson(String text) {
        try {
            ObjectMapper strict =
                    new ObjectMapper(
                            JsonFactory.builder()
                                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                                    .build());
            JsonNode n =
                    strict.reader()
                            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                            .readTree(text);
            if (n == null || !n.isObject()) {
                throw invalidOutput();
            }
            return n;
        } catch (Exception e) {
            if (e instanceof AiTaskException a) {
                throw a;
            }
            throw invalidOutput();
        }
    }

    AiTaskException invalidOutput() {
        return new AiTaskException(
                HttpStatus.BAD_GATEWAY,
                "AI_INVALID_OUTPUT",
                "AI provider returned output that failed validation.");
    }

    AiTaskException finalizeFailed() {
        return new AiTaskException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "AI_TASK_FINALIZE_FAILED",
                "Task result could not be persisted; poll this task before retrying.");
    }

    String canonical(JsonNode n) {
        try {
            return mapper.writeValueAsString(sort(n));
        } catch (Exception e) {
            throw AiTaskRequestValidator.bad("INVALID_REQUEST", "Request could not be normalized.");
        }
    }

    private JsonNode sort(JsonNode n) {
        if (n.isObject()) {
            ObjectNode out = mapper.createObjectNode();
            List<String> names = new ArrayList<>();
            n.fieldNames().forEachRemaining(names::add);
            Collections.sort(names);
            for (String name : names) {
                out.set(name, sort(n.get(name)));
            }
            return out;
        }
        if (n.isArray()) {
            var out = mapper.createArrayNode();
            n.forEach(v -> out.add(sort(v)));
            return out;
        }
        return n;
    }

    String sha(String value) {
        return HexFormat.of().formatHex(CredentialHasher.sha256(value));
    }

    record Field(String name, String type, boolean required) {}

    record Parsed(
            String capability,
            String input,
            List<Map<String, String>> history,
            List<String> labels,
            List<Field> fields,
            Set<String> documentIds,
            Map<String, String> externalContext) {}
}
