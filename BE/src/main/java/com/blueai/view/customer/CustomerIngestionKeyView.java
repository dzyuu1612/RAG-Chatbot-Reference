package com.blueai.view.customer;

import com.blueai.model.customer.CustomerIngestionKey;

import java.time.Instant;

public record CustomerIngestionKeyView(
        String id,
        String name,
        String keyPrefix,
        String embedPublicKey,
        String allowedOrigins,
        boolean allowEmbedRead,
        boolean active,
        Instant lastUsedAt,
        Instant createdAt
) {
    public static CustomerIngestionKeyView from(CustomerIngestionKey key) {
        return new CustomerIngestionKeyView(
                key.getId(),
                key.getName(),
                key.getKeyPrefix(),
                key.getEmbedPublicKey(),
                key.getAllowedOrigins(),
                key.isAllowEmbedRead(),
                key.isActive(),
                key.getLastUsedAt(),
                key.getCreatedAt()
        );
    }
}
