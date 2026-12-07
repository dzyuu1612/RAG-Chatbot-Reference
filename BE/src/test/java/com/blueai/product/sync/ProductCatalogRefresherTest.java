package com.blueai.product.sync;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.config.ProductProperties;
import com.blueai.auth.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProductCatalogRefresherTest {
    private final ProductCatalogService catalog = mock(ProductCatalogService.class);
    private final ProductProperties properties = new ProductProperties();
    private final List<Long> sleptMillis = new ArrayList<>();
    private final ProductCatalogRefresher refresher = new ProductCatalogRefresher(catalog, properties, sleptMillis::add);

    @Test void doesNotCallPartnerWithoutConfiguration() {
        refresher.refresh();
        verifyNoInteractions(catalog);
        assertThat(sleptMillis).isEmpty();
    }
    @Test void refreshesConfiguredCatalogueAndSurvivesUpstreamFailure() {
        properties.setApiKey("test-key");
        when(catalog.sync()).thenThrow(new ApiException(HttpStatus.BAD_GATEWAY,"PRODUCT_UPSTREAM_IP_FORBIDDEN","private diagnostics"));
        assertThatCode(refresher::refresh).doesNotThrowAnyException();
        verify(catalog, times(3)).sync();
        assertThat(sleptMillis).containsExactly(90_000L, 90_000L);
    }
    @Test void retriesTransientFailuresAndSucceedsWithinMaxAttempts() {
        properties.setApiKey("test-key");
        properties.setSyncRetryAttempts(3);
        properties.setSyncRetryDelay(Duration.ofSeconds(45));
        when(catalog.sync())
                .thenThrow(new ApiException(HttpStatus.BAD_GATEWAY, "PRODUCT_UPSTREAM_TIMEOUT", "upstream timeout"))
                .thenThrow(new RuntimeException("transient network error"))
                .thenReturn(new ProductCatalogService.Summary(12, Instant.now(), true, "https://api.sandbox.bluesim.com.vn/api/open/v1", false));

        assertThatCode(refresher::refresh).doesNotThrowAnyException();

        verify(catalog, times(3)).sync();
        assertThat(sleptMillis).containsExactly(45_000L, 45_000L);
    }
    @Test void stopsAfterMaxAttemptsAndAppliesMinimumDelayFloor() {
        properties.setApiKey("test-key");
        properties.setSyncRetryAttempts(2);
        properties.setSyncRetryDelay(Duration.ofMillis(10));
        when(catalog.sync()).thenThrow(new ApiException(HttpStatus.BAD_GATEWAY, "PRODUCT_SYNC_FAILED", "sync failed"));

        assertThatCode(refresher::refresh).doesNotThrowAnyException();

        verify(catalog, times(2)).sync();
        assertThat(sleptMillis).containsExactly(100L);
    }
    @Test void stopsImmediatelyWithoutSleepingOnNonRetryableApiExceptionCodes() {
        properties.setApiKey("test-key");
        properties.setSyncRetryAttempts(3);
        for (String code : List.of("PRODUCTS_NOT_CONFIGURED", "PRODUCT_SOURCE_CHANGED", "PRODUCT_SYNC_RUNNING")) {
            reset(catalog);
            sleptMillis.clear();
            when(catalog.sync()).thenThrow(new ApiException(HttpStatus.CONFLICT, code, "non-retryable"));

            assertThatCode(refresher::refresh).doesNotThrowAnyException();

            verify(catalog, times(1)).sync();
            assertThat(sleptMillis).isEmpty();
        }
    }
}
