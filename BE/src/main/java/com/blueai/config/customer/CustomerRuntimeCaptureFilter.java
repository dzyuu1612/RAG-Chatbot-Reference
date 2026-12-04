package com.blueai.config.customer;

import com.blueai.service.customer.CustomerChatCaptureService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;

@Component
@Order(Ordered.LOWEST_PRECEDENCE - 20)
public class CustomerRuntimeCaptureFilter extends OncePerRequestFilter {

    public static final int MAX_CAPTURE_BYTES = 16 * 1024;
    private static final Logger LOGGER = LoggerFactory.getLogger(CustomerRuntimeCaptureFilter.class);

    private final CustomerChatCaptureService captureService;

    public CustomerRuntimeCaptureFilter(CustomerChatCaptureService captureService) {
        this.captureService = captureService;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!HttpMethod.POST.matches(request.getMethod())) {
            return true;
        }
        String path = getPathWithinApplication(request);
        if (path.startsWith("/api/v1/runtime/sessions/") && path.endsWith("/messages")) {
            return false;
        }
        if ("/api/v1/published/chat".equals(path) || "/api/v1/ai/tasks/chat".equals(path)) {
            return false;
        }
        return !(path.startsWith("/api/v1/ai/tasks/bot-sessions/") && path.endsWith("/messages"));
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        ContentCachingRequestWrapper wrappedRequest = request instanceof ContentCachingRequestWrapper existingReq
                ? existingReq
                : new ContentCachingRequestWrapper(request, MAX_CAPTURE_BYTES);
        BoundedCaptureResponseWrapper wrappedResponse = new BoundedCaptureResponseWrapper(response, MAX_CAPTURE_BYTES);

        filterChain.doFilter(wrappedRequest, wrappedResponse);

        int status = wrappedResponse.getStatus();
        if (status >= 200 && status < 300) {
            try {
                Authentication auth = SecurityContextHolder.getContext().getAuthentication();
                Object principal = auth != null ? auth.getPrincipal() : null;
                String sourceUrlHeader = firstNonBlank(
                        request.getHeader("X-Source-Url"),
                        request.getHeader("Referer"),
                        request.getHeader("Origin")
                );
                String contextHeader = request.getHeader("X-Customer-Context");

                byte[] reqBytes = capBytes(wrappedRequest.getContentAsByteArray(), MAX_CAPTURE_BYTES);
                byte[] respBytes = wrappedResponse.isOverflowed() ? new byte[0] : wrappedResponse.getCapturedBytes();

                captureService.captureFromRuntimeHttp(
                        getPathWithinApplication(request),
                        reqBytes,
                        respBytes,
                        principal,
                        sourceUrlHeader,
                        contextHeader
                );
            } catch (Exception captureError) {
                LOGGER.warn("Non-fatal customer chat capture error on {}: {}",
                        request.getRequestURI(), captureError.getClass().getSimpleName());
            }
        }
    }

    private static byte[] capBytes(byte[] raw, int maxBytes) {
        if (raw == null || raw.length <= maxBytes) {
            return raw;
        }
        byte[] truncated = new byte[maxBytes];
        System.arraycopy(raw, 0, truncated, 0, maxBytes);
        return truncated;
    }

    private static String getPathWithinApplication(HttpServletRequest request) {
        String contextPath = request.getContextPath();
        String uri = request.getRequestURI();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }

    private static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && !candidate.isBlank()) {
                return candidate.trim();
            }
        }
        return null;
    }

    static final class BoundedCaptureResponseWrapper extends HttpServletResponseWrapper {

        private final int maxBytes;
        private final ByteArrayOutputStream buffer;
        private boolean overflowed;
        private ServletOutputStream teeStream;
        private PrintWriter teeWriter;

        BoundedCaptureResponseWrapper(HttpServletResponse response, int maxBytes) {
            super(response);
            this.maxBytes = maxBytes;
            this.buffer = new ByteArrayOutputStream(Math.min(1024, maxBytes));
        }

        private void capture(byte[] bytes, int off, int len) {
            if (overflowed || len <= 0) {
                return;
            }
            int remaining = maxBytes - buffer.size();
            if (len > remaining) {
                if (remaining > 0) {
                    buffer.write(bytes, off, remaining);
                }
                overflowed = true;
            } else {
                buffer.write(bytes, off, len);
            }
        }

        @Override
        public ServletOutputStream getOutputStream() throws IOException {
            if (teeStream == null) {
                ServletOutputStream delegate = super.getOutputStream();
                teeStream = new ServletOutputStream() {
                    @Override
                    public boolean isReady() {
                        return delegate.isReady();
                    }

                    @Override
                    public void setWriteListener(WriteListener writeListener) {
                        delegate.setWriteListener(writeListener);
                    }

                    @Override
                    public void write(int b) throws IOException {
                        delegate.write(b);
                        if (!overflowed) {
                            if (buffer.size() < maxBytes) {
                                buffer.write(b);
                            } else {
                                overflowed = true;
                            }
                        }
                    }

                    @Override
                    public void write(byte[] b, int off, int len) throws IOException {
                        delegate.write(b, off, len);
                        capture(b, off, len);
                    }

                    @Override
                    public void flush() throws IOException {
                        delegate.flush();
                    }

                    @Override
                    public void close() throws IOException {
                        delegate.close();
                    }
                };
            }
            return teeStream;
        }

        @Override
        public PrintWriter getWriter() throws IOException {
            if (teeWriter == null) {
                PrintWriter delegate = super.getWriter();
                Writer wrapper = new Writer() {
                    @Override
                    public void write(char[] cbuf, int off, int len) {
                        delegate.write(cbuf, off, len);
                        if (!overflowed && len > 0) {
                            byte[] encoded = new String(cbuf, off, len).getBytes(StandardCharsets.UTF_8);
                            capture(encoded, 0, encoded.length);
                        }
                    }

                    @Override
                    public void flush() {
                        delegate.flush();
                    }

                    @Override
                    public void close() {
                        delegate.close();
                    }
                };
                teeWriter = new PrintWriter(wrapper);
            }
            return teeWriter;
        }

        @Override
        public void flushBuffer() throws IOException {
            if (teeWriter != null) {
                teeWriter.flush();
            }
            if (teeStream != null) {
                teeStream.flush();
            }
            super.flushBuffer();
        }

        boolean isOverflowed() {
            return overflowed;
        }

        byte[] getCapturedBytes() {
            if (teeWriter != null) {
                teeWriter.flush();
            }
            return buffer.toByteArray();
        }
    }
}
