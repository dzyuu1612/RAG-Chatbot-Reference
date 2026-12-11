package com.blueai.hubcore.service;

import com.blueai.auth.exception.ApiException;
import com.blueai.hubcore.config.HubCoreProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * AES-256-GCM encryption/decryption for HubCore API keys at rest.
 * Never logs or exposes raw API keys or secret key material.
 */
@Service
public class HubCoreCipherService {

    private static final String VERSION_PREFIX = "v1:";
    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final String DEV_FALLBACK_SECRET = "blueai-hubcore-dev-default-secret-do-not-use-in-prod-v1";

    private final SecretKey aesKey;
    private final SecureRandom secureRandom = new SecureRandom();

    public HubCoreCipherService(HubCoreProperties properties) {
        this(properties, "", null);
    }

    @Autowired
    public HubCoreCipherService(
            HubCoreProperties properties,
            @Value("${app.integration.session-encryption-key:}") String fallbackSessionKey,
            @Autowired(required = false) SecretKey jwtSecretKey
    ) {
        String material = resolveSecretMaterial(properties, fallbackSessionKey, jwtSecretKey);
        this.aesKey = new SecretKeySpec(sha256(material + ":hubcore-connector-key:v1"), "AES");
    }

    public String encrypt(String botId, String rawApiKey) {
        if (botId == null || botId.isBlank()) {
            throw new IllegalArgumentException("botId is required for HubCore key encryption.");
        }
        if (rawApiKey == null || rawApiKey.isBlank()) {
            throw new IllegalArgumentException("API key must not be blank.");
        }
        try {
            byte[] iv = new byte[GCM_IV_BYTES];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(botId.getBytes(StandardCharsets.UTF_8));
            byte[] encrypted = cipher.doFinal(rawApiKey.trim().getBytes(StandardCharsets.UTF_8));
            byte[] packed = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, packed, 0, iv.length);
            System.arraycopy(encrypted, 0, packed, iv.length, encrypted.length);
            return VERSION_PREFIX + Base64.getEncoder().encodeToString(packed);
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to encrypt HubCore API key.", exception);
        }
    }

    public String decrypt(String botId, String encryptedValue) {
        if (botId == null || botId.isBlank() || encryptedValue == null || encryptedValue.isBlank()) {
            throw decryptionFailed();
        }
        try {
            String encoded = encryptedValue.startsWith(VERSION_PREFIX)
                    ? encryptedValue.substring(VERSION_PREFIX.length())
                    : encryptedValue;
            byte[] packed = Base64.getDecoder().decode(encoded);
            if (packed.length < GCM_IV_BYTES + (GCM_TAG_BITS / 8) + 1) {
                throw decryptionFailed();
            }
            byte[] iv = Arrays.copyOfRange(packed, 0, GCM_IV_BYTES);
            byte[] cipherBytes = Arrays.copyOfRange(packed, GCM_IV_BYTES, packed.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, aesKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(botId.getBytes(StandardCharsets.UTF_8));
            byte[] plainBytes = cipher.doFinal(cipherBytes);
            return new String(plainBytes, StandardCharsets.UTF_8);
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

    private static String resolveSecretMaterial(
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

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 algorithm is unavailable.", exception);
        }
    }

    private static ApiException decryptionFailed() {
        return new ApiException(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "HUBCORE_KEY_DECRYPT_FAILED",
                "Không thể giải mã khoá kết nối HubCore đã lưu. Vui lòng cập nhật lại API key."
        );
    }
}
