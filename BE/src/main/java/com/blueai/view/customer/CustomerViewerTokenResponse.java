package com.blueai.view.customer;

import java.time.Instant;

public record CustomerViewerTokenResponse(
        String embedPublicKey,
        String externalId,
        String viewerToken,
        Instant expiresAt
) {
}
