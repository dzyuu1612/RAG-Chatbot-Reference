package com.blueai.studio.service;

import com.blueai.auth.config.CorsProperties;
import com.blueai.auth.exception.ApiException;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.studio.config.WidgetProtectionProperties;
import com.blueai.studio.model.Bot;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WidgetOriginValidatorTest {

    @Test
    void fallsBackToGlobalCorsPropertiesWhenBotAllowedOriginsIsNullOrBlank() {
        CorsProperties cors = new CorsProperties();
        cors.setWidgetAllowedOrigins(List.of("https://global.example.com"));
        WidgetRateLimiter limiter = new WidgetRateLimiter(
                null, new WidgetProtectionProperties(), new WidgetProtectionMetrics(new SimpleMeterRegistry()));
        WidgetOriginValidator validator = new WidgetOriginValidator(cors, limiter);

        Bot bot = sampleBot();
        assertThatCode(() -> validator.validateOrigin(bot, null)).doesNotThrowAnyException();
        assertThatCode(() -> validator.validateOrigin(bot, "   ")).doesNotThrowAnyException();
        assertThatCode(() -> validator.validateOrigin(bot, "https://global.example.com")).doesNotThrowAnyException();

        assertThatThrownBy(() -> validator.validateOrigin(bot, "https://evil.example.com"))
                .isInstanceOf(ApiException.class)
                .satisfies(err -> {
                    ApiException apiEx = (ApiException) err;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(apiEx.getCode()).isEqualTo("WIDGET_ORIGIN_FORBIDDEN");
                });
    }

    @Test
    void enforcesBotSpecificOriginPatternsOverGlobalWildcard() {
        CorsProperties cors = new CorsProperties();
        cors.setWidgetAllowedOrigins(List.of("*"));
        WidgetRateLimiter limiter = new WidgetRateLimiter(
                null, new WidgetProtectionProperties(), new WidgetProtectionMetrics(new SimpleMeterRegistry()));
        WidgetOriginValidator validator = new WidgetOriginValidator(cors, limiter);

        Bot bot = sampleBot();
        bot.updateWidgetProtection("https://shop.example.com/, https://*.partner.example.com", null, null);

        assertThatCode(() -> validator.validateOrigin(bot, "HTTPS://Shop.Example.com")).doesNotThrowAnyException();
        assertThatCode(() -> validator.validateOrigin(bot, "https://vn.partner.example.com")).doesNotThrowAnyException();

        assertThatThrownBy(() -> validator.validateOrigin(bot, "https://attacker.com"))
                .isInstanceOf(ApiException.class)
                .satisfies(err -> {
                    ApiException apiEx = (ApiException) err;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(apiEx.getCode()).isEqualTo("WIDGET_ORIGIN_FORBIDDEN");
                });
    }

    @Test
    void enforcesPerBotRpmAndRpdLimitsWhenConfigured() {
        CorsProperties cors = new CorsProperties();
        WidgetRateLimiter limiter = new WidgetRateLimiter(
                null, new WidgetProtectionProperties(), new WidgetProtectionMetrics(new SimpleMeterRegistry()));
        WidgetOriginValidator validator = new WidgetOriginValidator(cors, limiter);

        Bot bot = sampleBot();
        bot.updateWidgetProtection(null, 2, 3);

        validator.checkBotSessionLimit(bot);
        validator.checkBotSessionLimit(bot);
        assertThatThrownBy(() -> validator.checkBotSessionLimit(bot))
                .isInstanceOf(ApiException.class)
                .satisfies(err -> assertThat(((ApiException) err).getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));

        validator.checkBotMessageLimit(bot.getPublicKey(), 1, 5);
        assertThatThrownBy(() -> validator.checkBotMessageLimit(bot.getPublicKey(), 1, 5))
                .isInstanceOf(ApiException.class)
                .satisfies(err -> assertThat(((ApiException) err).getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
    }

    private static Bot sampleBot() {
        User owner = new User("origin-owner@example.test", "hash", "Owner", UserRole.ADMIN);
        return new Bot(owner, "Origin Bot", "desc", "vi-VN", "Asia/Ho_Chi_Minh");
    }
}
