package com.blueai.view.customer;

import com.blueai.model.customer.CustomerLeadStatus;
import com.blueai.model.customer.CustomerSourceChannel;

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
        boolean consentGiven,
        Instant consentAt,
        String consentSource,
        Instant retentionExpiresAt,
        Instant createdAt,
        Instant updatedAt
) {
    public CustomerView {
        tags = tags == null ? List.of() : List.copyOf(tags);
        customAttributes = customAttributes == null ? Map.of() : Map.copyOf(customAttributes);
    }

    public CustomerView(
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
        this(
                id,
                externalId,
                fullName,
                email,
                phone,
                company,
                country,
                leadStatus,
                sourceChannel,
                sourceBotId,
                sourceSessionId,
                sourceUrl,
                interestsSummary,
                tags,
                customAttributes,
                notes,
                messageCount,
                lastMessagePreview,
                lastInteractionAt,
                false,
                null,
                null,
                null,
                createdAt,
                updatedAt
        );
    }
}
