package com.blueai.view.customer;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record CustomerEmbedCollectRequest(
        @Size(max = 128) String externalId,
        @JsonAlias({"name", "customerName"}) @Size(max = 160) String fullName,
        @Size(max = 190) String email,
        @JsonAlias({"phoneNumber", "mobile"}) @Size(max = 64) String phone,
        @JsonAlias({"organization"}) @Size(max = 160) String company,
        @Size(max = 120) String country,
        @JsonAlias({"interest", "interests", "inquiry"}) @Size(max = 4000) String interestsSummary,
        @JsonAlias({"content", "note"}) @Size(max = 4000) String message,
        @JsonAlias({"pageUrl", "url"}) @Size(max = 512) String sourceUrl,
        @Size(max = 50) List<@Size(max = 64) String> tags,
        Map<String, Object> customAttributes,
        @Size(max = 4000) String notes,
        Boolean consentGiven,
        @Size(max = 64) String consentSource,
        Instant retentionExpiresAt
) {
    public CustomerEmbedCollectRequest(
            String externalId,
            String fullName,
            String email,
            String phone,
            String company,
            String country,
            String interestsSummary,
            String message,
            String sourceUrl,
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
                interestsSummary,
                message,
                sourceUrl,
                tags,
                customAttributes,
                notes,
                null,
                null,
                null
        );
    }
}
