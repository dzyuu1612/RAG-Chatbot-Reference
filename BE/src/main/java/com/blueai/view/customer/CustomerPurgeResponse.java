package com.blueai.view.customer;

import java.time.Instant;

public record CustomerPurgeResponse(
        String customerId,
        boolean purged,
        long purgedInteractions,
        String auditLogId,
        Instant purgedAt
) {
}
