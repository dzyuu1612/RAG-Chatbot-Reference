package com.blueai.view.customer;

import com.blueai.model.customer.CustomerPiiAuditLog;

import java.time.Instant;

public record CustomerPiiAuditLogView(
        String id,
        String ownerId,
        String actorUserId,
        String customerId,
        String action,
        String channel,
        String ipAddress,
        String detail,
        Instant createdAt
) {
    public static CustomerPiiAuditLogView from(CustomerPiiAuditLog log) {
        return new CustomerPiiAuditLogView(
                log.getId(),
                log.getOwnerId(),
                log.getActorUserId(),
                log.getCustomerId(),
                log.getAction(),
                log.getChannel(),
                log.getIpAddress(),
                log.getDetail(),
                log.getCreatedAt()
        );
    }
}
