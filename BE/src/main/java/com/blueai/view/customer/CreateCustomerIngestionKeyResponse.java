package com.blueai.view.customer;

public record CreateCustomerIngestionKeyResponse(
        CustomerIngestionKeyView key,
        String rawApiKey
) {
}
