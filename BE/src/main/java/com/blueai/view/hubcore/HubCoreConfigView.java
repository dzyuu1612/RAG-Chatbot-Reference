package com.blueai.view.hubcore;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

public record HubCoreConfigView(
        String botId,
        boolean enabled,
        String hubCoreUrl,
        boolean apiKeyConfigured,
        @JsonInclude(JsonInclude.Include.ALWAYS) String apiKeyHint,
        String authHeaderName,
        String endpointPath,
        List<String> allowedScopes,
        List<String> allowedFields,
        List<String> blockedFields,
        int maxRecords,
        int timeoutMs,
        @JsonInclude(JsonInclude.Include.ALWAYS) Instant updatedAt
) {
    public HubCoreConfigView {
        hubCoreUrl = hubCoreUrl == null ? "" : hubCoreUrl;
        authHeaderName = (authHeaderName == null || authHeaderName.isBlank()) ? "X-Api-Key" : authHeaderName;
        endpointPath = (endpointPath == null || endpointPath.isBlank()) ? "/api/v1/context" : endpointPath;
        allowedScopes = allowedScopes == null ? List.of() : List.copyOf(allowedScopes);
        allowedFields = allowedFields == null ? List.of() : List.copyOf(allowedFields);
        blockedFields = blockedFields == null ? List.of() : List.copyOf(blockedFields);
    }
}
