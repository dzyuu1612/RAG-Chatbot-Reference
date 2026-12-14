package com.blueai.auth.service;

import com.blueai.auth.config.JwtProperties;
import com.blueai.auth.dto.AuthResponse;
import com.blueai.auth.dto.LoginRequest;
import com.blueai.auth.dto.RegisterRequest;
import com.blueai.auth.dto.UserResponse;
import com.blueai.auth.exception.ApiException;
import com.blueai.auth.model.RefreshToken;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserStatus;
import com.blueai.auth.repository.RefreshTokenRepository;
import com.blueai.auth.repository.UserRepository;
import com.blueai.studio.config.WidgetProtectionProperties;
import com.blueai.studio.service.WidgetClientAddressResolver;
import com.blueai.studio.service.WidgetRateLimiter;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class AuthService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final String FALLBACK_DUMMY_BCRYPT_HASH =
            "{bcrypt}$2a$10$7EqJtq98hPqEX7fNZaFWoOHiH.4cT1hQ2n9qA7c4G5Q0E1s7H8l6e";
    private static final long LOCK_TIER1_MS = Duration.ofMinutes(5).toMillis();
    private static final long LOCK_TIER2_MS = Duration.ofMinutes(30).toMillis();
    private static final long FAILURE_WINDOW_MS = Duration.ofHours(24).toMillis();
    private static final DefaultRedisScript<List> RECORD_FAILURE_SCRIPT = new DefaultRedisScript<>(
            "local count = redis.call('HINCRBY', KEYS[1], 'count', 1)\n"
            + "local lockMs = 0\n"
            + "if count >= 10 then lockMs = tonumber(ARGV[2]) elseif count == 5 then lockMs = tonumber(ARGV[1]) end\n"
            + "if lockMs > 0 then\n"
            + "  redis.call('HSET', KEYS[1], 'lockedUntil', tostring(tonumber(ARGV[3]) + lockMs))\n"
            + "  redis.call('PEXPIRE', KEYS[1], math.max(tonumber(ARGV[4]), lockMs))\n"
            + "  return {count, lockMs}\n"
            + "end\n"
            + "redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[4]))\n"
            + "return {count, 0}", List.class);

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtEncoder jwtEncoder;
    private final JwtProperties jwtProperties;
    private final AuthAuditLogService auditLogService;
    private final EntityManager entityManager;
    private final WidgetRateLimiter rateLimiter;
    private final WidgetClientAddressResolver clientAddressResolver;
    private final int loginAttemptsPerMinute;
    private final int loginIpAttemptsPerMinute;
    private final int unknownLoginAuditCapPerMinute;
    private final String dummyPasswordHash;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final WidgetProtectionProperties widgetProtectionProperties;
    private final Clock clock;
    private final Map<String, LockState> localLockouts = new ConcurrentHashMap<>();

    public AuthService(
            UserRepository userRepository, RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder, JwtEncoder jwtEncoder, JwtProperties jwtProperties,
            AuthAuditLogService auditLogService, EntityManager entityManager,
            WidgetRateLimiter rateLimiter, int loginAttemptsPerMinute) {
        this(userRepository, refreshTokenRepository, passwordEncoder, jwtEncoder, jwtProperties,
                auditLogService, entityManager, rateLimiter, null, loginAttemptsPerMinute, 30, 10);
    }

    public AuthService(
            UserRepository userRepository, RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder, JwtEncoder jwtEncoder, JwtProperties jwtProperties,
            AuthAuditLogService auditLogService, EntityManager entityManager,
            WidgetRateLimiter rateLimiter, WidgetClientAddressResolver clientAddressResolver,
            int loginAttemptsPerMinute, int loginIpAttemptsPerMinute, int unknownLoginAuditCapPerMinute) {
        this(userRepository, refreshTokenRepository, passwordEncoder, jwtEncoder, jwtProperties,
                auditLogService, entityManager, rateLimiter, clientAddressResolver,
                loginAttemptsPerMinute, loginIpAttemptsPerMinute, unknownLoginAuditCapPerMinute,
                null, null, Clock.systemUTC());
    }

    @Autowired
    public AuthService(
            UserRepository userRepository, RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder, JwtEncoder jwtEncoder, JwtProperties jwtProperties,
            AuthAuditLogService auditLogService, EntityManager entityManager,
            WidgetRateLimiter rateLimiter,
            @Autowired(required = false) WidgetClientAddressResolver clientAddressResolver,
            @Value("${app.auth.login-attempts-per-minute:20}") int loginAttemptsPerMinute,
            @Value("${app.auth.login-ip-attempts-per-minute:30}") int loginIpAttemptsPerMinute,
            @Value("${app.auth.unknown-login-audit-cap-per-minute:10}") int unknownLoginAuditCapPerMinute,
            @Autowired(required = false) ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            @Autowired(required = false) WidgetProtectionProperties widgetProtectionProperties) {
        this(userRepository, refreshTokenRepository, passwordEncoder, jwtEncoder, jwtProperties,
                auditLogService, entityManager, rateLimiter, clientAddressResolver,
                loginAttemptsPerMinute, loginIpAttemptsPerMinute, unknownLoginAuditCapPerMinute,
                redisTemplateProvider, widgetProtectionProperties, Clock.systemUTC());
    }

    AuthService(
            UserRepository userRepository, RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder, JwtEncoder jwtEncoder, JwtProperties jwtProperties,
            AuthAuditLogService auditLogService, EntityManager entityManager,
            WidgetRateLimiter rateLimiter, WidgetClientAddressResolver clientAddressResolver,
            int loginAttemptsPerMinute, int loginIpAttemptsPerMinute, int unknownLoginAuditCapPerMinute,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            WidgetProtectionProperties widgetProtectionProperties, Clock clock) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtEncoder = jwtEncoder;
        this.jwtProperties = jwtProperties;
        this.auditLogService = auditLogService;
        this.entityManager = entityManager;
        this.rateLimiter = rateLimiter;
        this.clientAddressResolver = clientAddressResolver;
        this.loginAttemptsPerMinute = loginAttemptsPerMinute;
        this.loginIpAttemptsPerMinute = loginIpAttemptsPerMinute;
        this.unknownLoginAuditCapPerMinute = unknownLoginAuditCapPerMinute;
        this.redisTemplateProvider = redisTemplateProvider;
        this.widgetProtectionProperties = widgetProtectionProperties;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        String encodedDummy = passwordEncoder == null
                ? null
                : passwordEncoder.encode("blueai-dummy-timing-guard-password-not-valid");
        this.dummyPasswordHash = (encodedDummy == null || encodedDummy.isBlank())
                ? FALLBACK_DUMMY_BCRYPT_HASH
                : encodedDummy;
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String email = normalizeEmail(request.email());
        validatePasswordLength(request.password());
        if (userRepository.existsByEmail(email)) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_ALREADY_EXISTS", "Email is already registered.");
        }
        User user = new User(email, passwordEncoder.encode(request.password()), request.fullName().trim());
        userRepository.saveAndFlush(user);
        auditLogService.recordInTransaction("REGISTRATION", "SUCCESS", null, user.getId());
        return issueSession(user, UUID.randomUUID().toString());
    }

    // Authentication failures intentionally commit their audit, never a session.
    @Transactional(noRollbackFor = ApiException.class)
    public AuthResponse login(LoginRequest request) {
        return login(request, null);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public AuthResponse login(LoginRequest request, String clientAddress) {
        Instant now = clock.instant();
        String effectiveClientAddress = (clientAddress != null && !clientAddress.isBlank())
                ? clientAddress.trim()
                : resolveCurrentClientAddress();
        if (rateLimiter != null && effectiveClientAddress != null && !effectiveClientAddress.isBlank()) {
            rateLimiter.check("login-ip:" + rateLimiter.clientKey(effectiveClientAddress), loginIpAttemptsPerMinute,
                    Duration.ofMinutes(1), "Too many login attempts. Try again later.", "AUTH_RATE_LIMITED");
        }
        String email = normalizeEmail(request.email());
        String emailHash = hashToken(email);
        checkAccountLockout(emailHash, now);
        if (rateLimiter != null) {
            rateLimiter.check("login-account:" + rateLimiter.clientKey(email), loginAttemptsPerMinute,
                    Duration.ofMinutes(1), "Too many login attempts. Try again later.", "AUTH_RATE_LIMITED");
        }
        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            passwordEncoder.matches("oversized-password-timing-guard", dummyPasswordHash);
            throw failLogin(emailHash, now);
        }
        User user = userRepository.findByEmail(email).orElse(null);
        if (user == null) {
            // Always run BCrypt against a dummy hash so unknown emails have identical timing.
            passwordEncoder.matches(request.password(), dummyPasswordHash);
            recordUnknownAccountLoginFailure();
            throw failLogin(emailHash, now);
        }
        String verifiedPasswordHash = user.getPasswordHash();
        long verifiedAuthVersion = user.getAuthVersion();
        // Keep BCrypt outside the row lock, including for invalid passwords.
        if (!passwordEncoder.matches(request.password(), verifiedPasswordHash)) {
            auditLogService.recordInTransaction("LOGIN", "FAILURE", null, user.getId());
            throw failLogin(emailHash, now);
        }
        // Refresh bypasses the persistence-context snapshot. Keep the lock until
        // the session insert commits so an admin reset cannot revoke too early.
        entityManager.refresh(user, LockModeType.PESSIMISTIC_WRITE);
        if (verifiedAuthVersion != user.getAuthVersion()
                || !verifiedPasswordHash.equals(user.getPasswordHash())) {
            auditLogService.recordInTransaction("LOGIN", "FAILURE", null, user.getId());
            throw failLogin(emailHash, now);
        }
        requireUsableTemporaryPassword(user);
        try {
            ensureActive(user);
        } catch (ApiException exception) {
            auditLogService.recordInTransaction("LOGIN", "FAILURE", null, user.getId());
            throw exception;
        }
        clearAccountLockout(emailHash);
        if (user.isPasswordChangeRequired()) user.consumeTemporaryPassword(Instant.now());
        auditLogService.recordInTransaction("LOGIN", "SUCCESS", user.getId(), user.getId());
        return issueSession(user, UUID.randomUUID().toString());
    }

    @Transactional(noRollbackFor = ApiException.class)
    public AuthResponse refresh(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw invalidRefreshToken();
        }
        String tokenHash = hashToken(rawRefreshToken);
        if (rateLimiter != null) {
            rateLimiter.check("refresh-token:" + tokenHash.substring(0, 16), 60,
                    Duration.ofMinutes(1), "Too many refresh attempts. Try again later.", "AUTH_RATE_LIMITED");
            String clientAddress = resolveCurrentClientAddress();
            if (clientAddress != null && !clientAddress.isBlank()) {
                rateLimiter.check("refresh-ip:" + rateLimiter.clientKey(clientAddress), 60,
                        Duration.ofMinutes(1), "Too many refresh attempts. Try again later.", "AUTH_RATE_LIMITED");
            }
        }
        User user = lockRefreshTokenOwner(tokenHash).orElseThrow(this::invalidRefreshToken);
        Instant now = Instant.now();
        RefreshToken current = refreshTokenRepository.findByTokenHash(tokenHash).orElseThrow(this::invalidRefreshToken);
        // Also bypass a token loaded earlier by a surrounding transaction.
        entityManager.refresh(current, LockModeType.PESSIMISTIC_WRITE);

        // A live legacy token with no active family must reauthenticate. Previously
        // revoked tokens after logout retain the existing reuse response/audit.
        if (!current.getFamilyId().equals(user.getActiveSessionId())
                && (user.getActiveSessionId() != null || current.getRevokedAt() == null)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "SESSION_REPLACED",
                    "Tài khoản đã đăng nhập trên thiết bị khác. Vui lòng đăng nhập lại.");
        }
        if (current.getRevokedAt() != null) {
            refreshTokenRepository.revokeFamily(current.getUser().getId(), current.getFamilyId(), now);
            if (current.getFamilyId().equals(user.getActiveSessionId())) {
                user.replaceSession(null);
                userRepository.saveAndFlush(user);
            }
            auditLogService.recordInTransaction("REFRESH_TOKEN_REUSE", "FAILURE", current.getUser().getId(), current.getUser().getId());
            throw new ApiException(HttpStatus.UNAUTHORIZED, "REFRESH_TOKEN_REUSED",
                    "Refresh token reuse detected; this session has been revoked.");
        }
        if (current.isExpired(now)) {
            current.revoke(now, null);
            auditLogService.recordInTransaction("REFRESH", "FAILURE", current.getUser().getId(), current.getUser().getId());
            throw new ApiException(HttpStatus.UNAUTHORIZED, "REFRESH_TOKEN_EXPIRED", "Refresh token has expired.");
        }
        try {
            ensureActive(user);
            requirePasswordChangeNotExpired(user);
        } catch (ApiException exception) {
            auditLogService.recordInTransaction("REFRESH", "FAILURE", user.getId(), user.getId());
            throw exception;
        }
        SessionTokens next = createSessionTokens(user, current.getFamilyId());
        current.revoke(now, next.refreshTokenEntity().getId());
        refreshTokenRepository.save(current);
        auditLogService.recordInTransaction("REFRESH", "SUCCESS", user.getId(), user.getId());
        return next.response();
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        String tokenHash = hashToken(rawRefreshToken);
        if (rateLimiter != null) {
            rateLimiter.check("logout-token:" + tokenHash, 30,
                    Duration.ofMinutes(1), "Too many logout attempts. Try again later.", "AUTH_RATE_LIMITED");
        }
        Optional<User> lockedOwner = lockRefreshTokenOwner(tokenHash);
        if (lockedOwner.isEmpty()) {
            // Unauthenticated junk must not generate unbounded audit writes.
            return;
        }
        refreshTokenRepository.findByTokenHash(tokenHash).ifPresent(token -> {
            String userId = token.getUser().getId();
            int revoked = refreshTokenRepository.revokeFamily(userId, token.getFamilyId(), Instant.now());
            User owner = entityManager.find(User.class, userId, LockModeType.PESSIMISTIC_WRITE);
            if (token.getFamilyId().equals(owner.getActiveSessionId())) {
                owner.replaceSession(null);
                userRepository.saveAndFlush(owner);
            }
            if (revoked > 0) {
                auditLogService.recordInTransaction("LOGOUT", "SUCCESS", userId, userId);
            }
        });
    }

    private Optional<User> lockRefreshTokenOwner(String tokenHash) {
        return refreshTokenRepository.findOwnerIdByTokenHash(tokenHash).flatMap(ownerId -> {
            User owner = entityManager.find(User.class, ownerId, LockModeType.PESSIMISTIC_WRITE);
            if (owner == null) return Optional.empty();
            // A managed owner may predate a concurrently committed password reset.
            entityManager.refresh(owner, LockModeType.PESSIMISTIC_WRITE);
            return Optional.of(owner);
        });
    }

    private ApiException invalidRefreshToken() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "Refresh token is invalid.");
    }

    @Transactional(readOnly = true)
    public UserResponse getCurrentUser(String userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "USER_NOT_FOUND", "User no longer exists."));
        ensureActive(user);
        return UserResponse.from(user);
    }

    @Transactional
    public void changePassword(String userId, String sessionId, long authVersion, String currentPassword, String newPassword) {
        rateLimiter.check("password-change:" + rateLimiter.clientKey(userId), 5,
                Duration.ofMinutes(1), "Too many password change attempts. Try again later.", "AUTH_RATE_LIMITED");
        validatePasswordLength(newPassword);
        User user = entityManager.find(User.class, userId, LockModeType.PESSIMISTIC_WRITE);
        if (user == null) throw invalidCredentials();
        entityManager.refresh(user, LockModeType.PESSIMISTIC_WRITE);
        ensureActive(user);
        if (!java.util.Objects.equals(sessionId, user.getActiveSessionId()) || authVersion != user.getAuthVersion()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "SESSION_REPLACED", "Vui lòng đăng nhập lại.");
        }
        requirePasswordChangeNotExpired(user);
        if (!user.isPasswordChangeRequired()
                && (currentPassword == null || currentPassword.getBytes(StandardCharsets.UTF_8).length > 72
                || !passwordEncoder.matches(currentPassword, user.getPasswordHash()))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CURRENT_PASSWORD_INVALID", "Mật khẩu hiện tại chưa đúng.");
        }
        if (passwordEncoder.matches(newPassword, user.getPasswordHash())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "PASSWORD_UNCHANGED", "Mật khẩu mới phải khác mật khẩu đang dùng.");
        }
        user.changePassword(passwordEncoder.encode(newPassword));
        user.replaceSession(null);
        entityManager.flush();
        refreshTokenRepository.revokeAllForUser(userId, Instant.now());
        auditLogService.recordInTransaction("PASSWORD_CHANGED", "SUCCESS", userId, userId);
    }

    private void requireUsableTemporaryPassword(User user) {
        requirePasswordChangeNotExpired(user);
        if (user.isPasswordChangeRequired() && user.getTemporaryPasswordConsumedAt() != null) throw invalidCredentials();
    }

    private void requirePasswordChangeNotExpired(User user) {
        if (user.isPasswordChangeRequired() && (user.getTemporaryPasswordExpiresAt() == null
                || !user.getTemporaryPasswordExpiresAt().isAfter(Instant.now()))) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "TEMPORARY_PASSWORD_EXPIRED",
                    "Mật khẩu tạm đã hết hạn. Vui lòng liên hệ admin để cấp lại.");
        }
    }

    private AuthResponse issueSession(User user, String familyId) {
        // The caller holds the user row lock (login) or owns the new row (register).
        // Revoke before issuing the new family, including sessions from older releases.
        refreshTokenRepository.revokeAllForUser(user.getId(), Instant.now());
        user = entityManager.find(User.class, user.getId(), LockModeType.PESSIMISTIC_WRITE);
        user.replaceSession(familyId);
        userRepository.saveAndFlush(user);
        return createSessionTokens(user, familyId).response();
    }

    private SessionTokens createSessionTokens(User user, String familyId) {
        String rawRefreshToken = generateRefreshToken();
        RefreshToken refreshToken = new RefreshToken(
                user, hashToken(rawRefreshToken), familyId, Instant.now().plus(jwtProperties.getRefreshTokenTtl()));
        refreshTokenRepository.save(refreshToken);
        AccessToken accessToken = createAccessToken(user);
        long expiresIn = Math.max(0, Duration.between(Instant.now(), accessToken.expiresAt()).toSeconds());
        return new SessionTokens(refreshToken,
                new AuthResponse(accessToken.value(), rawRefreshToken, "Bearer", expiresIn, UserResponse.from(user)));
    }

    private AccessToken createAccessToken(User user) {
        Instant issuedAt = Instant.now();
        Instant expiresAt = issuedAt.plus(jwtProperties.getAccessTokenTtl());
        if (user.isPasswordChangeRequired() && user.getTemporaryPasswordExpiresAt().isBefore(expiresAt)) {
            expiresAt = user.getTemporaryPasswordExpiresAt();
        }
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(jwtProperties.getIssuer()).audience(List.of(jwtProperties.getAudience()))
                .issuedAt(issuedAt).expiresAt(expiresAt).subject(user.getId()).id(UUID.randomUUID().toString())
                .claim("email", user.getEmail())
                .claim("roles", List.of(user.isPasswordChangeRequired() ? "PASSWORD_CHANGE" : user.getRole().name()))
                .claim("passwordChangeRequired", user.isPasswordChangeRequired())
                .claim("authVersion", user.getAuthVersion())
                .claim("sessionId", user.getActiveSessionId())
                .claim("type", "access").build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
        return new AccessToken(jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue(), expiresAt);
    }

    private void checkAccountLockout(String emailHash, Instant now) {
        StringRedisTemplate redis = activeRedis();
        if (redis != null) {
            try {
                Object raw = redis.opsForHash().get(lockoutRedisKey(emailHash), "lockedUntil");
                if (raw != null) {
                    long lockedUntilMs = Long.parseLong(raw.toString());
                    if (lockedUntilMs > now.toEpochMilli()) {
                        long retryAfter = Math.max(1, (lockedUntilMs - now.toEpochMilli() + 999) / 1000);
                        throw accountLocked(retryAfter);
                    }
                }
                return;
            } catch (DataAccessException | NumberFormatException ignored) {
                // Fall back to local lockout state when Redis is unavailable.
            }
        }
        LockState state = localLockouts.get(emailHash);
        if (state != null && state.lockedUntil() != null && state.lockedUntil().isAfter(now)) {
            long retryAfter = Math.max(1, (Duration.between(now, state.lockedUntil()).toMillis() + 999) / 1000);
            throw accountLocked(retryAfter);
        }
    }

    private ApiException failLogin(String emailHash, Instant now) {
        long lockSeconds = recordLoginFailure(emailHash, now);
        return lockSeconds > 0 ? accountLocked(lockSeconds) : invalidCredentials();
    }

    private long recordLoginFailure(String emailHash, Instant now) {
        StringRedisTemplate redis = activeRedis();
        if (redis != null) {
            try {
                List<?> result = redis.execute(RECORD_FAILURE_SCRIPT, List.of(lockoutRedisKey(emailHash)),
                        Long.toString(LOCK_TIER1_MS), Long.toString(LOCK_TIER2_MS),
                        Long.toString(now.toEpochMilli()), Long.toString(FAILURE_WINDOW_MS));
                if (result != null && result.size() >= 2 && result.get(1) instanceof Number lockMs) {
                    return Duration.ofMillis(lockMs.longValue()).toSeconds();
                }
            } catch (DataAccessException ignored) { /* Fall back to local lockout state when Redis is unavailable. */ }
        }
        if (!localLockouts.containsKey(emailHash) && localLockouts.size() >= 10_000) {
            localLockouts.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
        }
        LockState updated = localLockouts.compute(emailHash, (ignored, current) -> {
            int failures = (current == null || !current.expiresAt().isAfter(now)) ? 1 : current.failures() + 1;
            long lockMs = failures >= 10 ? LOCK_TIER2_MS : (failures == 5 ? LOCK_TIER1_MS : 0L);
            Instant lockedUntil = lockMs == 0L ? null : now.plusMillis(lockMs);
            Instant expiresAt = now.plusMillis(FAILURE_WINDOW_MS);
            if (lockedUntil != null && lockedUntil.isAfter(expiresAt)) expiresAt = lockedUntil;
            return new LockState(failures, lockedUntil, expiresAt);
        });
        return updated.lockedUntil() != null ? Math.max(1, Duration.between(now, updated.lockedUntil()).toSeconds()) : 0L;
    }

    private void clearAccountLockout(String emailHash) {
        localLockouts.remove(emailHash);
        StringRedisTemplate redis = activeRedis();
        if (redis != null) {
            try { redis.delete(lockoutRedisKey(emailHash)); } catch (DataAccessException ignored) { }
        }
    }

    private StringRedisTemplate activeRedis() {
        if (widgetProtectionProperties == null || !widgetProtectionProperties.isRedisEnabled()
                || redisTemplateProvider == null) {
            return null;
        }
        return redisTemplateProvider.getIfAvailable();
    }

    private String lockoutRedisKey(String emailHash) {
        String prefix = widgetProtectionProperties == null ? "blueai:widget:"
                : widgetProtectionProperties.getRedisKeyPrefix();
        return prefix + "login-fail-account:" + emailHash;
    }

    private ApiException accountLocked(long retryAfterSeconds) {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "LOGIN_ACCOUNT_LOCKED",
                "Too many failed login attempts. Account is temporarily locked.", retryAfterSeconds);
    }

    private void ensureActive(User user) {
        if (user.getStatus() != UserStatus.ACTIVE || user.isDeleted()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "USER_DISABLED", "User account is disabled.");
        }
    }

    private ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Email or password is invalid.");
    }

    private void recordUnknownAccountLoginFailure() {
        if (unknownLoginAuditCapPerMinute <= 0 || rateLimiter == null) {
            return;
        }
        try {
            rateLimiter.check("login-unknown-audit:global", unknownLoginAuditCapPerMinute,
                    Duration.ofMinutes(1), "Unknown login audit cap reached.", "AUTH_AUDIT_CAPPED");
            auditLogService.recordInTransaction("LOGIN", "FAILURE", null, null);
        } catch (ApiException ignored) {
            // Bounded audit cap prevents unbounded auth_audit_logs table growth on email spray attacks.
        }
    }

    private String resolveCurrentClientAddress() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servletAttributes)) return null;
        HttpServletRequest httpRequest = servletAttributes.getRequest();
        if (httpRequest == null) return null;
        return clientAddressResolver != null ? clientAddressResolver.resolve(httpRequest) : httpRequest.getRemoteAddr();
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private void validatePasswordLength(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "PASSWORD_TOO_LONG",
                    "Password must not exceed 72 UTF-8 bytes.");
        }
    }

    private String generateRefreshToken() {
        byte[] value = new byte[64];
        SECURE_RANDOM.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private String hashToken(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(rawToken.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available.", exception);
        }
    }

    private record LockState(int failures, Instant lockedUntil, Instant expiresAt) { }
    private record SessionTokens(RefreshToken refreshTokenEntity, AuthResponse response) { }
    private record AccessToken(String value, Instant expiresAt) { }
}
