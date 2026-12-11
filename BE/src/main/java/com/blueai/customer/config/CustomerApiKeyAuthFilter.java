package com.blueai.customer.config;

import com.blueai.auth.exception.ApiException;
import com.blueai.customer.model.CustomerIngestionKey;
import com.blueai.customer.model.CustomerIngestionPrincipal;
import com.blueai.customer.service.CustomerKeyService;
import com.blueai.customer.service.CustomerOriginValidator;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

@Component
public class CustomerApiKeyAuthFilter extends OncePerRequestFilter {

    private final CustomerKeyService keyService;
    private final CustomerOriginValidator originValidator;

    public CustomerApiKeyAuthFilter(
            CustomerKeyService keyService,
            CustomerOriginValidator originValidator
    ) {
        this.keyService = keyService;
        this.originValidator = originValidator;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.startsWith("/api/v1/external/customers");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String rawToken = resolveApiKey(request);
        if (rawToken == null || rawToken.isBlank()) {
            writeJsonError(
                    response,
                    HttpServletResponse.SC_UNAUTHORIZED,
                    "INVALID_CUSTOMER_API_KEY",
                    "A valid X-Customer-Api-Key or Bearer customer API key is required."
            );
            return;
        }

        Optional<CustomerIngestionKey> authenticated = keyService.authenticateApiKey(rawToken);
        if (authenticated.isEmpty()) {
            writeJsonError(
                    response,
                    HttpServletResponse.SC_UNAUTHORIZED,
                    "INVALID_CUSTOMER_API_KEY",
                    "The supplied customer API key is invalid or inactive."
            );
            return;
        }

        CustomerIngestionKey key = authenticated.get();
        String origin = request.getHeader("Origin");
        try {
            originValidator.verifyExternalOriginAllowed(key.getAllowedOrigins(), origin);
        } catch (ApiException ex) {
            writeJsonError(
                    response,
                    HttpServletResponse.SC_FORBIDDEN,
                    ex.getCode(),
                    ex.getMessage()
            );
            return;
        }

        CustomerIngestionPrincipal principal = new CustomerIngestionPrincipal(
                key.getId(),
                key.getOwnerId(),
                key.getAllowedOrigins()
        );
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        principal,
                        null,
                        List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER_INGESTION"))
                )
        );
        filterChain.doFilter(request, response);
    }

    public static String resolveApiKey(HttpServletRequest request) {
        String headerKey = request.getHeader("X-Customer-Api-Key");
        if (headerKey != null && !headerKey.isBlank()) {
            return headerKey.trim();
        }
        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String bearer = authorization.substring(7).trim();
            if (!bearer.isEmpty()) {
                return bearer;
            }
        }
        return null;
    }

    private static void writeJsonError(
            HttpServletResponse response,
            int status,
            String code,
            String message
    ) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json");
        String escapedMessage = message.replace("\\", "\\\\").replace("\"", "\\\"");
        response.getWriter().write(
                "{\"status\":" + status
                        + ",\"code\":\"" + code + "\""
                        + ",\"message\":\"" + escapedMessage + "\""
                        + ",\"error\":{\"code\":\"" + code + "\",\"message\":\"" + escapedMessage + "\"}}"
        );
    }
}
