package com.blueai.customer.service;

import com.blueai.customer.model.CustomerSourceChannel;
import com.blueai.rag.conversation.model.Conversation;
import com.blueai.rag.conversation.model.ConversationMessage;
import com.blueai.rag.conversation.model.MessageRole;
import com.blueai.studio.model.Bot;
import com.blueai.studio.model.BotSession;
import com.blueai.ai.task.model.PublishedApiPrincipal;
import com.blueai.rag.conversation.repository.ConversationMessageRepository;
import com.blueai.rag.conversation.repository.ConversationRepository;
import com.blueai.studio.repository.BotRepository;
import com.blueai.studio.repository.BotSessionRepository;
import com.blueai.customer.service.CustomerAttributeExtractorService.ExtractedCustomerAttributes;
import com.blueai.customer.service.CustomerService.CaptureCommand;
import com.blueai.rag.conversation.event.ConversationTurnCompletedEvent;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class CustomerChatCaptureService {

    private static final Logger LOGGER = LoggerFactory.getLogger(CustomerChatCaptureService.class);
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
    private static final int MAX_CONTEXT_HEADER_BYTES = 16 * 1024;
    private static final Set<String> UNSIGNED_EXTERNAL_ID_KEYS = Set.of(
            "externalid", "external_id", "customerid", "customer_id", "userid", "user_id", "id"
    );

    private final CustomerService customerService;
    private final CustomerAttributeExtractorService extractorService;
    private final BotSessionRepository botSessionRepository;
    private final BotRepository botRepository;
    private final ConversationRepository conversationRepository;
    private final ConversationMessageRepository conversationMessageRepository;
    private final ObjectMapper objectMapper;

    public CustomerChatCaptureService(
            CustomerService customerService,
            CustomerAttributeExtractorService extractorService,
            BotSessionRepository botSessionRepository,
            BotRepository botRepository,
            ConversationRepository conversationRepository,
            ConversationMessageRepository conversationMessageRepository,
            ObjectMapper objectMapper
    ) {
        this.customerService = customerService;
        this.extractorService = extractorService;
        this.botSessionRepository = botSessionRepository;
        this.botRepository = botRepository;
        this.conversationRepository = conversationRepository;
        this.conversationMessageRepository = conversationMessageRepository;
        this.objectMapper = objectMapper;
    }

    @EventListener(ConversationTurnCompletedEvent.class)
    @Transactional
    public void onConversationTurnCompleted(ConversationTurnCompletedEvent event) {
        if (event == null || !hasText(event.conversationId())) {
            return;
        }
        try {
            Conversation conversation = conversationRepository.findById(event.conversationId()).orElse(null);
            if (conversation == null || conversation.isDeleted()) {
                return;
            }
            List<ConversationMessage> recent = conversationMessageRepository
                    .findByConversation_IdOrderByCreatedAtDescIdDesc(conversation.getId(), PageRequest.of(0, 4));
            if (recent.isEmpty()) {
                return;
            }
            ConversationMessage latestUserMessage = null;
            ConversationMessage latestAssistantMessage = null;
            for (ConversationMessage message : recent) {
                if (message.getRole() == MessageRole.ASSISTANT && latestAssistantMessage == null) {
                    latestAssistantMessage = message;
                } else if (message.getRole() == MessageRole.USER && latestUserMessage == null) {
                    latestUserMessage = message;
                    break;
                }
            }
            if (latestUserMessage == null || !hasText(latestUserMessage.getContent())) {
                return;
            }

            String ownerId = conversation.getOwnerId();
            ExtractedCustomerAttributes extracted = extractorService.extract(latestUserMessage.getContent(), null);
            boolean alreadyTracked = customerService
                    .findMatchingCustomer(ownerId, null, extracted.email(), extracted.phone(), conversation.getId())
                    .isPresent();

            if (!extracted.hasContactOrLeadAttributes() && !alreadyTracked) {
                return;
            }

            customerService.upsertCustomer(new CaptureCommand(
                    ownerId,
                    null,
                    extracted.fullName(),
                    extracted.email(),
                    extracted.phone(),
                    extracted.company(),
                    extracted.country(),
                    null,
                    CustomerSourceChannel.WIDGET_CHAT,
                    null,
                    conversation.getId(),
                    null,
                    extracted.interestsSummary(),
                    extracted.tags(),
                    extracted.customAttributes(),
                    null,
                    latestUserMessage.getContent(),
                    latestAssistantMessage != null ? latestAssistantMessage.getContent() : null,
                    extracted.extractedFields(),
                    true
            ));
        } catch (Exception ex) {
            LOGGER.warn("Customer capture skipped for conversation {}: {}",
                    event.conversationId(), ex.getClass().getSimpleName());
        }
    }

    @Transactional
    public void captureFromRuntimeHttp(
            String pathWithinApp,
            byte[] requestBody,
            byte[] responseBody,
            Object authPrincipal,
            String sourceUrlHeader,
            String customerContextHeader
    ) {
        if (requestBody == null || requestBody.length == 0) {
            return;
        }
        JsonNode reqJson;
        try {
            reqJson = objectMapper.readTree(requestBody);
        } catch (Exception ex) {
            return;
        }
        String message = textOrNull(reqJson, "message");
        if (!hasText(message)) {
            return;
        }

        JsonNode respJson = null;
        if (responseBody != null && responseBody.length > 0) {
            try {
                respJson = objectMapper.readTree(responseBody);
            } catch (Exception ignored) {
                respJson = null;
            }
        }

        String pathSessionId = extractSessionIdFromPath(pathWithinApp);
        String responseSessionId = respJson != null ? textOrNull(respJson, "sessionId") : null;
        String sessionId = firstNonBlank(pathSessionId, responseSessionId);

        String ownerId = null;
        String botId = null;

        if (authPrincipal instanceof PublishedApiPrincipal publishedPrincipal) {
            ownerId = publishedPrincipal.ownerId();
            botId = publishedPrincipal.botId();
        }

        if (hasText(sessionId)) {
            Optional<BotSession> sessionOpt = botSessionRepository.findById(sessionId);
            if (sessionOpt.isPresent()) {
                Bot bot = sessionOpt.get().getBot();
                if (bot != null) {
                    botId = firstNonBlank(botId, bot.getId());
                    if (bot.getOwner() != null) {
                        ownerId = firstNonBlank(ownerId, bot.getOwner().getId());
                    }
                }
            }
        }

        if (!hasText(ownerId)) {
            String candidateBotId = firstNonBlank(
                    botId,
                    firstNonBlank(textOrNull(reqJson, "botId"), respJson != null ? textOrNull(respJson, "botId") : null)
            );
            if (hasText(candidateBotId)) {
                Optional<Bot> botOpt = botRepository.findById(candidateBotId);
                if (botOpt.isPresent() && botOpt.get().getOwner() != null) {
                    botId = botOpt.get().getId();
                    ownerId = botOpt.get().getOwner().getId();
                }
            }
        }

        if (!hasText(ownerId)) {
            return;
        }

        CustomerSourceChannel channel = pathWithinApp != null && pathWithinApp.startsWith("/api/v1/runtime/sessions/")
                ? CustomerSourceChannel.WIDGET_CHAT
                : CustomerSourceChannel.EXTERNAL_API;
        String channelField = textOrNull(reqJson, "channel");
        if ("widget".equalsIgnoreCase(channelField)) {
            channel = CustomerSourceChannel.WIDGET_CHAT;
        }
        boolean unauthenticatedWidget = (pathWithinApp != null && pathWithinApp.startsWith("/api/v1/runtime/sessions/"))
                || (channel == CustomerSourceChannel.WIDGET_CHAT && !(authPrincipal instanceof PublishedApiPrincipal));

        Map<String, Object> customerContext = parseCustomerContext(reqJson, customerContextHeader);
        if (unauthenticatedWidget) {
            stripUnsignedExternalIdentityKeys(customerContext);
        } else {
            String userIdFromPublished = textOrNull(reqJson, "userId");
            if (hasText(userIdFromPublished) && !customerContext.containsKey("externalId")) {
                customerContext.put("externalId", userIdFromPublished);
            }

            String explicitExternalId = textOrNull(reqJson, "externalId");
            if (hasText(explicitExternalId)) {
                customerContext.put("externalId", explicitExternalId);
            }
        }

        String sourceUrl = firstNonBlank(
                textOrNull(reqJson, "sourceUrl"),
                firstNonBlank(
                        customerContext.get("sourceUrl") != null ? customerContext.get("sourceUrl").toString() : null,
                        sourceUrlHeader
                )
        );

        String assistantReply = extractAssistantReply(respJson);
        ExtractedCustomerAttributes extracted = extractorService.extract(message, customerContext);
        String trustedExternalId = unauthenticatedWidget ? null : extracted.externalId();

        customerService.upsertCustomer(new CaptureCommand(
                ownerId,
                trustedExternalId,
                extracted.fullName(),
                extracted.email(),
                extracted.phone(),
                extracted.company(),
                extracted.country(),
                null,
                channel,
                botId,
                sessionId,
                sourceUrl,
                extracted.interestsSummary(),
                extracted.tags(),
                extracted.customAttributes(),
                null,
                message,
                assistantReply,
                extracted.extractedFields(),
                true
        ));
    }

    private static void stripUnsignedExternalIdentityKeys(Map<String, Object> customerContext) {
        if (customerContext == null || customerContext.isEmpty()) {
            return;
        }
        customerContext.entrySet().removeIf(entry ->
                entry.getKey() != null && UNSIGNED_EXTERNAL_ID_KEYS.contains(entry.getKey().trim().toLowerCase(Locale.ROOT))
        );
        Object nested = customerContext.get("customAttributes");
        if (nested instanceof Map<?, ?> nestedMap) {
            Map<String, Object> sanitizedNested = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : nestedMap.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) {
                    continue;
                }
                String key = entry.getKey().toString().trim();
                if (!key.isEmpty() && !UNSIGNED_EXTERNAL_ID_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
                    sanitizedNested.put(key, entry.getValue());
                }
            }
            customerContext.put("customAttributes", sanitizedNested);
        }
    }

    private Map<String, Object> parseCustomerContext(JsonNode reqJson, String customerContextHeader) {
        Map<String, Object> merged = new LinkedHashMap<>();
        if (hasText(customerContextHeader)
                && customerContextHeader.getBytes(StandardCharsets.UTF_8).length <= MAX_CONTEXT_HEADER_BYTES) {
            try {
                Map<String, Object> fromHeader = objectMapper.readValue(customerContextHeader, MAP_TYPE);
                if (fromHeader != null) {
                    merged.putAll(fromHeader);
                }
            } catch (Exception ignored) {
                // Ignore malformed optional header
            }
        }
        if (reqJson != null && reqJson.has("customerContext") && reqJson.get("customerContext").isObject()) {
            try {
                byte[] ctxBytes = objectMapper.writeValueAsBytes(reqJson.get("customerContext"));
                if (ctxBytes.length <= MAX_CONTEXT_HEADER_BYTES) {
                    Map<String, Object> fromBody = objectMapper.readValue(ctxBytes, MAP_TYPE);
                    if (fromBody != null) {
                        merged.putAll(fromBody);
                    }
                }
            } catch (Exception ignored) {
                // Ignore malformed optional context
            }
        }
        if (reqJson != null && reqJson.path("context").isObject()) {
            mergeCepContext(merged, reqJson.path("context"));
        }
        return merged;
    }

    private void mergeCepContext(Map<String, Object> merged, JsonNode contextNode) {
        try {
            byte[] ctxBytes = objectMapper.writeValueAsBytes(contextNode);
            if (ctxBytes.length > MAX_CONTEXT_HEADER_BYTES) {
                return;
            }
        } catch (Exception ignored) {
            return;
        }
        JsonNode profileNode = contextNode.path("customer_profile");
        if (profileNode.isObject()) {
            putIfMissingOrBlank(merged, "externalId", scalarTextOrNull(profileNode, "customer_id"),
                    "externalId", "customerId", "userId", "id");
            putIfMissingOrBlank(merged, "fullName", textOrNull(profileNode, "name"),
                    "fullName", "name", "customerName");
            putIfMissingOrBlank(merged, "phone", scalarTextOrNull(profileNode, "phone"),
                    "phone", "phoneNumber", "customerPhone", "mobile");
            putIfMissingOrBlank(merged, "email", textOrNull(profileNode, "email"),
                    "email", "customerEmail");
        }
        String channelType = textOrNull(contextNode, "channel_type");
        if (hasText(channelType) && !hasCustomAttribute(merged, "cepChannelType")) {
            Map<String, Object> customAttrs = new LinkedHashMap<>();
            Object existingCustom = merged.get("customAttributes");
            if (existingCustom instanceof Map<?, ?> existingMap) {
                for (Map.Entry<?, ?> entry : existingMap.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        customAttrs.put(entry.getKey().toString(), entry.getValue());
                    }
                }
            }
            customAttrs.put("cepChannelType", channelType);
            merged.put("customAttributes", customAttrs);
        }
    }

    private static void putIfMissingOrBlank(
            Map<String, Object> map,
            String targetKey,
            String value,
            String... aliases
    ) {
        if (!hasText(value) || hasNonBlankKey(map, aliases)) {
            return;
        }
        map.put(targetKey, value);
    }

    private static boolean hasNonBlankKey(Map<String, Object> map, String... aliases) {
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            String key = entry.getKey().trim();
            for (String alias : aliases) {
                if (key.equalsIgnoreCase(alias) && hasText(entry.getValue().toString())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasCustomAttribute(Map<String, Object> merged, String attrKey) {
        if (hasNonBlankKey(merged, attrKey)) {
            return true;
        }
        Object nested = merged.get("customAttributes");
        if (nested instanceof Map<?, ?> nestedMap) {
            for (Map.Entry<?, ?> entry : nestedMap.entrySet()) {
                if (entry.getKey() != null
                        && entry.getValue() != null
                        && entry.getKey().toString().trim().equalsIgnoreCase(attrKey)
                        && hasText(entry.getValue().toString())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String extractSessionIdFromPath(String path) {
        if (path == null) {
            return null;
        }
        String runtimePrefix = "/api/v1/runtime/sessions/";
        if (path.startsWith(runtimePrefix) && path.endsWith("/messages")) {
            String middle = path.substring(runtimePrefix.length(), path.length() - "/messages".length());
            return middle.isBlank() || middle.contains("/") ? null : middle;
        }
        String integrationPrefix = "/api/v1/ai/tasks/bot-sessions/";
        if (path.startsWith(integrationPrefix) && path.endsWith("/messages")) {
            String middle = path.substring(integrationPrefix.length(), path.length() - "/messages".length());
            return middle.isBlank() || middle.contains("/") ? null : middle;
        }
        return null;
    }

    private static String extractAssistantReply(JsonNode respJson) {
        if (respJson == null || !respJson.isObject()) {
            return null;
        }
        JsonNode resultNode = respJson.get("result");
        if (resultNode != null && resultNode.isObject()) {
            String msg = textOrNull(resultNode, "message");
            if (hasText(msg)) {
                return msg;
            }
        }
        String answer = textOrNull(respJson, "answer");
        if (hasText(answer)) {
            return answer;
        }
        return textOrNull(respJson, "message");
    }

    private static String scalarTextOrNull(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        JsonNode child = node.get(field);
        if (!child.isTextual() && !child.isNumber()) {
            return null;
        }
        String value = child.asText().trim();
        return value.isEmpty() ? null : value;
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        JsonNode child = node.get(field);
        if (!child.isTextual()) {
            return null;
        }
        String value = child.asText().trim();
        return value.isEmpty() ? null : value;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String firstNonBlank(String primary, String fallback) {
        return hasText(primary) ? primary.trim() : (hasText(fallback) ? fallback.trim() : null);
    }
}
