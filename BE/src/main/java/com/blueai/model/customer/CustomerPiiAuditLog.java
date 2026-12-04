package com.blueai.model.customer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "customer_pii_audit_logs",
        indexes = {
                @Index(name = "idx_customer_pii_audit_owner_created", columnList = "owner_id,created_at"),
                @Index(name = "idx_customer_pii_audit_customer_created", columnList = "owner_id,customer_id,created_at")
        }
)
public class CustomerPiiAuditLog {

    @Id
    @Column(length = 36, nullable = false, updatable = false)
    private String id;

    @Column(name = "owner_id", length = 36, nullable = false, updatable = false)
    private String ownerId;

    @Column(name = "actor_user_id", length = 36, updatable = false)
    private String actorUserId;

    @Column(name = "customer_id", length = 36, updatable = false)
    private String customerId;

    @Column(length = 48, nullable = false, updatable = false)
    private String action;

    @Column(length = 48, nullable = false, updatable = false)
    private String channel;

    @Column(name = "ip_address", length = 64, updatable = false)
    private String ipAddress;

    @Column(length = 512, updatable = false)
    private String detail;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CustomerPiiAuditLog() {
    }

    public CustomerPiiAuditLog(
            String ownerId,
            String actorUserId,
            String customerId,
            String action,
            String channel,
            String ipAddress,
            String detail,
            Instant createdAt
    ) {
        this.id = UUID.randomUUID().toString();
        this.ownerId = ownerId;
        this.actorUserId = actorUserId;
        this.customerId = customerId;
        this.action = action;
        this.channel = channel;
        this.ipAddress = ipAddress;
        this.detail = detail;
        this.createdAt = createdAt != null ? createdAt : Instant.now();
    }

    @PrePersist
    void onCreate() {
        if (id == null) {
            id = UUID.randomUUID().toString();
        }
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public String getId() {
        return id;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public String getActorUserId() {
        return actorUserId;
    }

    public String getCustomerId() {
        return customerId;
    }

    public String getAction() {
        return action;
    }

    public String getChannel() {
        return channel;
    }

    public String getIpAddress() {
        return ipAddress;
    }

    public String getDetail() {
        return detail;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
