package com.blueai.view.customer;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateCustomerViewerTokenRequest(
        @NotBlank(message = "externalId is required.")
        @Size(max = 128, message = "externalId must not exceed 128 characters.")
        String externalId,
        Integer ttlSeconds
) {
}
