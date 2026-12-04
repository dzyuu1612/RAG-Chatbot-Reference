package com.blueai.config.auth;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Versioned AES-256-GCM keyring separating data-at-rest encryption ({@code app.data-encryption-keys})
 * from JWT signing secrets ({@code app.jwt.secret}), with legacy decrypt fallback so rotating
 * {@code APP_JWT_SECRET} or adding a newer data key version never invalidates persisted credentials.
 */
@Component
public class DataEncryptionKeyRing {

    public static final String CIPHERTEXT_PREFIX = "enc:";
    public static final String DEFAULT_VERSION = "v1";
    public static final String LEGACY_VERSION = "legacy";
    public static final String DEFAULT_DOMAIN = "data-encryption:v1";
    public static final int MIN_KEY_SECRET_LENGTH = 32;

    public static final String DEVELOPMENT_DEFAULT_KEY =
            "bG9jYWwtZGV2LWJsdWVhaS1kYXRhLWVuY3J5cHRpb24ta2V5LTMyYnl0ZXM=";
    public static final String QA_DEFAULT_KEY =
            "cWEtc2FuZGJveC1ibHVlYWktZGF0YS1lbmNyeXB0aW9uLWtleS0zMmJ5dGVz";
    private static final String FALLBACK_BOOTSTRAP_SECRET =
            "blueai-ephemeral-dev-fallback-data-key-not-for-prod-v1";

    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final Pattern VERSION_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,32}$");

    private final Map<String, String> versionedSecrets;
    private final String primaryVersion;
    private final String legacyJwtMaterial;
    private final SecureRandom secureRandom = new SecureRandom();

    public DataEncryptionKeyRing(String rawKeyRing) {
        this(rawKeyRing, null);
    }

    @Autowired
    public DataEncryptionKeyRing(
            @Value("${app.data-encryption-keys:}") String rawKeyRing,
            @Autowired(required = false) SecretKey jwtSecretKey
    ) {
        Map<String, String> parsed = parseVersionedSecrets(rawKeyRing);
        this.versionedSecrets = Collections.unmodifiableMap(parsed);
        this.primaryVersion = parsed.isEmpty() ? LEGACY_VERSION : parsed.keySet().iterator().next();
        if (jwtSecretKey != null && jwtSecretKey.getEncoded() != null && jwtSecretKey.getEncoded().length > 0) {
            this.legacyJwtMaterial = Base64.getEncoder().encodeToString(jwtSecretKey.getEncoded());
        } else {
            this.legacyJwtMaterial = null;
        }
    }

    /**
     * Parses comma-separated versioned keys {@code v1:<secret>,v0:<oldSecret>} or a single
     * unprefixed 32+ character secret treated as {@code v1}. Never includes secret material in errors.
     */
    public static Map<String, String> parseVersionedSecrets(String rawKeyRing) {
        if (rawKeyRing == null || rawKeyRing.isBlank()) {
            return Map.of();
        }
        String[] entries = rawKeyRing.split(",");
        LinkedHashMap<String, String> parsed = new LinkedHashMap<>();
        for (String rawEntry : entries) {
            if (rawEntry == null || rawEntry.isBlank()) {
                continue;
            }
            String trimmed = rawEntry.trim();
            String version;
            String secret;
            int colonIdx = trimmed.indexOf(':');
            if (colonIdx > 0) {
                version = trimmed.substring(0, colonIdx).trim();
                secret = trimmed.substring(colonIdx + 1).trim();
                if (!VERSION_PATTERN.matcher(version).matches() || LEGACY_VERSION.equalsIgnoreCase(version)) {
                    throw new IllegalArgumentException(
                            "Invalid key version identifier in APP_DATA_ENCRYPTION_KEYS.");
                }
            } else if (colonIdx == 0) {
                throw new IllegalArgumentException(
                        "Missing key version identifier before ':' in APP_DATA_ENCRYPTION_KEYS.");
            } else {
                version = DEFAULT_VERSION;
                secret = trimmed;
            }
            if (secret.length() < MIN_KEY_SECRET_LENGTH) {
                throw new IllegalArgumentException(
                        "Each secret in APP_DATA_ENCRYPTION_KEYS must be at least 32 characters.");
            }
            if (parsed.containsKey(version)) {
                throw new IllegalArgumentException(
                        "Duplicate key version '" + version + "' in APP_DATA_ENCRYPTION_KEYS.");
            }
            parsed.put(version, secret);
        }
        if (parsed.isEmpty()) {
            throw new IllegalArgumentException("APP_DATA_ENCRYPTION_KEYS must contain at least one valid key.");
        }
        return parsed;
    }

    public boolean hasConfiguredKeys() {
        return !versionedSecrets.isEmpty();
    }

    public String getPrimaryVersion() {
        return primaryVersion;
    }

    public String encrypt(String aad, String plaintext) {
        return encrypt(DEFAULT_DOMAIN, aad, plaintext);
    }

    public String encrypt(String domain, String aad, String plaintext) {
        if (aad == null || aad.isBlank()) {
            throw new IllegalArgumentException("AAD must not be blank.");
        }
        if (plaintext == null) {
            throw new IllegalArgumentException("Plaintext must not be null.");
        }
        String effectiveDomain = (domain == null || domain.isBlank()) ? DEFAULT_DOMAIN : domain;
        SecretKey key = resolveEncryptionKey(effectiveDomain);
        byte[] iv = new byte[GCM_IV_BYTES];
        secureRandom.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] packed = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, packed, 0, iv.length);
            System.arraycopy(encrypted, 0, packed, iv.length, encrypted.length);
            return CIPHERTEXT_PREFIX + primaryVersion + ":" + Base64.getEncoder().encodeToString(packed);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Unable to encrypt data payload.", exception);
        }
    }

    public String decrypt(String aad, String ciphertext) throws GeneralSecurityException {
        return decrypt(DEFAULT_DOMAIN, aad, ciphertext, List.of());
    }

    public String decrypt(String domain, String aad, String ciphertext, List<SecretKey> additionalLegacyKeys)
            throws GeneralSecurityException {
        if (aad == null || aad.isBlank() || ciphertext == null || ciphertext.isBlank()) {
            throw new GeneralSecurityException("Invalid AAD or ciphertext.");
        }
        String effectiveDomain = (domain == null || domain.isBlank()) ? DEFAULT_DOMAIN : domain;
        if (ciphertext.startsWith(CIPHERTEXT_PREFIX)) {
            String remainder = ciphertext.substring(CIPHERTEXT_PREFIX.length());
            int colonIdx = remainder.indexOf(':');
            if (colonIdx <= 0 || colonIdx == remainder.length() - 1) {
                throw new GeneralSecurityException("Malformed versioned ciphertext.");
            }
            String version = remainder.substring(0, colonIdx);
            String base64Payload = remainder.substring(colonIdx + 1);
            if (versionedSecrets.containsKey(version)) {
                SecretKey versionKey = deriveDomainKey(versionedSecrets.get(version), effectiveDomain);
                return decryptBase64Gcm(versionKey, aad, base64Payload);
            }
            if (LEGACY_VERSION.equals(version)) {
                return decryptWithLegacyCandidates(effectiveDomain, aad, base64Payload, additionalLegacyKeys);
            }
            throw new GeneralSecurityException("Unknown data encryption key version: " + version);
        }
        return decryptWithLegacyCandidates(effectiveDomain, aad, ciphertext, additionalLegacyKeys);
    }

    public static SecretKey deriveDomainKey(String secretMaterial, String domain) {
        return new SecretKeySpec(sha256(secretMaterial + ":" + domain), "AES");
    }

    private SecretKey resolveEncryptionKey(String domain) {
        if (!versionedSecrets.isEmpty()) {
            return deriveDomainKey(versionedSecrets.get(primaryVersion), domain);
        }
        String fallback = legacyJwtMaterial != null ? legacyJwtMaterial : FALLBACK_BOOTSTRAP_SECRET;
        return deriveDomainKey(fallback, domain);
    }

    private String decryptWithLegacyCandidates(
            String domain,
            String aad,
            String base64Payload,
            List<SecretKey> additionalLegacyKeys
    ) throws GeneralSecurityException {
        List<SecretKey> candidates = new ArrayList<>();
        if (legacyJwtMaterial != null) {
            candidates.add(deriveDomainKey(legacyJwtMaterial, domain));
        }
        if (additionalLegacyKeys != null) {
            for (SecretKey extra : additionalLegacyKeys) {
                if (extra != null) {
                    candidates.add(extra);
                }
            }
        }
        if (candidates.isEmpty()) {
            candidates.add(deriveDomainKey(FALLBACK_BOOTSTRAP_SECRET, domain));
        }
        GeneralSecurityException lastError = null;
        for (SecretKey candidate : candidates) {
            try {
                return decryptBase64Gcm(candidate, aad, base64Payload);
            } catch (GeneralSecurityException ex) {
                lastError = ex;
            }
        }
        throw lastError != null ? lastError : new GeneralSecurityException("Legacy ciphertext decryption failed.");
    }

    private static String decryptBase64Gcm(SecretKey key, String aad, String base64Payload)
            throws GeneralSecurityException {
        byte[] packed;
        try {
            packed = Base64.getDecoder().decode(base64Payload);
        } catch (IllegalArgumentException exception) {
            throw new GeneralSecurityException("Malformed Base64 ciphertext.", exception);
        }
        if (packed.length < GCM_IV_BYTES + (GCM_TAG_BITS / 8)) {
            throw new GeneralSecurityException("Ciphertext payload too short.");
        }
        byte[] iv = Arrays.copyOfRange(packed, 0, GCM_IV_BYTES);
        byte[] cipherBytes = Arrays.copyOfRange(packed, GCM_IV_BYTES, packed.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
        cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
        byte[] plainBytes = cipher.doFinal(cipherBytes);
        return new String(plainBytes, StandardCharsets.UTF_8);
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 algorithm is unavailable.", exception);
        }
    }
}
