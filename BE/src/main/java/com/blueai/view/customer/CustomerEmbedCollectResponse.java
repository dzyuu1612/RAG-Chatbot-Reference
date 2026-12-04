package com.blueai.view.customer;

import com.blueai.model.customer.CustomerLeadStatus;
import com.blueai.model.customer.CustomerSourceChannel;

public record CustomerEmbedCollectResponse(
        boolean accepted,
        String id,
        String customerId,
        CustomerLeadStatus leadStatus,
        CustomerSourceChannel sourceChannel,
        String message
) {
}
