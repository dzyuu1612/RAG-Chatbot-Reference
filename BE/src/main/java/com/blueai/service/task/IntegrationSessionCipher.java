package com.blueai.service.task;

import com.blueai.config.auth.DataEncryptionKeyRing;
import com.blueai.config.task.AiTaskException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.List;

/**
 * Protects published bot API keys and integration runtime session tokens at rest using
 * {@link DataEncryptionKeyRing}, with legacy fallback to {@code jwtSecretKey} for pre-keyring rows.
 */
@Component
public class IntegrationSessionCipher {

    public static final String DOMAIN = "integration-sessions:v1";

    private final DataEncryptionKeyRing keyRing;

    public IntegrationSessionCipher(SecretKey jwtSecretKey) {
        this.keyRing = new DataEncryptionKeyRing("", jwtSecretKey);
    }

    @Autowired
    public IntegrationSessionCipher(DataEncryptionKeyRing keyRing) {
        if (keyRing == null) {
            throw new IllegalArgumentException("DataEncryptionKeyRing must not be null.");
        }
        this.keyRing = keyRing;
    }

    public String encrypt(String sessionId, String token) {
        try {
            return keyRing.encrypt(DOMAIN, sessionId, token);
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to protect integration session.", exception);
        }
    }

    public String decrypt(String sessionId, String value) {
        try {
            return keyRing.decrypt(DOMAIN, sessionId, value, List.of());
        } catch (Exception exception) {
            throw new AiTaskException(HttpStatus.GONE, "INTEGRATION_SESSION_KEY_CHANGED",
                    "Session credentials are unavailable; create a new integration session.");
        }
    }
}
