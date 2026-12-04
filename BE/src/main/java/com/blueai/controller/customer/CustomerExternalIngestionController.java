package com.blueai.controller.customer;

import com.blueai.model.customer.CustomerIngestionPrincipal;
import com.blueai.service.customer.CustomerExternalIngestionService;
import com.blueai.view.customer.BatchExternalCustomerIngestRequest;
import com.blueai.view.customer.BatchExternalCustomerIngestResponse;
import com.blueai.view.customer.CustomerView;
import com.blueai.view.customer.ExternalCustomerIngestRequest;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/external/customers")
public class CustomerExternalIngestionController {

    private final CustomerExternalIngestionService ingestionService;

    public CustomerExternalIngestionController(CustomerExternalIngestionService ingestionService) {
        this.ingestionService = ingestionService;
    }

    @PostMapping
    public CustomerView ingestSingle(
            @AuthenticationPrincipal CustomerIngestionPrincipal principal,
            @Valid @RequestBody ExternalCustomerIngestRequest request
    ) {
        return ingestionService.ingestSingle(principal, request);
    }

    @PostMapping("/batch")
    public BatchExternalCustomerIngestResponse ingestBatch(
            @AuthenticationPrincipal CustomerIngestionPrincipal principal,
            @Valid @RequestBody BatchExternalCustomerIngestRequest request
    ) {
        return ingestionService.ingestBatch(principal, request);
    }

    @GetMapping("/{externalId}")
    public CustomerView getByExternalId(
            @AuthenticationPrincipal CustomerIngestionPrincipal principal,
            @PathVariable("externalId") String externalId
    ) {
        return ingestionService.getByExternalId(principal, externalId);
    }
}
