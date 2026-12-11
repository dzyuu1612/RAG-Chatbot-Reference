package com.blueai.customer.dto;

import com.blueai.customer.model.CustomerLeadStatus;
import com.blueai.customer.model.CustomerSourceChannel;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record CustomerView(
        String id,
        String externalId,
        String fullName,
        String email,
        String phone,
        String company,
        String country,
        CustomerLeadStatus leadStatus,
        CustomerSourceChannel sourceChannel,
        String sourceBotId,
        String sourceSessionId,
        String sourceUrl,
        String interestsSummary,
        List<String> tags,
        Map<String, Object> customAttributes,
        String notes,
        int messageCount,
        String lastMessagePreview,
        Instant lastInteractionAt,
        Instant createdAt,
        Instant updatedAt
) {
    public CustomerView {
        tags = tags == null ? List.of() : List.copyOf(tags);
        customAttributes = customAttributes == null ? Map.of() : Map.copyOf(customAttributes);
    }
}
