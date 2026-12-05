package com.blueai.service.customer;

import com.blueai.config.auth.ApiException;
import com.blueai.config.auth.JwtProperties;
import com.blueai.model.customer.CustomerIngestionKey;
import com.blueai.view.customer.CustomerViewerTokenResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;

@Service
public class CustomerEmbedViewerTokenService {

    public static final String TOKEN_PREFIX = "vtok1.";
    public static final String TOKEN_VERSION = "vtok1";
    public static final String QA_DEFAULT_VIEWER_SECRET = "qa-sandbox-blueai-viewer-token-secret-32-chars-min";
    public static final int MIN_TTL_SECONDS = 60;
    public static final int MAX_TTL_SECONDS = 900;
    public static final int DEFAULT_TTL_SECONDS = 300;
    private static final int MAX_TOKEN_LENGTH = 2048;
    private static final int MAX_EXTERNAL_ID_LENGTH = 128;
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final ObjectMapper objectMapper;
    private final String serverSecret;
    private final Clock clock;

    @Autowired
    public CustomerEmbedViewerTokenService(
            JwtProperties jwtProperties,
            ObjectMapper objectMapper,
            @Value("${app.customer.viewer-token-secret:}") String configuredViewerSecret
    ) {
        this(jwtProperties, objectMapper, configuredViewerSecret, Clock.systemUTC());
    }

    public CustomerEmbedViewerTokenService(
            JwtProperties jwtProperties,
            ObjectMapper objectMapper,
            String configuredViewerSecret,
            Clock clock
    ) {
        this.objectMapper = objectMapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        String resolvedSecret = hasText(configuredViewerSecret)
                ? configuredViewerSecret.trim()
                : (jwtProperties != null && hasText(jwtProperties.getSecret()) ? jwtProperties.getSecret().trim() : null);
        if (!hasText(resolvedSecret)) {
            throw new IllegalStateException("Viewer token signing secret must not be blank.");
        }
        this.serverSecret = resolvedSecret;
    }

    public record ViewerTokenPayload(
            String keyId,
            String embedPublicKey,
            String externalId,
            long exp
    ) {
    }

    public CustomerViewerTokenResponse mintToken(
            CustomerIngestionKey embedKey,
            String rawExternalId,
            Integer requestedTtlSeconds
    ) {
        if (embedKey == null || !embedKey.isActive()) {
            throw new ApiException(
                    HttpStatus.NOT_FOUND,
                    "CUSTOMER_KEY_NOT_FOUND",
                    "Customer ingestion key was not found or is inactive."
            );
        }
        if (!embedKey.isAllowEmbedRead()) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "EMBED_READ_DISABLED",
                    "Profile read mode is disabled for this embed key."
            );
        }
        String externalId = normalizeRequiredExternalId(rawExternalId);
        long clampedTtl = clampTtlSeconds(requestedTtlSeconds);
        long nowEpochSeconds = clock.instant().getEpochSecond();
        long exp = nowEpochSeconds + clampedTtl;

        ViewerTokenPayload payload = new ViewerTokenPayload(
                embedKey.getId(),
                embedKey.getEmbedPublicKey(),
                externalId,
                exp
        );
        byte[] payloadBytes;
        try {
            payloadBytes = objectMapper.writeValueAsBytes(payload);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize viewer token payload.", ex);
        }

        byte[] macBytes = computeHmac(embedKey.getKeyHash(), payloadBytes);
        Base64.Encoder urlEncoder = Base64.getUrlEncoder().withoutPadding();
        String token = TOKEN_PREFIX
                + urlEncoder.encodeToString(payloadBytes)
                + "."
                + urlEncoder.encodeToString(macBytes);

        return new CustomerViewerTokenResponse(
                embedKey.getEmbedPublicKey(),
                externalId,
                token,
                Instant.ofEpochSecond(exp)
        );
    }

    public ViewerTokenPayload verifyToken(
            CustomerIngestionKey embedKey,
            String rawExternalId,
            String rawViewerToken
    ) {
        if (embedKey == null || !embedKey.isActive()) {
            throw new ApiException(
                    HttpStatus.UNAUTHORIZED,
                    "INVALID_VIEWER_TOKEN",
                    "Customer embed key is inactive."
            );
        }
        if (!embedKey.isAllowEmbedRead()) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "EMBED_READ_DISABLED",
                    "Profile read mode is disabled for this embed key."
            );
        }
        String requestedExternalId = normalizeRequiredExternalId(rawExternalId);

        if (!hasText(rawViewerToken)) {
            throw new ApiException(
                    HttpStatus.UNAUTHORIZED,
                    "VIEWER_TOKEN_REQUIRED",
                    "A valid X-Embed-Viewer-Token header is required to read embedded customer profiles."
            );
        }
        String trimmedToken = rawViewerToken.trim();
        if (trimmedToken.length() > MAX_TOKEN_LENGTH) {
            throw invalidToken("Viewer token exceeds maximum length.");
        }
        if (trimmedToken.startsWith(CustomerKeyService.API_KEY_PREFIX)) {
            throw new ApiException(
                    HttpStatus.UNAUTHORIZED,
                    "RAW_API_KEY_REJECTED",
                    "Raw customer API keys are not accepted on browser embed endpoints. Mint a short-lived X-Embed-Viewer-Token instead."
            );
        }

        String[] parts = trimmedToken.split("\\.", -1);
        if (parts.length != 3 || !TOKEN_VERSION.equals(parts[0]) || parts[1].isEmpty() || parts[2].isEmpty()) {
            throw invalidToken("Malformed viewer token.");
        }

        byte[] payloadBytes;
        byte[] providedMac;
        try {
            payloadBytes = Base64.getUrlDecoder().decode(parts[1]);
            providedMac = Base64.getUrlDecoder().decode(parts[2]);
        } catch (IllegalArgumentException ex) {
            throw invalidToken("Viewer token encoding is invalid.");
        }

        byte[] expectedMac = computeHmac(embedKey.getKeyHash(), payloadBytes);
        if (!MessageDigest.isEqual(expectedMac, providedMac)) {
            throw invalidToken("Viewer token signature verification failed.");
        }

        ViewerTokenPayload payload;
        try {
            payload = objectMapper.readValue(payloadBytes, ViewerTokenPayload.class);
        } catch (Exception ex) {
            throw invalidToken("Viewer token payload is invalid.");
        }

        if (payload == null
                || !constantTimeEquals(embedKey.getId(), payload.keyId())
                || !constantTimeEquals(embedKey.getEmbedPublicKey(), payload.embedPublicKey())) {
            throw invalidToken("Viewer token does not match this embed key.");
        }

        long nowEpochSeconds = clock.instant().getEpochSecond();
        if (nowEpochSeconds > payload.exp()) {
            throw new ApiException(
                    HttpStatus.UNAUTHORIZED,
                    "VIEWER_TOKEN_EXPIRED",
                    "The supplied viewer token has expired."
            );
        }

        if (!constantTimeEquals(requestedExternalId, payload.externalId())) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "VIEWER_TOKEN_SCOPE_MISMATCH",
                    "Viewer token is not authorized for the requested externalId."
            );
        }

        return payload;
    }

    public static long clampTtlSeconds(Integer requestedTtlSeconds) {
        if (requestedTtlSeconds == null) {
            return DEFAULT_TTL_SECONDS;
        }
        return Math.max(MIN_TTL_SECONDS, Math.min(MAX_TTL_SECONDS, requestedTtlSeconds.longValue()));
    }

    private byte[] computeHmac(String keyHash, byte[] payloadBytes) {
        if (!hasText(keyHash)) {
            throw new IllegalStateException("Customer ingestion key hash is missing.");
        }
        byte[] derivedKeyBytes = (serverSecret + ":" + keyHash.trim()).getBytes(StandardCharsets.UTF_8);
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(derivedKeyBytes, HMAC_ALGORITHM));
            return mac.doFinal(payloadBytes);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 is unavailable.", ex);
        }
    }

    private static String normalizeRequiredExternalId(String rawExternalId) {
        if (!hasText(rawExternalId)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "EXTERNAL_ID_REQUIRED",
                    "externalId is required."
            );
        }
        String trimmed = rawExternalId.trim();
        if (trimmed.length() > MAX_EXTERNAL_ID_LENGTH) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_EXTERNAL_ID",
                    "externalId must not exceed 128 characters."
            );
        }
        return trimmed;
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        if (expected == null || actual == null) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8)
        );
    }

    private static ApiException invalidToken(String message) {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_VIEWER_TOKEN", message);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
