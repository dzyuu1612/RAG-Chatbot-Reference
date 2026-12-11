package com.blueai.customer.service;

import com.blueai.auth.exception.ApiException;
import com.blueai.auth.config.JwtProperties;
import com.blueai.customer.model.CustomerIngestionKey;
import com.blueai.customer.dto.CustomerViewerTokenResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CustomerEmbedViewerTokenServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void mintsAndVerifiesScopedHmacViewerTokenWithTtlClampingAndExpiration() {
        AtomicReference<Instant> currentInstant = new AtomicReference<>(Instant.parse("2026-12-04T16:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return currentInstant.get();
            }
        };

        JwtProperties jwtProps = new JwtProperties();
        jwtProps.setSecret("unit-test-server-secret-for-viewer-tokens-32bytes!");
        CustomerEmbedViewerTokenService service = new CustomerEmbedViewerTokenService(
                jwtProps,
                objectMapper,
                "",
                mutableClock
        );

        CustomerIngestionKey keyA = new CustomerIngestionKey(
                "owner-1",
                "Portal Key A",
                "bai_cust_aaaa",
                CustomerKeyService.sha256Hex("bai_cust_aaaa_secret"),
                "cemb_portal_a",
                "https://portal.partner.test",
                true
        );
        CustomerIngestionKey keyB = new CustomerIngestionKey(
                "owner-1",
                "Portal Key B",
                "bai_cust_bbbb",
                CustomerKeyService.sha256Hex("bai_cust_bbbb_secret"),
                "cemb_portal_b",
                "https://portal.partner.test",
                true
        );

        // 1. Default TTL = 300s (5 minutes), min clamp = 60s, max clamp = 900s
        CustomerViewerTokenResponse defaultMinted = service.mintToken(keyA, "CUS-1001", null);
        assertThat(defaultMinted.viewerToken()).startsWith("vtok1.");
        assertThat(defaultMinted.viewerToken().split("\\.")).hasSize(3);
        assertThat(defaultMinted.expiresAt()).isEqualTo(currentInstant.get().plusSeconds(300));

        CustomerViewerTokenResponse minClamped = service.mintToken(keyA, "CUS-1001", 5);
        assertThat(minClamped.expiresAt()).isEqualTo(currentInstant.get().plusSeconds(60));

        CustomerViewerTokenResponse maxClamped = service.mintToken(keyA, "CUS-1001", 7200);
        assertThat(maxClamped.expiresAt()).isEqualTo(currentInstant.get().plusSeconds(900));

        // 2. Valid verification for exact (embedKey, externalId)
        var verified = service.verifyToken(keyA, "CUS-1001", defaultMinted.viewerToken());
        assertThat(verified.externalId()).isEqualTo("CUS-1001");
        assertThat(verified.embedPublicKey()).isEqualTo("cemb_portal_a");

        // 3. Rejects raw bai_cust_* master API key on viewer token verification
        assertThatThrownBy(() -> service.verifyToken(keyA, "CUS-1001", "bai_cust_aaaa_secret"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(apiEx.getCode()).isEqualTo("RAW_API_KEY_REJECTED");
                });

        // 4. Rejects mismatched externalId with 403 Forbidden
        assertThatThrownBy(() -> service.verifyToken(keyA, "CUS-9999", defaultMinted.viewerToken()))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(apiEx.getCode()).isEqualTo("VIEWER_TOKEN_SCOPE_MISMATCH");
                });

        // 5. Rejects token signed for a different CustomerIngestionKey
        assertThatThrownBy(() -> service.verifyToken(keyB, "CUS-1001", defaultMinted.viewerToken()))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));

        // 6. Rejects tampered signature
        String tampered = defaultMinted.viewerToken().substring(0, defaultMinted.viewerToken().length() - 2) + "AA";
        assertThatThrownBy(() -> service.verifyToken(keyA, "CUS-1001", tampered))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));

        // 7. Boundary expiration: valid at +300s, expired at +301s
        currentInstant.set(Instant.parse("2026-12-04T16:00:00Z").plus(Duration.ofSeconds(300)));
        assertThat(service.verifyToken(keyA, "CUS-1001", defaultMinted.viewerToken()).externalId()).isEqualTo("CUS-1001");

        currentInstant.set(Instant.parse("2026-12-04T16:00:00Z").plus(Duration.ofSeconds(301)));
        assertThatThrownBy(() -> service.verifyToken(keyA, "CUS-1001", defaultMinted.viewerToken()))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(apiEx.getCode()).isEqualTo("VIEWER_TOKEN_EXPIRED");
                });
    }

    @Test
    void originValidatorRejectsMissingBlankAndNullOriginsOnEmbedWhenAllowedOriginsConfigured() {
        CustomerOriginValidator validator = new CustomerOriginValidator();
        String configured = "https://portal.partner.test, https://*.enterprise.vn";

        assertThat(validator.isEmbedOriginAllowed(configured, "https://portal.partner.test")).isTrue();
        assertThat(validator.isEmbedOriginAllowed(configured, "https://crm.enterprise.vn")).isTrue();

        assertThat(validator.isEmbedOriginAllowed(configured, null)).isFalse();
        assertThat(validator.isEmbedOriginAllowed(configured, "")).isFalse();
        assertThat(validator.isEmbedOriginAllowed(configured, "   ")).isFalse();
        assertThat(validator.isEmbedOriginAllowed(configured, "null")).isFalse();
        assertThat(validator.isEmbedOriginAllowed(configured, "https://evil.example")).isFalse();

        // Server-to-server external API calls without Origin remain allowed, while "null" or mismatched Origin fails
        assertThat(validator.isExternalOriginAllowed(configured, null)).isTrue();
        assertThat(validator.isExternalOriginAllowed(configured, "null")).isFalse();
        assertThat(validator.isExternalOriginAllowed(configured, "https://evil.example")).isFalse();
    }
}
