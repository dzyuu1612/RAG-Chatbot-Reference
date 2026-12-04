package com.blueai.config.customer;

import com.blueai.service.customer.CustomerChatCaptureService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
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
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.IOException;

@Component
@Order(Ordered.LOWEST_PRECEDENCE - 20)
public class CustomerRuntimeCaptureFilter extends OncePerRequestFilter {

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
                : new ContentCachingRequestWrapper(request, 262_144);
        boolean ownResponseWrapper = !(response instanceof ContentCachingResponseWrapper);
        ContentCachingResponseWrapper wrappedResponse = response instanceof ContentCachingResponseWrapper existingResp
                ? existingResp
                : new ContentCachingResponseWrapper(response);

        try {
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

                    captureService.captureFromRuntimeHttp(
                            getPathWithinApplication(request),
                            wrappedRequest.getContentAsByteArray(),
                            wrappedResponse.getContentAsByteArray(),
                            principal,
                            sourceUrlHeader,
                            contextHeader
                    );
                } catch (Exception captureError) {
                    LOGGER.warn("Non-fatal customer chat capture error on {}: {}",
                            request.getRequestURI(), captureError.getClass().getSimpleName());
                }
            }
        } finally {
            if (ownResponseWrapper) {
                wrappedResponse.copyBodyToResponse();
            }
        }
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
}
