package com.blueai.config.system;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequestCorrelationFilterTest {

    private final RequestCorrelationFilter filter = new RequestCorrelationFilter();

    @Test
    void acceptsSafeRequestIdAndW3cTraceparentEchoesResponseHeaderAndClearsMdcInFinally() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader("X-Request-Id", "edge-req-2026_12:05.01");
        request.addHeader("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<String> observedRequestId = new AtomicReference<>();
        AtomicReference<String> observedTraceId = new AtomicReference<>();
        AtomicReference<String> observedSpanId = new AtomicReference<>();

        FilterChain chain = (req, res) -> {
            observedRequestId.set(MDC.get("requestId"));
            observedTraceId.set(MDC.get("traceId"));
            observedSpanId.set(MDC.get("spanId"));
        };

        filter.doFilter(request, response, chain);

        assertThat(observedRequestId.get()).isEqualTo("edge-req-2026_12:05.01");
        assertThat(observedTraceId.get()).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        assertThat(observedSpanId.get()).isEqualTo("00f067aa0ba902b7");
        assertThat(response.getHeader("X-Request-Id")).isEqualTo("edge-req-2026_12:05.01");

        // MDC must be completely cleared after request completes
        assertThat(MDC.get("requestId")).isNull();
        assertThat(MDC.get("traceId")).isNull();
        assertThat(MDC.get("spanId")).isNull();
    }

    @Test
    void replacesMissingOrUnsafeRequestIdWithGeneratedUuidAndRejectsInvalidTraceparent() throws Exception {
        for (String unsafeHeader : new String[]{"", "   ", "bad\r\ninjection", "bad space id", "<script>", "x".repeat(200)}) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/studio/bots");
            if (!unsafeHeader.isEmpty()) {
                request.addHeader("X-Request-Id", unsafeHeader);
            }
            // All-zero W3C traceId is invalid per W3C Trace Context specification
            request.addHeader("traceparent", "00-00000000000000000000000000000000-00f067aa0ba902b7-01");
            MockHttpServletResponse response = new MockHttpServletResponse();

            AtomicReference<String> mdcReq = new AtomicReference<>();
            AtomicReference<String> mdcTrace = new AtomicReference<>();

            filter.doFilter(request, response, (req, res) -> {
                mdcReq.set(MDC.get("requestId"));
                mdcTrace.set(MDC.get("traceId"));
            });

            assertThat(UUID.fromString(mdcReq.get())).isNotNull();
            assertThat(response.getHeader("X-Request-Id")).isEqualTo(mdcReq.get());
            assertThat(mdcTrace.get())
                    .hasSize(32)
                    .matches("[0-9a-f]{32}")
                    .isNotEqualTo("00000000000000000000000000000000");
            assertThat(MDC.get("requestId")).isNull();
            assertThat(MDC.get("traceId")).isNull();
        }
    }

    @Test
    void clearsMdcEvenWhenDownstreamFilterOrControllerThrowsException() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/fail");
        request.addHeader("X-Request-Id", "req-boom-99");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
            assertThat(MDC.get("requestId")).isEqualTo("req-boom-99");
            throw new ServletException("Simulated failure");
        })).isInstanceOf(ServletException.class);

        assertThat(response.getHeader("X-Request-Id")).isEqualTo("req-boom-99");
        assertThat(MDC.get("requestId")).isNull();
        assertThat(MDC.get("traceId")).isNull();
        assertThat(MDC.get("spanId")).isNull();
    }
}
