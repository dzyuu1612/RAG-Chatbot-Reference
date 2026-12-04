package com.blueai.controller.customer;

import com.blueai.service.customer.CustomerKeyService;
import com.blueai.view.customer.CreateCustomerIngestionKeyRequest;
import com.blueai.view.customer.CreateCustomerIngestionKeyResponse;
import com.blueai.view.customer.CreateCustomerViewerTokenRequest;
import com.blueai.view.customer.CustomerIngestionKeyView;
import com.blueai.view.customer.CustomerViewerTokenResponse;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/customers/keys")
public class CustomerIngestionKeyController {

    private final CustomerKeyService keyService;

    public CustomerIngestionKeyController(CustomerKeyService keyService) {
        this.keyService = keyService;
    }

    @GetMapping
    public List<CustomerIngestionKeyView> list(@AuthenticationPrincipal Jwt jwt) {
        return keyService.listKeys(jwt.getSubject());
    }

    @PostMapping
    public ResponseEntity<CreateCustomerIngestionKeyResponse> create(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateCustomerIngestionKeyRequest request
    ) {
        CreateCustomerIngestionKeyResponse created = keyService.createKey(jwt.getSubject(), request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(created);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("id") String id
    ) {
        keyService.deleteKey(jwt.getSubject(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{keyId}/viewer-token")
    public ResponseEntity<CustomerViewerTokenResponse> createViewerToken(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("keyId") String keyId,
            @Valid @RequestBody CreateCustomerViewerTokenRequest request
    ) {
        CustomerViewerTokenResponse minted = keyService.mintViewerTokenForOwner(jwt.getSubject(), keyId, request);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(minted);
    }
}
