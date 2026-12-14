package com.blueai.studio.service;

import com.blueai.studio.config.WidgetProtectionProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

/**
 * Resolves the caller address without trusting spoofable forwarding headers by
 * default. Deployments may opt in only when a trusted reverse proxy is the
 * sole network path to the backend, replaces/appends X-Forwarded-For itself,
 * and its source CIDR is configured explicitly.
 *
 * <p>IPv4 addresses are normalized at {@code /32}, and IPv6 addresses are masked
 * to {@code /64} so rotating SLAAC/privacy suffixes in the same {@code /64}
 * allocation share rate-limit buckets.</p>
 */
@Service
public class WidgetClientAddressResolver {

    private final WidgetProtectionProperties properties;

    public WidgetClientAddressResolver(WidgetProtectionProperties properties) {
        this.properties = properties;
    }

    public String resolve(HttpServletRequest request) {
        String rawRemote = trimOrNull(request.getRemoteAddr());
        if (rawRemote == null) {
            return "unknown";
        }
        if (!properties.isTrustForwardedHeaders()
                || !isTrustedProxy(rawRemote, properties.getTrustedProxyCidrs())) {
            return normalizeClientAddress(rawRemote);
        }

        List<String> forwardedHops = extractForwardedHops(request);
        for (int i = forwardedHops.size() - 1; i >= 0; i--) {
            String hop = forwardedHops.get(i);
            if (!isLiteralIpAddress(hop)) {
                break;
            }
            if (!isTrustedProxy(hop, properties.getTrustedProxyCidrs())) {
                return normalizeClientAddress(hop);
            }
        }
        return normalizeClientAddress(rawRemote);
    }

    private List<String> extractForwardedHops(HttpServletRequest request) {
        List<String> hops = new ArrayList<>();
        Enumeration<String> headers = request.getHeaders("X-Forwarded-For");
        if (headers != null && headers.hasMoreElements()) {
            while (headers.hasMoreElements()) {
                appendHeaderTokens(headers.nextElement(), hops);
            }
        } else {
            appendHeaderTokens(request.getHeader("X-Forwarded-For"), hops);
        }
        return hops;
    }

    private static void appendHeaderTokens(String headerValue, List<String> hops) {
        if (headerValue == null || headerValue.isBlank()) {
            return;
        }
        for (String token : headerValue.split(",")) {
            String trimmed = token.trim();
            if (!trimmed.isEmpty()) {
                hops.add(trimmed);
            }
        }
    }

    private static String normalizeClientAddress(String raw) {
        if (!isLiteralIpAddress(raw)) {
            return raw;
        }
        try {
            InetAddress address = InetAddress.getByName(raw);
            byte[] bytes = address.getAddress();
            if (bytes.length == 16) {
                for (int i = 8; i < 16; i++) {
                    bytes[i] = 0;
                }
                return InetAddress.getByAddress(bytes).getHostAddress();
            }
            return address.getHostAddress();
        } catch (UnknownHostException exception) {
            return raw;
        }
    }

    private static String trimOrNull(String address) {
        if (address == null || address.isBlank()) {
            return null;
        }
        return address.trim();
    }

    private boolean isTrustedProxy(String remoteAddress, List<String> cidrs) {
        if (!isLiteralIpAddress(remoteAddress) || cidrs == null || cidrs.isEmpty()) {
            return false;
        }
        return cidrs.stream().anyMatch(cidr -> isWithinCidr(remoteAddress, cidr));
    }

    private boolean isWithinCidr(String address, String cidr) {
        if (cidr == null) {
            return false;
        }
        String[] parts = cidr.trim().split("/", -1);
        if (parts.length != 2 || !isLiteralIpAddress(parts[0].trim())) {
            return false;
        }
        try {
            InetAddress candidate = InetAddress.getByName(address);
            InetAddress network = InetAddress.getByName(parts[0].trim());
            byte[] candidateBytes = candidate.getAddress();
            byte[] networkBytes = network.getAddress();
            if (candidateBytes.length != networkBytes.length) {
                return false;
            }
            int prefixLength = Integer.parseInt(parts[1].trim());
            if (prefixLength < 0 || prefixLength > candidateBytes.length * Byte.SIZE) {
                return false;
            }
            int completeBytes = prefixLength / Byte.SIZE;
            int remainingBits = prefixLength % Byte.SIZE;
            for (int index = 0; index < completeBytes; index++) {
                if (candidateBytes[index] != networkBytes[index]) {
                    return false;
                }
            }
            if (remainingBits == 0) {
                return true;
            }
            int mask = 0xFF << (Byte.SIZE - remainingBits);
            return (candidateBytes[completeBytes] & mask) == (networkBytes[completeBytes] & mask);
        } catch (UnknownHostException | NumberFormatException exception) {
            return false;
        }
    }

    private static boolean isLiteralIpAddress(String address) {
        if (address == null || address.length() > 64 || !address.matches("[0-9a-fA-F:.]+")) {
            return false;
        }
        try {
            InetAddress.getByName(address);
            return true;
        } catch (UnknownHostException exception) {
            return false;
        }
    }
}
