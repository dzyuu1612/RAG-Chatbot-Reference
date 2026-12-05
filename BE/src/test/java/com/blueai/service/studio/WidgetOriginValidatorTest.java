package com.blueai.service.studio;

import com.blueai.config.auth.ApiException;
import com.blueai.config.auth.CorsProperties;
import com.blueai.config.studio.WidgetProtectionProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WidgetOriginValidatorTest {

    @Test
    void enforcesPerBotExactAndSubdomainWildcardOriginsWithoutRestartEvenWhenGlobalListDiffers() {
        CorsProperties cors = new CorsProperties();
        cors.setWidgetAllowedOrigins(List.of("https://legacy-global-only.example"));
        WidgetProtectionProperties protection = new WidgetProtectionProperties();
        protection.setRequireOrigin(false);
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        WidgetProtectionMetrics metrics = new WidgetProtectionMetrics(meterRegistry);
        WidgetOriginValidator validator = new WidgetOriginValidator(cors, protection, metrics);

        String botOrigins = "https://Shop.Example.com:443/, https://*.tenant.vn";

        assertThatCode(() -> validator.verifyWidgetOrigin(
                botOrigins, "https://shop.example.com", WidgetProtectionMetrics.Scope.SESSION_CREATION
        )).doesNotThrowAnyException();
        assertThatCode(() -> validator.verifyWidgetOrigin(
                botOrigins, "https://portal.tenant.vn", WidgetProtectionMetrics.Scope.MESSAGE
        )).doesNotThrowAnyException();
        assertThatCode(() -> validator.verifyWidgetOrigin(
                botOrigins, "https://a.b.tenant.vn:443", WidgetProtectionMetrics.Scope.MESSAGE
        )).doesNotThrowAnyException();

        // Missing, "null", HTTP downgrade, bare root of wildcard, and suffix-spoofed domain are rejected.
        for (String disallowed : new String[]{
                null,
                "",
                "null",
                "http://portal.tenant.vn",
                "https://tenant.vn",
                "https://evil-tenant.vn",
                "https://legacy-global-only.example"
        }) {
            assertThatThrownBy(() -> validator.verifyWidgetOrigin(
                    botOrigins, disallowed, WidgetProtectionMetrics.Scope.SESSION_CREATION
            )).isInstanceOfSatisfying(ApiException.class, err -> {
                assertThat(err.getStatus().value()).isEqualTo(403);
                assertThat(err.getCode()).isEqualTo("WIDGET_ORIGIN_NOT_ALLOWED");
            });
        }

        assertThat(meterRegistry.find(WidgetProtectionMetrics.METRIC_NAME)
                .tag("event", "origin_rejected")
                .tag("scope", "session_creation")
                .counter()
                .count()).isEqualTo(7.0);
    }

    @Test
    void fallsBackToGlobalAllowlistWhenBotOriginsBlankAndHonorsRequireOriginFlag() {
        CorsProperties cors = new CorsProperties();
        cors.setWidgetAllowedOrigins(List.of("https://allowed-global.example"));
        WidgetProtectionProperties protection = new WidgetProtectionProperties();
        protection.setRequireOrigin(false);
        WidgetOriginValidator validator = new WidgetOriginValidator(cors, protection, null);

        // requireOrigin=false (test/dev): missing Origin allowed when bot allowlist is blank
        assertThatCode(() -> validator.verifyWidgetOrigin(
                null, null, WidgetProtectionMetrics.Scope.SESSION_CREATION
        )).doesNotThrowAnyException();

        // Sent Origin must still match global allowlist and never be "null"
        assertThatCode(() -> validator.verifyWidgetOrigin(
                "", "https://allowed-global.example", WidgetProtectionMetrics.Scope.SESSION_CREATION
        )).doesNotThrowAnyException();
        assertThatThrownBy(() -> validator.verifyWidgetOrigin(
                null, "https://unlisted.example", WidgetProtectionMetrics.Scope.SESSION_CREATION
        )).isInstanceOfSatisfying(ApiException.class,
                err -> assertThat(err.getCode()).isEqualTo("WIDGET_ORIGIN_NOT_ALLOWED"));
        assertThatThrownBy(() -> validator.verifyWidgetOrigin(
                null, "null", WidgetProtectionMetrics.Scope.SESSION_CREATION
        )).isInstanceOfSatisfying(ApiException.class,
                err -> assertThat(err.getCode()).isEqualTo("WIDGET_ORIGIN_NOT_ALLOWED"));

        // requireOrigin=true (prod): missing Origin is rejected with 403 WIDGET_ORIGIN_NOT_ALLOWED
        protection.setRequireOrigin(true);
        assertThatThrownBy(() -> validator.verifyWidgetOrigin(
                null, null, WidgetProtectionMetrics.Scope.SESSION_CREATION
        )).isInstanceOfSatisfying(ApiException.class,
                err -> assertThat(err.getCode()).isEqualTo("WIDGET_ORIGIN_NOT_ALLOWED"));
    }

    @Test
    void normalizesValidBotOriginsAndRejectsWildcardsPathsAndProdHttpOrLocalhost() {
        MockEnvironment devEnv = new MockEnvironment().withProperty("spring.profiles.active", "dev");
        WidgetOriginValidator devValidator = new WidgetOriginValidator(
                new CorsProperties(), new WidgetProtectionProperties(), null, devEnv
        );
        assertThat(devValidator.normalizeAndValidateConfiguredOrigins(
                " https://Shop.VN:443/ ; http://localhost:3000\nhttps://*.Sub.VN/ "
        )).isEqualTo("https://shop.vn, http://localhost:3000, https://*.sub.vn");
        assertThat(devValidator.normalizeAndValidateConfiguredOrigins("   ")).isNull();

        for (String invalid : List.of(
                "*",
                "null",
                "https://shop.vn/path",
                "https://shop.vn?x=1",
                "ftp://shop.vn",
                "https://*.*"
        )) {
            assertThatThrownBy(() -> devValidator.normalizeAndValidateConfiguredOrigins(invalid))
                    .isInstanceOfSatisfying(ApiException.class,
                            err -> assertThat(err.getCode()).isEqualTo("INVALID_WIDGET_ALLOWED_ORIGINS"));
        }

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        WidgetOriginValidator prodValidator = new WidgetOriginValidator(
                new CorsProperties(), new WidgetProtectionProperties(), null, prodEnv
        );
        assertThat(prodValidator.normalizeAndValidateConfiguredOrigins("https://partner.vn, https://*.partner.vn"))
                .isEqualTo("https://partner.vn, https://*.partner.vn");
        assertThatThrownBy(() -> prodValidator.normalizeAndValidateConfiguredOrigins("http://partner.vn"))
                .isInstanceOfSatisfying(ApiException.class,
                        err -> assertThat(err.getCode()).isEqualTo("INVALID_WIDGET_ALLOWED_ORIGINS"));
        assertThatThrownBy(() -> prodValidator.normalizeAndValidateConfiguredOrigins("https://localhost:8443"))
                .isInstanceOfSatisfying(ApiException.class,
                        err -> assertThat(err.getCode()).isEqualTo("INVALID_WIDGET_ALLOWED_ORIGINS"));
    }
}
