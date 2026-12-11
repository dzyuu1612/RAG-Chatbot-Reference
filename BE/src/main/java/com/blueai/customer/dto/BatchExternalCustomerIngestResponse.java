package com.blueai.customer.dto;

import java.util.List;

public record BatchExternalCustomerIngestResponse(
        int processed,
        int created,
        int updated,
        List<CustomerView> customers
) {
    public BatchExternalCustomerIngestResponse {
        customers = customers == null ? List.of() : List.copyOf(customers);
    }
}
