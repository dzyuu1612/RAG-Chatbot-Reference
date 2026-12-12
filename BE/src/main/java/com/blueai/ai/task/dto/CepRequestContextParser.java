package com.blueai.ai.task.dto;

import com.blueai.ai.task.dto.CepRequestContext.CustomerProfile;
import com.blueai.ai.task.dto.CepRequestContext.InboundEvent;
import com.blueai.ai.task.dto.CepRequestContext.InteractiveAction;
import com.blueai.ai.task.dto.CepRequestContext.PastEsimOrder;
import com.blueai.ai.task.dto.CepRequestContext.RecentTurn;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bounded parser for the CEP {@code context} JSON payload.
 * Unknown subkeys are ignored for forward compatibility while structural and collection limits are enforced strictly.
 */
public final class CepRequestContextParser {

    static final int MAX_TOP_LEVEL_KEYS = 50;
    static final int MAX_CAPABILITIES = 20;
    static final int MAX_PAST_ORDERS = 20;
    static final int MAX_RECENT_TURNS = 20;
    static final int MAX_SESSION_VARIABLES = 50;
    private static final int MAX_TEXT_LENGTH = 4096;

    private CepRequestContextParser() {
    }

    public static CepRequestContext parse(JsonNode contextNode) {
        if (contextNode == null || contextNode.isNull() || contextNode.isMissingNode()) {
            return null;
        }
        if (!contextNode.isObject()) {
            throw AiTaskRequestValidator.bad("INVALID_REQUEST", "Field context must be a JSON object.");
        }
        if (contextNode.size() > MAX_TOP_LEVEL_KEYS) {
            throw AiTaskRequestValidator.bad(
                    "INVALID_REQUEST",
                    "Field context must have at most " + MAX_TOP_LEVEL_KEYS + " keys.");
        }

        return new CepRequestContext(
                optionalScalarText(contextNode, "conversation_id", "conversationId"),
                optionalScalarText(contextNode, "legacy_conversation_id", "legacyConversationId"),
                optionalScalarText(contextNode, "partner_id", "partnerId"),
                optionalText(contextNode, "partner_name", "partnerName"),
                optionalText(contextNode, "partner_tier", "partnerTier"),
                optionalScalarText(contextNode, "ai_agent_config_id", "aiAgentConfigId"),
                optionalText(contextNode, "channel_type", "channelType"),
                optionalScalarText(contextNode, "channel_account_id", "channelAccountId"),
                optionalScalarText(contextNode, "external_user_id", "externalUserId"),
                optionalBoolean(contextNode, "session_window_valid", "sessionWindowValid"),
                parseCapabilities(field(contextNode, "supported_capabilities", "supportedCapabilities")),
                parseCustomerProfile(field(contextNode, "customer_profile", "customerProfile")),
                optionalText(contextNode, "conversation_state", "conversationState"),
                parseSessionVariables(field(contextNode, "session_variables", "sessionVariables")),
                parseRecentTurns(field(contextNode, "recent_turns", "recentTurns")),
                parseInboundEvent(field(contextNode, "inbound_event", "inboundEvent"))
        );
    }

    private static Set<String> parseCapabilities(JsonNode node) {
        if (isAbsent(node)) {
            return Set.of("TEXT");
        }
        if (!node.isArray() || node.size() > MAX_CAPABILITIES) {
            throw AiTaskRequestValidator.bad(
                    "INVALID_REQUEST",
                    "Field supported_capabilities must be an array of at most " + MAX_CAPABILITIES + " items.");
        }
        if (node.isEmpty()) {
            return Set.of("TEXT");
        }
        Set<String> capabilities = new LinkedHashSet<>();
        for (JsonNode item : node) {
            if (!item.isTextual() || item.asText().isBlank() || item.asText().length() > 64) {
                throw AiTaskRequestValidator.bad(
                        "INVALID_REQUEST",
                        "Entries in supported_capabilities must be non-empty strings.");
            }
            capabilities.add(item.asText().trim());
        }
        return Set.copyOf(capabilities);
    }

    private static CustomerProfile parseCustomerProfile(JsonNode node) {
        if (isAbsent(node)) {
            return null;
        }
        if (!node.isObject()) {
            throw AiTaskRequestValidator.bad("INVALID_REQUEST", "Field customer_profile must be a JSON object.");
        }
        return new CustomerProfile(
                optionalScalarText(node, "customer_id", "customerId"),
                optionalScalarText(node, "phone", null),
                optionalText(node, "name", null),
                optionalText(node, "email", null),
                parsePastOrders(field(node, "past_esim_orders", "pastEsimOrders"))
        );
    }

    private static List<PastEsimOrder> parsePastOrders(JsonNode node) {
        if (isAbsent(node)) {
            return List.of();
        }
        if (!node.isArray() || node.size() > MAX_PAST_ORDERS) {
            throw AiTaskRequestValidator.bad(
                    "INVALID_REQUEST",
                    "Field past_esim_orders must be an array of at most " + MAX_PAST_ORDERS + " items.");
        }
        List<PastEsimOrder> orders = new ArrayList<>(node.size());
        for (JsonNode item : node) {
            if (!item.isObject()) {
                throw AiTaskRequestValidator.bad(
                        "INVALID_REQUEST",
                        "Each item in past_esim_orders must be a JSON object.");
            }
            orders.add(new PastEsimOrder(
                    optionalScalarText(item, "order_id", "orderId"),
                    optionalText(item, "product_name", "productName"),
                    optionalScalarText(item, "serial", null),
                    optionalInt(item, "serial_status", "serialStatus"),
                    optionalInt(item, "order_status", "orderStatus"),
                    optionalScalarText(item, "created_at", "createdAt")
            ));
        }
        return List.copyOf(orders);
    }

    private static Map<String, Object> parseSessionVariables(JsonNode node) {
        if (isAbsent(node)) {
            return Map.of();
        }
        if (!node.isObject() || node.size() > MAX_SESSION_VARIABLES) {
            throw AiTaskRequestValidator.bad(
                    "INVALID_REQUEST",
                    "Field session_variables must be a JSON object with at most " + MAX_SESSION_VARIABLES + " keys.");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        node.fields().forEachRemaining(entry -> result.put(entry.getKey(), toJavaValue(entry.getValue())));
        return Collections.unmodifiableMap(result);
    }

    private static List<RecentTurn> parseRecentTurns(JsonNode node) {
        if (isAbsent(node)) {
            return List.of();
        }
        if (!node.isArray() || node.size() > MAX_RECENT_TURNS) {
            throw AiTaskRequestValidator.bad(
                    "INVALID_REQUEST",
                    "Field recent_turns must be an array of at most " + MAX_RECENT_TURNS + " items.");
        }
        List<RecentTurn> turns = new ArrayList<>(node.size());
        for (JsonNode item : node) {
            if (!item.isObject()) {
                throw AiTaskRequestValidator.bad(
                        "INVALID_REQUEST",
                        "Each item in recent_turns must be a JSON object.");
            }
            turns.add(new RecentTurn(
                    optionalScalarText(item, "message_id", "messageId"),
                    optionalText(item, "role", null),
                    optionalText(item, "text", null),
                    optionalText(item, "event_type", "eventType"),
                    optionalScalarText(item, "timestamp", null)
            ));
        }
        return List.copyOf(turns);
    }

    private static InboundEvent parseInboundEvent(JsonNode node) {
        if (isAbsent(node)) {
            return null;
        }
        if (!node.isObject()) {
            throw AiTaskRequestValidator.bad("INVALID_REQUEST", "Field inbound_event must be a JSON object.");
        }
        return new InboundEvent(
                optionalText(node, "event_type", "eventType"),
                optionalText(node, "channel_type", "channelType"),
                optionalScalarText(node, "external_user_id", "externalUserId"),
                optionalText(node, "text", null),
                parseInteractive(node.get("interactive"))
        );
    }

    private static InteractiveAction parseInteractive(JsonNode node) {
        if (isAbsent(node)) {
            return null;
        }
        if (!node.isObject()) {
            throw AiTaskRequestValidator.bad("INVALID_REQUEST", "Field interactive must be a JSON object.");
        }
        return new InteractiveAction(
                optionalScalarText(node, "action_id", "actionId"),
                optionalText(node, "title", null),
                optionalText(node, "payload", null)
        );
    }

    private static JsonNode field(JsonNode parent, String primary, String fallback) {
        if (parent == null) {
            return null;
        }
        if (parent.has(primary)) {
            return parent.get(primary);
        }
        if (fallback != null && parent.has(fallback)) {
            return parent.get(fallback);
        }
        return null;
    }

    private static boolean isAbsent(JsonNode node) {
        return node == null || node.isNull() || node.isMissingNode();
    }

    private static String optionalScalarText(JsonNode parent, String primary, String fallback) {
        JsonNode node = field(parent, primary, fallback);
        if (isAbsent(node)) {
            return null;
        }
        if ((!node.isTextual() && !node.isNumber()) || node.asText().length() > MAX_TEXT_LENGTH) {
            throw AiTaskRequestValidator.bad(
                    "INVALID_REQUEST",
                    "Field " + primary + " must be text or number of at most " + MAX_TEXT_LENGTH + " characters.");
        }
        String text = node.asText();
        return text.isBlank() ? null : text;
    }

    private static String optionalText(JsonNode parent, String primary, String fallback) {
        JsonNode node = field(parent, primary, fallback);
        if (isAbsent(node)) {
            return null;
        }
        if (!node.isTextual() || node.asText().length() > MAX_TEXT_LENGTH) {
            throw AiTaskRequestValidator.bad(
                    "INVALID_REQUEST",
                    "Field " + primary + " must be text of at most " + MAX_TEXT_LENGTH + " characters.");
        }
        String text = node.asText();
        return text.isBlank() ? null : text;
    }

    private static Boolean optionalBoolean(JsonNode parent, String primary, String fallback) {
        JsonNode node = field(parent, primary, fallback);
        if (isAbsent(node)) {
            return null;
        }
        if (!node.isBoolean()) {
            throw AiTaskRequestValidator.bad("INVALID_REQUEST", "Field " + primary + " must be a boolean.");
        }
        return node.booleanValue();
    }

    private static Integer optionalInt(JsonNode parent, String primary, String fallback) {
        JsonNode node = field(parent, primary, fallback);
        if (isAbsent(node)) {
            return null;
        }
        if (node.isIntegralNumber() && node.canConvertToInt()) {
            return node.intValue();
        }
        if (node.isTextual()) {
            String raw = node.asText().trim();
            if (raw.isEmpty()) {
                return null;
            }
            try {
                return Integer.valueOf(raw);
            } catch (NumberFormatException ignored) {
                throw AiTaskRequestValidator.bad("INVALID_REQUEST", "Field " + primary + " must be an integer.");
            }
        }
        throw AiTaskRequestValidator.bad("INVALID_REQUEST", "Field " + primary + " must be an integer.");
    }

    private static Object toJavaValue(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isTextual()) {
            return node.asText();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isIntegralNumber()) {
            if (node.canConvertToInt()) {
                return Integer.valueOf(node.intValue());
            }
            return node.canConvertToLong() ? Long.valueOf(node.longValue()) : node.bigIntegerValue();
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        if (node.isArray()) {
            List<Object> list = new ArrayList<>(node.size());
            for (JsonNode item : node) {
                list.add(toJavaValue(item));
            }
            return Collections.unmodifiableList(list);
        }
        if (node.isObject()) {
            Map<String, Object> map = new LinkedHashMap<>();
            node.fields().forEachRemaining(e -> map.put(e.getKey(), toJavaValue(e.getValue())));
            return Collections.unmodifiableMap(map);
        }
        return node.asText();
    }
}
