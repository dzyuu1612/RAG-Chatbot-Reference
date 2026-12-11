package com.blueai.customer.service;

import com.blueai.auth.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

@Component
public class CustomerOriginValidator {

    public void verifyOriginAllowed(String allowedOriginsConfig, String originHeader) {
        verifyEmbedOriginAllowed(allowedOriginsConfig, originHeader);
    }

    public void verifyEmbedOriginAllowed(String allowedOriginsConfig, String originHeader) {
        if (!isEmbedOriginAllowed(allowedOriginsConfig, originHeader)) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "ORIGIN_NOT_ALLOWED",
                    "Request origin is not permitted for this customer key."
            );
        }
    }

    public void verifyExternalOriginAllowed(String allowedOriginsConfig, String originHeader) {
        if (!isExternalOriginAllowed(allowedOriginsConfig, originHeader)) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "ORIGIN_NOT_ALLOWED",
                    "Request origin is not permitted for this customer key."
            );
        }
    }

    public boolean isOriginAllowed(String allowedOriginsConfig, String originHeader) {
        return isEmbedOriginAllowed(allowedOriginsConfig, originHeader);
    }

    public boolean isEmbedOriginAllowed(String allowedOriginsConfig, String originHeader) {
        return checkOrigin(allowedOriginsConfig, originHeader, true);
    }

    public boolean isExternalOriginAllowed(String allowedOriginsConfig, String originHeader) {
        return checkOrigin(allowedOriginsConfig, originHeader, false);
    }

    private boolean checkOrigin(String allowedOriginsConfig, String originHeader, boolean requireOriginWhenRestricted) {
        if (allowedOriginsConfig == null || allowedOriginsConfig.isBlank()) {
            return true;
        }
        List<String> patterns = Arrays.stream(allowedOriginsConfig.split("[,;\\s]+"))
                .map(String::trim)
                .filter(item -> !item.isEmpty())
                .toList();
        if (patterns.isEmpty() || patterns.contains("*")) {
            return true;
        }
        if (originHeader == null || originHeader.isBlank()) {
            return !requireOriginWhenRestricted;
        }
        if ("null".equalsIgnoreCase(originHeader.trim())) {
            return false;
        }
        String normalizedOrigin = normalizeOrigin(originHeader);
        if (normalizedOrigin == null) {
            return false;
        }
        for (String pattern : patterns) {
            if ("*".equals(pattern)) {
                return true;
            }
            if (matchesPattern(pattern, normalizedOrigin)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesPattern(String rawPattern, String normalizedOrigin) {
        String trimmed = rawPattern.trim().replaceAll("/+$", "").toLowerCase(Locale.ROOT);
        if (trimmed.equals(normalizedOrigin)) {
            return true;
        }
        if (trimmed.contains("://*.")) {
            int idx = trimmed.indexOf("://*.");
            String scheme = trimmed.substring(0, idx);
            String domainSuffix = trimmed.substring(idx + 4); // includes leading dot, e.g. ".example.com"
            try {
                URI uri = URI.create(normalizedOrigin);
                String originScheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
                String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
                return scheme.equals(originScheme)
                        && (host.endsWith(domainSuffix) && host.length() > domainSuffix.length());
            } catch (IllegalArgumentException ex) {
                return false;
            }
        }
        String normalizedPattern = normalizeOrigin(trimmed);
        return normalizedPattern != null && normalizedPattern.equals(normalizedOrigin);
    }

    public static String normalizeOrigin(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(value.trim());
            if (uri.getScheme() == null || uri.getHost() == null) {
                return null;
            }
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            boolean defaultPort = (port == -1)
                    || ("http".equals(scheme) && port == 80)
                    || ("https".equals(scheme) && port == 443);
            return defaultPort ? scheme + "://" + host : scheme + "://" + host + ":" + port;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
