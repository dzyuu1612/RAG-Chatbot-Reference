package com.blueai.service.customer;

import com.blueai.config.auth.ApiException;
import com.blueai.model.customer.CustomerIngestionKey;
import com.blueai.model.customer.CustomerSourceChannel;
import com.blueai.service.customer.CustomerAttributeExtractorService.ExtractedCustomerAttributes;
import com.blueai.service.customer.CustomerService.CaptureCommand;
import com.blueai.service.customer.CustomerService.UpsertResult;
import com.blueai.service.studio.WidgetRateLimiter;
import com.blueai.view.customer.CustomerEmbedCollectRequest;
import com.blueai.view.customer.CustomerEmbedCollectResponse;
import com.blueai.view.customer.CustomerEmbedConfigView;
import com.blueai.view.customer.CustomerView;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class CustomerEmbedService {

    private static final List<String> COLLECT_FIELDS = List.of(
            "fullName", "email", "phone", "company", "country", "message"
    );
    private static final Duration RATE_LIMIT_WINDOW = Duration.ofMinutes(1);

    private final CustomerKeyService keyService;
    private final CustomerOriginValidator originValidator;
    private final CustomerService customerService;
    private final CustomerAttributeExtractorService extractorService;
    private final CustomerJsonCodec jsonCodec;
    private final WidgetRateLimiter rateLimiter;
    private final int maxCollectPerKeyPerMinute;
    private final boolean requireConsentOnEmbed;
    private final boolean requireEmbedAllowedOrigins;

    public CustomerEmbedService(
            CustomerKeyService keyService,
            CustomerOriginValidator originValidator,
            CustomerService customerService,
            CustomerAttributeExtractorService extractorService,
            CustomerJsonCodec jsonCodec,
            WidgetRateLimiter rateLimiter,
            int maxCollectPerKeyPerMinute
    ) {
        this(
                keyService,
                originValidator,
                customerService,
                extractorService,
                jsonCodec,
                rateLimiter,
                maxCollectPerKeyPerMinute,
                false,
                false
        );
    }

    public CustomerEmbedService(
            CustomerKeyService keyService,
            CustomerOriginValidator originValidator,
            CustomerService customerService,
            CustomerAttributeExtractorService extractorService,
            CustomerJsonCodec jsonCodec,
            WidgetRateLimiter rateLimiter,
            int maxCollectPerKeyPerMinute,
            boolean requireConsentOnEmbed
    ) {
        this(
                keyService,
                originValidator,
                customerService,
                extractorService,
                jsonCodec,
                rateLimiter,
                maxCollectPerKeyPerMinute,
                requireConsentOnEmbed,
                false
        );
    }

    @Autowired
    public CustomerEmbedService(
            CustomerKeyService keyService,
            CustomerOriginValidator originValidator,
            CustomerService customerService,
            CustomerAttributeExtractorService extractorService,
            CustomerJsonCodec jsonCodec,
            WidgetRateLimiter rateLimiter,
            @Value("${app.customer.rate-limit.embed-collect-per-key:120}") int maxCollectPerKeyPerMinute,
            @Value("${app.customers.require-consent-on-embed:false}") boolean requireConsentOnEmbed,
            @Value("${app.customers.require-embed-allowed-origins:false}") boolean requireEmbedAllowedOrigins
    ) {
        this.keyService = keyService;
        this.originValidator = originValidator;
        this.customerService = customerService;
        this.extractorService = extractorService;
        this.jsonCodec = jsonCodec;
        this.rateLimiter = rateLimiter;
        this.maxCollectPerKeyPerMinute = maxCollectPerKeyPerMinute;
        this.requireConsentOnEmbed = requireConsentOnEmbed;
        this.requireEmbedAllowedOrigins = requireEmbedAllowedOrigins;
    }

    @Transactional(readOnly = true)
    public CustomerEmbedConfigView getConfig(String embedPublicKey, String originHeader) {
        CustomerIngestionKey key = keyService.requireActiveEmbedKey(embedPublicKey);
        verifyEmbedOriginAllowlistConfigured(key);
        originValidator.verifyEmbedOriginAllowed(key.getAllowedOrigins(), originHeader);
        List<String> modes = key.isAllowEmbedRead()
                ? List.of("capture", "profile")
                : List.of("capture");
        return new CustomerEmbedConfigView(
                key.getEmbedPublicKey(),
                key.getName(),
                key.isActive(),
                key.isAllowEmbedRead(),
                modes,
                COLLECT_FIELDS
        );
    }

    @Transactional
    public CustomerEmbedCollectResponse collect(
            String embedPublicKey,
            String originHeader,
            String refererHeader,
            CustomerEmbedCollectRequest request
    ) {
        CustomerIngestionKey key = keyService.requireActiveEmbedKey(embedPublicKey);
        verifyEmbedOriginAllowlistConfigured(key);
        originValidator.verifyEmbedOriginAllowed(key.getAllowedOrigins(), originHeader);
        rateLimiter.check(
                "cust-embed-collect-key:" + key.getId(),
                maxCollectPerKeyPerMinute,
                RATE_LIMIT_WINDOW,
                "Too many customer lead submissions for this embed key. Please try again later.",
                "CUSTOMER_RATE_LIMITED"
        );
        if (request == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_EMBED_PAYLOAD", "Embed collect payload is required.");
        }
        if (requireConsentOnEmbed && !Boolean.TRUE.equals(request.consentGiven())) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "CONSENT_REQUIRED",
                    "Customer PDPA/GDPR consent is required before submitting personal data."
            );
        }
        jsonCodec.validateCustomAttributesSize(request.customAttributes());

        String textForExtraction = firstNonBlank(request.message(), request.interestsSummary());
        ExtractedCustomerAttributes extracted = extractorService.extract(textForExtraction, request.customAttributes());

        String externalId = firstNonBlank(request.externalId(), extracted.externalId());
        String fullName = firstNonBlank(request.fullName(), extracted.fullName());
        String email = firstNonBlank(
                hasText(request.email()) ? extractorService.normalizeEmail(request.email()) : null,
                extracted.email()
        );
        if (hasText(request.email()) && email == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CUSTOMER_EMAIL", "Invalid email format.");
        }
        String phone = firstNonBlank(
                hasText(request.phone()) ? extractorService.normalizePhone(request.phone()) : null,
                extracted.phone()
        );
        if (hasText(request.phone()) && phone == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CUSTOMER_PHONE", "Invalid phone number format.");
        }
        String company = firstNonBlank(request.company(), extracted.company());
        String country = firstNonBlank(request.country(), extracted.country());
        String interests = firstNonBlank(request.interestsSummary(), extracted.interestsSummary());
        String sourceUrl = firstNonBlank(request.sourceUrl(), firstNonBlank(refererHeader, originHeader));

        if (!hasText(externalId)
                && !hasText(fullName)
                && !hasText(email)
                && !hasText(phone)
                && !hasText(company)
                && !hasText(request.message())
                && !hasText(interests)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_EMBED_PAYLOAD",
                    "At least one contact, identity, or inquiry field is required."
            );
        }

        Map<String, Object> mergedAttrs = new LinkedHashMap<>(extracted.customAttributes());
        if (request.customAttributes() != null) {
            mergedAttrs.putAll(request.customAttributes());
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
                : (Boolean.TRUE.equals(request.consentGiven()) ? "EMBED_FORM" : null);

        String interactionMessage = firstNonBlank(request.message(), interests);
        UpsertResult result = customerService.upsertCustomer(new CaptureCommand(
                key.getOwnerId(),
                externalId,
                fullName,
                email,
                phone,
                company,
                country,
                null,
                CustomerSourceChannel.CUSTOMER_EMBED,
                null,
                null,
                sourceUrl,
                interests,
                request.tags(),
                mergedAttrs,
                request.notes(),
                interactionMessage,
                null,
                extractedFields,
                hasText(interactionMessage),
                request.consentGiven(),
                consentSource,
                request.retentionExpiresAt()
        ));

        keyService.touchKeyIfStale(key);
        return new CustomerEmbedCollectResponse(
                true,
                result.customer().getId(),
                result.customer().getId(),
                result.customer().getLeadStatus(),
                result.customer().getSourceChannel(),
                "Customer information captured successfully."
        );
    }

    public CustomerView getProfile(
            String embedPublicKey,
            String externalId,
            String rawViewerToken,
            String originHeader
    ) {
        return getProfile(embedPublicKey, externalId, rawViewerToken, originHeader, null);
    }

    public CustomerView getProfile(
            String embedPublicKey,
            String externalId,
            String rawViewerToken,
            String originHeader,
            String ipAddress
    ) {
        CustomerIngestionKey key = keyService.requireActiveEmbedKey(embedPublicKey);
        verifyEmbedOriginAllowlistConfigured(key);
        originValidator.verifyEmbedOriginAllowed(key.getAllowedOrigins(), originHeader);
        keyService.verifyEmbedViewerToken(key, externalId, rawViewerToken);
        return customerService.getByExternalId(
                key.getOwnerId(),
                externalId,
                CustomerPiiAuditService.ACTION_EMBED_VIEW_PROFILE,
                "CUSTOMER_EMBED",
                ipAddress
        );
    }

    private void verifyEmbedOriginAllowlistConfigured(CustomerIngestionKey key) {
        if (!requireEmbedAllowedOrigins) {
            return;
        }
        String configured = key.getAllowedOrigins();
        if (!hasText(configured)) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "EMBED_ORIGIN_ALLOWLIST_REQUIRED",
                    "Customer embed key must configure explicit Allowed Origins in production."
            );
        }
        for (String token : configured.split("[,;\\s]+")) {
            if ("*".equals(token.trim())) {
                throw new ApiException(
                        HttpStatus.FORBIDDEN,
                        "EMBED_ORIGIN_ALLOWLIST_REQUIRED",
                        "Wildcard '*' Allowed Origins is not permitted on customer embed endpoints in production."
                );
            }
        }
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
