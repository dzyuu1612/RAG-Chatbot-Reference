package com.blueai.model.customer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "customer_ingestion_keys",
        indexes = @Index(name = "idx_customer_ingestion_keys_owner", columnList = "owner_id,created_at"),
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_customer_ingestion_keys_hash", columnNames = "key_hash"),
                @UniqueConstraint(name = "uk_customer_ingestion_keys_embed", columnNames = "embed_public_key")
        }
)
public class CustomerIngestionKey {

    @Id
    @Column(length = 36, nullable = false, updatable = false)
    private String id;

    @Column(name = "owner_id", length = 36, nullable = false, updatable = false)
    private String ownerId;

    @Column(length = 120, nullable = false)
    private String name;

    @Column(name = "key_prefix", length = 24, nullable = false, updatable = false)
    private String keyPrefix;

    @Column(name = "key_hash", length = 64, nullable = false, unique = true, updatable = false)
    private String keyHash;

    @Column(name = "embed_public_key", length = 48, nullable = false, unique = true, updatable = false)
    private String embedPublicKey;

    @Column(name = "allowed_origins", length = 1000)
    private String allowedOrigins;

    @Column(name = "allow_embed_read", nullable = false)
    private boolean allowEmbedRead;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CustomerIngestionKey() {
    }

    public CustomerIngestionKey(
            String ownerId,
            String name,
            String keyPrefix,
            String keyHash,
            String embedPublicKey,
            String allowedOrigins,
            boolean allowEmbedRead
    ) {
        this.id = UUID.randomUUID().toString();
        this.ownerId = ownerId;
        this.name = name;
        this.keyPrefix = keyPrefix;
        this.keyHash = keyHash;
        this.embedPublicKey = embedPublicKey;
        this.allowedOrigins = allowedOrigins;
        this.allowEmbedRead = allowEmbedRead;
        this.active = true;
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

    public void markUsed(Instant at) {
        this.lastUsedAt = at == null ? Instant.now() : at;
    }

    public void deactivate() {
        this.active = false;
    }

    public String getId() {
        return id;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public String getName() {
        return name;
    }

    public String getKeyPrefix() {
        return keyPrefix;
    }

    public String getKeyHash() {
        return keyHash;
    }

    public String getEmbedPublicKey() {
        return embedPublicKey;
    }

    public String getAllowedOrigins() {
        return allowedOrigins;
    }

    public boolean isAllowEmbedRead() {
        return allowEmbedRead;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getLastUsedAt() {
        return lastUsedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
