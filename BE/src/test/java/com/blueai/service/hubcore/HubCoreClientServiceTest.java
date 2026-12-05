package com.blueai.service.hubcore;

import com.blueai.config.auth.ApiException;
import com.blueai.config.hubcore.HubCoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HubCoreClientServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer localServer;
    private int port;

    @BeforeEach
    void startServer() throws Exception {
        localServer = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        port = localServer.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        if (localServer != null) {
            localServer.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://169.254.169.254",
            "https://169.254.169.254",
            "https://10.0.0.12",
            "https://172.16.5.4",
            "https://192.168.1.10",
            "https://100.64.1.1",
            "https://0.0.0.0",
            "https://metadata.google.internal",
            "https://hubcore.internal",
            "https://[::ffff:169.254.169.254]",
            "https://[fe80::1]",
            "https://[fc00::1]",
            "http://hubcore.partner.example",
            "https://admin:secret@hubcore.partner.example"
    })
    void blocksPrivateMetadataAndUnsafeUrlsAgainstSsrf(String unsafeUrl) {
        HubCoreProperties props = new HubCoreProperties();
        props.setAllowLoopbackInDev(true);
        HubCoreClientService client = new HubCoreClientService(props, objectMapper);

        assertThatThrownBy(() -> client.validateConfigUrl(unsafeUrl))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> client.buildAndValidateTargetUri(unsafeUrl, "/api/v1/context", "test", List.of()))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void blocksDnsResolvedPrivateIpAndDisallowsLoopbackInProd() {
        HubCoreProperties devProps = new HubCoreProperties();
        devProps.setAllowLoopbackInDev(true);
        HubCoreClientService dnsRebindClient = new HubCoreClientService(devProps, objectMapper) {
            @Override
            protected InetAddress[] resolveHostAddresses(String host) throws UnknownHostException {
                return new InetAddress[]{InetAddress.getByAddress(host, new byte[]{(byte) 169, (byte) 254, (byte) 169, (byte) 254})};
            }
        };

        assertThatThrownBy(() -> dnsRebindClient.fetch(
                "https://evil-rebind.example.com", "/api/v1/context", "X-Api-Key", "k", null, List.of(), 2000))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("HUBCORE_SSRF_BLOCKED"));

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        HubCoreClientService prodClient = new HubCoreClientService(devProps, objectMapper, prodEnv);
        assertThat(prodClient.isLoopbackAllowed()).isFalse();
        assertThatThrownBy(() -> prodClient.validateConfigUrl("http://127.0.0.1:" + port))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> prodClient.validateConfigUrl("https://127.0.0.1:" + port))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void sendsConfiguredAuthHeaderQueryScopesAndBlocksRedirectsAndOversizedBodies() {
        AtomicReference<String> receivedAuth = new AtomicReference<>();
        AtomicReference<String> receivedQuery = new AtomicReference<>();

        localServer.createContext("/api/v1/context", exchange -> {
            receivedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            receivedQuery.set(exchange.getRequestURI().getRawQuery());
            byte[] response = "[{\"sku\":\"HC-1\",\"price\":120000}]".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(response);
            }
        });

        localServer.createContext("/api/v1/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location", "http://169.254.169.254/latest/meta-data");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });

        localServer.createContext("/api/v1/oversized", exchange -> {
            byte[] oversized = new byte[HubCoreClientService.MAX_RESPONSE_BYTES + 1024];
            java.util.Arrays.fill(oversized, (byte) 'a');
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, oversized.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(oversized);
            }
        });
        localServer.start();

        HubCoreProperties props = new HubCoreProperties();
        props.setAllowLoopbackInDev(true);
        HubCoreClientService client = new HubCoreClientService(props, objectMapper);
        String baseUrl = "http://127.0.0.1:" + port;

        var ok = client.fetch(baseUrl, "/api/v1/context", "Authorization", "hc_token_123",
                "esim japan", List.of("products", "pricing"), 3000);
        assertThat(ok.reachable()).isTrue();
        assertThat(ok.statusCode()).isEqualTo(200);
        assertThat(receivedAuth.get()).isEqualTo("Bearer hc_token_123");
        assertThat(receivedQuery.get()).contains("q=esim%20japan").contains("scopes=products,pricing");

        var redirected = client.fetch(baseUrl, "/api/v1/redirect", "X-Api-Key", "hc_token_123",
                null, List.of(), 3000);
        assertThat(redirected.reachable()).isFalse();
        assertThat(redirected.statusCode()).isEqualTo(302);

        var oversized = client.fetch(baseUrl, "/api/v1/oversized", "apiKey", "hc_token_123",
                null, List.of(), 3000);
        assertThat(oversized.reachable()).isFalse();
        assertThat(oversized.statusCode()).isEqualTo(413);
    }

    @Test
    void loopbackDefaultsOffAndAllowedInternalHostsWorksOnlyOutsideProdWithoutAllowingMetadata() {
        HubCoreProperties defaultProps = new HubCoreProperties();
        assertThat(defaultProps.isAllowLoopbackInDev()).isFalse();
        HubCoreClientService defaultClient = new HubCoreClientService(defaultProps, objectMapper);
        assertThat(defaultClient.isLoopbackAllowed()).isFalse();
        assertThatThrownBy(() -> defaultClient.validateConfigUrl("http://127.0.0.1:" + port))
                .isInstanceOf(ApiException.class);

        HubCoreProperties qaProps = new HubCoreProperties();
        qaProps.setAllowedInternalHosts(List.of("qa-sandbox"));
        MockEnvironment qaEnv = new MockEnvironment();
        qaEnv.setActiveProfiles("qa");

        HubCoreClientService qaClient = new HubCoreClientService(qaProps, objectMapper, qaEnv) {
            @Override
            protected InetAddress[] resolveHostAddresses(String host) throws UnknownHostException {
                if ("qa-sandbox".equalsIgnoreCase(host)) {
                    return new InetAddress[]{InetAddress.getByAddress(host, new byte[]{(byte) 172, 18, 0, 5})};
                }
                return super.resolveHostAddresses(host);
            }
        };
        assertThat(qaClient.validateConfigUrl("http://qa-sandbox:9090").toString())
                .isEqualTo("http://qa-sandbox:9090");
        assertThat(qaClient.buildAndValidateTargetUri("http://qa-sandbox:9090", "/api/v1/context", "esim", List.of("products")).toString())
                .contains("http://qa-sandbox:9090/api/v1/context");

        // Unlisted internal host is still blocked in QA
        assertThatThrownBy(() -> qaClient.validateConfigUrl("http://redis:6379"))
                .isInstanceOf(ApiException.class);

        // Cloud metadata IP is still blocked even if an allowed internal hostname resolves to 169.254.169.254
        HubCoreClientService metadataRebindQaClient = new HubCoreClientService(qaProps, objectMapper, qaEnv) {
            @Override
            protected InetAddress[] resolveHostAddresses(String host) throws UnknownHostException {
                return new InetAddress[]{InetAddress.getByAddress(host, new byte[]{(byte) 169, (byte) 254, (byte) 169, (byte) 254})};
            }
        };
        assertThatThrownBy(() -> metadataRebindQaClient.buildAndValidateTargetUri(
                "http://qa-sandbox:9090", "/api/v1/context", null, List.of()))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo("HUBCORE_SSRF_BLOCKED"));

        // Production profile ignores allowedInternalHosts completely
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        HubCoreClientService prodClient = new HubCoreClientService(qaProps, objectMapper, prodEnv);
        assertThat(prodClient.isAllowedInternalHost("qa-sandbox")).isFalse();
        assertThatThrownBy(() -> prodClient.validateConfigUrl("http://qa-sandbox:9090"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void pinsValidatedIpAddressToPreventDnsRebindingToctouAndPreservesHostHeader() {
        AtomicReference<String> receivedHostHeader = new AtomicReference<>();
        localServer.createContext("/api/v1/context", exchange -> {
            receivedHostHeader.set(exchange.getRequestHeaders().getFirst("Host"));
            byte[] response = "[{\"sku\":\"PINNED-1\"}]".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(response);
            }
        });
        localServer.start();

        HubCoreProperties qaProps = new HubCoreProperties();
        qaProps.setAllowedInternalHosts(List.of("partner-rebind.example"));
        MockEnvironment qaEnv = new MockEnvironment();
        qaEnv.setActiveProfiles("qa");

        AtomicInteger dnsLookupCount = new AtomicInteger(0);
        HubCoreClientService pinnedClient = new HubCoreClientService(qaProps, objectMapper, qaEnv) {
            @Override
            protected InetAddress[] resolveHostAddresses(String host) throws UnknownHostException {
                int call = dnsLookupCount.incrementAndGet();
                if (call == 1) {
                    return new InetAddress[]{InetAddress.getByAddress(host, new byte[]{127, 0, 0, 1})};
                }
                // Simulated TOCTOU DNS rebinding flip to cloud metadata on any second lookup
                return new InetAddress[]{InetAddress.getByAddress(host, new byte[]{(byte) 169, (byte) 254, (byte) 169, (byte) 254})};
            }
        };

        var result = pinnedClient.fetch(
                "http://partner-rebind.example:" + port,
                "/api/v1/context",
                "X-Api-Key",
                "hc_pin_test_key",
                "esim",
                List.of("products"),
                3000
        );

        assertThat(result.reachable()).isTrue();
        assertThat(result.statusCode()).isEqualTo(200);
        assertThat(dnsLookupCount.get())
                .as("DNS must be resolved once and pinned onto the socket without a second OS lookup")
                .isEqualTo(1);
        assertThat(receivedHostHeader.get()).isEqualTo("partner-rebind.example:" + port);
    }

    @Test
    void supportsSafeStaticQueryParamsAndDefaultsBlueSimEsimPackagesPaginationWithApiKeyHeader() {
        AtomicReference<String> receivedApiKey = new AtomicReference<>();
        AtomicReference<String> receivedRawQuery = new AtomicReference<>();

        localServer.createContext("/api/open/v1/esim/packages", exchange -> {
            receivedApiKey.set(exchange.getRequestHeaders().getFirst("apiKey"));
            receivedRawQuery.set(exchange.getRequestURI().getRawQuery());
            byte[] response = "{\"code\":200,\"data\":{\"packageList\":[{\"sku\":\"BS-JP-7D\"}]}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(response);
            }
        });
        localServer.start();

        HubCoreProperties props = new HubCoreProperties();
        props.setAllowLoopbackInDev(true);
        HubCoreClientService client = new HubCoreClientService(props, objectMapper);
        String baseUrl = "http://127.0.0.1:" + port;

        // 1. Safe static query parameters are accepted; traversal / fragment / whitespace are rejected
        assertThat(client.normalizeEndpointPath("/api/open/v1/esim/packages?page=1&size=200"))
                .isEqualTo("/api/open/v1/esim/packages?page=1&size=200");
        assertThatThrownBy(() -> client.normalizeEndpointPath("/api/open/v1/esim/packages?page=1#frag"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> client.normalizeEndpointPath("/api/open/v1/esim/packages?page=1 bad"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> client.normalizeEndpointPath("/api/open/v1/../admin?page=1"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> client.normalizeEndpointPath("/api/open/v1/%2e%2e/admin"))
                .isInstanceOf(ApiException.class);

        // 2. Auto-defaults page=1&size=200 when path ends with /esim/packages and omits page/size
        var autoPaged = client.fetch(baseUrl, "/api/open/v1/esim/packages", "apiKey",
                "sk_sandbox_bluesim_secret", "nhật bản", List.of("products"), 3000);
        assertThat(autoPaged.reachable()).isTrue();
        assertThat(receivedApiKey.get()).isEqualTo("sk_sandbox_bluesim_secret");
        assertThat(receivedRawQuery.get())
                .contains("page=1")
                .contains("size=200")
                .contains("q=")
                .contains("scopes=products");

        // 3. Explicit static page/size on /esim/packages are preserved without duplication
        var explicitPaged = client.fetch(baseUrl, "/api/open/v1/esim/packages?page=2&size=50", "apiKey",
                "sk_sandbox_bluesim_secret", null, List.of(), 3000);
        assertThat(explicitPaged.reachable()).isTrue();
        assertThat(receivedRawQuery.get()).isEqualTo("page=2&size=50");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "64:ff9b::169.254.169.254",
            "64:ff9b::127.0.0.1",
            "64:ff9b:1::1",
            "2002:a9fe:a9fe::1",
            "2002:7f00:0001::1",
            "2001:0000:4136:e378:8000:63bf:3fff:fdd2",
            "2001:db8::1",
            "2001:2::1",
            "::127.0.0.1",
            "::169.254.169.254",
            "fd00:ec2::254",
            "198.18.0.10",
            "198.19.255.254"
    })
    void blocksIpv6TransitionRangesIpv4CompatibleAddressesBenchmarkingAndAwsImdsEvenForInternalHosts(String blockedIp)
            throws Exception {
        HubCoreProperties props = new HubCoreProperties();
        props.setAllowLoopbackInDev(true);
        props.setAllowedInternalHosts(List.of("internal-hubcore"));
        MockEnvironment qaEnv = new MockEnvironment();
        qaEnv.setActiveProfiles("qa");
        HubCoreClientService client = new HubCoreClientService(props, objectMapper, qaEnv);

        InetAddress parsed = InetAddress.getByName(blockedIp);
        assertThatThrownBy(() -> client.validateAddressAllowed(parsed, false))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo("HUBCORE_SSRF_BLOCKED"));
        assertThatThrownBy(() -> client.validateAddressAllowed(parsed, true))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo("HUBCORE_SSRF_BLOCKED"));
    }
}
