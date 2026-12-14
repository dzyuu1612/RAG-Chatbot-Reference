package com.blueai.studio.service;

import com.blueai.studio.config.WidgetProtectionProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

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
    void walksRightmostUntrustedHopAcrossMultipleXffHeadersIgnoringSpoofedLeftmost() {
        WidgetProtectionProperties properties = new WidgetProtectionProperties();
        properties.setTrustForwardedHeaders(true);
        properties.setTrustedProxyCidrs(List.of("10.0.0.0/8", "172.16.0.0/12"));
        WidgetClientAddressResolver resolver = new WidgetClientAddressResolver(properties);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.5");
        request.addHeader("X-Forwarded-For", "198.51.100.99, 203.0.113.42");
        request.addHeader("X-Forwarded-For", "172.16.10.2, 10.1.2.3");

        assertThat(resolver.resolve(request)).isEqualTo("203.0.113.42");
    }

    @Test
    void masksIpv6ToSlash64AndMatchesIpv6ProxyCidrBeforeMasking() {
        WidgetProtectionProperties properties = new WidgetProtectionProperties();
        properties.setTrustForwardedHeaders(true);
        properties.setTrustedProxyCidrs(List.of("2001:db8:ff::1/128"));
        WidgetClientAddressResolver resolver = new WidgetClientAddressResolver(properties);

        MockHttpServletRequest req1 = new MockHttpServletRequest();
        req1.setRemoteAddr("2001:db8:ff::1");
        req1.addHeader("X-Forwarded-For", "2001:db8:abcd:1234:1111:2222:3333:4444");

        MockHttpServletRequest req2 = new MockHttpServletRequest();
        req2.setRemoteAddr("2001:db8:ff::1");
        req2.addHeader("X-Forwarded-For", "2001:db8:abcd:1234:aaaa:bbbb:cccc:dddd");

        MockHttpServletRequest reqOtherPrefix = new MockHttpServletRequest();
        reqOtherPrefix.setRemoteAddr("2001:db8:ff::1");
        reqOtherPrefix.addHeader("X-Forwarded-For", "2001:db8:abcd:1235::1");

        String resolved1 = resolver.resolve(req1);
        String resolved2 = resolver.resolve(req2);
        String resolvedOther = resolver.resolve(reqOtherPrefix);

        assertThat(resolved1).isEqualTo("2001:db8:abcd:1234:0:0:0:0");
        assertThat(resolved2).isEqualTo(resolved1);
        assertThat(resolvedOther).isEqualTo("2001:db8:abcd:1235:0:0:0:0");
    }
}
