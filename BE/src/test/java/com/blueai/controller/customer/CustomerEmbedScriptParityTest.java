package com.blueai.controller.customer;

import com.blueai.service.customer.CustomerEmbedService;
import com.blueai.service.studio.WidgetClientAddressResolver;
import com.blueai.service.studio.WidgetRateLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.ResponseEntity;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class CustomerEmbedScriptParityTest {

    @Test
    void bundledClasspathEmbedScriptMatchesFrontendPublicScriptAndEmitsCorpAndCacheHeaders() throws Exception {
        ClassPathResource classpathResource = new ClassPathResource("static/customer-embed.js");
        assertThat(classpathResource.exists())
                .as("BE/src/main/resources/static/customer-embed.js must be bundled on classpath for standalone API deployments")
                .isTrue();

        byte[] classpathBytes;
        try (InputStream in = classpathResource.getInputStream()) {
            classpathBytes = in.readAllBytes();
        }
        String classpathText = normalizeLf(new String(classpathBytes, StandardCharsets.UTF_8));
        assertThat(classpathText).contains("attachShadow", "X-Embed-Viewer-Token");

        for (Path candidate : List.of(Path.of("../FE/public/customer-embed.js"), Path.of("FE/public/customer-embed.js"))) {
            if (Files.isRegularFile(candidate)) {
                String feText = normalizeLf(Files.readString(candidate, StandardCharsets.UTF_8));
                assertThat(sha256Hex(classpathText))
                        .as("BE classpath static/customer-embed.js must remain identical to FE/public/customer-embed.js")
                        .isEqualTo(sha256Hex(feText));
            }
        }

        CustomerEmbedController controller = new CustomerEmbedController(
                mock(CustomerEmbedService.class),
                mock(WidgetRateLimiter.class),
                mock(WidgetClientAddressResolver.class),
                15,
                60
        );

        ResponseEntity<String> first = controller.embedScript();
        ResponseEntity<String> second = controller.embedScript();

        assertThat(first.getStatusCode().value()).isEqualTo(200);
        assertThat(first.getHeaders().getFirst("Cross-Origin-Resource-Policy")).isEqualTo("cross-origin");
        assertThat(first.getHeaders().getFirst("Cache-Control")).isEqualTo("public, max-age=300, stale-while-revalidate=60");
        assertThat(first.getBody()).isNotBlank();
        assertThat(second.getBody()).isSameAs(first.getBody());
    }

    private static String normalizeLf(String text) {
        return text.replace("\r\n", "\n");
    }

    private static String sha256Hex(String text) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }
}
