package com.blueai.studio.service;

import com.blueai.studio.config.WidgetProtectionProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Serializes requests for one widget session. This prevents concurrent calls
 * from evaluating the same conversation state twice before its idempotency row
 * is committed. Locks carry a random owner token, so a completed request cannot
 * delete or renew a later owner's lock, and Redis locks renew on a bounded
 * daemon watchdog up to {@code requestLockMaxHold}.
 */
@Service
public class WidgetSessionRequestCoordinator {

    private static final Logger LOGGER = LoggerFactory.getLogger(WidgetSessionRequestCoordinator.class);
    private static final long DEFAULT_MIN_RENEW_INTERVAL_MS = 5_000L;
    private static final long FALLBACK_LOCK_TTL_MS = 90_000L;
    private static final DefaultRedisScript<Long> RELEASE_IF_OWNER = new DefaultRedisScript<>(
            """
                    if redis.call('GET', KEYS[1]) == ARGV[1] then
                        return redis.call('DEL', KEYS[1])
                    end
                    return 0
                    """,
            Long.class
    );
    private static final DefaultRedisScript<Long> RENEW_IF_OWNER = new DefaultRedisScript<>(
            """
                    if redis.call('GET', KEYS[1]) == ARGV[1] then
                        return redis.call('PEXPIRE', KEYS[1], ARGV[2])
                    end
                    return 0
                    """,
            Long.class
    );

    private final Map<String, String> localLocks = new ConcurrentHashMap<>();
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final WidgetProtectionProperties properties;
    private final WidgetProtectionMetrics protectionMetrics;
    private final long minRenewIntervalMs;
    private final AtomicBoolean redisFailureLogged = new AtomicBoolean();
    private final ScheduledExecutorService watchdogScheduler = Executors.newScheduledThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "widget-lock-watchdog");
        thread.setDaemon(true);
        return thread;
    });

    @Autowired
    public WidgetSessionRequestCoordinator(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            WidgetProtectionProperties properties,
            WidgetProtectionMetrics protectionMetrics
    ) {
        this(redisTemplateProvider, properties, protectionMetrics, DEFAULT_MIN_RENEW_INTERVAL_MS);
    }

    WidgetSessionRequestCoordinator(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            WidgetProtectionProperties properties,
            WidgetProtectionMetrics protectionMetrics,
            long minRenewIntervalMs
    ) {
        this.redisTemplateProvider = redisTemplateProvider;
        this.properties = properties;
        this.protectionMetrics = protectionMetrics;
        this.minRenewIntervalMs = Math.max(1L, minRenewIntervalMs);
    }

    @PreDestroy
    public void shutdownWatchdog() {
        watchdogScheduler.shutdownNow();
    }

    public LockHandle tryAcquire(String sessionId) {
        return tryAcquireKey("lock:session:" + sessionId);
    }

    public LockHandle tryAcquireKey(String lockSuffix) {
        String ownerToken = UUID.randomUUID().toString();
        if (properties.isRedisEnabled() && redisTemplateProvider != null) {
            StringRedisTemplate redis = redisTemplateProvider.getIfAvailable();
            if (redis != null) {
                try {
                    long ttlMs = resolveLockTtlMs();
                    String fullKey = redisKey(lockSuffix);
                    Boolean acquired = redis.opsForValue().setIfAbsent(
                            fullKey, ownerToken, Duration.ofMillis(ttlMs)
                    );
                    redisFailureLogged.set(false);
                    boolean isAcquired = Boolean.TRUE.equals(acquired);
                    LockHandle handle = new LockHandle(this, lockSuffix, ownerToken, isAcquired, true);
                    if (isAcquired) {
                        startWatchdog(handle, fullKey, ttlMs);
                    }
                    return handle;
                } catch (DataAccessException exception) {
                    logRedisFallback(exception);
                }
            }
        }
        boolean acquired = localLocks.putIfAbsent(lockSuffix, ownerToken) == null;
        return new LockHandle(this, lockSuffix, ownerToken, acquired, false);
    }

    private void startWatchdog(LockHandle handle, String fullKey, long ttlMs) {
        long maxHoldNanos = resolveMaxHoldNanos();
        if (maxHoldNanos <= 0L) {
            return;
        }
        long renewIntervalMs = Math.max(minRenewIntervalMs, Math.max(1L, ttlMs / 3L));
        long acquiredAtNanos = System.nanoTime();
        try {
            ScheduledFuture<?> future = watchdogScheduler.scheduleAtFixedRate(() -> {
                if (handle.closed().get() || Thread.currentThread().isInterrupted()) {
                    cancelRenewal(handle);
                    return;
                }
                if (System.nanoTime() - acquiredAtNanos >= maxHoldNanos) {
                    cancelRenewal(handle);
                    return;
                }
                if (!properties.isRedisEnabled() || redisTemplateProvider == null) {
                    return;
                }
                StringRedisTemplate redis = redisTemplateProvider.getIfAvailable();
                if (redis == null) {
                    return;
                }
                try {
                    Long renewed = redis.execute(
                            RENEW_IF_OWNER,
                            List.of(fullKey),
                            handle.ownerToken(),
                            Long.toString(ttlMs)
                    );
                    redisFailureLogged.set(false);
                    if (Long.valueOf(0L).equals(renewed)) {
                        cancelRenewal(handle);
                    }
                } catch (DataAccessException exception) {
                    logRedisFallback(exception);
                } catch (RuntimeException exception) {
                    LOGGER.warn("Unexpected error while renewing widget Redis lock.", exception);
                }
            }, renewIntervalMs, renewIntervalMs, TimeUnit.MILLISECONDS);
            handle.renewalTask().set(future);
            if (handle.closed().get()) {
                future.cancel(false);
            }
        } catch (RejectedExecutionException ignored) {
            // Coordinator is shutting down; lock will expire naturally at TTL.
        }
    }

    private void cancelRenewal(LockHandle handle) {
        ScheduledFuture<?> future = handle.renewalTask().getAndSet(null);
        if (future != null) {
            future.cancel(false);
        }
    }

    private void release(LockHandle handle) {
        if (!handle.acquired() || !handle.closed().compareAndSet(false, true)) return;
        cancelRenewal(handle);
        if (handle.redisBacked() && properties.isRedisEnabled() && redisTemplateProvider != null) {
            StringRedisTemplate redis = redisTemplateProvider.getIfAvailable();
            if (redis != null) {
                try {
                    redis.execute(RELEASE_IF_OWNER, List.of(redisKey(handle.sessionId())), handle.ownerToken());
                    redisFailureLogged.set(false);
                    return;
                } catch (DataAccessException exception) {
                    logRedisFallback(exception);
                }
            }
        }
        localLocks.remove(handle.sessionId(), handle.ownerToken());
    }

    private long resolveLockTtlMs() {
        Duration lockTtl = properties.getRequestLockTtl();
        return (lockTtl == null || lockTtl.isNegative() || lockTtl.isZero())
                ? FALLBACK_LOCK_TTL_MS
                : lockTtl.toMillis();
    }

    private long resolveMaxHoldNanos() {
        Duration maxHold = properties.getRequestLockMaxHold();
        if (maxHold == null) {
            return Long.MAX_VALUE;
        }
        return Math.max(0L, maxHold.toNanos());
    }

    private String redisKey(String lockSuffix) {
        return properties.getRedisKeyPrefix() + lockSuffix;
    }

    private void logRedisFallback(DataAccessException exception) {
        if (redisFailureLogged.compareAndSet(false, true)) {
            protectionMetrics.record(WidgetProtectionMetrics.Event.REDIS_FALLBACK, WidgetProtectionMetrics.Scope.REQUEST_LOCK);
            LOGGER.warn("Widget Redis request lock is unavailable; using per-instance fallback until it recovers.", exception);
        }
    }

    public record LockHandle(
            WidgetSessionRequestCoordinator coordinator,
            String sessionId,
            String ownerToken,
            boolean acquired,
            boolean redisBacked,
            AtomicReference<ScheduledFuture<?>> renewalTask,
            AtomicBoolean closed
    ) implements AutoCloseable {
        public LockHandle(
                WidgetSessionRequestCoordinator coordinator,
                String sessionId,
                String ownerToken,
                boolean acquired,
                boolean redisBacked
        ) {
            this(coordinator, sessionId, ownerToken, acquired, redisBacked,
                    new AtomicReference<>(), new AtomicBoolean());
        }

        @Override
        public void close() {
            coordinator.release(this);
        }
    }
}
