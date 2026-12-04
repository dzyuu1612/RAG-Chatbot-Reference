package com.blueai.service.customer;

import com.blueai.config.auth.ApiException;
import com.blueai.model.customer.CustomerIngestionKey;
import com.blueai.repository.customer.CustomerIngestionKeyRepository;
import com.blueai.view.customer.CreateCustomerIngestionKeyRequest;
import com.blueai.view.customer.CreateCustomerIngestionKeyResponse;
import com.blueai.view.customer.CustomerIngestionKeyView;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

@Service
public class CustomerKeyService {

    public static final String API_KEY_PREFIX = "bai_cust_";
    public static final String EMBED_PUBLIC_KEY_PREFIX = "cemb_";

    private final CustomerIngestionKeyRepository keyRepository;
    private final SecureRandom secureRandom = new SecureRandom();

    public CustomerKeyService(CustomerIngestionKeyRepository keyRepository) {
        this.keyRepository = keyRepository;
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

    @Transactional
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
        key.markUsed(Instant.now());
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
    public void verifyEmbedReadToken(CustomerIngestionKey embedKey, String rawToken) {
        if (!embedKey.isAllowEmbedRead()) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "EMBED_READ_DISABLED",
                    "Profile read mode is disabled for this embed key."
            );
        }
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 256) {
            throw new ApiException(
                    HttpStatus.UNAUTHORIZED,
                    "EMBED_TOKEN_REQUIRED",
                    "A valid customer API key or apiToken is required to read embedded customer profiles."
            );
        }
        byte[] candidateHash = sha256Bytes(rawToken.trim());
        byte[] expectedHash = HexFormat.of().parseHex(embedKey.getKeyHash());
        if (!MessageDigest.isEqual(expectedHash, candidateHash) || !embedKey.isActive()) {
            throw new ApiException(
                    HttpStatus.UNAUTHORIZED,
                    "INVALID_CUSTOMER_API_KEY",
                    "The supplied customer API token is invalid."
            );
        }
        embedKey.markUsed(Instant.now());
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
