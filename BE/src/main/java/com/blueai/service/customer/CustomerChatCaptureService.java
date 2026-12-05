package com.blueai.service.customer;

import com.blueai.model.customer.CustomerSourceChannel;
import com.blueai.model.rag.conversation.Conversation;
import com.blueai.model.rag.conversation.ConversationMessage;
import com.blueai.model.rag.conversation.MessageRole;
import com.blueai.model.studio.Bot;
import com.blueai.model.studio.BotSession;
import com.blueai.model.task.PublishedApiPrincipal;
import com.blueai.repository.rag.conversation.ConversationMessageRepository;
import com.blueai.repository.rag.conversation.ConversationRepository;
import com.blueai.repository.studio.BotRepository;
import com.blueai.repository.studio.BotSessionRepository;
import com.blueai.service.customer.CustomerAttributeExtractorService.ExtractedCustomerAttributes;
import com.blueai.service.customer.CustomerService.CaptureCommand;
import com.blueai.service.rag.conversation.ConversationTurnCompletedEvent;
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
        boolean hasExplicitContactInCustomerContext = hasExplicitContactInCustomerContext(customerContext);
        boolean alreadyTracked = customerService
                .findMatchingCustomer(ownerId, trustedExternalId, extracted.email(), extracted.phone(), sessionId)
                .isPresent();

        if (!extracted.hasContactOrLeadAttributes()
                && !hasExplicitContactInCustomerContext
                && !alreadyTracked) {
            return;
        }

        Boolean consentGiven = extractBoolean(reqJson, "consentGiven", customerContext);
        String consentSource = firstNonBlank(
                textOrNull(reqJson, "consentSource"),
                customerContext.get("consentSource") != null ? customerContext.get("consentSource").toString() : null
        );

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
                true,
                consentGiven,
                consentSource,
                null
        ));
    }

    private boolean hasExplicitContactInCustomerContext(Map<String, Object> customerContext) {
        if (customerContext == null || customerContext.isEmpty()) {
            return false;
        }
        String rawEmail = firstContextValue(customerContext, "email", "customerEmail");
        if (hasText(rawEmail) && extractorService.normalizeEmail(rawEmail) != null) {
            return true;
        }
        String rawPhone = firstContextValue(customerContext, "phone", "phoneNumber", "customerPhone", "mobile");
        if (hasText(rawPhone) && extractorService.normalizePhone(rawPhone) != null) {
            return true;
        }
        return hasText(firstContextValue(customerContext, "fullName", "name", "customerName"))
                || hasText(firstContextValue(customerContext, "company", "organization", "customerCompany"));
    }

    private static String firstContextValue(Map<String, Object> context, String... keys) {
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
        return merged;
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

    private static Boolean extractBoolean(JsonNode reqJson, String field, Map<String, Object> context) {
        if (reqJson != null && reqJson.hasNonNull(field) && reqJson.get(field).isBoolean()) {
            return reqJson.get(field).booleanValue();
        }
        if (context != null && context.get(field) instanceof Boolean boolVal) {
            return boolVal;
        }
        return null;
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
