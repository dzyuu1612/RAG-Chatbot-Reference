package com.blueai.view.customer;

import java.util.List;

public record CustomerDetailView(
        CustomerView customer,
        List<CustomerInteractionView> interactions
) {
    public CustomerDetailView {
        interactions = interactions == null ? List.of() : List.copyOf(interactions);
    }
}
