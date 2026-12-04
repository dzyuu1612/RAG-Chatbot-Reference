package com.blueai.service.customer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class CustomerRetentionScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(CustomerRetentionScheduler.class);

    private final CustomerService customerService;
    private final boolean retentionCleanupEnabled;
    private final int batchSize;

    public CustomerRetentionScheduler(
            CustomerService customerService,
            @Value("${app.customers.retention-cleanup-enabled:true}") boolean retentionCleanupEnabled,
            @Value("${app.customers.retention-cleanup-batch-size:200}") int batchSize
    ) {
        this.customerService = customerService;
        this.retentionCleanupEnabled = retentionCleanupEnabled;
        this.batchSize = Math.min(1000, Math.max(1, batchSize));
    }

    @Scheduled(
            fixedDelayString = "${app.customers.retention-cleanup-interval-ms:3600000}",
            initialDelayString = "${app.customers.retention-cleanup-initial-delay-ms:60000}"
    )
    public int runScheduledCleanup() {
        if (!retentionCleanupEnabled) {
            return 0;
        }
        int purged = customerService.purgeExpiredCustomers(Instant.now(), batchSize);
        if (purged > 0) {
            LOGGER.info("PDPA/GDPR retention scheduler purged {} expired customer record(s).", purged);
        }
        return purged;
    }
}
