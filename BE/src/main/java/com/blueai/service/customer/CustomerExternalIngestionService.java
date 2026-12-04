package com.blueai.service.customer;

import com.blueai.config.auth.ApiException;
import com.blueai.model.customer.CustomerIngestionPrincipal;
import com.blueai.model.customer.CustomerSourceChannel;
import com.blueai.service.customer.CustomerAttributeExtractorService.ExtractedCustomerAttributes;
import com.blueai.service.customer.CustomerService.CaptureCommand;
import com.blueai.service.customer.CustomerService.UpsertResult;
import com.blueai.view.customer.BatchExternalCustomerIngestRequest;
import com.blueai.view.customer.BatchExternalCustomerIngestResponse;
import com.blueai.view.customer.CustomerView;
import com.blueai.view.customer.CustomerViewerTokenResponse;
import com.blueai.view.customer.ExternalCustomerIngestRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class CustomerExternalIngestionService {

    private final CustomerService customerService;
    private final CustomerKeyService keyService;
    private final CustomerAttributeExtractorService extractorService;
    private final CustomerJsonCodec jsonCodec;

    public CustomerExternalIngestionService(
            CustomerService customerService,
            CustomerKeyService keyService,
            CustomerAttributeExtractorService extractorService,
            CustomerJsonCodec jsonCodec
    ) {
        this.customerService = customerService;
        this.keyService = keyService;
        this.extractorService = extractorService;
        this.jsonCodec = jsonCodec;
    }

    @Transactional
    public CustomerView ingestSingle(CustomerIngestionPrincipal principal, ExternalCustomerIngestRequest request) {
        return ingestInternal(principal.ownerId(), request).view();
    }

    @Transactional
    public BatchExternalCustomerIngestResponse ingestBatch(
            CustomerIngestionPrincipal principal,
            BatchExternalCustomerIngestRequest request
    ) {
        int createdCount = 0;
        int updatedCount = 0;
        List<CustomerView> results = new ArrayList<>(request.items().size());

        for (ExternalCustomerIngestRequest item : request.items()) {
            UpsertResult outcome = ingestInternal(principal.ownerId(), item);
            if (outcome.created()) {
                createdCount++;
            } else {
                updatedCount++;
            }
            results.add(outcome.view());
        }

        return new BatchExternalCustomerIngestResponse(
                results.size(),
                createdCount,
                updatedCount,
                results
        );
    }

    @Transactional
    public CustomerView getByExternalId(CustomerIngestionPrincipal principal, String externalId) {
        return getByExternalId(principal, externalId, null);
    }

    @Transactional
    public CustomerView getByExternalId(CustomerIngestionPrincipal principal, String externalId, String ipAddress) {
        return customerService.getByExternalId(
                principal.ownerId(),
                externalId,
                CustomerPiiAuditService.ACTION_EXTERNAL_VIEW_PROFILE,
                "EXTERNAL_API",
                ipAddress
        );
    }

    @Transactional
    public CustomerViewerTokenResponse mintViewerToken(
            CustomerIngestionPrincipal principal,
            String externalId,
            Integer ttlSeconds
    ) {
        return mintViewerToken(principal, externalId, ttlSeconds, null);
    }

    @Transactional
    public CustomerViewerTokenResponse mintViewerToken(
            CustomerIngestionPrincipal principal,
            String externalId,
            Integer ttlSeconds,
            String ipAddress
    ) {
        return keyService.mintViewerTokenForPrincipal(
                principal.keyId(),
                principal.ownerId(),
                externalId,
                ttlSeconds,
                ipAddress
        );
    }

    private UpsertResult ingestInternal(String ownerId, ExternalCustomerIngestRequest request) {
        if (request == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INGEST_PAYLOAD", "Customer ingest item cannot be null.");
        }
        jsonCodec.validateCustomAttributesSize(request.customAttributes());
        ExtractedCustomerAttributes extracted = extractorService.extract(request.message(), request.customAttributes());

        String externalId = firstNonBlank(request.externalId(), extracted.externalId());
        String fullName = firstNonBlank(request.fullName(), extracted.fullName());
        String email = firstNonBlank(
                hasText(request.email()) ? extractorService.normalizeEmail(request.email()) : null,
                extracted.email()
        );
        if (hasText(request.email()) && email == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CUSTOMER_EMAIL", "Invalid email format: " + request.email());
        }
        String phone = firstNonBlank(
                hasText(request.phone()) ? extractorService.normalizePhone(request.phone()) : null,
                extracted.phone()
        );
        if (hasText(request.phone()) && phone == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CUSTOMER_PHONE", "Invalid phone format: " + request.phone());
        }
        String company = firstNonBlank(request.company(), extracted.company());
        String country = firstNonBlank(request.country(), extracted.country());
        String interests = firstNonBlank(request.interestsSummary(), extracted.interestsSummary());

        if (!hasText(externalId) && !hasText(email) && !hasText(phone) && !hasText(fullName) && !hasText(request.message())) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_INGEST_PAYLOAD",
                    "At least one of externalId, email, phone, fullName, or message is required."
            );
        }

        CustomerSourceChannel channel = request.sourceChannel() != null
                ? request.sourceChannel()
                : CustomerSourceChannel.EXTERNAL_API;

        Map<String, Object> mergedCustomAttrs = new LinkedHashMap<>(extracted.customAttributes());
        if (request.customAttributes() != null) {
            mergedCustomAttrs.putAll(request.customAttributes());
        }

        Map<String, String> extractedFields = new LinkedHashMap<>(extracted.extractedFields());
        putIfPresent(extractedFields, "externalId", externalId);
        putIfPresent(extractedFields, "fullName", fullName);
        putIfPresent(extractedFields, "email", email);
        putIfPresent(extractedFields, "phone", phone);
        putIfPresent(extractedFields, "company", company);
        putIfPresent(extractedFields, "country", country);

        String consentSource = hasText(request.consentSource())
                ? request.consentSource().trim()
                : (Boolean.TRUE.equals(request.consentGiven()) ? channel.name() : null);

        boolean hasMessage = hasText(request.message());
        return customerService.upsertCustomer(new CaptureCommand(
                ownerId,
                externalId,
                fullName,
                email,
                phone,
                company,
                country,
                request.leadStatus(),
                channel,
                null,
                null,
                request.sourceUrl(),
                interests,
                request.tags(),
                mergedCustomAttrs,
                request.notes(),
                request.message(),
                null,
                extractedFields,
                hasMessage,
                request.consentGiven(),
                consentSource,
                request.retentionExpiresAt()
        ));
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String firstNonBlank(String primary, String fallback) {
        return hasText(primary) ? primary.trim() : (hasText(fallback) ? fallback.trim() : null);
    }

    private static void putIfPresent(Map<String, String> target, String key, String value) {
        if (hasText(value)) {
            target.put(key, value);
        }
    }
}
