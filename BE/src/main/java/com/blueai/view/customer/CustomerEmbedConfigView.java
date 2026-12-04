package com.blueai.view.customer;

import java.util.List;

public record CustomerEmbedConfigView(
        String embedPublicKey,
        String name,
        boolean active,
        boolean allowEmbedRead,
        List<String> supportedModes,
        List<String> collectFields
) {
    public CustomerEmbedConfigView {
        supportedModes = supportedModes == null ? List.of() : List.copyOf(supportedModes);
        collectFields = collectFields == null ? List.of() : List.copyOf(collectFields);
    }
}
