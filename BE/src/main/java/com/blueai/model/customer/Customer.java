package com.blueai.model.customer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "customers",
        indexes = {
                @Index(name = "idx_customers_owner_email", columnList = "owner_id,email"),
                @Index(name = "idx_customers_owner_phone", columnList = "owner_id,phone"),
                @Index(name = "idx_customers_owner_external_id", columnList = "owner_id,external_id"),
                @Index(name = "idx_customers_owner_source_session", columnList = "owner_id,source_session_id"),
                @Index(name = "idx_customers_owner_updated", columnList = "owner_id,updated_at"),
                @Index(name = "idx_customers_retention_expires", columnList = "retention_expires_at")
        }
)
public class Customer {

    @Id
    @Column(length = 36, nullable = false, updatable = false)
    private String id;

    @Column(name = "owner_id", length = 36, nullable = false, updatable = false)
    private String ownerId;

    @Column(name = "external_id", length = 128)
    private String externalId;

    @Column(name = "full_name", length = 160)
    private String fullName;

    @Column(length = 190)
    private String email;

    @Column(length = 64)
    private String phone;

    @Column(length = 160)
    private String company;

    @Column(length = 120)
    private String country;

    @Enumerated(EnumType.STRING)
    @Column(name = "lead_status", length = 32, nullable = false)
    private CustomerLeadStatus leadStatus = CustomerLeadStatus.NEW;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_channel", length = 40, nullable = false)
    private CustomerSourceChannel sourceChannel = CustomerSourceChannel.MANUAL;

    @Column(name = "source_bot_id", length = 36)
    private String sourceBotId;

    @Column(name = "source_session_id", length = 64)
    private String sourceSessionId;

    @Column(name = "source_url", length = 512)
    private String sourceUrl;

    @Lob
    @Column(name = "interests_summary", columnDefinition = "LONGTEXT")
    private String interestsSummary;

    @Lob
    @Column(name = "tags_json", columnDefinition = "LONGTEXT")
    private String tagsJson;

    @Lob
    @Column(name = "custom_attributes_json", columnDefinition = "LONGTEXT")
    private String customAttributesJson;

    @Lob
    @Column(name = "notes", columnDefinition = "LONGTEXT")
    private String notes;

    @Column(name = "message_count", nullable = false)
    private int messageCount;

    @Column(name = "last_message_preview", length = 500)
    private String lastMessagePreview;

    @Column(name = "last_interaction_at")
    private Instant lastInteractionAt;

    @Column(name = "consent_given", nullable = false)
    private boolean consentGiven;

    @Column(name = "consent_at")
    private Instant consentAt;

    @Column(name = "consent_source", length = 64)
    private String consentSource;

    @Column(name = "retention_expires_at")
    private Instant retentionExpiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Customer() {
    }

    public Customer(String ownerId, CustomerSourceChannel sourceChannel) {
        this.id = UUID.randomUUID().toString();
        this.ownerId = ownerId;
        this.sourceChannel = sourceChannel == null ? CustomerSourceChannel.MANUAL : sourceChannel;
        this.leadStatus = CustomerLeadStatus.NEW;
        this.messageCount = 0;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (id == null) {
            id = UUID.randomUUID().toString();
        }
        if (leadStatus == null) {
            leadStatus = CustomerLeadStatus.NEW;
        }
        if (sourceChannel == null) {
            sourceChannel = CustomerSourceChannel.MANUAL;
        }
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public void touch() {
        this.updatedAt = Instant.now();
    }

    public void incrementMessageCount() {
        this.messageCount++;
    }

    public String getId() {
        return id;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public String getExternalId() {
        return externalId;
    }

    public void setExternalId(String externalId) {
        this.externalId = externalId;
    }

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getCompany() {
        return company;
    }

    public void setCompany(String company) {
        this.company = company;
    }

    public String getCountry() {
        return country;
    }

    public void setCountry(String country) {
        this.country = country;
    }

    public CustomerLeadStatus getLeadStatus() {
        return leadStatus;
    }

    public void setLeadStatus(CustomerLeadStatus leadStatus) {
        if (leadStatus != null) {
            this.leadStatus = leadStatus;
        }
    }

    public CustomerSourceChannel getSourceChannel() {
        return sourceChannel;
    }

    public void setSourceChannel(CustomerSourceChannel sourceChannel) {
        if (sourceChannel != null) {
            this.sourceChannel = sourceChannel;
        }
    }

    public String getSourceBotId() {
        return sourceBotId;
    }

    public void setSourceBotId(String sourceBotId) {
        this.sourceBotId = sourceBotId;
    }

    public String getSourceSessionId() {
        return sourceSessionId;
    }

    public void setSourceSessionId(String sourceSessionId) {
        this.sourceSessionId = sourceSessionId;
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    public void setSourceUrl(String sourceUrl) {
        this.sourceUrl = sourceUrl;
    }

    public String getInterestsSummary() {
        return interestsSummary;
    }

    public void setInterestsSummary(String interestsSummary) {
        this.interestsSummary = interestsSummary;
    }

    public String getTagsJson() {
        return tagsJson;
    }

    public void setTagsJson(String tagsJson) {
        this.tagsJson = tagsJson;
    }

    public String getCustomAttributesJson() {
        return customAttributesJson;
    }

    public void setCustomAttributesJson(String customAttributesJson) {
        this.customAttributesJson = customAttributesJson;
    }

    public String getNotes() {
        return notes;
    }

    public void setNotes(String notes) {
        this.notes = notes;
    }

    public int getMessageCount() {
        return messageCount;
    }

    public void setMessageCount(int messageCount) {
        this.messageCount = Math.max(0, messageCount);
    }

    public String getLastMessagePreview() {
        return lastMessagePreview;
    }

    public void setLastMessagePreview(String lastMessagePreview) {
        this.lastMessagePreview = lastMessagePreview;
    }

    public Instant getLastInteractionAt() {
        return lastInteractionAt;
    }

    public void setLastInteractionAt(Instant lastInteractionAt) {
        this.lastInteractionAt = lastInteractionAt;
    }

    public boolean isConsentGiven() {
        return consentGiven;
    }

    public void setConsentGiven(boolean consentGiven) {
        this.consentGiven = consentGiven;
    }

    public Instant getConsentAt() {
        return consentAt;
    }

    public void setConsentAt(Instant consentAt) {
        this.consentAt = consentAt;
    }

    public String getConsentSource() {
        return consentSource;
    }

    public void setConsentSource(String consentSource) {
        this.consentSource = consentSource;
    }

    public Instant getRetentionExpiresAt() {
        return retentionExpiresAt;
    }

    public void setRetentionExpiresAt(Instant retentionExpiresAt) {
        this.retentionExpiresAt = retentionExpiresAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
