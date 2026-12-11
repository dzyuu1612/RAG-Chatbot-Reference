package com.blueai.hubcore.service;

import com.blueai.auth.exception.ApiException;
import com.blueai.hubcore.config.HubCoreProperties;
import org.junit.jupiter.api.Test;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;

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

        assertThat(encrypted1).startsWith("v1:").isNotEqualTo(encrypted2);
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
