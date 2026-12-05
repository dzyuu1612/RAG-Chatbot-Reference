package com.blueai.service.studio;

import com.blueai.config.studio.WidgetProtectionProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class WidgetClientAddressResolverTest {

    @Test
    void acceptsForwardedAddressOnlyFromConfiguredTrustedProxy() {
        WidgetProtectionProperties properties = new WidgetProtectionProperties();
        WidgetClientAddressResolver resolver = new WidgetClientAddressResolver(properties);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.10");
        request.addHeader("X-Forwarded-For", "203.0.113.8");

        assertThat(resolver.resolve(request)).isEqualTo("10.0.0.10");

        properties.setTrustForwardedHeaders(true);
        assertThat(resolver.resolve(request)).isEqualTo("10.0.0.10");

        properties.setTrustedProxyCidrs(List.of("10.0.0.0/8"));
        assertThat(resolver.resolve(request)).isEqualTo("203.0.113.8");

        request.setRemoteAddr("192.0.2.10");
        assertThat(resolver.resolve(request)).isEqualTo("192.0.2.10");
    }

    @Test
    void enforcesConstantTimeEdgeProxySecretAndEmitsUntrustedMetricWithThrottledWarnLog(CapturedOutput output) {
        WidgetProtectionProperties properties = new WidgetProtectionProperties();
        properties.setTrustForwardedHeaders(true);
        properties.setTrustedProxyCidrs(List.of("172.30.250.2/32"));
        properties.setTrustedProxySecret("edge-proxy-secret-at-least-32-characters-long");

        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        WidgetProtectionMetrics metrics = new WidgetProtectionMetrics(meterRegistry);
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-05T07:00:00Z"));
        Clock clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
        WidgetClientAddressResolver resolver = new WidgetClientAddressResolver(properties, metrics, clock);

        // 1) Matching CIDR + matching X-Edge-Proxy-Secret -> trusts X-Forwarded-For with 0 untrusted events
        MockHttpServletRequest validReq = new MockHttpServletRequest();
        validReq.setRemoteAddr("172.30.250.2");
        validReq.addHeader("X-Forwarded-For", "198.51.100.42, 172.30.249.1");
        validReq.addHeader(WidgetClientAddressResolver.PROXY_SECRET_HEADER, "edge-proxy-secret-at-least-32-characters-long");
        assertThat(resolver.resolve(validReq)).isEqualTo("198.51.100.42");

        // 2) Matching CIDR but missing/wrong X-Edge-Proxy-Secret -> ignores X-Forwarded-For & records metric
        String forgedPayload = "203.0.113.99-LOG-INJECTION-MARKER";
        MockHttpServletRequest badSecretReq = new MockHttpServletRequest();
        badSecretReq.setRemoteAddr("172.30.250.2");
        badSecretReq.addHeader("X-Forwarded-For", forgedPayload);
        badSecretReq.addHeader(WidgetClientAddressResolver.PROXY_SECRET_HEADER, "wrong-secret");
        assertThat(resolver.resolve(badSecretReq)).isEqualTo("172.30.250.2");

        // 3) Repeated untrusted requests within 60s increment metric every time while throttling WARN logs
        MockHttpServletRequest badCidrReq = new MockHttpServletRequest();
        badCidrReq.setRemoteAddr("172.18.0.9");
        badCidrReq.addHeader("X-Forwarded-For", forgedPayload);
        now.set(now.get().plusSeconds(10));
        assertThat(resolver.resolve(badCidrReq)).isEqualTo("172.18.0.9");
        now.set(now.get().plusSeconds(20));
        assertThat(resolver.resolve(badCidrReq)).isEqualTo("172.18.0.9");

        assertThat(meterRegistry.find(WidgetProtectionMetrics.METRIC_NAME)
                .tag("event", "untrusted_forwarded_for")
                .tag("scope", "proxy_trust")
                .counter()
                .count()).isEqualTo(3.0);

        // Advance past 60s cooldown -> next untrusted header logs suppressedCount=2
        now.set(now.get().plusSeconds(31));
        assertThat(resolver.resolve(badCidrReq)).isEqualTo("172.18.0.9");

        assertThat(meterRegistry.find(WidgetProtectionMetrics.METRIC_NAME)
                .tag("event", "untrusted_forwarded_for")
                .tag("scope", "proxy_trust")
                .counter()
                .count()).isEqualTo(4.0);
        assertThat(output.getAll())
                .contains("reason=proxy_secret_mismatch, suppressedCount=0")
                .contains("reason=cidr_mismatch, suppressedCount=2")
                .doesNotContain(forgedPayload);
    }

    @Test
    void stripsIpv6ZoneSuffixAndCapsResolvedAddressAtSixtyFourCharacters() {
        WidgetProtectionProperties properties = new WidgetProtectionProperties();
        properties.setTrustForwardedHeaders(true);
        properties.setTrustedProxyCidrs(List.of("fe80::/10"));
        WidgetClientAddressResolver resolver = new WidgetClientAddressResolver(properties);

        MockHttpServletRequest zonedRemote = new MockHttpServletRequest();
        zonedRemote.setRemoteAddr("fe80::1%eth0");
        assertThat(resolver.resolve(zonedRemote)).isEqualTo("fe80::1");

        MockHttpServletRequest bracketedZonedForwarded = new MockHttpServletRequest();
        bracketedZonedForwarded.setRemoteAddr("[fe80::2%en0]");
        bracketedZonedForwarded.addHeader("X-Forwarded-For", "2001:db8::abcd%eth1");
        assertThat(resolver.resolve(bracketedZonedForwarded)).isEqualTo("2001:db8::abcd");

        MockHttpServletRequest oversizedRemote = new MockHttpServletRequest();
        oversizedRemote.setRemoteAddr("x".repeat(65));
        String resolvedOversized = resolver.resolve(oversizedRemote);
        assertThat(resolvedOversized).isEqualTo("unknown");
        assertThat(resolvedOversized.length()).isLessThanOrEqualTo(64);
    }
}
