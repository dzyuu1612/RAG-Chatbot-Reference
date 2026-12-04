package com.blueai.controller.customer;

import com.blueai.config.auth.ApiException;
import com.blueai.model.customer.CustomerLeadStatus;
import com.blueai.model.customer.CustomerSourceChannel;
import com.blueai.service.customer.CustomerService;
import com.blueai.service.studio.WidgetClientAddressResolver;
import com.blueai.view.customer.CustomerDetailView;
import com.blueai.view.customer.CustomerPageView;
import com.blueai.view.customer.CustomerPiiAuditLogView;
import com.blueai.view.customer.CustomerPurgeResponse;
import com.blueai.view.customer.CustomerStatsView;
import com.blueai.view.customer.CustomerView;
import com.blueai.view.customer.UpsertCustomerRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;

@RestController
@RequestMapping("/api/v1/customers")
public class CustomerController {

    private final CustomerService customerService;
    private final WidgetClientAddressResolver clientAddressResolver;

    public CustomerController(CustomerService customerService) {
        this(customerService, null);
    }

    @Autowired
    public CustomerController(
            CustomerService customerService,
            WidgetClientAddressResolver clientAddressResolver
    ) {
        this.customerService = customerService;
        this.clientAddressResolver = clientAddressResolver;
    }

    @GetMapping
    public CustomerPageView list(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "q", required = false) String query,
            @RequestParam(name = "leadStatus", required = false) String leadStatus,
            @RequestParam(name = "sourceChannel", required = false) String sourceChannel,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size,
            HttpServletRequest httpRequest
    ) {
        return customerService.listCustomers(
                jwt.getSubject(),
                jwt.getSubject(),
                query,
                parseLeadStatus(leadStatus),
                parseSourceChannel(sourceChannel),
                page,
                size,
                resolveClientIp(httpRequest)
        );
    }

    @GetMapping("/stats")
    public CustomerStatsView stats(@AuthenticationPrincipal Jwt jwt) {
        return customerService.getStats(jwt.getSubject());
    }

    @GetMapping("/pii-audit")
    public List<CustomerPiiAuditLogView> listWorkspacePiiAudit(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "limit", defaultValue = "50") int limit
    ) {
        return customerService.listOwnerPiiAuditLogs(jwt.getSubject(), limit);
    }

    @GetMapping("/{id}")
    public CustomerDetailView detail(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("id") String id,
            HttpServletRequest httpRequest
    ) {
        return customerService.getCustomerDetail(
                jwt.getSubject(),
                jwt.getSubject(),
                id,
                resolveClientIp(httpRequest)
        );
    }

    @GetMapping("/{customerId}/pii-audit")
    public List<CustomerPiiAuditLogView> customerPiiAudit(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("customerId") String customerId,
            @RequestParam(name = "limit", defaultValue = "50") int limit
    ) {
        return customerService.getCustomerPiiAuditLogs(jwt.getSubject(), customerId, limit);
    }

    @PostMapping
    public ResponseEntity<CustomerView> create(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody UpsertCustomerRequest request
    ) {
        CustomerView created = customerService.createCustomer(jwt.getSubject(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PutMapping("/{id}")
    public CustomerView update(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("id") String id,
            @Valid @RequestBody UpsertCustomerRequest request
    ) {
        return customerService.updateCustomer(jwt.getSubject(), id, request);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("id") String id
    ) {
        customerService.deleteCustomer(jwt.getSubject(), id);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{customerId}/purge")
    public ResponseEntity<CustomerPurgeResponse> purge(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("customerId") String customerId,
            HttpServletRequest httpRequest
    ) {
        CustomerPurgeResponse response = customerService.purgeCustomerForErasure(
                jwt.getSubject(),
                jwt.getSubject(),
                customerId,
                resolveClientIp(httpRequest)
        );
        return ResponseEntity.ok(response);
    }

    private String resolveClientIp(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        if (clientAddressResolver != null) {
            return clientAddressResolver.resolve(request);
        }
        return request.getRemoteAddr();
    }

    private static CustomerLeadStatus parseLeadStatus(String raw) {
        if (raw == null || raw.isBlank() || "ALL".equalsIgnoreCase(raw.trim())) {
            return null;
        }
        try {
            return CustomerLeadStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_LEAD_STATUS", "Invalid leadStatus filter: " + raw);
        }
    }

    private static CustomerSourceChannel parseSourceChannel(String raw) {
        if (raw == null || raw.isBlank() || "ALL".equalsIgnoreCase(raw.trim())) {
            return null;
        }
        try {
            return CustomerSourceChannel.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SOURCE_CHANNEL", "Invalid sourceChannel filter: " + raw);
        }
    }
}
