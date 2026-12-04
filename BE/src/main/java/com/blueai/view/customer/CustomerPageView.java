package com.blueai.view.customer;

import java.util.List;

public record CustomerPageView(
        List<CustomerView> items,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public CustomerPageView {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
