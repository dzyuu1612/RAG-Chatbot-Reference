package com.blueai.config.auth;

import com.blueai.service.task.CredentialHasher;
import com.blueai.service.task.IntegrationSessionCipher;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DataEncryptionKeyRingTest {

    @Test
    void encryptsWithPrimaryKeyAndDecryptsAcrossKeyRingVersionsEvenWhenJwtSecretRotates() throws Exception {
        SecretKey oldJwtKey = new SecretKeySpec("old-jwt-secret-material-32-bytes!!".getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        SecretKey newJwtKey = new SecretKeySpec("new-jwt-secret-material-32-bytes!!".getBytes(StandardCharsets.UTF_8), "HmacSHA256");

        String v1Secret = "v1-data-encryption-secret-at-least-32-chars!";
        String v2Secret = "v2-data-encryption-secret-at-least-32-chars!";

        DataEncryptionKeyRing ringV1 = new DataEncryptionKeyRing("v1:" + v1Secret, oldJwtKey);
        IntegrationSessionCipher cipherV1 = new IntegrationSessionCipher(ringV1);

        String ciphertextV1 = cipherV1.encrypt("api-key:123", "blueai_live_secret_token");
        assertThat(ciphertextV1).startsWith("enc:v1:");

        // Rotate BOTH APP_JWT_SECRET and promote v2 as primary while keeping v1 in keyring
        DataEncryptionKeyRing ringV2 = new DataEncryptionKeyRing("v2:" + v2Secret + ",v1:" + v1Secret, newJwtKey);
        IntegrationSessionCipher cipherV2 = new IntegrationSessionCipher(ringV2);

        // Existing v1 ciphertext decrypts without 410 GONE despite JWT secret rotation
        assertThat(cipherV2.decrypt("api-key:123", ciphertextV1)).isEqualTo("blueai_live_secret_token");

        // New encryptions use primary v2
        String ciphertextV2 = cipherV2.encrypt("api-key:123", "blueai_rotated_secret_token");
        assertThat(ciphertextV2).startsWith("enc:v2:");
        assertThat(cipherV2.decrypt("api-key:123", ciphertextV2)).isEqualTo("blueai_rotated_secret_token");
    }

    @Test
    void singleUnprefixedSecretIsTreatedAsV1AndShortOrDuplicateKeysAreRejected() throws Exception {
        DataEncryptionKeyRing singleRing = new DataEncryptionKeyRing("single-unprefixed-secret-with-32-plus-chars!");
        assertThat(singleRing.getPrimaryVersion()).isEqualTo("v1");
        String encrypted = singleRing.encrypt("aad-1", "payload");
        assertThat(encrypted).startsWith("enc:v1:");
        assertThat(singleRing.decrypt("aad-1", encrypted)).isEqualTo("payload");

        assertThatThrownBy(() -> DataEncryptionKeyRing.parseVersionedSecrets("v1:too-short"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataEncryptionKeyRing.parseVersionedSecrets(
                "v1:first-valid-32-character-secret-value!,v1:second-valid-32-character-secret-value!"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> singleRing.decrypt("wrong-aad", encrypted))
                .isInstanceOf(GeneralSecurityException.class);
    }

    @Test
    void legacyUnprefixedJwtDerivedCiphertextStillDecryptsViaFallback() throws Exception {
        SecretKey jwtKey = new SecretKeySpec("legacy-jwt-secret-32-bytes-exact".getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        String legacyUnprefixed = encryptLegacyUnprefixedIntegrationPayload(jwtKey, "session-legacy-1", "legacy-access-token");
        assertThat(legacyUnprefixed).doesNotStartWith("enc:");

        DataEncryptionKeyRing modernRingWithLegacyFallback = new DataEncryptionKeyRing(
                "v1:modern-dedicated-data-encryption-key-32-chars!",
                jwtKey
        );
        IntegrationSessionCipher cipher = new IntegrationSessionCipher(modernRingWithLegacyFallback);
        assertThat(cipher.decrypt("session-legacy-1", legacyUnprefixed)).isEqualTo("legacy-access-token");

        // Unknown future key version fails cleanly
        String futureCipher = new DataEncryptionKeyRing("v9:future-dedicated-data-encryption-key-32-chars!")
                .encrypt(IntegrationSessionCipher.DOMAIN, "session-legacy-1", "future");
        assertThatThrownBy(() -> modernRingWithLegacyFallback.decrypt(
                IntegrationSessionCipher.DOMAIN, "session-legacy-1", futureCipher, List.of()))
                .isInstanceOf(GeneralSecurityException.class);
    }

    private static String encryptLegacyUnprefixedIntegrationPayload(SecretKey jwtSecretKey, String aad, String token)
            throws Exception {
        SecretKey legacyKey = new SecretKeySpec(CredentialHasher.sha256(
                Base64.getEncoder().encodeToString(jwtSecretKey.getEncoded()) + ":integration-sessions:v1"), "AES");
        byte[] nonce = new byte[12];
        new SecureRandom().nextBytes(nonce);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, legacyKey, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
        byte[] encrypted = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
        byte[] packed = Arrays.copyOf(nonce, nonce.length + encrypted.length);
        System.arraycopy(encrypted, 0, packed, nonce.length, encrypted.length);
        return Base64.getEncoder().encodeToString(packed);
    }
}
