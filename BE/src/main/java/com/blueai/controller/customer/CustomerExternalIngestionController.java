package com.blueai.controller.customer;

import com.blueai.model.customer.CustomerIngestionPrincipal;
import com.blueai.service.customer.CustomerExternalIngestionService;
import com.blueai.service.studio.WidgetClientAddressResolver;
import com.blueai.service.studio.WidgetRateLimiter;
import com.blueai.view.customer.BatchExternalCustomerIngestRequest;
import com.blueai.view.customer.BatchExternalCustomerIngestResponse;
import com.blueai.view.customer.CustomerView;
import com.blueai.view.customer.CustomerViewerTokenResponse;
import com.blueai.view.customer.ExternalCustomerIngestRequest;
import com.blueai.view.customer.MintExternalViewerTokenRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

@RestController
@RequestMapping("/api/v1/external/customers")
public class CustomerExternalIngestionController {

    private static final Duration RATE_LIMIT_WINDOW = Duration.ofMinutes(1);

    private final CustomerExternalIngestionService ingestionService;
    private final WidgetRateLimiter rateLimiter;
    private final WidgetClientAddressResolver clientAddressResolver;
    private final int maxSinglePerMinute;
    private final int maxBatchPerMinute;

    public CustomerExternalIngestionController(
            CustomerExternalIngestionService ingestionService,
            WidgetRateLimiter rateLimiter,
            WidgetClientAddressResolver clientAddressResolver,
            @Value("${app.customer.rate-limit.external-single-per-minute:120}") int maxSinglePerMinute,
            @Value("${app.customer.rate-limit.external-batch-per-minute:20}") int maxBatchPerMinute
    ) {
        this.ingestionService = ingestionService;
        this.rateLimiter = rateLimiter;
        this.clientAddressResolver = clientAddressResolver;
        this.maxSinglePerMinute = maxSinglePerMinute;
        this.maxBatchPerMinute = maxBatchPerMinute;
    }

    @PostMapping
    public CustomerView ingestSingle(
            @AuthenticationPrincipal CustomerIngestionPrincipal principal,
            @Valid @RequestBody ExternalCustomerIngestRequest request,
            HttpServletRequest httpRequest
    ) {
        checkSingleRateLimit(principal, httpRequest);
        return ingestionService.ingestSingle(principal, request);
    }

    @PostMapping("/batch")
    public BatchExternalCustomerIngestResponse ingestBatch(
            @AuthenticationPrincipal CustomerIngestionPrincipal principal,
            @Valid @RequestBody BatchExternalCustomerIngestRequest request,
            HttpServletRequest httpRequest
    ) {
        String clientKey = rateLimiter.clientKey(clientAddressResolver.resolve(httpRequest));
        rateLimiter.check(
                "cust-ext-batch-ip:" + clientKey,
                maxBatchPerMinute,
                RATE_LIMIT_WINDOW,
                "Too many batch customer ingestion requests from this address. Please try again later.",
                "CUSTOMER_RATE_LIMITED"
        );
        rateLimiter.check(
                "cust-ext-batch-key:" + principal.keyId(),
                maxBatchPerMinute,
                RATE_LIMIT_WINDOW,
                "Too many batch customer ingestion requests for this API key. Please try again later.",
                "CUSTOMER_RATE_LIMITED"
        );
        return ingestionService.ingestBatch(principal, request);
    }

    @GetMapping("/{externalId}")
    public CustomerView getByExternalId(
            @AuthenticationPrincipal CustomerIngestionPrincipal principal,
            @PathVariable("externalId") String externalId,
            HttpServletRequest httpRequest
    ) {
        checkSingleRateLimit(principal, httpRequest);
        return ingestionService.getByExternalId(principal, externalId, clientAddressResolver.resolve(httpRequest));
    }

    @PostMapping("/{externalId}/viewer-token")
    public ResponseEntity<CustomerViewerTokenResponse> mintViewerToken(
            @AuthenticationPrincipal CustomerIngestionPrincipal principal,
            @PathVariable("externalId") String externalId,
            @RequestBody(required = false) MintExternalViewerTokenRequest request,
            HttpServletRequest httpRequest
    ) {
        checkSingleRateLimit(principal, httpRequest);
        Integer ttlSeconds = request == null ? null : request.ttlSeconds();
        CustomerViewerTokenResponse minted = ingestionService.mintViewerToken(
                principal,
                externalId,
                ttlSeconds,
                clientAddressResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(minted);
    }

    private void checkSingleRateLimit(CustomerIngestionPrincipal principal, HttpServletRequest httpRequest) {
        String clientKey = rateLimiter.clientKey(clientAddressResolver.resolve(httpRequest));
        rateLimiter.check(
                "cust-ext-single-ip:" + clientKey,
                maxSinglePerMinute,
                RATE_LIMIT_WINDOW,
                "Too many external customer API requests from this address. Please try again later.",
                "CUSTOMER_RATE_LIMITED"
        );
        rateLimiter.check(
                "cust-ext-single-key:" + principal.keyId(),
                maxSinglePerMinute,
                RATE_LIMIT_WINDOW,
                "Too many external customer API requests for this API key. Please try again later.",
                "CUSTOMER_RATE_LIMITED"
        );
    }
}
