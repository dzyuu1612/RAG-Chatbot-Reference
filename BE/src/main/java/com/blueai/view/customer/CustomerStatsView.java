package com.blueai.view.customer;

public record CustomerStatsView(
        long totalCustomers,
        long fromWidgetChat,
        long fromExternalSystems,
        long fromWebsiteEmbed,
        long qualifiedLeads,
        long withVerifiedContact
) {
}
