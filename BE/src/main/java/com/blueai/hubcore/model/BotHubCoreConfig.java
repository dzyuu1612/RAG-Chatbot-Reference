package com.blueai.hubcore.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "bot_hubcore_configs")
public class BotHubCoreConfig {

    public static final String DEFAULT_AUTH_HEADER = "X-Api-Key";
    public static final String DEFAULT_ENDPOINT_PATH = "/api/v1/context";
    public static final int DEFAULT_MAX_RECORDS = 20;
    public static final int DEFAULT_TIMEOUT_MS = 5000;

    @Id
    @Column(name = "bot_id", length = 36, nullable = false, updatable = false, columnDefinition = "char(36)")
    private String botId;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "hubcore_url", length = 512)
    private String hubCoreUrl;

    @Column(name = "encrypted_api_key", columnDefinition = "longtext")
    private String encryptedApiKey;

    @Column(name = "api_key_hint", length = 32)
    private String apiKeyHint;

    @Column(name = "auth_header_name", length = 64, nullable = false)
    private String authHeaderName = DEFAULT_AUTH_HEADER;

    @Column(name = "endpoint_path", length = 255, nullable = false)
    private String endpointPath = DEFAULT_ENDPOINT_PATH;

    @Column(name = "allowed_scopes_json", columnDefinition = "longtext")
    private String allowedScopesJson;

    @Column(name = "allowed_fields_json", columnDefinition = "longtext")
    private String allowedFieldsJson;

    @Column(name = "blocked_fields_json", columnDefinition = "longtext")
    private String blockedFieldsJson;

    @Column(name = "max_records", nullable = false)
    private int maxRecords = DEFAULT_MAX_RECORDS;

    @Column(name = "timeout_ms", nullable = false)
    private int timeoutMs = DEFAULT_TIMEOUT_MS;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected BotHubCoreConfig() {
    }

    public BotHubCoreConfig(String botId) {
        this.botId = botId;
        this.enabled = false;
        this.authHeaderName = DEFAULT_AUTH_HEADER;
        this.endpointPath = DEFAULT_ENDPOINT_PATH;
        this.maxRecords = DEFAULT_MAX_RECORDS;
        this.timeoutMs = DEFAULT_TIMEOUT_MS;
        this.updatedAt = Instant.now();
    }

    @PrePersist
    @PreUpdate
    void touch() {
        if (authHeaderName == null || authHeaderName.isBlank()) {
            authHeaderName = DEFAULT_AUTH_HEADER;
        }
        if (endpointPath == null || endpointPath.isBlank()) {
            endpointPath = DEFAULT_ENDPOINT_PATH;
        }
        if (maxRecords <= 0) {
            maxRecords = DEFAULT_MAX_RECORDS;
        }
        if (timeoutMs <= 0) {
            timeoutMs = DEFAULT_TIMEOUT_MS;
        }
        updatedAt = Instant.now();
    }

    public void updateConfiguration(
            boolean enabled,
            String hubCoreUrl,
            String encryptedApiKey,
            String apiKeyHint,
            String authHeaderName,
            String endpointPath,
            String allowedScopesJson,
            String allowedFieldsJson,
            String blockedFieldsJson,
            int maxRecords,
            int timeoutMs
    ) {
        this.enabled = enabled;
        this.hubCoreUrl = hubCoreUrl;
        this.encryptedApiKey = encryptedApiKey;
        this.apiKeyHint = apiKeyHint;
        this.authHeaderName = authHeaderName;
        this.endpointPath = endpointPath;
        this.allowedScopesJson = allowedScopesJson;
        this.allowedFieldsJson = allowedFieldsJson;
        this.blockedFieldsJson = blockedFieldsJson;
        this.maxRecords = maxRecords;
        this.timeoutMs = timeoutMs;
        this.updatedAt = Instant.now();
    }

    public String getBotId() {
        return botId;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String getHubCoreUrl() {
        return hubCoreUrl;
    }

    public String getEncryptedApiKey() {
        return encryptedApiKey;
    }

    public String getApiKeyHint() {
        return apiKeyHint;
    }

    public String getAuthHeaderName() {
        return authHeaderName;
    }

    public String getEndpointPath() {
        return endpointPath;
    }

    public String getAllowedScopesJson() {
        return allowedScopesJson;
    }

    public String getAllowedFieldsJson() {
        return allowedFieldsJson;
    }

    public String getBlockedFieldsJson() {
        return blockedFieldsJson;
    }

    public int getMaxRecords() {
        return maxRecords;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public String toString() {
        return "BotHubCoreConfig[botId=" + botId + ", enabled=" + enabled + ", hubCoreUrl=" + hubCoreUrl + "]";
    }
}
