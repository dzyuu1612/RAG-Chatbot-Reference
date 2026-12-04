package com.blueai.view.customer;

import com.blueai.model.customer.CustomerLeadStatus;
import com.blueai.model.customer.CustomerSourceChannel;
import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

public record ExternalCustomerIngestRequest(
        @Size(max = 128) String externalId,
        @JsonAlias({"name", "customerName"}) @Size(max = 160) String fullName,
        @Size(max = 190) String email,
        @JsonAlias({"phoneNumber", "mobile"}) @Size(max = 64) String phone,
        @JsonAlias({"organization"}) @Size(max = 160) String company,
        @Size(max = 120) String country,
        CustomerLeadStatus leadStatus,
        CustomerSourceChannel sourceChannel,
        @JsonAlias({"pageUrl", "url"}) @Size(max = 512) String sourceUrl,
        @JsonAlias({"interest", "interests"}) @Size(max = 4000) String interestsSummary,
        @Size(max = 50) List<@Size(max = 64) String> tags,
        Map<String, Object> customAttributes,
        @Size(max = 4000) String notes,
        @Size(max = 4000) String message
) {
}
