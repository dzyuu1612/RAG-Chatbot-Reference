package com.blueai.hubcore.model;

import java.util.List;

/**
 * Immutable HubCore connector & data governance policy pinned into a published BotSnapshot.
 */
public record HubCoreReleasePolicy(
        boolean enabled,
        String hubCoreUrl,
        String encryptedApiKey,
        String authHeaderName,
        String endpointPath,
        List<String> allowedScopes,
        List<String> allowedFields,
        List<String> blockedFields,
        int maxRecords,
        int timeoutMs
) {
    public HubCoreReleasePolicy {
        authHeaderName = (authHeaderName == null || authHeaderName.isBlank())
                ? BotHubCoreConfig.DEFAULT_AUTH_HEADER
                : authHeaderName.trim();
        endpointPath = (endpointPath == null || endpointPath.isBlank())
                ? BotHubCoreConfig.DEFAULT_ENDPOINT_PATH
                : endpointPath.trim();
        allowedScopes = allowedScopes == null ? List.of() : List.copyOf(allowedScopes);
        allowedFields = allowedFields == null ? List.of() : List.copyOf(allowedFields);
        blockedFields = blockedFields == null ? List.of() : List.copyOf(blockedFields);
        maxRecords = maxRecords <= 0
                ? BotHubCoreConfig.DEFAULT_MAX_RECORDS
                : Math.min(100, Math.max(1, maxRecords));
        timeoutMs = timeoutMs <= 0
                ? BotHubCoreConfig.DEFAULT_TIMEOUT_MS
                : Math.min(15_000, Math.max(500, timeoutMs));
    }

    public static HubCoreReleasePolicy disabled() {
        return new HubCoreReleasePolicy(
                false,
                null,
                null,
                BotHubCoreConfig.DEFAULT_AUTH_HEADER,
                BotHubCoreConfig.DEFAULT_ENDPOINT_PATH,
                List.of(),
                List.of(),
                List.of(),
                BotHubCoreConfig.DEFAULT_MAX_RECORDS,
                BotHubCoreConfig.DEFAULT_TIMEOUT_MS
        );
    }

    @Override
    public String toString() {
        return "HubCoreReleasePolicy[enabled=" + enabled
                + ", hubCoreUrl=" + hubCoreUrl
                + ", apiKeyConfigured=" + (encryptedApiKey != null && !encryptedApiKey.isBlank())
                + ", authHeaderName=" + authHeaderName
                + ", endpointPath=" + endpointPath
                + ", maxRecords=" + maxRecords
                + ", timeoutMs=" + timeoutMs + "]";
    }
}
