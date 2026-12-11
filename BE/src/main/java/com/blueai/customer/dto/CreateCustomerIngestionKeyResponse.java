package com.blueai.customer.dto;

public record CreateCustomerIngestionKeyResponse(
        CustomerIngestionKeyView key,
        String rawApiKey
) {
}
