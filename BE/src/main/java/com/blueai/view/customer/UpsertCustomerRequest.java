package com.blueai.view.customer;

import com.blueai.model.customer.CustomerLeadStatus;
import com.blueai.model.customer.CustomerSourceChannel;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record UpsertCustomerRequest(
        @Size(max = 128) String externalId,
        @Size(max = 160) String fullName,
        @Size(max = 190) String email,
        @Size(max = 64) String phone,
        @Size(max = 160) String company,
        @Size(max = 120) String country,
        CustomerLeadStatus leadStatus,
        CustomerSourceChannel sourceChannel,
        @Size(max = 512) String sourceUrl,
        @Size(max = 4000) String interestsSummary,
        @Size(max = 50) List<@Size(max = 64) String> tags,
        Map<String, Object> customAttributes,
        @Size(max = 4000) String notes,
        Boolean consentGiven,
        @Size(max = 64) String consentSource,
        Instant retentionExpiresAt
) {
    public UpsertCustomerRequest(
            String externalId,
            String fullName,
            String email,
            String phone,
            String company,
            String country,
            CustomerLeadStatus leadStatus,
            CustomerSourceChannel sourceChannel,
            String sourceUrl,
            String interestsSummary,
            List<String> tags,
            Map<String, Object> customAttributes,
            String notes
    ) {
        this(
                externalId,
                fullName,
                email,
                phone,
                company,
                country,
                leadStatus,
                sourceChannel,
                sourceUrl,
                interestsSummary,
                tags,
                customAttributes,
                notes,
                null,
                null,
                null
        );
    }
}
