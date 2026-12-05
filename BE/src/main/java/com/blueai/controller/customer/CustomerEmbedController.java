package com.blueai.controller.customer;

import com.blueai.service.customer.CustomerEmbedService;
import com.blueai.service.studio.WidgetClientAddressResolver;
import com.blueai.service.studio.WidgetRateLimiter;
import com.blueai.view.customer.CustomerEmbedCollectRequest;
import com.blueai.view.customer.CustomerEmbedCollectResponse;
import com.blueai.view.customer.CustomerEmbedConfigView;
import com.blueai.view.customer.CustomerView;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

@RestController
@CrossOrigin(
        originPatterns = "*",
        allowedHeaders = {"Content-Type", "Accept", CustomerEmbedController.VIEWER_TOKEN_HEADER, "X-Request-ID", "X-Source-Url"},
        exposedHeaders = {"X-Request-ID", "Retry-After"}
)
public class CustomerEmbedController {

    public static final String VIEWER_TOKEN_HEADER = "X-Embed-Viewer-Token";
    private static final Duration RATE_LIMIT_WINDOW = Duration.ofMinutes(1);
    private static final List<Path> AUTHORITATIVE_SCRIPT_PATHS = List.of(
            Path.of("../FE/public/customer-embed.js"),
            Path.of("FE/public/customer-embed.js")
    );

    private final CustomerEmbedService embedService;
    private final WidgetRateLimiter rateLimiter;
    private final WidgetClientAddressResolver clientAddressResolver;
    private final int maxCollectPerIpPerMinute;
    private final int maxReadPerIpPerMinute;
    private volatile String cachedEmbedScript;

    public CustomerEmbedController(
            CustomerEmbedService embedService,
            WidgetRateLimiter rateLimiter,
            WidgetClientAddressResolver clientAddressResolver,
            @Value("${app.customer.rate-limit.embed-collect-per-ip:15}") int maxCollectPerIpPerMinute,
            @Value("${app.customer.rate-limit.embed-read-per-ip:60}") int maxReadPerIpPerMinute
    ) {
        this.embedService = embedService;
        this.rateLimiter = rateLimiter;
        this.clientAddressResolver = clientAddressResolver;
        this.maxCollectPerIpPerMinute = maxCollectPerIpPerMinute;
        this.maxReadPerIpPerMinute = maxReadPerIpPerMinute;
    }

    @GetMapping("/api/v1/embed/customers/{embedPublicKey}/config")
    public CustomerEmbedConfigView config(
            @PathVariable("embedPublicKey") String embedPublicKey,
            HttpServletRequest request
    ) {
        String clientKey = rateLimiter.clientKey(clientAddressResolver.resolve(request));
        rateLimiter.check(
                "cust-embed-config-ip:" + clientKey,
                maxReadPerIpPerMinute,
                RATE_LIMIT_WINDOW,
                "Too many embed configuration requests. Please try again later.",
                "CUSTOMER_RATE_LIMITED"
        );
        return embedService.getConfig(embedPublicKey, request.getHeader("Origin"));
    }

    @PostMapping("/api/v1/embed/customers/{embedPublicKey}/collect")
    public CustomerEmbedCollectResponse collect(
            @PathVariable("embedPublicKey") String embedPublicKey,
            @Valid @RequestBody CustomerEmbedCollectRequest body,
            HttpServletRequest request
    ) {
        String clientKey = rateLimiter.clientKey(clientAddressResolver.resolve(request));
        rateLimiter.check(
                "cust-embed-collect-ip:" + clientKey,
                maxCollectPerIpPerMinute,
                RATE_LIMIT_WINDOW,
                "Too many customer lead submissions from this address. Please try again later.",
                "CUSTOMER_RATE_LIMITED"
        );
        return embedService.collect(
                embedPublicKey,
                request.getHeader("Origin"),
                request.getHeader("Referer"),
                body
        );
    }

    @GetMapping("/api/v1/embed/customers/{embedPublicKey}/profile")
    public ResponseEntity<CustomerView> profile(
            @PathVariable("embedPublicKey") String embedPublicKey,
            @RequestParam(name = "externalId", required = false) String externalId,
            @RequestHeader(name = VIEWER_TOKEN_HEADER, required = false) String viewerToken,
            HttpServletRequest request
    ) {
        String resolvedIp = clientAddressResolver.resolve(request);
        String clientKey = rateLimiter.clientKey(resolvedIp);
        rateLimiter.check(
                "cust-embed-profile-ip:" + clientKey,
                maxReadPerIpPerMinute,
                RATE_LIMIT_WINDOW,
                "Too many embedded customer profile requests. Please try again later.",
                "CUSTOMER_RATE_LIMITED"
        );
        CustomerView view = embedService.getProfile(
                embedPublicKey,
                externalId,
                viewerToken,
                request.getHeader("Origin"),
                resolvedIp
        );
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(view);
    }

    @GetMapping(value = "/customer-embed.js", produces = "application/javascript;charset=UTF-8")
    public ResponseEntity<String> embedScript() {
        String scriptBody = resolveEmbedScript();
        if (scriptBody == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .header("Cross-Origin-Resource-Policy", "cross-origin")
                .header("Cache-Control", "public, max-age=300, stale-while-revalidate=60")
                .contentType(MediaType.parseMediaType("application/javascript;charset=UTF-8"))
                .body(scriptBody);
    }

    private String resolveEmbedScript() {
        String cached = this.cachedEmbedScript;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (this.cachedEmbedScript == null) {
                this.cachedEmbedScript = loadAuthoritativeEmbedScript();
            }
            return this.cachedEmbedScript;
        }
    }

    private static String loadAuthoritativeEmbedScript() {
        ClassPathResource classpathScript = new ClassPathResource("static/customer-embed.js");
        if (classpathScript.exists()) {
            try (InputStream stream = classpathScript.getInputStream()) {
                return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException ignored) {
                // Fall back to filesystem lookup.
            }
        }
        for (Path candidate : AUTHORITATIVE_SCRIPT_PATHS) {
            if (Files.isRegularFile(candidate)) {
                try {
                    return Files.readString(candidate, StandardCharsets.UTF_8);
                } catch (IOException ignored) {
                    // Try next candidate location.
                }
            }
        }
        return null;
    }
}
