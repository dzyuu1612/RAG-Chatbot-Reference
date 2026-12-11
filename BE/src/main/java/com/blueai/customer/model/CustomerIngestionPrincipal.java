package com.blueai.customer.model;

public record CustomerIngestionPrincipal(
        String keyId,
        String ownerId,
        String allowedOrigins
) {
}
