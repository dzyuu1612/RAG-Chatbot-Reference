package com.blueai.service.customer;

import com.blueai.config.auth.ApiException;
import com.blueai.model.customer.CustomerIngestionKey;
import com.blueai.repository.customer.CustomerIngestionKeyRepository;
import com.blueai.view.customer.CreateCustomerIngestionKeyRequest;
import com.blueai.view.customer.CreateCustomerIngestionKeyResponse;
import com.blueai.view.customer.CreateCustomerViewerTokenRequest;
import com.blueai.view.customer.CustomerIngestionKeyView;
import com.blueai.view.customer.CustomerViewerTokenResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

@Service
public class CustomerKeyService {

    public static final String API_KEY_PREFIX = "bai_cust_";
    public static final String EMBED_PUBLIC_KEY_PREFIX = "cemb_";
    public static final Duration LAST_USED_TOUCH_INTERVAL = Duration.ofSeconds(60);
    private static final Logger LOGGER = LoggerFactory.getLogger(CustomerKeyService.class);

    private final CustomerIngestionKeyRepository keyRepository;
    private final CustomerEmbedViewerTokenService viewerTokenService;
    private final CustomerPiiAuditService piiAuditService;
    private final boolean requireEmbedAllowedOrigins;
    private final Clock clock;
    private final SecureRandom secureRandom = new SecureRandom();

    public CustomerKeyService(
            CustomerIngestionKeyRepository keyRepository,
            CustomerEmbedViewerTokenService viewerTokenService
    ) {
        this(keyRepository, viewerTokenService, null, false, Clock.systemUTC());
    }

    public CustomerKeyService(
            CustomerIngestionKeyRepository keyRepository,
            CustomerEmbedViewerTokenService viewerTokenService,
            CustomerPiiAuditService piiAuditService
    ) {
        this(keyRepository, viewerTokenService, piiAuditService, false, Clock.systemUTC());
    }

    @Autowired
    public CustomerKeyService(
            CustomerIngestionKeyRepository keyRepository,
            CustomerEmbedViewerTokenService viewerTokenService,
            CustomerPiiAuditService piiAuditService,
            @Value("${app.customers.require-embed-allowed-origins:false}") boolean requireEmbedAllowedOrigins
    ) {
        this(keyRepository, viewerTokenService, piiAuditService, requireEmbedAllowedOrigins, Clock.systemUTC());
    }

    CustomerKeyService(
            CustomerIngestionKeyRepository keyRepository,
            CustomerEmbedViewerTokenService viewerTokenService,
            CustomerPiiAuditService piiAuditService,
            boolean requireEmbedAllowedOrigins,
            Clock clock
    ) {
        this.keyRepository = keyRepository;
        this.viewerTokenService = viewerTokenService;
        this.piiAuditService = piiAuditService;
        this.requireEmbedAllowedOrigins = requireEmbedAllowedOrigins;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Transactional(readOnly = true)
    public List<CustomerIngestionKeyView> listKeys(String ownerId) {
        return keyRepository.findByOwnerIdOrderByCreatedAtDesc(ownerId)
                .stream()
                .map(CustomerIngestionKeyView::from)
                .toList();
    }

    @Transactional
    public CreateCustomerIngestionKeyResponse createKey(String ownerId, CreateCustomerIngestionKeyRequest request) {
        String name = request.name() == null ? "" : request.name().trim();
        if (name.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_KEY_NAME", "Ingestion key name is required.");
        }
        String allowedOrigins = request.allowedOrigins() == null || request.allowedOrigins().isBlank()
                ? null
                : request.allowedOrigins().trim();
        boolean allowEmbedRead = Boolean.TRUE.equals(request.allowEmbedRead());
        if (requireEmbedAllowedOrigins) {
            if (allowedOrigins != null && containsWildcardOrigin(allowedOrigins)) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "WILDCARD_ORIGIN_NOT_ALLOWED",
                        "Wildcard '*' is not permitted in Customer Ingestion Key allowedOrigins in production."
                );
            }
            if (allowedOrigins == null) {
                LOGGER.warn("Customer ingestion key '{}' created without allowedOrigins in strict mode; browser embed endpoints will remain blocked until explicit origins are configured.", name);
            }
        }

        byte[] rawSecretBytes = new byte[24];
        secureRandom.nextBytes(rawSecretBytes);
        String rawApiKey = API_KEY_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(rawSecretBytes);
        String keyPrefix = rawApiKey.substring(0, Math.min(18, rawApiKey.length()));
        String keyHash = sha256Hex(rawApiKey);

        byte[] embedBytes = new byte[18];
        secureRandom.nextBytes(embedBytes);
        String embedPublicKey = EMBED_PUBLIC_KEY_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(embedBytes);

        CustomerIngestionKey entity = new CustomerIngestionKey(
                ownerId,
                name,
                keyPrefix,
                keyHash,
                embedPublicKey,
                allowedOrigins,
                allowEmbedRead
        );
        CustomerIngestionKey saved = keyRepository.saveAndFlush(entity);
        return new CreateCustomerIngestionKeyResponse(CustomerIngestionKeyView.from(saved), rawApiKey);
    }

    @Transactional
    public void deleteKey(String ownerId, String keyId) {
        CustomerIngestionKey key = keyRepository.findByIdAndOwnerId(keyId, ownerId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        "CUSTOMER_KEY_NOT_FOUND",
                        "Customer ingestion key was not found."
                ));
        keyRepository.delete(key);
    }

    public Optional<CustomerIngestionKey> authenticateApiKey(String rawToken) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 256) {
            return Optional.empty();
        }
        String trimmed = rawToken.trim();
        byte[] candidateHash = sha256Bytes(trimmed);
        String candidateHex = HexFormat.of().formatHex(candidateHash);
        Optional<CustomerIngestionKey> found = keyRepository.findByKeyHashAndActiveTrue(candidateHex);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        CustomerIngestionKey key = found.get();
        byte[] storedHash = HexFormat.of().parseHex(key.getKeyHash());
        if (!MessageDigest.isEqual(storedHash, candidateHash) || !key.isActive()) {
            return Optional.empty();
        }
        touchKeyIfStale(key);
        return Optional.of(key);
    }

    @Transactional(readOnly = true)
    public CustomerIngestionKey requireActiveEmbedKey(String embedPublicKey) {
        if (embedPublicKey == null || embedPublicKey.isBlank() || embedPublicKey.length() > 64) {
            throw new ApiException(HttpStatus.NOT_FOUND, "EMBED_KEY_NOT_FOUND", "Customer embed key was not found.");
        }
        return keyRepository.findByEmbedPublicKeyAndActiveTrue(embedPublicKey.trim())
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        "EMBED_KEY_NOT_FOUND",
                        "Customer embed key was not found or is inactive."
                ));
    }

    @Transactional
    public CustomerViewerTokenResponse mintViewerTokenForOwner(
            String ownerId,
            String keyId,
            CreateCustomerViewerTokenRequest request
    ) {
        return mintViewerTokenForOwner(ownerId, ownerId, keyId, request, null);
    }

    @Transactional
    public CustomerViewerTokenResponse mintViewerTokenForOwner(
            String ownerId,
            String actorUserId,
            String keyId,
            CreateCustomerViewerTokenRequest request,
            String ipAddress
    ) {
        if (request == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_VIEWER_TOKEN_REQUEST", "Viewer token request body is required.");
        }
        CustomerIngestionKey key = keyRepository.findByIdAndOwnerId(keyId, ownerId)
                .filter(CustomerIngestionKey::isActive)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        "CUSTOMER_KEY_NOT_FOUND",
                        "Customer ingestion key was not found."
                ));
        CustomerViewerTokenResponse minted = viewerTokenService.mintToken(key, request.externalId(), request.ttlSeconds());
        if (piiAuditService != null) {
            piiAuditService.logEvent(
                    ownerId,
                    actorUserId,
                    null,
                    CustomerPiiAuditService.ACTION_MINT_VIEWER_TOKEN,
                    "ADMIN_API",
                    ipAddress,
                    "Minted embed viewer token for externalId=" + request.externalId()
            );
        }
        return minted;
    }

    @Transactional
    public CustomerViewerTokenResponse mintViewerTokenForPrincipal(
            String keyId,
            String ownerId,
            String externalId,
            Integer ttlSeconds
    ) {
        return mintViewerTokenForPrincipal(keyId, ownerId, externalId, ttlSeconds, null);
    }

    @Transactional
    public CustomerViewerTokenResponse mintViewerTokenForPrincipal(
            String keyId,
            String ownerId,
            String externalId,
            Integer ttlSeconds,
            String ipAddress
    ) {
        CustomerIngestionKey key = keyRepository.findByIdAndOwnerId(keyId, ownerId)
                .filter(CustomerIngestionKey::isActive)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.UNAUTHORIZED,
                        "INVALID_CUSTOMER_API_KEY",
                        "Customer ingestion key is invalid or inactive."
                ));
        CustomerViewerTokenResponse minted = viewerTokenService.mintToken(key, externalId, ttlSeconds);
        touchKeyIfStale(key);
        if (piiAuditService != null) {
            piiAuditService.logEvent(
                    ownerId,
                    null,
                    null,
                    CustomerPiiAuditService.ACTION_MINT_VIEWER_TOKEN,
                    "EXTERNAL_API",
                    ipAddress,
                    "Minted embed viewer token via API key for externalId=" + externalId
            );
        }
        return minted;
    }

    public void verifyEmbedViewerToken(CustomerIngestionKey embedKey, String externalId, String rawViewerToken) {
        viewerTokenService.verifyToken(embedKey, externalId, rawViewerToken);
        touchKeyIfStale(embedKey);
    }

    public void touchKeyIfStale(CustomerIngestionKey key) {
        if (key == null) {
            return;
        }
        Instant now = clock.instant();
        if (!shouldTouchLastUsedAt(key.getLastUsedAt(), now)) {
            return;
        }
        if (key.getId() != null) {
            keyRepository.touchLastUsedAtIfStale(
                    key.getId(),
                    now,
                    now.minus(LAST_USED_TOUCH_INTERVAL)
            );
        }
        key.markUsed(now);
    }

    static boolean shouldTouchLastUsedAt(Instant lastUsedAt, Instant now) {
        return lastUsedAt == null || lastUsedAt.isBefore(now.minus(LAST_USED_TOUCH_INTERVAL));
    }

    private static boolean containsWildcardOrigin(String allowedOrigins) {
        for (String part : allowedOrigins.split("[,;\\s]+")) {
            if ("*".equals(part.trim())) {
                return true;
            }
        }
        return false;
    }

    public static byte[] sha256Bytes(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available.", ex);
        }
    }

    public static String sha256Hex(String value) {
        return HexFormat.of().formatHex(sha256Bytes(value));
    }
}
