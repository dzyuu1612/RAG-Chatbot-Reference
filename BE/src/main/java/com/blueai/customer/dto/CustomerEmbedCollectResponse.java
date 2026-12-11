package com.blueai.customer.dto;

import com.blueai.customer.model.CustomerLeadStatus;
import com.blueai.customer.model.CustomerSourceChannel;

public record CustomerEmbedCollectResponse(
        boolean accepted,
        String id,
        String customerId,
        CustomerLeadStatus leadStatus,
        CustomerSourceChannel sourceChannel,
        String message
) {
}
