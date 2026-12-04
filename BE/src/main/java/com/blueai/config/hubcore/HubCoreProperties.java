package com.blueai.config.hubcore;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.hubcore")
public class HubCoreProperties {

    /**
     * Dedicated secret for encrypting HubCore API keys at rest.
     * Falls back to app.integration.session-encryption-key or JWT secret in dev/test when blank.
     */
    private String encryptionSecret;

    /**
     * Allows http://localhost and http://127.0.0.1 in local/dev/test environments so MockWebServer
     * and local HubCore sandboxes can be tested safely. Forced off under prod/production profiles,
     * and private LAN / link-local metadata IPs (e.g. 169.254.169.254) are always blocked.
     */
    private boolean allowLoopbackInDev = true;

    public String getEncryptionSecret() {
        return encryptionSecret;
    }

    public void setEncryptionSecret(String encryptionSecret) {
        this.encryptionSecret = encryptionSecret;
    }

    public boolean isAllowLoopbackInDev() {
        return allowLoopbackInDev;
    }

    public void setAllowLoopbackInDev(boolean allowLoopbackInDev) {
        this.allowLoopbackInDev = allowLoopbackInDev;
    }
}
