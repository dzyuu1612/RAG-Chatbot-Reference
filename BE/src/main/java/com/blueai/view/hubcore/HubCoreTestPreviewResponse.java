package com.blueai.view.hubcore;

import java.util.List;
import java.util.Map;

public record HubCoreTestPreviewResponse(
        boolean reachable,
        int statusCode,
        long latencyMs,
        int totalRawRecords,
        int returnedRecords,
        List<String> strippedFields,
        List<Map<String, Object>> filteredDataPreview,
        String message
) {
    public HubCoreTestPreviewResponse {
        strippedFields = strippedFields == null ? List.of() : List.copyOf(strippedFields);
        filteredDataPreview = filteredDataPreview == null ? List.of() : List.copyOf(filteredDataPreview);
        message = message == null ? "" : message;
    }
}
