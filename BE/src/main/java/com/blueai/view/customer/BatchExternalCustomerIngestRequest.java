package com.blueai.view.customer;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

public record BatchExternalCustomerIngestRequest(
        @NotEmpty @Size(max = 500) List<@Valid ExternalCustomerIngestRequest> items
) {
    public BatchExternalCustomerIngestRequest {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
