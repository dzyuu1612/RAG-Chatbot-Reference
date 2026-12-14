package com.blueai.auth.service;

import com.blueai.auth.config.JwtProperties;
import com.blueai.auth.dto.LoginRequest;
import com.blueai.auth.exception.ApiException;
import com.blueai.auth.model.User;
import com.blueai.auth.repository.RefreshTokenRepository;
import com.blueai.auth.repository.UserRepository;
import com.blueai.studio.config.WidgetProtectionProperties;
import com.blueai.studio.service.WidgetProtectionMetrics;
import com.blueai.studio.service.WidgetRateLimiter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtEncoder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceLockoutTest {

    private UserRepository userRepository;
    private RefreshTokenRepository refreshTokenRepository;
    private PasswordEncoder passwordEncoder;
    private JwtEncoder jwtEncoder;
    private AuthAuditLogService auditLogService;
    private EntityManager entityManager;
    private WidgetRateLimiter rateLimiter;
    private AtomicReference<Instant> now;
    private AuthService authService;
    private User user;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        refreshTokenRepository = mock(RefreshTokenRepository.class);
        passwordEncoder = mock(PasswordEncoder.class);
        jwtEncoder = mock(JwtEncoder.class);
        auditLogService = mock(AuthAuditLogService.class);
        entityManager = mock(EntityManager.class);
        rateLimiter = new WidgetRateLimiter(
                null,
                new WidgetProtectionProperties(),
                new WidgetProtectionMetrics(new SimpleMeterRegistry())
        );

        now = new AtomicReference<>(Instant.parse("2026-12-14T10:00:00Z"));
        Clock clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };

        when(passwordEncoder.encode(anyString())).thenReturn("$2a$10$dummy");
        JwtProperties jwtProperties = new JwtProperties();
        jwtProperties.setIssuer("blueai-test");
        jwtProperties.setAudience("blueai-api");
        jwtProperties.setAccessTokenTtl(Duration.ofMinutes(15));
        jwtProperties.setRefreshTokenTtl(Duration.ofDays(7));

        Jwt jwt = mock(Jwt.class);
        when(jwt.getTokenValue()).thenReturn("access-jwt");
        when(jwtEncoder.encode(any())).thenReturn(jwt);

        user = new User("locked.user@example.test", "$2a$10$storedhash", "Locked User");
        when(userRepository.findByEmail("locked.user@example.test")).thenReturn(Optional.of(user));
        when(entityManager.find(User.class, user.getId(), LockModeType.PESSIMISTIC_WRITE)).thenReturn(user);
        when(passwordEncoder.matches("WrongPass!", "$2a$10$storedhash")).thenReturn(false);
        when(passwordEncoder.matches("RightPass!", "$2a$10$storedhash")).thenReturn(true);

        authService = new AuthService(
                userRepository,
                refreshTokenRepository,
                passwordEncoder,
                jwtEncoder,
                jwtProperties,
                auditLogService,
                entityManager,
                rateLimiter,
                null,
                50,
                30,
                10,
                null,
                null,
                clock
        );
    }

    @Test
    void defaultsLoginAttemptsPerMinuteTo20AndEnforcesPerAccountRateLimit() throws Exception {
        var ctor = AuthService.class.getDeclaredConstructor(
                UserRepository.class, RefreshTokenRepository.class, PasswordEncoder.class,
                JwtEncoder.class, JwtProperties.class, AuthAuditLogService.class,
                EntityManager.class, WidgetRateLimiter.class,
                com.blueai.studio.service.WidgetClientAddressResolver.class,
                int.class, int.class, int.class,
                ObjectProvider.class, WidgetProtectionProperties.class);
        var valueAnn = (org.springframework.beans.factory.annotation.Value) java.util.Arrays.stream(ctor.getParameterAnnotations()[9])
                .filter(org.springframework.beans.factory.annotation.Value.class::isInstance)
                .findFirst().orElseThrow();
        assertThat(valueAnn.value()).isEqualTo("${app.auth.login-attempts-per-minute:20}");

        AuthService defaultRateAuth = new AuthService(
                userRepository, refreshTokenRepository, passwordEncoder, jwtEncoder, new JwtProperties(),
                auditLogService, entityManager, rateLimiter, null, 20, 30, 10, null, null, clockFrom(now));
        for (int i = 0; i < 20; i++) {
            var res = defaultRateAuth.login(new LoginRequest("locked.user@example.test", "RightPass!"));
            assertThat(res.accessToken()).isEqualTo("access-jwt");
        }
        assertThatThrownBy(() -> defaultRateAuth.login(new LoginRequest("locked.user@example.test", "RightPass!")))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(ex.getCode()).isEqualTo("AUTH_RATE_LIMITED");
                });
    }

    private static Clock clockFrom(AtomicReference<Instant> ref) {
        return new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return ref.get(); }
        };
    }

    @Test
    void enforcesTieredAccountLockoutBeforeBcryptAndResetsOnSuccess() {
        // Attempts 1..4 fail with 401 INVALID_CREDENTIALS
        for (int i = 1; i <= 4; i++) {
            assertThatThrownBy(() -> authService.login(new LoginRequest("locked.user@example.test", "WrongPass!")))
                    .isInstanceOfSatisfying(ApiException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                        assertThat(ex.getCode()).isEqualTo("INVALID_CREDENTIALS");
                    });
        }
        verify(passwordEncoder, times(4)).matches("WrongPass!", "$2a$10$storedhash");

        // Attempt 5 locks account for 5 minutes (300s)
        assertThatThrownBy(() -> authService.login(new LoginRequest("locked.user@example.test", "WrongPass!")))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(ex.getCode()).isEqualTo("LOGIN_ACCOUNT_LOCKED");
                    assertThat(ex.getRetryAfterSeconds()).isEqualTo(300L);
                });
        verify(passwordEncoder, times(5)).matches("WrongPass!", "$2a$10$storedhash");

        // Attempt 6 (even with RIGHT password) is rejected BEFORE BCrypt
        now.set(now.get().plusSeconds(60));
        assertThatThrownBy(() -> authService.login(new LoginRequest("locked.user@example.test", "RightPass!")))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(ex.getCode()).isEqualTo("LOGIN_ACCOUNT_LOCKED");
                    assertThat(ex.getRetryAfterSeconds()).isEqualTo(240L);
                });
        verify(passwordEncoder, times(0)).matches("RightPass!", "$2a$10$storedhash");

        // After 5-minute lock expires, attempts 6..9 return 401 and attempt 10 locks for 30 minutes (1800s)
        now.set(now.get().plusSeconds(241));
        for (int i = 6; i <= 9; i++) {
            assertThatThrownBy(() -> authService.login(new LoginRequest("locked.user@example.test", "WrongPass!")))
                    .isInstanceOfSatisfying(ApiException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                        assertThat(ex.getCode()).isEqualTo("INVALID_CREDENTIALS");
                    });
        }
        assertThatThrownBy(() -> authService.login(new LoginRequest("locked.user@example.test", "WrongPass!")))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(ex.getCode()).isEqualTo("LOGIN_ACCOUNT_LOCKED");
                    assertThat(ex.getRetryAfterSeconds()).isEqualTo(1800L);
                });

        // After 30-minute lock expires, valid login succeeds and resets consecutive failure counter
        now.set(now.get().plusSeconds(1801));
        var response = authService.login(new LoginRequest("locked.user@example.test", "RightPass!"));
        assertThat(response.accessToken()).isEqualTo("access-jwt");

        // Failure counter was reset, so next failure returns 401 (attempt 1), not locked
        assertThatThrownBy(() -> authService.login(new LoginRequest("locked.user@example.test", "WrongPass!")))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(ex.getCode()).isEqualTo("INVALID_CREDENTIALS");
                });
    }

    @Test
    @SuppressWarnings("unchecked")
    void usesRedisLockoutStateWhenEnabledAndRejectsBeforeBcrypt() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
        when(redis.opsForHash()).thenReturn(hashOps);
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(redis);

        WidgetProtectionProperties props = new WidgetProtectionProperties();
        props.setRedisEnabled(true);
        props.setRedisKeyPrefix("blueai:test:");

        long lockedUntilMs = now.get().plusSeconds(120).toEpochMilli();
        when(hashOps.get(anyString(), eq("lockedUntil"))).thenReturn(Long.toString(lockedUntilMs));

        AuthService redisAuth = new AuthService(
                userRepository, refreshTokenRepository, passwordEncoder, jwtEncoder, new JwtProperties(),
                auditLogService, entityManager, rateLimiter, null, 10, 30, 10,
                provider, props, Clock.fixed(now.get(), ZoneOffset.UTC));

        assertThatThrownBy(() -> redisAuth.login(new LoginRequest("locked.user@example.test", "RightPass!")))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(ex.getCode()).isEqualTo("LOGIN_ACCOUNT_LOCKED");
                    assertThat(ex.getRetryAfterSeconds()).isEqualTo(120L);
                });
        verify(passwordEncoder, times(0)).matches("RightPass!", "$2a$10$storedhash");

        when(hashOps.get(anyString(), eq("lockedUntil"))).thenReturn(null);
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any(), any()))
                .thenReturn(List.of(5L, 300_000L));
        assertThatThrownBy(() -> redisAuth.login(new LoginRequest("locked.user@example.test", "WrongPass!")))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getCode()).isEqualTo("LOGIN_ACCOUNT_LOCKED");
                    assertThat(ex.getRetryAfterSeconds()).isEqualTo(300L);
                });
    }

    @Test
    void rateLimitsRefreshAt60PerMinuteAndLogoutAt30PerMinute() {
        when(refreshTokenRepository.findOwnerIdByTokenHash(anyString())).thenReturn(Optional.empty());

        for (int i = 0; i < 60; i++) {
            assertThatThrownBy(() -> authService.refresh("same-refresh-token"))
                    .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.getCode()).isEqualTo("INVALID_REFRESH_TOKEN"));
        }
        assertThatThrownBy(() -> authService.refresh("same-refresh-token"))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(ex.getCode()).isEqualTo("AUTH_RATE_LIMITED");
                });

        for (int i = 0; i < 30; i++) {
            authService.logout("same-logout-token");
        }
        assertThatThrownBy(() -> authService.logout("same-logout-token"))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(ex.getCode()).isEqualTo("AUTH_RATE_LIMITED");
                });
    }
}
