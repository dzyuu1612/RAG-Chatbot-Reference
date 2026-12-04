package com.blueai.service.hubcore;

import com.blueai.config.auth.ApiException;
import com.blueai.config.auth.DataEncryptionKeyRing;
import com.blueai.config.hubcore.HubCoreProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

/**
 * AES-256-GCM encryption/decryption for HubCore API keys at rest backed by {@link DataEncryptionKeyRing},
 * with backward-compatible decryption of legacy {@code v1:} HubCore ciphertexts.
 * Never logs or exposes raw API keys or secret key material.
 */
@Service
public class HubCoreCipherService {

    public static final String DOMAIN = "hubcore-connector-key:v1";
    private static final String LEGACY_VERSION_PREFIX = "v1:";
    private static final String DEV_FALLBACK_SECRET = "blueai-hubcore-dev-default-secret-do-not-use-in-prod-v1";

    private final DataEncryptionKeyRing keyRing;
    private final List<SecretKey> legacyFallbackKeys;

    public HubCoreCipherService(HubCoreProperties properties) {
        this(null, properties, "", null);
    }

    public HubCoreCipherService(
            HubCoreProperties properties,
            String fallbackSessionKey,
            SecretKey jwtSecretKey
    ) {
        this(null, properties, fallbackSessionKey, jwtSecretKey);
    }

    @Autowired
    public HubCoreCipherService(
            DataEncryptionKeyRing keyRing,
            HubCoreProperties properties,
            @Value("${app.integration.session-encryption-key:}") String fallbackSessionKey,
            @Autowired(required = false) SecretKey jwtSecretKey
    ) {
        this.keyRing = resolveKeyRing(keyRing, properties, fallbackSessionKey, jwtSecretKey);
        this.legacyFallbackKeys = buildLegacyFallbackKeys(keyRing, properties, fallbackSessionKey, jwtSecretKey);
    }

    public String encrypt(String botId, String rawApiKey) {
        if (botId == null || botId.isBlank()) {
            throw new IllegalArgumentException("botId is required for HubCore key encryption.");
        }
        if (rawApiKey == null || rawApiKey.isBlank()) {
            throw new IllegalArgumentException("API key must not be blank.");
        }
        try {
            return keyRing.encrypt(DOMAIN, botId, rawApiKey.trim());
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to encrypt HubCore API key.", exception);
        }
    }

    public String decrypt(String botId, String encryptedValue) {
        if (botId == null || botId.isBlank() || encryptedValue == null || encryptedValue.isBlank()) {
            throw decryptionFailed();
        }
        try {
            if (encryptedValue.startsWith(DataEncryptionKeyRing.CIPHERTEXT_PREFIX)) {
                return keyRing.decrypt(DOMAIN, botId, encryptedValue, legacyFallbackKeys);
            }
            String legacyPayload = encryptedValue.startsWith(LEGACY_VERSION_PREFIX)
                    ? encryptedValue.substring(LEGACY_VERSION_PREFIX.length())
                    : encryptedValue;
            return keyRing.decrypt(DOMAIN, botId, legacyPayload, legacyFallbackKeys);
        } catch (ApiException exception) {
            throw exception;
        } catch (Exception exception) {
            throw decryptionFailed();
        }
    }

    public String maskApiKeyHint(String rawApiKey) {
        if (rawApiKey == null || rawApiKey.isBlank()) {
            return null;
        }
        String trimmed = rawApiKey.trim();
        if (trimmed.length() <= 4) {
            return "••••";
        }
        if (trimmed.length() <= 8) {
            return "••••" + trimmed.substring(trimmed.length() - 2);
        }
        return "••••" + trimmed.substring(trimmed.length() - 4);
    }

    private static DataEncryptionKeyRing resolveKeyRing(
            DataEncryptionKeyRing injectedKeyRing,
            HubCoreProperties properties,
            String fallbackSessionKey,
            SecretKey jwtSecretKey
    ) {
        if (injectedKeyRing != null && injectedKeyRing.hasConfiguredKeys()) {
            return injectedKeyRing;
        }
        if (properties != null && properties.getEncryptionSecret() != null && !properties.getEncryptionSecret().isBlank()) {
            String propSecret = properties.getEncryptionSecret().trim();
            if (propSecret.length() >= DataEncryptionKeyRing.MIN_KEY_SECRET_LENGTH) {
                String spec = propSecret.contains(":") ? propSecret : DataEncryptionKeyRing.DEFAULT_VERSION + ":" + propSecret;
                return new DataEncryptionKeyRing(spec, jwtSecretKey);
            }
        }
        if (injectedKeyRing != null) {
            return injectedKeyRing;
        }
        if (fallbackSessionKey != null && !fallbackSessionKey.isBlank()) {
            String trimmedSessionKey = fallbackSessionKey.trim();
            if (trimmedSessionKey.length() >= DataEncryptionKeyRing.MIN_KEY_SECRET_LENGTH) {
                String spec = trimmedSessionKey.contains(":")
                        ? trimmedSessionKey
                        : DataEncryptionKeyRing.DEFAULT_VERSION + ":" + trimmedSessionKey;
                return new DataEncryptionKeyRing(spec, jwtSecretKey);
            }
            SecretKey derivedLegacySessionKey = DataEncryptionKeyRing.deriveDomainKey(trimmedSessionKey, DOMAIN);
            return new DataEncryptionKeyRing("", new javax.crypto.spec.SecretKeySpec(
                    trimmedSessionKey.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256")) {
                @Override
                public String encrypt(String domain, String aad, String plaintext) {
                    return encryptStandaloneLegacy(derivedLegacySessionKey, aad, plaintext);
                }
            };
        }
        return new DataEncryptionKeyRing("", jwtSecretKey);
    }

    private static String encryptStandaloneLegacy(SecretKey key, String aad, String plaintext) {
        try {
            byte[] iv = new byte[12];
            new java.security.SecureRandom().nextBytes(iv);
            javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, key, new javax.crypto.spec.GCMParameterSpec(128, iv));
            cipher.updateAAD(aad.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            byte[] packed = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, packed, 0, iv.length);
            System.arraycopy(encrypted, 0, packed, iv.length, encrypted.length);
            return DataEncryptionKeyRing.CIPHERTEXT_PREFIX + DataEncryptionKeyRing.LEGACY_VERSION + ":"
                    + Base64.getEncoder().encodeToString(packed);
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to encrypt HubCore API key.", ex);
        }
    }

    private static List<SecretKey> buildLegacyFallbackKeys(
            DataEncryptionKeyRing injectedKeyRing,
            HubCoreProperties properties,
            String fallbackSessionKey,
            SecretKey jwtSecretKey
    ) {
        List<SecretKey> keys = new ArrayList<>();
        if (injectedKeyRing == null) {
            // Standalone constructor mode: preserve strict isolation between explicit fallback inputs
            String singleMaterial = resolveStandaloneMaterial(properties, fallbackSessionKey, jwtSecretKey);
            keys.add(DataEncryptionKeyRing.deriveDomainKey(singleMaterial, DOMAIN));
            return Collections.unmodifiableList(keys);
        }
        if (properties != null && properties.getEncryptionSecret() != null && !properties.getEncryptionSecret().isBlank()) {
            keys.add(DataEncryptionKeyRing.deriveDomainKey(properties.getEncryptionSecret().trim(), DOMAIN));
        }
        if (fallbackSessionKey != null && !fallbackSessionKey.isBlank()) {
            keys.add(DataEncryptionKeyRing.deriveDomainKey(fallbackSessionKey.trim(), DOMAIN));
        }
        if (jwtSecretKey != null && jwtSecretKey.getEncoded() != null && jwtSecretKey.getEncoded().length > 0) {
            String jwtB64 = Base64.getEncoder().encodeToString(jwtSecretKey.getEncoded());
            keys.add(DataEncryptionKeyRing.deriveDomainKey(jwtB64, DOMAIN));
        }
        keys.add(DataEncryptionKeyRing.deriveDomainKey(DEV_FALLBACK_SECRET, DOMAIN));
        return Collections.unmodifiableList(keys);
    }

    private static String resolveStandaloneMaterial(
            HubCoreProperties properties,
            String fallbackSessionKey,
            SecretKey jwtSecretKey
    ) {
        if (properties != null && properties.getEncryptionSecret() != null && !properties.getEncryptionSecret().isBlank()) {
            return properties.getEncryptionSecret().trim();
        }
        if (fallbackSessionKey != null && !fallbackSessionKey.isBlank()) {
            return fallbackSessionKey.trim();
        }
        if (jwtSecretKey != null && jwtSecretKey.getEncoded() != null && jwtSecretKey.getEncoded().length > 0) {
            return Base64.getEncoder().encodeToString(jwtSecretKey.getEncoded());
        }
        return DEV_FALLBACK_SECRET;
    }

    private static ApiException decryptionFailed() {
        return new ApiException(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "HUBCORE_KEY_DECRYPT_FAILED",
                "Không thể giải mã khoá kết nối HubCore đã lưu. Vui lòng cập nhật lại API key."
        );
    }
}
