package com.blueai.customer.dto;

import java.time.Instant;

public record CustomerViewerTokenResponse(
        String embedPublicKey,
        String externalId,
        String viewerToken,
        Instant expiresAt
) {
}
