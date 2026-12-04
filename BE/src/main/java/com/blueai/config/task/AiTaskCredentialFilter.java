package com.blueai.config.task;

import com.blueai.model.task.AiClientPrincipal;
import com.blueai.repository.task.IntegrationClientRepository;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.HexFormat;
import java.util.List;
import com.blueai.service.task.CredentialHasher;
import com.blueai.service.task.PublishedApiAccess;

@Component
public class AiTaskCredentialFilter extends OncePerRequestFilter {
    private final IntegrationClientRepository clients;
    private final PublishedApiAccess publishedApi;

    public AiTaskCredentialFilter(IntegrationClientRepository clients, PublishedApiAccess publishedApi) {
        this.clients = clients;
        this.publishedApi = publishedApi;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String ctx = request.getContextPath();
        return !uri.startsWith(ctx + "/api/v1/ai/tasks")
                && !uri.equals(ctx + "/api/v1/published/chat");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String authorization = request.getHeader("Authorization");
        if (authorization == null
                || !authorization.startsWith("Bearer ")
                || authorization.length() > 512) {
            unauthorized(response);
            return;
        }
        String token = authorization.substring(7);
        String hash = HexFormat.of().formatHex(CredentialHasher.sha256(token));
        List<AiClientPrincipal> clients = this.clients.findByCredentialHash(hash);
        if (clients.isEmpty()) {
            var keys = publishedApi.authenticate(hash);
            if (!keys.isEmpty()) {
                String expectedTasksChat = request.getContextPath() + "/api/v1/ai/tasks/chat";
                String expectedPublishedChat = request.getContextPath() + "/api/v1/published/chat";
                if (!request.getRequestURI().equals(expectedTasksChat)
                        && !request.getRequestURI().equals(expectedPublishedChat)) {
                    response.setStatus(403);
                    response.setContentType("application/json");
                    response.getWriter().write("{\"error\":{\"code\":\"API_KEY_SCOPE_DENIED\",\"message\":\"Use this key with the published bot chat endpoint.\"}}");
                    return;
                }
                int retry = publishedApi.consume(keys.getFirst().keyId());
                if (retry > 0) {
                    response.setStatus(429);
                    response.setHeader("Retry-After", Integer.toString(retry));
                    response.setContentType("application/json");
                    response.getWriter().write("{\"error\":{\"code\":\"API_KEY_RATE_LIMITED\",\"message\":\"API key request limit exceeded.\"}}");
                    return;
                }
                SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                        keys.getFirst(), null, List.of(new SimpleGrantedAuthority("ROLE_BOT_API"))));
                chain.doFilter(request, response);
                return;
            }
            unauthorized(response);
            return;
        }
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(
                                clients.getFirst(),
                                null,
                                List.of(new SimpleGrantedAuthority("ROLE_AI_CLIENT"))));
        chain.doFilter(request, response);
    }

    private void unauthorized(HttpServletResponse response) throws IOException {
        response.setStatus(401);
        response.setContentType("application/json");
        response.getWriter()
                .write(
                        "{\"error\":{\"code\":\"INVALID_INTEGRATION_CREDENTIAL\",\"message\":\"A"
                            + " valid integration credential is required.\"}}");
    }
}
