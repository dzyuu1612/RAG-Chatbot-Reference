package com.blueai.model.customer;

public record CustomerIngestionPrincipal(
        String keyId,
        String ownerId,
        String allowedOrigins
) {
}
