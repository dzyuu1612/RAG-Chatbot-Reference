package com.blueai.view.customer;

import java.time.Instant;
import java.util.Map;

public record CustomerInteractionView(
        String id,
        String channel,
        String sessionId,
        String role,
        String content,
        Map<String, String> extractedFields,
        Instant createdAt
) {
    public CustomerInteractionView {
        extractedFields = extractedFields == null ? Map.of() : Map.copyOf(extractedFields);
    }
}
