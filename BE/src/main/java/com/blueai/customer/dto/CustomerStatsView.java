package com.blueai.customer.dto;

public record CustomerStatsView(
        long totalCustomers,
        long fromWidgetChat,
        long fromExternalSystems,
        long fromWebsiteEmbed,
        long qualifiedLeads,
        long withVerifiedContact
) {
}
