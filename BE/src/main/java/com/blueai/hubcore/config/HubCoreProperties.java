package com.blueai.hubcore.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.Objects;

@ConfigurationProperties(prefix = "app.hubcore")
public class HubCoreProperties {

    /**
     * Dedicated secret for encrypting HubCore API keys at rest.
     * Falls back to app.integration.session-encryption-key or JWT secret in dev/test when blank.
     */
    private String encryptionSecret;

    /**
     * Allows http://localhost and http://127.0.0.1 ONLY when explicitly enabled in local/dev/test
     * profiles. Fail-closed (false) by default and always forced off under prod/production profiles.
     */
    private boolean allowLoopbackInDev = false;

    /**
     * Explicit allowlist of internal container hostnames (e.g. qa-sandbox) honored ONLY outside
     * prod/production profiles for isolated QA environments.
     */
    private List<String> allowedInternalHosts = List.of();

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

    public List<String> getAllowedInternalHosts() {
        return allowedInternalHosts;
    }

    public void setAllowedInternalHosts(List<String> allowedInternalHosts) {
        if (allowedInternalHosts == null) {
            this.allowedInternalHosts = List.of();
            return;
        }
        this.allowedInternalHosts = allowedInternalHosts.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
