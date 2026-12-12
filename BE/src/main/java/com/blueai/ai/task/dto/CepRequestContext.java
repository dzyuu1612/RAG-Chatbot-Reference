package com.blueai.ai.task.dto;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable representation of the CEP conversation and inbound event context payload.
 */
public record CepRequestContext(
        String conversationId,
        String legacyConversationId,
        String partnerId,
        String partnerName,
        String partnerTier,
        String aiAgentConfigId,
        String channelType,
        String channelAccountId,
        String externalUserId,
        Boolean sessionWindowValid,
        Set<String> supportedCapabilities,
        CustomerProfile customerProfile,
        String conversationState,
        Map<String, Object> sessionVariables,
        List<RecentTurn> recentTurns,
        InboundEvent inboundEvent
) {

    public CepRequestContext {
        supportedCapabilities = supportedCapabilities == null ? Set.of() : Set.copyOf(supportedCapabilities);
        sessionVariables = sessionVariables == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(sessionVariables));
        recentTurns = recentTurns == null ? List.of() : List.copyOf(recentTurns);
    }

    public record PastEsimOrder(
            String orderId,
            String productName,
            String serial,
            Integer serialStatus,
            Integer orderStatus,
            String createdAt
    ) {
    }

    public record CustomerProfile(
            String customerId,
            String phone,
            String name,
            String email,
            List<PastEsimOrder> pastEsimOrders
    ) {
        public CustomerProfile {
            pastEsimOrders = pastEsimOrders == null ? List.of() : List.copyOf(pastEsimOrders);
        }
    }

    public record RecentTurn(
            String messageId,
            String role,
            String text,
            String eventType,
            String timestamp
    ) {
    }

    public record InteractiveAction(
            String actionId,
            String title,
            String payload
    ) {
    }

    public record InboundEvent(
            String eventType,
            String channelType,
            String externalUserId,
            String text,
            InteractiveAction interactive
    ) {
    }

    /**
     * Returns true when {@code supportedCapabilities} contains {@code capability} (case-insensitive).
     */
    public boolean supports(String capability) {
        if (capability == null || capability.isBlank() || supportedCapabilities == null) {
            return false;
        }
        String target = capability.trim();
        return supportedCapabilities.stream()
                .anyMatch(item -> item != null && item.equalsIgnoreCase(target));
    }

    /**
     * Extracts the interactive payload (or fallback {@code actionId}) when the inbound event carries
     * an interactive action or non-blank {@code interactive.payload}/{@code actionId}.
     */
    public Optional<String> interactivePayload() {
        if (inboundEvent == null) {
            return Optional.empty();
        }
        InteractiveAction interactive = inboundEvent.interactive();
        if (interactive != null) {
            if (interactive.payload() != null && !interactive.payload().isBlank()) {
                return Optional.of(interactive.payload().trim());
            }
            if (interactive.actionId() != null && !interactive.actionId().isBlank()) {
                return Optional.of(interactive.actionId().trim());
            }
        }
        if ("INTERACTIVE_ACTION".equalsIgnoreCase(inboundEvent.eventType())
                && inboundEvent.text() != null
                && !inboundEvent.text().isBlank()) {
            return Optional.of(inboundEvent.text().trim());
        }
        return Optional.empty();
    }

    /**
     * Returns true when the channel is WhatsApp (from top-level {@code channelType} or {@code inboundEvent.channelType}).
     */
    public boolean isWhatsApp() {
        if (channelType != null && !channelType.isBlank()) {
            return "WHATSAPP".equalsIgnoreCase(channelType.trim());
        }
        return inboundEvent != null
                && inboundEvent.channelType() != null
                && "WHATSAPP".equalsIgnoreCase(inboundEvent.channelType().trim());
    }
}
