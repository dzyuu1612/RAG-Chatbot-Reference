package com.blueai.quota;

import com.blueai.auth.exception.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** Short independent transactions reserve both budgets before any provider work. */
@Service
public class AiTokenQuotaService {
    private static final Logger LOGGER = LoggerFactory.getLogger(AiTokenQuotaService.class);
    public static final Duration FIVE_HOURS = Duration.ofHours(5);
    public static final Duration SEVEN_DAYS = Duration.ofDays(7);
    public static final String PUBLIC_WIDGET_MODEL_PREFIX = "PUBLIC_WIDGET:";
    public static final String PUBLISHED_BOT_KEY_MODEL_PREFIX = "BOT_KEY:";

    private static final DefaultRedisScript<List> RESERVE_PROJECT_WINDOWS = new DefaultRedisScript<>(
            """
                    local dReqs = tonumber(redis.call('HGET', KEYS[1], 'requests') or '0')
                    if dReqs >= tonumber(ARGV[1]) then return {0, 1} end
                    local mReqs = tonumber(redis.call('HGET', KEYS[2], 'requests') or '0')
                    local mToks = tonumber(redis.call('HGET', KEYS[2], 'input_tokens') or '0')
                    local input = tonumber(ARGV[4])
                    if mReqs >= tonumber(ARGV[2]) or input > (tonumber(ARGV[3]) - mToks) then return {0, 2} end
                    redis.call('HINCRBY', KEYS[1], 'requests', 1)
                    redis.call('HINCRBY', KEYS[1], 'input_tokens', input)
                    if redis.call('TTL', KEYS[1]) < 0 then redis.call('EXPIRE', KEYS[1], tonumber(ARGV[5])) end
                    redis.call('HINCRBY', KEYS[2], 'requests', 1)
                    redis.call('HINCRBY', KEYS[2], 'input_tokens', input)
                    if redis.call('TTL', KEYS[2]) < 0 then redis.call('EXPIRE', KEYS[2], tonumber(ARGV[6])) end
                    return {1, 0}
                    """,
            List.class
    );

    private static final DefaultRedisScript<Long> SETTLE_PROJECT_WINDOW = new DefaultRedisScript<>(
            """
                    if redis.call('EXISTS', KEYS[1]) == 0 then return 0 end
                    local reqs = math.max(0, tonumber(redis.call('HGET', KEYS[1], 'requests') or '0') + tonumber(ARGV[1]))
                    local toks = math.max(0, tonumber(redis.call('HGET', KEYS[1], 'input_tokens') or '0') + tonumber(ARGV[2]))
                    redis.call('HSET', KEYS[1], 'requests', reqs, 'input_tokens', toks)
                    return 1
                    """,
            Long.class
    );

    private final JdbcTemplate jdbc;
    private final AiQuotaProperties properties;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readTransaction;
    private final Clock clock;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final boolean redisEnabled;
    private final String redisKeyPrefix;
    private final AtomicBoolean redisFallbackLogged = new AtomicBoolean();

    public AiTokenQuotaService(AiUsageDataAccess dataAccess, AiQuotaProperties properties) {
        this(dataAccess.jdbc(), properties, dataAccess.manager(), Clock.systemUTC(), null, false, "blueai:widget:");
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AiTokenQuotaService(
            AiUsageDataAccess dataAccess,
            AiQuotaProperties properties,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            @Value("${app.ai-quota.redis-enabled:${app.widget.protection.redis-enabled:false}}") boolean redisEnabled,
            @Value("${app.widget.protection.redis-key-prefix:blueai:widget:}") String redisKeyPrefix
    ) {
        this(dataAccess.jdbc(), properties, dataAccess.manager(), Clock.systemUTC(),
                redisTemplateProvider, redisEnabled, redisKeyPrefix);
    }

    AiTokenQuotaService(JdbcTemplate jdbc, AiQuotaProperties properties, PlatformTransactionManager manager, Clock clock) {
        this(jdbc, properties, manager, clock, null, false, "blueai:widget:");
    }

    AiTokenQuotaService(
            JdbcTemplate jdbc,
            AiQuotaProperties properties,
            PlatformTransactionManager manager,
            Clock clock,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            boolean redisEnabled,
            String redisKeyPrefix
    ) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
        this.redisTemplateProvider = redisTemplateProvider;
        this.redisEnabled = redisEnabled;
        this.redisKeyPrefix = (redisKeyPrefix == null || redisKeyPrefix.isBlank()) ? "blueai:widget:" : redisKeyPrefix;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.readTransaction = new TransactionTemplate(manager);
        this.readTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.readTransaction.setReadOnly(true);
    }

    public static String widgetAccountKey(String ownerId, String botId) {
        String scopeId = (botId != null && !botId.isBlank())
                ? botId.trim()
                : (ownerId == null ? "" : ownerId.trim());
        return UUID.nameUUIDFromBytes(("public-widget-quota:" + scopeId).getBytes(StandardCharsets.UTF_8)).toString();
    }

    public static String publishedBotKeyAccountKey(String ownerId, String keyId) {
        String scopeId = (keyId != null && !keyId.isBlank())
                ? keyId.trim()
                : (ownerId == null ? "" : ownerId.trim());
        return UUID.nameUUIDFromBytes(("published-bot-key-quota:" + scopeId).getBytes(StandardCharsets.UTF_8)).toString();
    }

    public boolean enabled() { return properties.isEnabled(); }
    public int maxOutputTokens() { return properties.getMaxOutputTokens(); }
    public String embeddingModel() { return properties.getEmbeddingModel(); }

    public static long inputBound(String text) {
        // UTF-8 bytes plus envelope allowance are deliberately conservative, not a reported token count.
        return Math.addExact(text.getBytes(StandardCharsets.UTF_8).length, 1024L);
    }

    public Reservation reserve(String kind, long inputBound, int outputBound) {
        if (!enabled()) return null;
        if (inputBound < 0 || outputBound < 0) throw new IllegalArgumentException("Negative token reservation");
        boolean widgetPlane = AiUsageActor.isPublicWidget() || (kind != null && kind.startsWith("WIDGET_"));
        boolean botKeyPlane = !widgetPlane && (AiUsageActor.isPublishedBotKey() || (kind != null && kind.startsWith("BOTKEY_")));
        boolean embedding = "EMBEDDING".equals(kind) || "WIDGET_EMBEDDING".equals(kind) || "BOTKEY_EMBEDDING".equals(kind);
        String storedKind = widgetPlane
                ? (embedding ? "WIDGET_EMBEDDING" : "WIDGET_COMPLETION")
                : (botKeyPlane ? (embedding ? "BOTKEY_EMBEDDING" : "BOTKEY_COMPLETION") : kind);
        String rawActor = AiUsageActor.current();
        String accountKey = rawActor == null ? null
                : widgetPlane ? widgetAccountKey(rawActor, AiUsageActor.widgetBotId())
                : botKeyPlane ? publishedBotKeyAccountKey(rawActor, AiUsageActor.publishedBotKeyId())
                : rawActor;
        String model = embedding ? embeddingModel() : properties.getChatModel();
        String projectWindowModel = widgetPlane
                ? PUBLIC_WIDGET_MODEL_PREFIX + model
                : (botKeyPlane ? PUBLISHED_BOT_KEY_MODEL_PREFIX + model : model);
        long fiveLimit = widgetPlane ? properties.getWidgetFiveHourTokens()
                : (botKeyPlane ? properties.getBotKeyFiveHourTokens() : properties.getFiveHourTokens());
        long weekLimit = widgetPlane ? properties.getWidgetWeeklyTokens()
                : (botKeyPlane ? properties.getBotKeyWeeklyTokens() : properties.getWeeklyTokens());
        long cap = Math.addExact(inputBound, outputBound);
        return transaction.execute(ignored -> {
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            Account account = accountKey == null ? null : lockAccount(accountKey, now);
            if (account != null) {
                if (cap > fiveLimit || cap > weekLimit)
                    throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "AI_REQUEST_TOO_LARGE",
                            "Ngữ cảnh câu hỏi vượt mức dành cho một yêu cầu. Hãy rút ngắn hoặc tạo hội thoại mới.");
                boolean fiveBlocked = account.fiveUsed + account.fiveReserved + cap > fiveLimit;
                boolean weekBlocked = account.weekUsed + account.weekReserved + cap > weekLimit;
                if (fiveBlocked || weekBlocked) {
                    Instant reset = fiveBlocked ? account.fiveStart.plus(FIVE_HOURS) : now;
                    if (weekBlocked && account.weekStart.plus(SEVEN_DAYS).isAfter(reset)) reset = account.weekStart.plus(SEVEN_DAYS);
                    throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_TOKEN_QUOTA_EXHAUSTED",
                            "Hạn mức AI chưa đủ cho yêu cầu này. Vui lòng chờ quota hồi phục.", seconds(now, reset));
                }
            }
            Instant minute = now.truncatedTo(ChronoUnit.MINUTES);
            // Google's daily request counter resets at midnight Pacific, including daylight saving changes.
            Instant day = now.atZone(ZoneId.of("America/Los_Angeles")).toLocalDate()
                    .atStartOfDay(ZoneId.of("America/Los_Angeles")).toInstant();
            long rpm = projectRpm(widgetPlane, botKeyPlane, embedding);
            long tpm = projectTpm(widgetPlane, botKeyPlane, embedding);
            long rpd = projectRpd(widgetPlane, botKeyPlane, embedding);
            Instant dayReset = day.atZone(ZoneId.of("America/Los_Angeles")).plusDays(1).toInstant();
            Instant minuteReset = minute.plusSeconds(60);
            boolean reservedInRedis = tryReserveProjectRedis(
                    projectWindowModel, day, dayReset, rpd, minute, minuteReset, rpm, tpm, inputBound, now);
            if (!reservedInRedis) {
                reserveProject(projectWindowModel, "DAY", day, rpd, Long.MAX_VALUE, inputBound, dayReset, now);
                reserveProject(projectWindowModel, "MINUTE", minute, rpm, tpm, inputBound, minuteReset, now);
            }
            try {
                if (account != null && (account.fiveStart == null || account.weekStart == null)) {
                    Instant five = account.fiveStart == null ? now : account.fiveStart;
                    Instant week = account.weekStart == null ? now : account.weekStart;
                    jdbc.update("UPDATE ai_quota_accounts SET five_start=?,week_start=? WHERE user_id=?", ts(five), ts(week), accountKey);
                    account = new Account(five, week, account.fiveUsed, account.weekUsed, account.fiveReserved, account.weekReserved, account.fiveUncertain, account.weekUncertain);
                }
                String id = UUID.randomUUID().toString();
                jdbc.update("INSERT INTO ai_token_operations (id,user_id,operation_kind,model,status,reserved_tokens,reserved_input,"
                                + "five_start,week_start,minute_start,day_start,created_at,expires_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        id, accountKey, storedKind, model, "PENDING", cap, inputBound,
                        ts(account == null ? null : account.fiveStart), ts(account == null ? null : account.weekStart),
                        ts(minute), ts(day), ts(now), ts(now.plusSeconds(300)));
                if (account != null) jdbc.update("UPDATE ai_quota_accounts SET five_reserved=five_reserved+?,week_reserved=week_reserved+? WHERE user_id=?", cap, cap, accountKey);
                return new Reservation(id, cap, model);
            } catch (RuntimeException ex) {
                if (reservedInRedis) {
                    trySettleProjectRedis(projectWindowModel, day, minute, -1L, -inputBound);
                }
                throw ex;
            }
        });
    }

    private long projectRpm(boolean widgetPlane, boolean botKeyPlane, boolean embedding) {
        if (widgetPlane) return embedding ? properties.getWidgetEmbeddingRpm() : properties.getWidgetChatRpm();
        if (botKeyPlane) return embedding ? properties.getBotKeyEmbeddingRpm() : properties.getBotKeyChatRpm();
        return embedding ? properties.getEmbeddingRpm() : properties.getChatRpm();
    }

    private long projectTpm(boolean widgetPlane, boolean botKeyPlane, boolean embedding) {
        if (widgetPlane) return embedding ? properties.getWidgetEmbeddingTpm() : properties.getWidgetChatTpm();
        if (botKeyPlane) return embedding ? properties.getBotKeyEmbeddingTpm() : properties.getBotKeyChatTpm();
        return embedding ? properties.getEmbeddingTpm() : properties.getChatTpm();
    }

    private long projectRpd(boolean widgetPlane, boolean botKeyPlane, boolean embedding) {
        if (widgetPlane) return embedding ? properties.getWidgetEmbeddingRpd() : properties.getWidgetChatRpd();
        if (botKeyPlane) return embedding ? properties.getBotKeyEmbeddingRpd() : properties.getBotKeyChatRpd();
        return embedding ? properties.getEmbeddingRpd() : properties.getChatRpd();
    }

    private boolean tryReserveProjectRedis(
            String model,
            Instant day,
            Instant dayReset,
            long rpd,
            Instant minute,
            Instant minuteReset,
            long rpm,
            long tpm,
            long input,
            Instant now
    ) {
        StringRedisTemplate redis = activeRedis();
        if (redis == null) {
            return false;
        }
        String dayKey = projectRedisKey(model, "DAY", day);
        String minuteKey = projectRedisKey(model, "MINUTE", minute);
        long dayTtl = Math.max(60L, seconds(now, dayReset) + 60L);
        long minuteTtl = Math.max(60L, seconds(now, minuteReset) + 60L);
        List<?> result;
        try {
            result = redis.execute(
                    RESERVE_PROJECT_WINDOWS,
                    List.of(dayKey, minuteKey),
                    Long.toString(rpd),
                    Long.toString(rpm),
                    Long.toString(tpm),
                    Long.toString(input),
                    Long.toString(dayTtl),
                    Long.toString(minuteTtl)
            );
            redisFallbackLogged.set(false);
        } catch (DataAccessException ex) {
            logRedisFallback(ex);
            return false;
        }
        if (result == null || result.size() < 2 || !(result.get(0) instanceof Number admitted)) {
            return false;
        }
        if (admitted.longValue() == 1L) {
            return true;
        }
        long which = result.get(1) instanceof Number code ? code.longValue() : 2L;
        Instant reset = which == 1L ? dayReset : minuteReset;
        throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_PROJECT_RATE_LIMITED",
                "Hạn mức AI dùng chung đang bận. Vui lòng thử lại sau.", seconds(now, reset));
    }

    private boolean trySettleProjectRedis(String model, Instant day, Instant minute, long requestDelta, long tokenDelta) {
        StringRedisTemplate redis = activeRedis();
        if (redis == null) {
            return false;
        }
        try {
            Long dayHit = redis.execute(SETTLE_PROJECT_WINDOW, List.of(projectRedisKey(model, "DAY", day)),
                    Long.toString(requestDelta), Long.toString(tokenDelta));
            Long minHit = redis.execute(SETTLE_PROJECT_WINDOW, List.of(projectRedisKey(model, "MINUTE", minute)),
                    Long.toString(requestDelta), Long.toString(tokenDelta));
            redisFallbackLogged.set(false);
            return (dayHit != null && dayHit > 0) || (minHit != null && minHit > 0);
        } catch (DataAccessException ex) {
            logRedisFallback(ex);
            return false;
        }
    }

    private StringRedisTemplate activeRedis() {
        if (!redisEnabled || redisTemplateProvider == null) {
            return null;
        }
        return redisTemplateProvider.getIfAvailable();
    }

    private String projectRedisKey(String model, String kind, Instant start) {
        return redisKeyPrefix + "ai-quota:project:" + model + ":" + kind + ":" + start.toEpochMilli();
    }

    private void logRedisFallback(DataAccessException ex) {
        if (redisFallbackLogged.compareAndSet(false, true)) {
            LOGGER.warn("Redis project quota window unavailable; falling back to MySQL ai_project_windows.", ex);
        }
    }

    private void reserveProject(String model, String kind, Instant start, long requestLimit, long tokenLimit,
                                long input, Instant reset, Instant now) {
        jdbc.update("INSERT INTO ai_project_windows(model,window_kind,window_start,requests,input_tokens) VALUES (?,?,?,0,0) ON DUPLICATE KEY UPDATE requests=requests", model, kind, ts(start));
        long[] counts = jdbc.queryForObject("SELECT requests,input_tokens FROM ai_project_windows WHERE model=? AND window_kind=? AND window_start=? FOR UPDATE",
                (rs, row) -> new long[]{rs.getLong(1), rs.getLong(2)}, model, kind, ts(start));
        if (counts[0] >= requestLimit || input > tokenLimit - counts[1])
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_PROJECT_RATE_LIMITED",
                    "Hạn mức AI dùng chung đang bận. Vui lòng thử lại sau.", seconds(now, reset));
        jdbc.update("UPDATE ai_project_windows SET requests=requests+1,input_tokens=input_tokens+? WHERE model=? AND window_kind=? AND window_start=?", input, model, kind, ts(start));
    }

    public Reservation reserveWorkerEmbedding(long inputBound) {
        try (var ignored = AiUsageActor.systemOnly()) {
            return reserve("EMBEDDING", inputBound, 0);
        }
    }

    public void confirmWorkerEmbedding(Reservation reservation, long promptTokens, String measurement) {
        if (!enabled() && reservation == null) return;
        if (reservation == null || reservation.id == null || reservation.id.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_QUOTA_RESERVATION", "Worker quota reservation id is required.");
        }
        if (promptTokens < 0) {
            throw new IllegalArgumentException("Negative token count");
        }
        String status = "COUNT_TOKENS".equals(measurement) ? "COUNTED" : "CONFIRMED";
        settle(reservation.id, promptTokens, 0L, promptTokens, status, true);
    }

    public void confirm(Reservation reservation, long prompt, long completion, long total) {
        if (reservation == null) return;
        if (prompt < 0 || completion < 0 || total < prompt || total < completion)
            throw new IllegalArgumentException("Invalid provider token usage");
        settle(reservation.id, prompt, completion, total, "CONFIRMED", false);
    }

    public void confirmCountedInput(Reservation reservation, long tokens) {
        if (reservation == null) return;
        if (tokens < 0) throw new IllegalArgumentException("Negative token count");
        settle(reservation.id, tokens, 0L, tokens, "COUNTED", false);
    }

    /** Only use when the provider definitively rejected work before generation. */
    public void release(Reservation reservation) {
        if (reservation != null) settle(reservation.id, 0L, 0L, 0L, "RELEASED", false);
    }

    // Ambiguous failures remain reserved briefly. A bounded estimate replaces the hold after expiry.
    // It is explicitly separate from confirmed provider usage and can later be reconciled by operation id.
    @Scheduled(fixedDelay = 60_000)
    public void reconcileExpired() {
        if (!enabled()) return;
        List<String> ids = jdbc.queryForList("SELECT id FROM ai_token_operations WHERE status='PENDING' AND expires_at<=? ORDER BY created_at LIMIT 100", String.class, ts(clock.instant()));
        ids.forEach(id -> settle(id, null, null, null, "ESTIMATED", false));
    }

    private void settle(String id, Long prompt, Long completion, Long total, String status, boolean workerEmbeddingOnly) {
        transaction.executeWithoutResult(ignored -> {
            List<String> actors = jdbc.query("SELECT user_id FROM ai_token_operations WHERE id=?", (rs, row) -> rs.getString(1), id);
            if (actors.isEmpty()) {
                if (workerEmbeddingOnly) {
                    throw new ApiException(HttpStatus.NOT_FOUND, "QUOTA_RESERVATION_NOT_FOUND", "Quota reservation was not found.");
                }
                return;
            }
            Instant now = clock.instant();
            if (workerEmbeddingOnly && actors.getFirst() != null) {
                throw new ApiException(HttpStatus.FORBIDDEN, "WORKER_EMBEDDING_RESERVATION_REQUIRED",
                        "Internal worker endpoint can only settle unattributed EMBEDDING reservations.");
            }
            Account account = actors.getFirst() == null ? null : lockAccount(actors.getFirst(), now);
            Operation operation = jdbc.queryForObject("SELECT * FROM ai_token_operations WHERE id=? FOR UPDATE", (rs, row) ->
                    new Operation(rs.getString("user_id"), rs.getString("operation_kind"), rs.getString("model"), rs.getString("status"),
                            rs.getLong("reserved_tokens"), rs.getLong("reserved_input"), rs.getLong("total_tokens"),
                            instant(rs.getTimestamp("five_start")), instant(rs.getTimestamp("week_start")),
                            instant(rs.getTimestamp("minute_start")), instant(rs.getTimestamp("day_start"))), id);
            if (workerEmbeddingOnly && (operation.actor != null || !"EMBEDDING".equals(operation.operationKind))) {
                throw new ApiException(HttpStatus.FORBIDDEN, "WORKER_EMBEDDING_RESERVATION_REQUIRED",
                        "Internal worker endpoint can only settle unattributed EMBEDDING reservations.");
            }
            if (!operation.status.equals("PENDING") && !(operation.status.equals("ESTIMATED") && (status.equals("CONFIRMED") || status.equals("COUNTED")))) return;
            boolean pending = operation.status.equals("PENDING");
            long charge = status.equals("ESTIMATED") ? operation.reserved : total;
            long previous = pending ? 0 : operation.total;
            long hold = pending ? operation.reserved : 0;
            long uncertainDelta = status.equals("ESTIMATED") ? charge : pending ? 0 : -previous;
            if (account != null) {
                if (java.util.Objects.equals(account.fiveStart, operation.fiveStart)) jdbc.update("UPDATE ai_quota_accounts SET five_reserved=five_reserved-?,five_used=five_used+?,five_uncertain=five_uncertain+? WHERE user_id=?", hold, charge - previous, uncertainDelta, operation.actor);
                if (java.util.Objects.equals(account.weekStart, operation.weekStart)) jdbc.update("UPDATE ai_quota_accounts SET week_reserved=week_reserved-?,week_used=week_used+?,week_uncertain=week_uncertain+? WHERE user_id=?", hold, charge - previous, uncertainDelta, operation.actor);
            }
            // An estimate keeps the conservative input reservation. Confirmed usage releases unused TPM,
            // and a released reservation also refunds the project request count so 429 batches don't consume RPM/RPD.
            if (!status.equals("ESTIMATED")) {
                long delta = prompt - operation.input;
                long requestDelta = pending && status.equals("RELEASED") ? -1L : 0L;
                String projectWindowModel = projectWindowModelFor(operation.operationKind, operation.model);
                if (!trySettleProjectRedis(projectWindowModel, operation.day, operation.minute, requestDelta, delta)) {
                    jdbc.update("UPDATE ai_project_windows SET requests=GREATEST(0,requests+?),input_tokens=GREATEST(0,input_tokens+?) WHERE model=? AND ((window_kind='MINUTE' AND window_start=?) OR (window_kind='DAY' AND window_start=?))",
                            requestDelta, delta, projectWindowModel, ts(operation.minute), ts(operation.day));
                }
            }
            jdbc.update("UPDATE ai_token_operations SET status=?,prompt_tokens=?,completion_tokens=?,total_tokens=?,measurement=?,settled_at=? WHERE id=?", status, prompt, completion, charge,
                    status.equals("COUNTED") ? "COUNT_TOKENS" : status.equals("CONFIRMED") ? "USAGE_METADATA" : status, ts(now), id);
        });
    }

    private static String projectWindowModelFor(String operationKind, String model) {
        if (operationKind != null && operationKind.startsWith("WIDGET_")) {
            return PUBLIC_WIDGET_MODEL_PREFIX + model;
        }
        if (operationKind != null && operationKind.startsWith("BOTKEY_")) {
            return PUBLISHED_BOT_KEY_MODEL_PREFIX + model;
        }
        return model;
    }

    public Snapshot snapshot(String actor) {
        return snapshotForLimits(actor, properties.getFiveHourTokens(), properties.getWeeklyTokens());
    }

    public Snapshot widgetBotSnapshot(String botId) {
        return snapshotForLimits(widgetAccountKey(null, botId), properties.getWidgetFiveHourTokens(), properties.getWidgetWeeklyTokens());
    }

    public Snapshot publishedBotKeySnapshot(String keyId) {
        return snapshotForLimits(publishedBotKeyAccountKey(null, keyId), properties.getBotKeyFiveHourTokens(), properties.getBotKeyWeeklyTokens());
    }

    private Snapshot snapshotForLimits(String accountKey, long fiveLimit, long weekLimit) {
        Instant now = clock.instant();
        if (!enabled()) return new Snapshot(false, now, null, null);
        Account account = readTransaction.execute(ignored -> readAccount(accountKey, now));
        return new Snapshot(true, now,
                window(account.fiveStart, FIVE_HOURS, fiveLimit, account.fiveUsed, account.fiveReserved, account.fiveUncertain, now),
                window(account.weekStart, SEVEN_DAYS, weekLimit, account.weekUsed, account.weekReserved, account.weekUncertain, now));
    }

    private Account readAccount(String actor, Instant now) {
        if (actor == null || actor.isBlank()) {
            return new Account(null, null, 0, 0, 0, 0, 0, 0);
        }
        List<Account> rows = jdbc.query(
                "SELECT five_start, week_start, five_used, week_used, five_reserved, week_reserved, five_uncertain, week_uncertain "
                        + "FROM ai_quota_accounts WHERE user_id=?",
                (rs, row) -> new Account(
                        instant(rs.getTimestamp("five_start")),
                        instant(rs.getTimestamp("week_start")),
                        rs.getLong("five_used"),
                        rs.getLong("week_used"),
                        rs.getLong("five_reserved"),
                        rs.getLong("week_reserved"),
                        rs.getLong("five_uncertain"),
                        rs.getLong("week_uncertain")),
                actor);
        if (rows.isEmpty()) {
            return new Account(null, null, 0, 0, 0, 0, 0, 0);
        }
        Account account = rows.getFirst();
        boolean fiveExpired = account.fiveStart != null && !now.isBefore(account.fiveStart.plus(FIVE_HOURS));
        boolean weekExpired = account.weekStart != null && !now.isBefore(account.weekStart.plus(SEVEN_DAYS));
        return new Account(
                fiveExpired ? null : account.fiveStart,
                weekExpired ? null : account.weekStart,
                fiveExpired ? 0 : account.fiveUsed,
                weekExpired ? 0 : account.weekUsed,
                fiveExpired ? 0 : account.fiveReserved,
                weekExpired ? 0 : account.weekReserved,
                fiveExpired ? 0 : account.fiveUncertain,
                weekExpired ? 0 : account.weekUncertain);
    }

    private Window window(Instant start, Duration duration, long limit, long used, long reserved, long uncertain, Instant now) {
        // Merely reading quota never starts its recovery clock.
        Instant reset = start == null ? null : start.plus(duration);
        return new Window(limit, used, reserved, uncertain, Math.max(0, limit - used - reserved), reset, reset == null ? 0 : seconds(now, reset));
    }

    private Account lockAccount(String actor, Instant now) {
        jdbc.update("INSERT INTO ai_quota_accounts(user_id) VALUES (?) ON DUPLICATE KEY UPDATE user_id=user_id", actor);
        Account account = jdbc.queryForObject("SELECT * FROM ai_quota_accounts WHERE user_id=? FOR UPDATE", (rs, row) ->
                new Account(instant(rs.getTimestamp("five_start")), instant(rs.getTimestamp("week_start")), rs.getLong("five_used"), rs.getLong("week_used"), rs.getLong("five_reserved"), rs.getLong("week_reserved"), rs.getLong("five_uncertain"), rs.getLong("week_uncertain")), actor);
        boolean fiveExpired = account.fiveStart != null && !now.isBefore(account.fiveStart.plus(FIVE_HOURS));
        boolean weekExpired = account.weekStart != null && !now.isBefore(account.weekStart.plus(SEVEN_DAYS));
        if (fiveExpired) jdbc.update("UPDATE ai_quota_accounts SET five_start=NULL,five_used=0,five_reserved=0,five_uncertain=0 WHERE user_id=?", actor);
        if (weekExpired) jdbc.update("UPDATE ai_quota_accounts SET week_start=NULL,week_used=0,week_reserved=0,week_uncertain=0 WHERE user_id=?", actor);
        return new Account(fiveExpired ? null : account.fiveStart, weekExpired ? null : account.weekStart,
                fiveExpired ? 0 : account.fiveUsed, weekExpired ? 0 : account.weekUsed,
                fiveExpired ? 0 : account.fiveReserved, weekExpired ? 0 : account.weekReserved,
                fiveExpired ? 0 : account.fiveUncertain, weekExpired ? 0 : account.weekUncertain);
    }

    private static Timestamp ts(Instant value) { return value == null ? null : Timestamp.from(value); }
    private static Instant instant(Timestamp value) { return value == null ? null : value.toInstant(); }
    private static long seconds(Instant now, Instant reset) { return Math.max(1, (Duration.between(now, reset).toMillis() + 999) / 1000); }
    private record Account(Instant fiveStart, Instant weekStart, long fiveUsed, long weekUsed, long fiveReserved, long weekReserved, long fiveUncertain, long weekUncertain) { }
    private record Operation(String actor, String operationKind, String model, String status, long reserved, long input, long total, Instant fiveStart, Instant weekStart, Instant minute, Instant day) { }
    public record Reservation(String id, long reserved, String model) { }
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    public record Window(long limit, long used, long reserved, long uncertain, long remaining, Instant resetsAt, long resetAfterSeconds) { }
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    public record Snapshot(boolean enabled, Instant serverTime, Window fiveHour, Window weekly) { }
}
