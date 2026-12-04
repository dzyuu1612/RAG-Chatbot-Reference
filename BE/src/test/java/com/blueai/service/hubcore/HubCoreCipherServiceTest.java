package com.blueai.service.hubcore;

import com.blueai.config.auth.ApiException;
import com.blueai.config.auth.DataEncryptionKeyRing;
import com.blueai.config.hubcore.HubCoreProperties;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HubCoreCipherServiceTest {

    @Test
    void encryptAndDecryptRoundTripUsesRandomIvAndBindsBotIdAsAad() {
        HubCoreProperties properties = new HubCoreProperties();
        properties.setEncryptionSecret("unit-test-hubcore-master-secret-32-chars!");
        HubCoreCipherService cipher = new HubCoreCipherService(properties);

        String rawKey = "hc_live_super_secret_7f9a";
        String encrypted1 = cipher.encrypt("bot-111", rawKey);
        String encrypted2 = cipher.encrypt("bot-111", rawKey);

        assertThat(encrypted1).startsWith("enc:v1:").isNotEqualTo(encrypted2);
        assertThat(encrypted1).doesNotContain(rawKey).doesNotContain("7f9a");
        assertThat(cipher.decrypt("bot-111", encrypted1)).isEqualTo(rawKey);
        assertThat(cipher.decrypt("bot-111", encrypted2)).isEqualTo(rawKey);

        // Cross-bot ciphertext substitution must fail GCM AAD authentication
        assertThatThrownBy(() -> cipher.decrypt("bot-222", encrypted1))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getCode()).isEqualTo("HUBCORE_KEY_DECRYPT_FAILED");
                    assertThat(apiEx.getMessage()).doesNotContain(rawKey);
                });
    }

    @Test
    void tamperedOrMalformedCiphertextFailsWithoutExposingSecretMaterial() {
        HubCoreCipherService cipher = new HubCoreCipherService(new HubCoreProperties());
        String encrypted = cipher.encrypt("bot-abc", "hc_prod_key_9988");
        String tampered = encrypted.substring(0, encrypted.length() - 2) + "AA";

        assertThatThrownBy(() -> cipher.decrypt("bot-abc", tampered))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> cipher.decrypt("bot-abc", "enc:v1:not-valid-base64!!!"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> cipher.decrypt("bot-abc", "v1:not-valid-base64!!!"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> cipher.decrypt("bot-abc", ""))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void fallbackSecretResolutionUsesSessionEncryptionKeyOrJwtSecretWhenPropertyBlank() {
        HubCoreProperties blankProps = new HubCoreProperties();
        SecretKeySpec jwtSecret = new SecretKeySpec(
                "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8), "HmacSHA256");

        HubCoreCipherService fromSessionKey = new HubCoreCipherService(blankProps, "fallback-session-secret", jwtSecret);
        HubCoreCipherService fromJwtKey = new HubCoreCipherService(blankProps, "", jwtSecret);

        String cipherFromSession = fromSessionKey.encrypt("bot-1", "hc_key_12345678");
        assertThat(fromSessionKey.decrypt("bot-1", cipherFromSession)).isEqualTo("hc_key_12345678");
        assertThatThrownBy(() -> fromJwtKey.decrypt("bot-1", cipherFromSession))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void decryptsLegacyV1CiphertextAndSupportsKeyRingRotationAcrossJwtChanges() throws Exception {
        SecretKey oldJwt = new SecretKeySpec("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        SecretKey newJwt = new SecretKeySpec("fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.UTF_8), "HmacSHA256");

        // Legacy v1:<base64> ciphertext encrypted with old JWT secret before DataEncryptionKeyRing
        String legacyMaterial = Base64.getEncoder().encodeToString(oldJwt.getEncoded());
        byte[] legacyKeyBytes = MessageDigest.getInstance("SHA-256")
                .digest((legacyMaterial + ":hubcore-connector-key:v1").getBytes(StandardCharsets.UTF_8));
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher gcm = Cipher.getInstance("AES/GCM/NoPadding");
        gcm.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(legacyKeyBytes, "AES"), new GCMParameterSpec(128, iv));
        gcm.updateAAD("bot-legacy".getBytes(StandardCharsets.UTF_8));
        byte[] ct = gcm.doFinal("hc_legacy_secret_9911".getBytes(StandardCharsets.UTF_8));
        byte[] packed = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, packed, 0, iv.length);
        System.arraycopy(ct, 0, packed, iv.length, ct.length);
        String legacyCiphertext = "v1:" + Base64.getEncoder().encodeToString(packed);

        DataEncryptionKeyRing ringV1 = new DataEncryptionKeyRing(
                "v1:dedicated-hubcore-data-key-version-1-32chars!", oldJwt);
        HubCoreCipherService serviceV1 = new HubCoreCipherService(ringV1, new HubCoreProperties(), "", oldJwt);
        assertThat(serviceV1.decrypt("bot-legacy", legacyCiphertext)).isEqualTo("hc_legacy_secret_9911");

        String modernV1 = serviceV1.encrypt("bot-modern", "hc_modern_secret_2233");
        assertThat(modernV1).startsWith("enc:v1:");

        // Rotate JWT secret AND rotate primary data key to v2 while keeping v1 in keyring
        DataEncryptionKeyRing ringV2 = new DataEncryptionKeyRing(
                "v2:dedicated-hubcore-data-key-version-2-32chars!,v1:dedicated-hubcore-data-key-version-1-32chars!", newJwt);
        HubCoreCipherService serviceV2 = new HubCoreCipherService(ringV2, new HubCoreProperties(), "", newJwt);
        assertThat(serviceV2.decrypt("bot-modern", modernV1)).isEqualTo("hc_modern_secret_2233");
    }

    @Test
    void maskApiKeyHintNeverExposesFullSecret() {
        HubCoreCipherService cipher = new HubCoreCipherService(new HubCoreProperties());

        assertThat(cipher.maskApiKeyHint(null)).isNull();
        assertThat(cipher.maskApiKeyHint("   ")).isNull();
        assertThat(cipher.maskApiKeyHint("abc")).isEqualTo("••••");
        assertThat(cipher.maskApiKeyHint("abcd")).isEqualTo("••••");
        assertThat(cipher.maskApiKeyHint("abcdef")).isEqualTo("••••ef");
        assertThat(cipher.maskApiKeyHint("hc_live_98ab7f9a")).isEqualTo("••••7f9a");
    }
}
