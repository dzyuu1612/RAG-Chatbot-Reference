package com.blueai.view.hubcore;

import jakarta.validation.constraints.Size;

import java.util.List;

public record HubCoreTestPreviewRequest(
        Boolean enabled,
        @Size(max = 512) String hubCoreUrl,
        @Size(max = 2048) String apiKey,
        Boolean clearApiKey,
        @Size(max = 64) String authHeaderName,
        @Size(max = 255) String endpointPath,
        @Size(max = 50) List<@Size(max = 120) String> allowedScopes,
        @Size(max = 200) List<@Size(max = 120) String> allowedFields,
        @Size(max = 200) List<@Size(max = 120) String> blockedFields,
        Integer maxRecords,
        Integer timeoutMs,
        @Size(max = 500) String sampleQuery
) {
    @Override
    public String toString() {
        return "HubCoreTestPreviewRequest[hubCoreUrl=" + hubCoreUrl + ", sampleQuery=" + sampleQuery + ", apiKey=[REDACTED]]";
    }
}
