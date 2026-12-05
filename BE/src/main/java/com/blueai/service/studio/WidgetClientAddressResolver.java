package com.blueai.service.studio;

import com.blueai.config.studio.WidgetProtectionProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Resolves the caller address without trusting spoofable forwarding headers by
 * default. Deployments may opt in only when a trusted reverse proxy is the
 * sole network path to the backend, replaces X-Forwarded-For itself, and its
 * source CIDR (plus optional edge secret) is configured explicitly.
 */
@Service
public class WidgetClientAddressResolver {

    public static final String PROXY_SECRET_HEADER = "X-Edge-Proxy-Secret";
    static final long WARN_COOLDOWN_MS = 60_000L;
    private static final int MAX_ADDRESS_LENGTH = 64;
    private static final Logger LOGGER = LoggerFactory.getLogger(WidgetClientAddressResolver.class);

    private final WidgetProtectionProperties properties;
    private final WidgetProtectionMetrics metrics;
    private final Clock clock;
    private final AtomicLong nextWarnAtEpochMs = new AtomicLong(0L);
    private final AtomicLong suppressedWarnCount = new AtomicLong(0L);

    public WidgetClientAddressResolver(WidgetProtectionProperties properties) {
        this(properties, null, Clock.systemUTC());
    }

    @Autowired
    public WidgetClientAddressResolver(
            WidgetProtectionProperties properties,
            @Nullable WidgetProtectionMetrics metrics
    ) {
        this(properties, metrics, Clock.systemUTC());
    }

    WidgetClientAddressResolver(
            WidgetProtectionProperties properties,
            @Nullable WidgetProtectionMetrics metrics,
            Clock clock
    ) {
        this.properties = properties;
        this.metrics = metrics;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public String resolve(HttpServletRequest request) {
        String remoteAddress = normalizedAddress(request.getRemoteAddr());
        if (!properties.isTrustForwardedHeaders()) {
            return remoteAddress;
        }

        String forwarded = request.getHeader("X-Forwarded-For");
        boolean hasForwardedHeader = forwarded != null && !forwarded.isBlank();

        if (!isTrustedProxy(remoteAddress, properties.getTrustedProxyCidrs())) {
            if (hasForwardedHeader) {
                recordUntrustedForwardedFor(remoteAddress, "cidr_mismatch");
            }
            return remoteAddress;
        }

        if (!hasValidProxySecret(request)) {
            if (hasForwardedHeader) {
                recordUntrustedForwardedFor(remoteAddress, "proxy_secret_mismatch");
            }
            return remoteAddress;
        }

        if (hasForwardedHeader) {
            String first = stripZoneAndBrackets(forwarded.split(",", 2)[0]);
            if (isLiteralIpAddress(first)) {
                return first;
            }
        }
        return remoteAddress;
    }

    private boolean hasValidProxySecret(HttpServletRequest request) {
        String expected = properties.getTrustedProxySecret();
        if (expected == null || expected.isBlank()) {
            return true;
        }
        String provided = request.getHeader(PROXY_SECRET_HEADER);
        if (provided == null || provided.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                provided.getBytes(StandardCharsets.UTF_8)
        );
    }

    private void recordUntrustedForwardedFor(String remoteAddress, String reason) {
        if (metrics != null) {
            metrics.record(
                    WidgetProtectionMetrics.Event.UNTRUSTED_FORWARDED_FOR,
                    WidgetProtectionMetrics.Scope.PROXY_TRUST
            );
        }
        long nowMs = clock.millis();
        while (true) {
            long allowedAt = nextWarnAtEpochMs.get();
            if (nowMs < allowedAt) {
                suppressedWarnCount.incrementAndGet();
                return;
            }
            if (nextWarnAtEpochMs.compareAndSet(allowedAt, nowMs + WARN_COOLDOWN_MS)) {
                long suppressed = suppressedWarnCount.getAndSet(0L);
                LOGGER.warn(
                        "Ignored untrusted X-Forwarded-For header (remoteAddr={}, reason={}, suppressedCount={})",
                        remoteAddress,
                        reason,
                        suppressed
                );
                return;
            }
        }
    }

    private String normalizedAddress(String address) {
        if (address == null || address.isBlank()) {
            return "unknown";
        }
        String cleaned = stripZoneAndBrackets(address);
        if (cleaned.isEmpty()
                || cleaned.length() > MAX_ADDRESS_LENGTH
                || cleaned.chars().anyMatch(ch -> Character.isISOControl(ch) || Character.isWhitespace(ch))) {
            return "unknown";
        }
        return cleaned;
    }

    private String stripZoneAndBrackets(String rawAddress) {
        if (rawAddress == null) {
            return "";
        }
        String trimmed = rawAddress.trim();
        if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length() > 2) {
            trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
        }
        int zoneIdx = trimmed.indexOf('%');
        if (zoneIdx >= 0) {
            trimmed = trimmed.substring(0, zoneIdx).trim();
        }
        return trimmed;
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

    private boolean isLiteralIpAddress(String address) {
        if (address == null || address.isEmpty() || address.length() > MAX_ADDRESS_LENGTH
                || !address.matches("[0-9a-fA-F:.]+")) {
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
