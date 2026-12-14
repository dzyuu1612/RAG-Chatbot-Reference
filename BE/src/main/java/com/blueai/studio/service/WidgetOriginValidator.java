package com.blueai.studio.service;

import com.blueai.auth.config.CorsProperties;
import com.blueai.auth.exception.ApiException;
import com.blueai.studio.model.Bot;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.cors.CorsConfiguration;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Validates per-bot widget embed origins (falling back to global {@link CorsProperties}
 * when {@code allowed_origins} is null or blank) and enforces optional per-bot RPM/RPD limits.
 */
@Service
public class WidgetOriginValidator {

    private static final Duration ONE_MINUTE = Duration.ofMinutes(1);
    private static final Duration ONE_DAY = Duration.ofDays(1);

    private final CorsProperties corsProperties;
    private final WidgetRateLimiter rateLimiter;

    public WidgetOriginValidator(CorsProperties corsProperties, WidgetRateLimiter rateLimiter) {
        this.corsProperties = corsProperties;
        this.rateLimiter = rateLimiter;
    }

    public void validateOrigin(Bot bot, String originHeader) {
        validateOrigin(bot == null ? null : bot.getAllowedOrigins(), originHeader);
    }

    public void validateOrigin(String botAllowedOrigins, String originHeader) {
        if (originHeader == null || originHeader.isBlank()) {
            return;
        }
        String normalizedOrigin = normalizeOrigin(originHeader);
        if (normalizedOrigin.isEmpty()) {
            return;
        }
        List<String> patterns = resolveAllowedOriginPatterns(botAllowedOrigins);
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOriginPatterns(patterns);
        if (cors.checkOrigin(normalizedOrigin) == null) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "WIDGET_ORIGIN_FORBIDDEN",
                    "Origin is not allowed for this widget."
            );
        }
    }

    public void checkBotSessionLimit(Bot bot) {
        if (bot == null || rateLimiter == null) {
            return;
        }
        checkBotLimits(
                "bot-session:",
                bot.getPublicKey(),
                bot.getWidgetRpm(),
                bot.getWidgetRpd(),
                "Chatbot đã đạt giới hạn tạo phiên theo phút. Hãy thử lại sau.",
                "Chatbot đã đạt giới hạn tạo phiên theo ngày. Hãy thử lại sau."
        );
    }

    public void checkBotMessageLimit(String publicKey, Integer widgetRpm, Integer widgetRpd) {
        if (rateLimiter == null) {
            return;
        }
        checkBotLimits(
                "bot-msg:",
                publicKey,
                widgetRpm,
                widgetRpd,
                "Chatbot đã đạt giới hạn tin nhắn theo phút. Hãy thử lại sau.",
                "Chatbot đã đạt giới hạn tin nhắn theo ngày. Hãy thử lại sau."
        );
    }

    private void checkBotLimits(
            String keyPrefix,
            String publicKey,
            Integer rpm,
            Integer rpd,
            String rpmMessage,
            String rpdMessage
    ) {
        if (publicKey == null || publicKey.isBlank()) {
            return;
        }
        if (rpm != null && rpm > 0) {
            rateLimiter.check(keyPrefix + publicKey, rpm, ONE_MINUTE, rpmMessage);
        }
        if (rpd != null && rpd > 0) {
            rateLimiter.check(keyPrefix + "rpd:" + publicKey, rpd, ONE_DAY, rpdMessage);
        }
    }

    private List<String> resolveAllowedOriginPatterns(String botAllowedOrigins) {
        if (botAllowedOrigins != null && !botAllowedOrigins.isBlank()) {
            List<String> botPatterns = Arrays.stream(botAllowedOrigins.split("[,\\s]+"))
                    .map(WidgetOriginValidator::normalizeOrigin)
                    .filter(token -> !token.isEmpty())
                    .toList();
            if (!botPatterns.isEmpty()) {
                return botPatterns;
            }
        }
        List<String> global = corsProperties == null ? null : corsProperties.getWidgetAllowedOrigins();
        if (global == null || global.isEmpty()) {
            return List.of("*");
        }
        List<String> normalized = global.stream()
                .map(WidgetOriginValidator::normalizeOrigin)
                .filter(token -> !token.isEmpty())
                .toList();
        return normalized.isEmpty() ? List.of("*") : normalized;
    }

    private static String normalizeOrigin(String origin) {
        if (origin == null) {
            return "";
        }
        String trimmed = origin.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }
}
