package com.blueai.service.hubcore;

import com.blueai.config.auth.ApiException;
import com.blueai.config.hubcore.HubCoreProperties;
import com.blueai.model.hubcore.BotHubCoreConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * SSRF-hardened HTTP GET client for fetching HubCore context payloads with DNS-rebinding IP pinning.
 */
@Service
public class HubCoreClientService {

    public static final int MIN_TIMEOUT_MS = 500;
    public static final int MAX_TIMEOUT_MS = 15_000;
    public static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024; // 2 MiB

    private static final Set<String> BLOCKED_HOSTNAMES = Set.of(
            "metadata.google.internal",
            "metadata",
            "instance-data",
            "0.0.0.0"
    );
    private static final Pattern SAFE_STATIC_QUERY_PATTERN = Pattern.compile("^[A-Za-z0-9._~=&,+%-]+$");

    public record HubCoreFetchResult(
            boolean reachable,
            int statusCode,
            long latencyMs,
            JsonNode jsonBody,
            String diagnosticMessage
    ) {
    }

    private final HubCoreProperties properties;
    private final ObjectMapper objectMapper;
    private final Environment environment;

    public HubCoreClientService(HubCoreProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, null);
    }

    @Autowired
    public HubCoreClientService(
            HubCoreProperties properties,
            ObjectMapper objectMapper,
            @Autowired(required = false) Environment environment
    ) {
        this.properties = properties == null ? new HubCoreProperties() : properties;
        this.objectMapper = objectMapper;
        this.environment = environment;
    }

    public String normalizeAuthHeaderName(String rawHeaderName) {
        if (rawHeaderName == null || rawHeaderName.isBlank()) {
            return BotHubCoreConfig.DEFAULT_AUTH_HEADER;
        }
        String trimmed = rawHeaderName.trim();
        if ("X-Api-Key".equalsIgnoreCase(trimmed)) {
            return "X-Api-Key";
        }
        if ("Authorization".equalsIgnoreCase(trimmed)) {
            return "Authorization";
        }
        if ("apiKey".equalsIgnoreCase(trimmed)) {
            return "apiKey";
        }
        throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "HUBCORE_AUTH_HEADER_INVALID",
                "Header xác thực HubCore chỉ hỗ trợ X-Api-Key, Authorization hoặc apiKey."
        );
    }

    public String normalizeEndpointPath(String rawEndpointPath) {
        if (rawEndpointPath == null || rawEndpointPath.isBlank()) {
            return BotHubCoreConfig.DEFAULT_ENDPOINT_PATH;
        }
        String trimmed = rawEndpointPath.trim();
        if (trimmed.length() > 255
                || trimmed.contains("#")
                || trimmed.codePoints().anyMatch(cp -> Character.isISOControl(cp) || Character.isWhitespace(cp))) {
            throw invalidEndpointPath();
        }
        int queryIdx = trimmed.indexOf('?');
        String pathPart = queryIdx >= 0 ? trimmed.substring(0, queryIdx) : trimmed;
        String queryPart = queryIdx >= 0 ? trimmed.substring(queryIdx + 1) : null;
        String pathLower = pathPart.toLowerCase(Locale.ROOT);
        if (pathPart.isEmpty()
                || !pathPart.startsWith("/")
                || pathPart.startsWith("//")
                || pathPart.contains("//")
                || pathPart.contains("..")
                || pathPart.contains("://")
                || pathPart.contains("\\")
                || pathLower.contains("%2e")
                || pathLower.contains("%5c")) {
            throw invalidEndpointPath();
        }
        if (queryPart != null && !SAFE_STATIC_QUERY_PATTERN.matcher(queryPart).matches()) {
            throw invalidEndpointPath();
        }
        return trimmed;
    }

    private static ApiException invalidEndpointPath() {
        return new ApiException(
                HttpStatus.BAD_REQUEST,
                "HUBCORE_ENDPOINT_INVALID",
                "Endpoint lấy dữ liệu HubCore phải bắt đầu bằng '/' và không chứa ký tự điều hướng không an toàn."
        );
    }

    public int clampTimeoutMs(Integer timeoutMs) {
        if (timeoutMs == null || timeoutMs <= 0) {
            return BotHubCoreConfig.DEFAULT_TIMEOUT_MS;
        }
        return Math.max(MIN_TIMEOUT_MS, Math.min(MAX_TIMEOUT_MS, timeoutMs));
    }

    /**
     * Validates URL syntax, scheme, authority, and literal/local host SSRF rules when saving configuration.
     */
    public URI validateConfigUrl(String rawUrl) {
        URI baseUri = parseAndValidateBaseUri(rawUrl);
        String host = stripIpv6Brackets(baseUri.getHost());
        if (looksLikeIpLiteralOrLocalHost(host)) {
            resolveAndValidateHost(host);
        }
        return baseUri;
    }

    /**
     * Builds the outbound HubCore GET URI and enforces full DNS/IP SSRF validation on all resolved addresses.
     */
    public URI buildAndValidateTargetUri(
            String rawBaseUrl,
            String rawEndpointPath,
            String query,
            List<String> allowedScopes
    ) {
        URI baseUri = parseAndValidateBaseUri(rawBaseUrl);
        resolveAndValidateHost(stripIpv6Brackets(baseUri.getHost()));
        return composeTargetUri(baseUri, rawEndpointPath, query, allowedScopes);
    }

    public HubCoreFetchResult fetch(
            String rawBaseUrl,
            String rawEndpointPath,
            String rawAuthHeaderName,
            String rawApiKey,
            String query,
            List<String> allowedScopes,
            Integer timeoutMs
    ) {
        String authHeader = normalizeAuthHeaderName(rawAuthHeaderName);
        int effectiveTimeoutMs = clampTimeoutMs(timeoutMs);
        URI baseUri = parseAndValidateBaseUri(rawBaseUrl);
        String targetHost = stripIpv6Brackets(baseUri.getHost());
        InetAddress[] pinnedAddresses = resolveAndValidateHost(targetHost);
        URI targetUri = composeTargetUri(baseUri, rawEndpointPath, query, allowedScopes);
        boolean allowInternalHost = isAllowedInternalHost(targetHost);

        long startNanos = System.nanoTime();
        try (CloseableHttpClient pinnedHttpClient = createPinnedHttpClient(
                effectiveTimeoutMs, targetHost, pinnedAddresses, allowInternalHost)) {
            RestClient client = RestClient.builder()
                    .requestFactory(new HttpComponentsClientHttpRequestFactory(pinnedHttpClient))
                    .build();
            RestClient.RequestHeadersSpec<?> spec = client.get()
                    .uri(targetUri)
                    .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE);
            applyAuthHeader(spec, authHeader, rawApiKey);

            return spec.exchange((request, response) -> {
                long latencyMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
                int statusCode = response.getStatusCode().value();
                if (statusCode >= 300 && statusCode < 400) {
                    return new HubCoreFetchResult(
                            false,
                            statusCode,
                            latencyMs,
                            null,
                            "HubCore trả về chuyển hướng HTTP " + statusCode + " (đã chặn để bảo vệ SSRF)."
                    );
                }
                if (statusCode < 200 || statusCode >= 300) {
                    return new HubCoreFetchResult(
                            false,
                            statusCode,
                            latencyMs,
                            null,
                            "HubCore trả về mã phản hồi HTTP " + statusCode + "."
                    );
                }
                byte[] bodyBytes;
                try {
                    bodyBytes = readBoundedBytes(response.getBody(), MAX_RESPONSE_BYTES);
                } catch (ResponseTooLargeException tooLarge) {
                    return new HubCoreFetchResult(
                            false,
                            413,
                            latencyMs,
                            null,
                            "Phản hồi từ HubCore vượt quá giới hạn an toàn 2MB."
                    );
                }
                if (bodyBytes.length == 0) {
                    return new HubCoreFetchResult(
                            false,
                            statusCode,
                            latencyMs,
                            null,
                            "HubCore trả về phản hồi rỗng."
                    );
                }
                JsonNode parsed = objectMapper.readTree(new String(bodyBytes, StandardCharsets.UTF_8));
                return new HubCoreFetchResult(
                        true,
                        statusCode,
                        latencyMs,
                        parsed,
                        "Kết nối HubCore thành công."
                );
            });
        } catch (ApiException exception) {
            throw exception;
        } catch (Exception exception) {
            long latencyMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            return new HubCoreFetchResult(
                    false,
                    0,
                    latencyMs,
                    null,
                    "Không thể kết nối hoặc đọc JSON hợp lệ từ HubCore trong thời gian cho phép."
            );
        }
    }

    /**
     * Creates an Apache HttpClient 5 instance whose {@link DnsResolver} is strictly pinned to the
     * pre-validated {@code pinnedAddresses}, eliminating DNS-rebinding TOCTOU while keeping
     * standard HTTPS TLS SNI, X.509 hostname verification, and HTTP Host headers intact.
     */
    protected CloseableHttpClient createPinnedHttpClient(
            int timeoutMs,
            String expectedHost,
            InetAddress[] pinnedAddresses,
            boolean allowInternalHost
    ) {
        String normalizedExpected = stripIpv6Brackets(expectedHost).toLowerCase(Locale.ROOT);
        InetAddress[] defensiveCopy = Arrays.copyOf(pinnedAddresses, pinnedAddresses.length);
        DnsResolver pinnedDnsResolver = new DnsResolver() {
            @Override
            public InetAddress[] resolve(String host) throws UnknownHostException {
                String candidate = stripIpv6Brackets(host == null ? "" : host.trim()).toLowerCase(Locale.ROOT);
                if (!normalizedExpected.equals(candidate)) {
                    throw new UnknownHostException("Blocked unpinned HubCore host resolution: " + host);
                }
                for (InetAddress address : defensiveCopy) {
                    validateAddressAllowed(address, allowInternalHost);
                }
                return Arrays.copyOf(defensiveCopy, defensiveCopy.length);
            }

            @Override
            public String resolveCanonicalHostname(String host) throws UnknownHostException {
                String candidate = stripIpv6Brackets(host == null ? "" : host.trim()).toLowerCase(Locale.ROOT);
                if (!normalizedExpected.equals(candidate)) {
                    throw new UnknownHostException("Blocked unpinned HubCore canonical lookup: " + host);
                }
                return expectedHost;
            }
        };

        Timeout timeout = Timeout.ofMilliseconds(timeoutMs);
        ConnectionConfig connectionConfig = ConnectionConfig.custom()
                .setConnectTimeout(timeout)
                .setSocketTimeout(timeout)
                .build();
        PoolingHttpClientConnectionManager connectionManager = PoolingHttpClientConnectionManagerBuilder.create()
                .setDnsResolver(pinnedDnsResolver)
                .setDefaultConnectionConfig(connectionConfig)
                .setMaxConnTotal(2)
                .setMaxConnPerRoute(2)
                .build();
        RequestConfig requestConfig = RequestConfig.custom()
                .setConnectionRequestTimeout(timeout)
                .setResponseTimeout(timeout)
                .setRedirectsEnabled(false)
                .build();
        return HttpClients.custom()
                .setConnectionManager(connectionManager)
                .setDefaultRequestConfig(requestConfig)
                .disableRedirectHandling()
                .disableAutomaticRetries()
                .build();
    }

    protected RestClient createRestClient(int timeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(HttpURLConnection connection, String httpMethod) throws IOException {
                super.prepareConnection(connection, httpMethod);
                connection.setInstanceFollowRedirects(false);
            }
        };
        Duration timeout = Duration.ofMillis(timeoutMs);
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);
        return RestClient.builder()
                .requestFactory(factory)
                .build();
    }

    protected InetAddress[] resolveHostAddresses(String host) throws UnknownHostException {
        return InetAddress.getAllByName(host);
    }

    public boolean isLoopbackAllowed() {
        if (!properties.isAllowLoopbackInDev() || isProductionProfile()) {
            return false;
        }
        return true;
    }

    public boolean isAllowedInternalHost(String rawHost) {
        if (isProductionProfile() || rawHost == null || rawHost.isBlank()) {
            return false;
        }
        String normalized = stripIpv6Brackets(rawHost.trim()).toLowerCase(Locale.ROOT);
        if (BLOCKED_HOSTNAMES.contains(normalized) || looksLikeIpLiteralOrLocalHost(normalized)) {
            return false;
        }
        List<String> allowed = properties.getAllowedInternalHosts();
        return allowed != null && allowed.stream()
                .filter(Objects::nonNull)
                .map(s -> s.trim().toLowerCase(Locale.ROOT))
                .anyMatch(normalized::equals);
    }

    private URI composeTargetUri(
            URI baseUri,
            String rawEndpointPath,
            String query,
            List<String> allowedScopes
    ) {
        String endpointPath = normalizeEndpointPath(rawEndpointPath);
        int queryIdx = endpointPath.indexOf('?');
        String cleanPath = queryIdx >= 0 ? endpointPath.substring(0, queryIdx) : endpointPath;
        String staticQuery = queryIdx >= 0 ? endpointPath.substring(queryIdx + 1) : null;

        String normalizedBase = baseUri.toString().replaceAll("/+$", "");
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(normalizedBase)
                .path(cleanPath);

        boolean hasPageParam = false;
        boolean hasSizeParam = false;
        if (staticQuery != null && !staticQuery.isEmpty()) {
            for (String pair : staticQuery.split("&")) {
                if (pair.isEmpty()) {
                    continue;
                }
                int eqIdx = pair.indexOf('=');
                if (eqIdx < 0) {
                    String decodedKey = decodeStaticQueryPart(pair);
                    if ("page".equalsIgnoreCase(decodedKey)) {
                        hasPageParam = true;
                    } else if ("size".equalsIgnoreCase(decodedKey)) {
                        hasSizeParam = true;
                    }
                    builder.queryParam(decodedKey);
                } else {
                    String decodedKey = decodeStaticQueryPart(pair.substring(0, eqIdx));
                    String decodedValue = decodeStaticQueryPart(pair.substring(eqIdx + 1));
                    if ("page".equalsIgnoreCase(decodedKey)) {
                        hasPageParam = true;
                    } else if ("size".equalsIgnoreCase(decodedKey)) {
                        hasSizeParam = true;
                    }
                    builder.queryParam(decodedKey, decodedValue);
                }
            }
        }

        String pathNoTrailingSlash = cleanPath.length() > 1 ? cleanPath.replaceAll("/+$", "") : cleanPath;
        if (pathNoTrailingSlash.toLowerCase(Locale.ROOT).endsWith("/esim/packages")) {
            if (!hasPageParam) {
                builder.queryParam("page", "1");
            }
            if (!hasSizeParam) {
                builder.queryParam("size", "200");
            }
        }

        if (query != null && !query.isBlank()) {
            builder.queryParam("q", query.trim());
        }
        if (allowedScopes != null && !allowedScopes.isEmpty()) {
            List<String> cleanScopes = allowedScopes.stream()
                    .filter(Objects::nonNull)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList();
            if (!cleanScopes.isEmpty()) {
                builder.queryParam("scopes", String.join(",", cleanScopes));
            }
        }
        URI targetUri = builder.build().encode().toUri();
        if (!Objects.equals(baseUri.getScheme(), targetUri.getScheme())
                || !Objects.equals(baseUri.getHost(), targetUri.getHost())
                || baseUri.getPort() != targetUri.getPort()
                || targetUri.getRawUserInfo() != null) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "HUBCORE_URL_INVALID",
                    "URL truy vấn HubCore không hợp lệ."
            );
        }
        return targetUri;
    }

    private static String decodeStaticQueryPart(String rawPart) {
        try {
            return UriUtils.decode(rawPart, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException exception) {
            throw invalidEndpointPath();
        }
    }

    private boolean isProductionProfile() {
        if (environment == null) {
            return false;
        }
        for (String profile : environment.getActiveProfiles()) {
            if ("prod".equalsIgnoreCase(profile) || "production".equalsIgnoreCase(profile)) {
                return true;
            }
        }
        return false;
    }

    private void applyAuthHeader(RestClient.RequestHeadersSpec<?> spec, String authHeader, String rawApiKey) {
        if (rawApiKey == null || rawApiKey.isBlank()) {
            return;
        }
        String trimmedKey = rawApiKey.trim();
        if (trimmedKey.codePoints().anyMatch(Character::isISOControl)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "HUBCORE_API_KEY_INVALID",
                    "API key HubCore không được chứa ký tự điều khiển."
            );
        }
        switch (authHeader) {
            case "Authorization" -> {
                String bearer = trimmedKey.regionMatches(true, 0, "Bearer ", 0, 7)
                        ? "Bearer " + trimmedKey.substring(7).trim()
                        : "Bearer " + trimmedKey;
                spec.header(HttpHeaders.AUTHORIZATION, bearer);
            }
            case "apiKey" -> spec.header("apiKey", trimmedKey);
            default -> spec.header("X-Api-Key", trimmedKey);
        }
    }

    private URI parseAndValidateBaseUri(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank() || rawUrl.trim().length() > 512) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "HUBCORE_URL_INVALID",
                    "HubCore Base URL không được để trống và tối đa 512 ký tự."
            );
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException exception) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "HUBCORE_URL_INVALID",
                    "HubCore Base URL không đúng định dạng URI hợp lệ."
            );
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String rawHost = uri.getHost();
        if (rawHost == null || rawHost.isBlank()
                || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "HUBCORE_URL_INVALID",
                    "HubCore Base URL không được chứa thông tin đăng nhập nhúng, query hoặc fragment."
            );
        }
        String host = stripIpv6Brackets(rawHost).toLowerCase(Locale.ROOT);
        boolean allowedInternal = isAllowedInternalHost(host);
        if (BLOCKED_HOSTNAMES.contains(host)
                || (!allowedInternal && (host.endsWith(".internal") || host.endsWith(".local")))) {
            throw ssrfBlocked("Địa chỉ nội bộ hoặc metadata cloud bị từ chối vì lý do bảo mật (SSRF).");
        }
        if ("https".equals(scheme)) {
            return uri;
        }
        if ("http".equals(scheme) && ((isLoopbackAllowed() && isLoopbackHostName(host)) || allowedInternal)) {
            return uri;
        }
        if (("https".equals(scheme) || "http".equals(scheme)) && looksLikeIpLiteralOrLocalHost(host)) {
            resolveAndValidateHost(host);
        }
        throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "HUBCORE_URL_INVALID",
                "HubCore Base URL bắt buộc dùng giao thức HTTPS (hoặc http://localhost / http://127.0.0.1 trong môi trường phát triển)."
        );
    }

    private InetAddress[] resolveAndValidateHost(String host) {
        InetAddress[] addresses;
        try {
            addresses = resolveHostAddresses(host);
        } catch (UnknownHostException exception) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "HUBCORE_HOST_UNRESOLVABLE",
                    "Không thể phân giải tên miền máy chủ HubCore."
            );
        }
        if (addresses == null || addresses.length == 0) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "HUBCORE_HOST_UNRESOLVABLE",
                    "Không thể phân giải địa chỉ IP của máy chủ HubCore."
            );
        }
        boolean allowInternalHost = isAllowedInternalHost(host);
        for (InetAddress address : addresses) {
            validateAddressAllowed(address, allowInternalHost);
        }
        return Arrays.copyOf(addresses, addresses.length);
    }

    void validateAddressAllowed(InetAddress address) {
        validateAddressAllowed(address, false);
    }

    void validateAddressAllowed(InetAddress address, boolean allowInternalSiteLocal) {
        if (address == null) {
            throw ssrfBlocked("Địa chỉ IP máy chủ HubCore không hợp lệ.");
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 16 && isIpv4MappedIpv6(bytes)) {
            try {
                address = InetAddress.getByAddress(Arrays.copyOfRange(bytes, 12, 16));
                bytes = address.getAddress();
            } catch (UnknownHostException ignored) {
                throw ssrfBlocked("Địa chỉ IPv6 ánh xạ nội bộ không được phép.");
            }
        }

        if (bytes.length == 16) {
            validateIpv6TransitionAndMetadataRanges(bytes);
        }

        if (address.isAnyLocalAddress() || address.isMulticastAddress() || address.isLinkLocalAddress()) {
            throw ssrfBlocked("Địa chỉ link-local/metadata hoặc multicast bị chặn (SSRF).");
        }
        if (address.isLoopbackAddress()) {
            if (!isLoopbackAllowed() && !allowInternalSiteLocal) {
                throw ssrfBlocked("Địa chỉ loopback không được phép trong môi trường sản xuất (SSRF).");
            }
            return;
        }
        if (address.isSiteLocalAddress()) {
            if (!allowInternalSiteLocal) {
                throw ssrfBlocked("Địa chỉ mạng nội bộ (RFC1918) bị chặn để ngăn ngừa SSRF.");
            }
            return;
        }

        if (bytes.length == 4) {
            int b0 = bytes[0] & 0xFF;
            int b1 = bytes[1] & 0xFF;
            // 0.0.0.0/8, 100.64.0.0/10 (CGNAT), 169.254.0.0/16 (cloud metadata), 198.18.0.0/15 (benchmarking), 224.0.0.0/4+
            if (b0 == 0
                    || (b0 == 100 && (b1 >= 64 && b1 <= 127))
                    || (b0 == 169 && b1 == 254)
                    || (b0 == 198 && (b1 == 18 || b1 == 19))
                    || b0 >= 224) {
                throw ssrfBlocked("Dải IP nội bộ/metadata cloud bị chặn để ngăn ngừa SSRF.");
            }
            if (!allowInternalSiteLocal
                    && (b0 == 10
                    || (b0 == 172 && (b1 >= 16 && b1 <= 31))
                    || (b0 == 192 && b1 == 168))) {
                throw ssrfBlocked("Dải IP nội bộ/metadata cloud bị chặn để ngăn ngừa SSRF.");
            }
            if (b0 == 127 && !isLoopbackAllowed() && !allowInternalSiteLocal) {
                throw ssrfBlocked("Địa chỉ loopback 127.0.0.0/8 không được phép trong môi trường sản xuất.");
            }
        } else if (bytes.length == 16) {
            int first = bytes[0] & 0xFF;
            int second = bytes[1] & 0xFF;
            if (first == 0xFE && (second & 0xC0) == 0x80) {
                throw ssrfBlocked("Địa chỉ IPv6 Link-Local bị chặn để ngăn ngừa SSRF.");
            }
            if (!allowInternalSiteLocal && (first & 0xFE) == 0xFC) {
                throw ssrfBlocked("Địa chỉ IPv6 nội bộ (ULA/Link-Local) bị chặn để ngăn ngừa SSRF.");
            }
        }
    }

    private static void validateIpv6TransitionAndMetadataRanges(byte[] bytes) {
        int w0 = u16(bytes, 0);
        int w1 = u16(bytes, 2);
        int w2 = u16(bytes, 4);
        int w3 = u16(bytes, 6);
        int w4 = u16(bytes, 8);
        int w5 = u16(bytes, 10);

        // AWS EC2 IPv6 IMDS & local services (fd00:ec2::/32, including fd00:ec2::254) — ALWAYS blocked
        if (w0 == 0xFD00 && w1 == 0x0EC2) {
            throw ssrfBlocked("Địa chỉ AWS IPv6 IMDS (fd00:ec2::/32) bị chặn để ngăn ngừa SSRF.");
        }
        // NAT64 well-known prefix (64:ff9b::/96) and local-use prefix (64:ff9b:1::/48)
        if (w0 == 0x0064 && w1 == 0xFF9B
                && ((w2 == 0 && w3 == 0 && w4 == 0 && w5 == 0) || w2 == 0x0001)) {
            throw ssrfBlocked("Địa chỉ IPv6 NAT64 (64:ff9b::) bị chặn để ngăn ngừa SSRF.");
        }
        // 6to4 transition range (2002::/16)
        if (w0 == 0x2002) {
            throw ssrfBlocked("Địa chỉ IPv6 6to4 (2002::/16) bị chặn để ngăn ngừa SSRF.");
        }
        // Teredo (2001:0000::/32), Benchmarking (2001:0002::/48), Documentation (2001:db8::/32)
        if (w0 == 0x2001 && (w1 == 0x0000 || (w1 == 0x0002 && w2 == 0x0000) || w1 == 0x0DB8)) {
            throw ssrfBlocked("Địa chỉ IPv6 chuyển tiếp/tài liệu (Teredo/Benchmarking/Documentation) bị chặn (SSRF).");
        }
        // SIIT IPv4-translated range (::ffff:0:0/96)
        if (w0 == 0 && w1 == 0 && w2 == 0 && w3 == 0 && w4 == 0xFFFF && w5 == 0) {
            throw ssrfBlocked("Địa chỉ IPv6 SIIT chuyển tiếp bị chặn để ngăn ngừa SSRF.");
        }
        // Deprecated IPv4-compatible IPv6 (::w.x.y.z, bytes 0..11 == 0, excluding :: and ::1)
        if (w0 == 0 && w1 == 0 && w2 == 0 && w3 == 0 && w4 == 0 && w5 == 0) {
            int w6 = u16(bytes, 12);
            int w7 = u16(bytes, 14);
            boolean isUnspecified = (w6 == 0 && w7 == 0);
            boolean isPureIpv6Loopback = (w6 == 0 && w7 == 1);
            if (!isUnspecified && !isPureIpv6Loopback) {
                throw ssrfBlocked("Địa chỉ IPv4-compatible IPv6 (::/96) bị chặn để ngăn ngừa SSRF.");
            }
        }
    }

    private static int u16(byte[] bytes, int offset) {
        return ((bytes[offset] & 0xFF) << 8) | (bytes[offset + 1] & 0xFF);
    }

    private static boolean isIpv4MappedIpv6(byte[] bytes) {
        for (int i = 0; i < 10; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return (bytes[10] & 0xFF) == 0xFF && (bytes[11] & 0xFF) == 0xFF;
    }

    private static boolean isLoopbackHostName(String host) {
        return "localhost".equalsIgnoreCase(host)
                || "127.0.0.1".equals(host)
                || "::1".equals(host);
    }

    private static boolean looksLikeIpLiteralOrLocalHost(String host) {
        if (isLoopbackHostName(host) || host.contains(":")) {
            return true;
        }
        return host.matches("\\d+\\.\\d+\\.\\d+\\.\\d+") || host.matches("\\d+");
    }

    private static String stripIpv6Brackets(String host) {
        if (host != null && host.startsWith("[") && host.endsWith("]") && host.length() > 2) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }

    private static byte[] readBoundedBytes(InputStream stream, int maxBytes) throws IOException {
        if (stream == null) {
            return new byte[0];
        }
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new ResponseTooLargeException();
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    private static ApiException ssrfBlocked(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "HUBCORE_SSRF_BLOCKED", message);
    }

    private static final class ResponseTooLargeException extends IOException {
    }
}
