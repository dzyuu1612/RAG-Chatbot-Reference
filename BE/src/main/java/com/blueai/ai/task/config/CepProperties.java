package com.blueai.ai.task.config;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Configuration properties for CEP integration rich responses (e.g. country banner assets).
 */
@ConfigurationProperties(prefix = "app.cep")
public class CepProperties {

    private static final Logger log = LoggerFactory.getLogger(CepProperties.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> ALLOWED_IMAGE_EXTENSIONS = Set.of(".png", ".jpg", ".jpeg", ".webp");
    private static final int MAX_BANNER_URL_LENGTH = 500;

    private Map<String, String> countryBannerUrls = new LinkedHashMap<>();
    private String countryBannerUrlsJson = "";

    public Map<String, String> getCountryBannerUrls() {
        return countryBannerUrls;
    }

    public void setCountryBannerUrls(Map<String, String> countryBannerUrls) {
        this.countryBannerUrls = countryBannerUrls == null
                ? new LinkedHashMap<>()
                : new LinkedHashMap<>(countryBannerUrls);
    }

    public String getCountryBannerUrlsJson() {
        return countryBannerUrlsJson;
    }

    public void setCountryBannerUrlsJson(String countryBannerUrlsJson) {
        this.countryBannerUrlsJson = countryBannerUrlsJson == null ? "" : countryBannerUrlsJson;
    }

    /**
     * Resolves a validated HTTPS raster banner URL (.png, .jpg, .jpeg, .webp) for an ISO2 country code.
     * Explicit map entries in {@code countryBannerUrls} take precedence over {@code countryBannerUrlsJson}.
     */
    public Optional<String> resolveBannerUrl(String countryCode) {
        if (countryCode == null || countryCode.isBlank()) {
            return Optional.empty();
        }
        String normalizedCode = countryCode.trim().toUpperCase(Locale.ROOT);
        Map<String, String> merged = new LinkedHashMap<>();
        parseJsonBannerMap().forEach((k, v) -> putNormalized(merged, k, v));
        if (countryBannerUrls != null) {
            countryBannerUrls.forEach((k, v) -> putNormalized(merged, k, v));
        }

        String candidate = merged.get(normalizedCode);
        return isValidRasterBannerUrl(candidate) ? Optional.of(candidate.trim()) : Optional.empty();
    }

    /**
     * Validates that a banner URL uses HTTPS, has a valid host, contains no whitespace/control characters,
     * is bounded in length, and points to a raster image extension (.png, .jpg, .jpeg, .webp; never .svg).
     */
    public static boolean isValidRasterBannerUrl(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        String trimmed = url.trim();
        if (trimmed.length() > MAX_BANNER_URL_LENGTH) {
            return false;
        }
        if (trimmed.codePoints().anyMatch(cp -> Character.isWhitespace(cp) || Character.isISOControl(cp))) {
            return false;
        }
        try {
            URI uri = URI.create(trimmed);
            if (!"https".equalsIgnoreCase(uri.getScheme())) {
                return false;
            }
            if (uri.getHost() == null || uri.getHost().isBlank() || uri.getRawUserInfo() != null) {
                return false;
            }
            String path = uri.getRawPath();
            if (path == null || path.isBlank()) {
                return false;
            }
            String lowerPath = path.toLowerCase(Locale.ROOT);
            return ALLOWED_IMAGE_EXTENSIONS.stream().anyMatch(lowerPath::endsWith);
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    private Map<String, String> parseJsonBannerMap() {
        if (countryBannerUrlsJson == null || countryBannerUrlsJson.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, String> parsed = JSON.readValue(
                    countryBannerUrlsJson, new TypeReference<Map<String, String>>() {});
            return parsed == null ? Map.of() : parsed;
        } catch (Exception ex) {
            log.warn("Ignoring malformed app.cep.country-banner-urls-json configuration: {}", ex.getMessage());
            return Map.of();
        }
    }

    private static void putNormalized(Map<String, String> target, String key, String value) {
        if (key == null || key.isBlank()) {
            return;
        }
        target.put(key.trim().toUpperCase(Locale.ROOT), value);
    }
}
