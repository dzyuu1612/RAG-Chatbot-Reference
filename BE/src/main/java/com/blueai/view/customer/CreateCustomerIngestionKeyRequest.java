package com.blueai.view.customer;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateCustomerIngestionKeyRequest(
        @NotBlank @Size(max = 120) String name,
        @Size(max = 1000) String allowedOrigins,
        Boolean allowEmbedRead
) {
}
