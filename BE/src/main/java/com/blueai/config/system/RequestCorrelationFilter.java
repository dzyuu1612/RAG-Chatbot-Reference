package com.blueai.config.system;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * High-precedence servlet filter propagating a sanitized {@code X-Request-Id} and optional
 * W3C {@code traceparent} into SLF4J {@link MDC} and echoing {@code X-Request-Id} on responses.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestCorrelationFilter extends OncePerRequestFilter {

    public static final String REQUEST_ID_HEADER = "X-Request-Id";
    public static final String TRACEPARENT_HEADER = "traceparent";
    public static final String MDC_REQUEST_ID = "requestId";
    public static final String MDC_TRACE_ID = "traceId";
    public static final String MDC_SPAN_ID = "spanId";

    private static final Pattern SAFE_REQUEST_ID_PATTERN = Pattern.compile("^[A-Za-z0-9._:-]{1,128}$");
    private static final Pattern W3C_TRACEPARENT_PATTERN =
            Pattern.compile("^(?!ff)[0-9a-f]{2}-([0-9a-f]{32})-([0-9a-f]{16})-[0-9a-f]{2}$");
    private static final String ALL_ZERO_TRACE_ID = "00000000000000000000000000000000";
    private static final String ALL_ZERO_SPAN_ID = "0000000000000000";

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String requestId = resolveSafeRequestId(request.getHeader(REQUEST_ID_HEADER));
        ParsedTraceContext trace = parseTraceparent(request.getHeader(TRACEPARENT_HEADER));

        response.setHeader(REQUEST_ID_HEADER, requestId);
        request.setAttribute(MDC_REQUEST_ID, requestId);
        request.setAttribute(MDC_TRACE_ID, trace.traceId());

        MDC.put(MDC_REQUEST_ID, requestId);
        MDC.put(MDC_TRACE_ID, trace.traceId());
        if (trace.spanId() != null) {
            MDC.put(MDC_SPAN_ID, trace.spanId());
        }
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_REQUEST_ID);
            MDC.remove(MDC_TRACE_ID);
            MDC.remove(MDC_SPAN_ID);
        }
    }

    static String resolveSafeRequestId(String rawHeaderValue) {
        if (rawHeaderValue != null) {
            String trimmed = rawHeaderValue.trim();
            if (SAFE_REQUEST_ID_PATTERN.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        return UUID.randomUUID().toString();
    }

    static ParsedTraceContext parseTraceparent(String rawTraceparent) {
        if (rawTraceparent != null) {
            String trimmed = rawTraceparent.trim();
            Matcher matcher = W3C_TRACEPARENT_PATTERN.matcher(trimmed);
            if (matcher.matches()) {
                String traceId = matcher.group(1);
                String spanId = matcher.group(2);
                if (!ALL_ZERO_TRACE_ID.equals(traceId) && !ALL_ZERO_SPAN_ID.equals(spanId)) {
                    return new ParsedTraceContext(traceId, spanId);
                }
            }
        }
        return new ParsedTraceContext(UUID.randomUUID().toString().replace("-", ""), null);
    }

    record ParsedTraceContext(String traceId, String spanId) {
    }
}
