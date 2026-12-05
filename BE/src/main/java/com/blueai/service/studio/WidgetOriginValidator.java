package com.blueai.service.studio;

import com.blueai.config.auth.ApiException;
import com.blueai.config.auth.CorsProperties;
import com.blueai.config.studio.WidgetProtectionProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Server-side Origin validator for public chatbot widget endpoints.
 *
 * <p>Enforces per-bot {@code allowedOrigins} stored in immutable {@code BotSnapshot}
 * releases without requiring a JVM restart, falling back to deployment-wide
 * {@code app.cors.widget-allowed-origins} and {@code app.widget.protection.require-origin}
 * when a bot has not configured an explicit origin allowlist.</p>
 */
@Component
public class WidgetOriginValidator {

    private final CorsProperties corsProperties;
    private final WidgetProtectionProperties protectionProperties;
    private final WidgetProtectionMetrics protectionMetrics;
    private final Environment environment;

    @Autowired
    public WidgetOriginValidator(
            CorsProperties corsProperties,
            WidgetProtectionProperties protectionProperties,
            @Nullable WidgetProtectionMetrics protectionMetrics,
            @Nullable Environment environment
    ) {
        this.corsProperties = corsProperties;
        this.protectionProperties = protectionProperties;
        this.protectionMetrics = protectionMetrics;
        this.environment = environment;
    }

    public WidgetOriginValidator(
            CorsProperties corsProperties,
            WidgetProtectionProperties protectionProperties,
            @Nullable WidgetProtectionMetrics protectionMetrics
    ) {
        this(corsProperties, protectionProperties, protectionMetrics, null);
    }

    public void verifyWidgetOrigin(
            @Nullable String botAllowedOrigins,
            @Nullable String originHeader,
            WidgetProtectionMetrics.Scope scope
    ) {
        List<String> botPatterns = parsePatterns(botAllowedOrigins);
        if (!botPatterns.isEmpty()) {
            if (originHeader == null || originHeader.isBlank() || "null".equalsIgnoreCase(originHeader.trim())) {
                reject(scope);
            }
            String normalizedOrigin = normalizeStrictOrigin(originHeader);
            if (normalizedOrigin == null || !matchesAny(botPatterns, normalizedOrigin)) {
                reject(scope);
            }
            return;
        }

        List<String> globalPatterns = parsePatternsList(
                corsProperties == null ? null : corsProperties.getWidgetAllowedOrigins()
        );
        boolean wildcardGlobal = globalPatterns.stream().anyMatch("*"::equals);

        if (originHeader == null || originHeader.isBlank()) {
            if (protectionProperties != null && protectionProperties.isRequireOrigin()) {
                reject(scope);
            }
            return;
        }

        if ("null".equalsIgnoreCase(originHeader.trim())) {
            reject(scope);
        }

        String normalizedOrigin = normalizeStrictOrigin(originHeader);
        if (normalizedOrigin == null) {
            reject(scope);
        }

        if (!wildcardGlobal && !matchesAny(globalPatterns, normalizedOrigin)) {
            reject(scope);
        }
    }

    public String normalizeAndValidateConfiguredOrigins(@Nullable String rawAllowedOrigins) {
        boolean prod = environment != null && environment.acceptsProfiles(Profiles.of("prod", "production"));
        return normalizeAndValidateConfiguredOrigins(rawAllowedOrigins, prod);
    }

    public static String normalizeAndValidateConfiguredOrigins(@Nullable String rawAllowedOrigins, boolean productionProfile) {
        if (rawAllowedOrigins == null || rawAllowedOrigins.isBlank()) {
            return null;
        }
        String[] tokens = rawAllowedOrigins.split("[,;\\n\\r]+");
        Set<String> normalized = new LinkedHashSet<>();
        for (String rawToken : tokens) {
            String trimmed = rawToken == null ? "" : rawToken.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String candidate = trimmed.replaceAll("/+$", "");
            if ("*".equals(candidate) || "null".equalsIgnoreCase(candidate) || candidate.chars().anyMatch(Character::isWhitespace)) {
                throw invalidOriginsException();
            }
            String canonical = canonicalizeConfiguredPattern(candidate, productionProfile);
            if (canonical == null) {
                throw invalidOriginsException();
            }
            normalized.add(canonical);
        }
        return normalized.isEmpty() ? null : String.join(", ", normalized);
    }

    private static String canonicalizeConfiguredPattern(String candidate, boolean productionProfile) {
        int wildcardIdx = candidate.indexOf("://*.");
        if (wildcardIdx > 0) {
            String scheme = candidate.substring(0, wildcardIdx).toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                return null;
            }
            String remainder = candidate.substring(wildcardIdx + 5);
            if (remainder.isEmpty() || remainder.contains("*") || remainder.contains("/")
                    || remainder.contains("?") || remainder.contains("#") || remainder.contains("@")) {
                return null;
            }
            String probeOrigin = normalizeStrictOrigin(scheme + "://sub." + remainder);
            if (probeOrigin == null) {
                return null;
            }
            URI probeUri = URI.create(probeOrigin);
            String probeHost = probeUri.getHost();
            if (probeHost == null || !probeHost.startsWith("sub.")) {
                return null;
            }
            String baseDomain = probeHost.substring(4);
            if (baseDomain.isEmpty() || !baseDomain.contains(".") || isLoopbackOrLocalhost(baseDomain)) {
                return null;
            }
            if (productionProfile && !"https".equals(scheme)) {
                return null;
            }
            int port = probeUri.getPort();
            return port == -1
                    ? scheme + "://*." + baseDomain
                    : scheme + "://*." + baseDomain + ":" + port;
        }

        if (candidate.contains("*")) {
            return null;
        }
        String normalizedOrigin = normalizeStrictOrigin(candidate);
        if (normalizedOrigin == null) {
            return null;
        }
        URI uri = URI.create(normalizedOrigin);
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (productionProfile && (!"https".equals(scheme) || isLoopbackOrLocalhost(host))) {
            return null;
        }
        return normalizedOrigin;
    }

    private static boolean isLoopbackOrLocalhost(String host) {
        String lower = host.toLowerCase(Locale.ROOT);
        return "localhost".equals(lower)
                || lower.endsWith(".localhost")
                || "127.0.0.1".equals(lower)
                || "0.0.0.0".equals(lower)
                || "[::1]".equals(lower)
                || "::1".equals(lower);
    }

    public static String normalizeStrictOrigin(@Nullable String rawOrigin) {
        if (rawOrigin == null || rawOrigin.isBlank()) {
            return null;
        }
        String candidate = rawOrigin.trim().replaceAll("/+$", "");
        if ("null".equalsIgnoreCase(candidate) || candidate.chars().anyMatch(Character::isWhitespace)) {
            return null;
        }
        try {
            URI uri = URI.create(candidate);
            if (uri.getScheme() == null || uri.getHost() == null) {
                return null;
            }
            if (uri.getRawUserInfo() != null
                    || (uri.getRawPath() != null && !uri.getRawPath().isEmpty())
                    || uri.getRawQuery() != null
                    || uri.getRawFragment() != null) {
                return null;
            }
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                return null;
            }
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            if (port != -1 && (port < 1 || port > 65535)) {
                return null;
            }
            boolean defaultPort = (port == -1)
                    || ("http".equals(scheme) && port == 80)
                    || ("https".equals(scheme) && port == 443);
            return defaultPort ? scheme + "://" + host : scheme + "://" + host + ":" + port;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static boolean matchesAny(List<String> patterns, String normalizedOrigin) {
        for (String pattern : patterns) {
            if (matchesPattern(pattern, normalizedOrigin)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesPattern(String rawPattern, String normalizedOrigin) {
        if (rawPattern == null || rawPattern.isBlank()) {
            return false;
        }
        String trimmed = rawPattern.trim().replaceAll("/+$", "");
        if ("*".equals(trimmed)) {
            return true;
        }
        int wildcardIdx = trimmed.indexOf("://*.");
        if (wildcardIdx > 0) {
            String canonicalWildcard = canonicalizeConfiguredPattern(trimmed, false);
            if (canonicalWildcard == null) {
                return false;
            }
            int idx = canonicalWildcard.indexOf("://*.");
            String patternScheme = canonicalWildcard.substring(0, idx);
            String hostAndPort = canonicalWildcard.substring(idx + 5);
            String baseDomain = hostAndPort;
            int patternPort = -1;
            int colonIdx = hostAndPort.lastIndexOf(':');
            if (colonIdx > 0) {
                baseDomain = hostAndPort.substring(0, colonIdx);
                patternPort = Integer.parseInt(hostAndPort.substring(colonIdx + 1));
            }
            URI originUri = URI.create(normalizedOrigin);
            String originScheme = originUri.getScheme().toLowerCase(Locale.ROOT);
            String originHost = originUri.getHost().toLowerCase(Locale.ROOT);
            int originPort = originUri.getPort();
            String requiredSuffix = "." + baseDomain;
            return patternScheme.equals(originScheme)
                    && patternPort == originPort
                    && originHost.endsWith(requiredSuffix)
                    && originHost.length() > requiredSuffix.length();
        }
        String normalizedPattern = normalizeStrictOrigin(trimmed);
        return normalizedPattern != null && normalizedPattern.equals(normalizedOrigin);
    }

    private static List<String> parsePatterns(@Nullable String rawPatterns) {
        if (rawPatterns == null || rawPatterns.isBlank()) {
            return List.of();
        }
        return Arrays.stream(rawPatterns.split("[,;\\s]+"))
                .map(String::trim)
                .filter(item -> !item.isEmpty())
                .toList();
    }

    private static List<String> parsePatternsList(@Nullable List<String> entries) {
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        List<String> flattened = new ArrayList<>();
        for (String entry : entries) {
            if (entry != null && !entry.isBlank()) {
                flattened.addAll(parsePatterns(entry));
            }
        }
        return flattened;
    }

    private void reject(WidgetProtectionMetrics.Scope scope) {
        if (protectionMetrics != null) {
            protectionMetrics.record(
                    WidgetProtectionMetrics.Event.ORIGIN_REJECTED,
                    scope == null ? WidgetProtectionMetrics.Scope.ORIGIN : scope
            );
        }
        throw new ApiException(
                HttpStatus.FORBIDDEN,
                "WIDGET_ORIGIN_NOT_ALLOWED",
                "Origin này không được phép sử dụng widget chatbot."
        );
    }

    private static ApiException invalidOriginsException() {
        return new ApiException(
                HttpStatus.BAD_REQUEST,
                "INVALID_WIDGET_ALLOWED_ORIGINS",
                "Danh sách miền cho phép (allowedOrigins) không hợp lệ: chỉ chấp nhận http(s)://domain hoặc https://*.domain.com, không dùng '*' hay đường dẫn."
        );
    }
}
