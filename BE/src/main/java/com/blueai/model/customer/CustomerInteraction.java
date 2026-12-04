package com.blueai.model.customer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "customer_interactions",
        indexes = @Index(name = "idx_customer_interactions_customer_created", columnList = "customer_id,created_at")
)
public class CustomerInteraction {

    @Id
    @Column(length = 36, nullable = false, updatable = false)
    private String id;

    @Column(name = "customer_id", length = 36, nullable = false, updatable = false)
    private String customerId;

    @Column(length = 40, nullable = false, updatable = false)
    private String channel;

    @Column(name = "session_id", length = 64, updatable = false)
    private String sessionId;

    @Column(length = 24, nullable = false, updatable = false)
    private String role;

    @Lob
    @Column(nullable = false, updatable = false, columnDefinition = "LONGTEXT")
    private String content;

    @Lob
    @Column(name = "extracted_fields_json", updatable = false, columnDefinition = "LONGTEXT")
    private String extractedFieldsJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CustomerInteraction() {
    }

    public CustomerInteraction(
            String customerId,
            String channel,
            String sessionId,
            String role,
            String content,
            String extractedFieldsJson,
            Instant createdAt
    ) {
        this.id = UUID.randomUUID().toString();
        this.customerId = customerId;
        this.channel = channel;
        this.sessionId = sessionId;
        this.role = role;
        this.content = content;
        this.extractedFieldsJson = extractedFieldsJson;
        this.createdAt = createdAt == null ? Instant.now() : createdAt;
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

    public String getCustomerId() {
        return customerId;
    }

    public String getChannel() {
        return channel;
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getRole() {
        return role;
    }

    public String getContent() {
        return content;
    }

    public String getExtractedFieldsJson() {
        return extractedFieldsJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
