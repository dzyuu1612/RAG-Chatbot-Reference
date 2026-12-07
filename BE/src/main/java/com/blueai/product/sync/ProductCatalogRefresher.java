package com.blueai.product.sync;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.config.ProductProperties;
import com.blueai.auth.exception.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongConsumer;

@Component
@ConditionalOnProperty(name="app.products.auto-sync-enabled", havingValue="true")
public class ProductCatalogRefresher {
    private static final Logger log = LoggerFactory.getLogger(ProductCatalogRefresher.class);
    private static final Set<String> NON_RETRYABLE_CODES = Set.of(
            "PRODUCTS_NOT_CONFIGURED",
            "PRODUCT_SOURCE_CHANGED",
            "PRODUCT_SYNC_RUNNING"
    );
    private final ProductCatalogService catalog;
    private final ProductProperties properties;
    private final LongConsumer sleeper;

    @Autowired
    public ProductCatalogRefresher(ProductCatalogService catalog, ProductProperties properties) {
        this(catalog, properties, ProductCatalogRefresher::sleepQuietly);
    }

    public ProductCatalogRefresher(ProductCatalogService catalog, ProductProperties properties, LongConsumer sleeper) {
        this.catalog = catalog;
        this.properties = properties;
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    }

    private static void sleepQuietly(long delayMillis) {
        try {
            Thread.sleep(delayMillis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    @Async
    @Scheduled(initialDelayString="${app.products.initial-delay:10s}", fixedDelayString="${app.products.refresh-interval:15m}")
    public void refresh() {
        if (!properties.configured()) return;
        int maxAttempts = Math.max(1, properties.getSyncRetryAttempts());
        long delayMillis = properties.getSyncRetryDelay() == null
                ? 100L
                : Math.max(100L, properties.getSyncRetryDelay().toMillis());
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                var summary = catalog.sync();
                log.info("Product catalogue refreshed: {} available products", summary.available());
                return;
            } catch (ApiException ex) {
                // Never log upstream bodies, credentials, or exception chains.
                String code = ex.getCode();
                log.warn("Product catalogue refresh skipped/failed (attempt {}/{}): {}", attempt, maxAttempts, code);
                if (code != null && NON_RETRYABLE_CODES.contains(code)) {
                    return;
                }
            } catch (RuntimeException ex) {
                log.warn("Product catalogue refresh failed (attempt {}/{}): {}", attempt, maxAttempts, ex.getClass().getSimpleName());
            }
            if (attempt < maxAttempts) {
                sleeper.accept(delayMillis);
                if (Thread.currentThread().isInterrupted()) {
                    return;
                }
            }
        }
        log.warn("Product catalogue refresh failed after {} attempt(s); retaining the previous catalogue", maxAttempts);
    }
}
