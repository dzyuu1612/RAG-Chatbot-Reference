package com.blueai.studio.service;

import com.blueai.studio.config.WidgetProtectionProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WidgetSessionRequestCoordinatorWatchdogTest {

    private final List<WidgetSessionRequestCoordinator> coordinators = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (WidgetSessionRequestCoordinator coordinator : coordinators) {
            coordinator.shutdownWatchdog();
        }
        coordinators.clear();
    }

    @Test
    @SuppressWarnings("unchecked")
    void luaRenewalFiresWhileHeldAndStopsAfterClose() throws Exception {
        WidgetProtectionProperties properties = new WidgetProtectionProperties();
        properties.setRedisEnabled(true);
        properties.setRequestLockTtl(Duration.ofMillis(90));
        properties.setRequestLockMaxHold(Duration.ofSeconds(10));

        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(provider.getIfAvailable()).thenReturn(redis);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);

        AtomicInteger renewCount = new AtomicInteger();
        AtomicInteger releaseCount = new AtomicInteger();
        List<String> renewScripts = Collections.synchronizedList(new ArrayList<>());
        List<String> renewTtls = Collections.synchronizedList(new ArrayList<>());

        when(redis.execute(
                any(RedisScript.class),
                anyList(),
                ArgumentMatchers.<Object>any(),
                ArgumentMatchers.<Object>any()
        )).thenAnswer(inv -> {
            RedisScript<?> script = inv.getArgument(0);
            renewScripts.add(script.getScriptAsString());
            renewTtls.add(inv.getArgument(3, Object.class).toString());
            renewCount.incrementAndGet();
            return 1L;
        });

        when(redis.execute(
                any(RedisScript.class),
                anyList(),
                ArgumentMatchers.<Object>any()
        )).thenAnswer(inv -> {
            RedisScript<?> script = inv.getArgument(0);
            assertThat(script.getScriptAsString()).contains("DEL");
            releaseCount.incrementAndGet();
            return 1L;
        });

        WidgetSessionRequestCoordinator coordinator = track(
                new WidgetSessionRequestCoordinator(provider, properties,
                        new WidgetProtectionMetrics(new SimpleMeterRegistry()), 20L)
        );

        WidgetSessionRequestCoordinator.LockHandle handle = coordinator.tryAcquire("session-renew");
        assertThat(handle.acquired()).isTrue();
        assertThat(handle.redisBacked()).isTrue();

        Thread.sleep(130);
        assertThat(renewCount.get()).isGreaterThanOrEqualTo(2);
        assertThat(renewScripts).allMatch(script -> script.contains("PEXPIRE") && script.contains("GET"));
        assertThat(renewTtls).containsOnly("90");

        handle.close();
        int countAtClose = renewCount.get();
        assertThat(releaseCount.get()).isEqualTo(1);

        Thread.sleep(110);
        assertThat(renewCount.get()).isEqualTo(countAtClose);
    }

    @Test
    @SuppressWarnings("unchecked")
    void luaRenewalStopsAfterRequestLockMaxHold() throws Exception {
        WidgetProtectionProperties properties = new WidgetProtectionProperties();
        properties.setRedisEnabled(true);
        properties.setRequestLockTtl(Duration.ofMillis(60));
        properties.setRequestLockMaxHold(Duration.ofMillis(95));

        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(provider.getIfAvailable()).thenReturn(redis);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);

        AtomicInteger renewCount = new AtomicInteger();
        when(redis.execute(
                any(RedisScript.class),
                anyList(),
                ArgumentMatchers.<Object>any(),
                ArgumentMatchers.<Object>any()
        )).thenAnswer(inv -> {
            renewCount.incrementAndGet();
            return 1L;
        });
        when(redis.execute(
                any(RedisScript.class),
                anyList(),
                ArgumentMatchers.<Object>any()
        )).thenReturn(1L);

        WidgetSessionRequestCoordinator coordinator = track(
                new WidgetSessionRequestCoordinator(provider, properties,
                        new WidgetProtectionMetrics(new SimpleMeterRegistry()), 20L)
        );

        try (WidgetSessionRequestCoordinator.LockHandle handle = coordinator.tryAcquire("session-maxhold")) {
            assertThat(handle.acquired()).isTrue();
            Thread.sleep(160);
            int countAfterMaxHold = renewCount.get();
            assertThat(countAfterMaxHold).isBetween(1, 5);
            Thread.sleep(120);
            assertThat(renewCount.get()).isEqualTo(countAfterMaxHold);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void stopsRenewingWhenRedisReportsOwnershipLost() throws Exception {
        WidgetProtectionProperties properties = new WidgetProtectionProperties();
        properties.setRedisEnabled(true);
        properties.setRequestLockTtl(Duration.ofMillis(60));
        properties.setRequestLockMaxHold(Duration.ofSeconds(10));

        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(provider.getIfAvailable()).thenReturn(redis);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);

        AtomicInteger renewCount = new AtomicInteger();
        when(redis.execute(
                any(RedisScript.class),
                anyList(),
                ArgumentMatchers.<Object>any(),
                ArgumentMatchers.<Object>any()
        )).thenAnswer(inv -> {
            renewCount.incrementAndGet();
            return 0L;
        });
        when(redis.execute(
                any(RedisScript.class),
                anyList(),
                ArgumentMatchers.<Object>any()
        )).thenReturn(0L);

        WidgetSessionRequestCoordinator coordinator = track(
                new WidgetSessionRequestCoordinator(provider, properties,
                        new WidgetProtectionMetrics(new SimpleMeterRegistry()), 20L)
        );

        try (WidgetSessionRequestCoordinator.LockHandle handle = coordinator.tryAcquire("session-lost")) {
            assertThat(handle.acquired()).isTrue();
            Thread.sleep(120);
            assertThat(renewCount.get()).isEqualTo(1);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void tryAcquireKeyUsesCustomPrefixInRedisAndLocalFallback() {
        WidgetProtectionProperties properties = new WidgetProtectionProperties();
        properties.setRedisKeyPrefix("custom:prefix:");
        properties.setRedisEnabled(true);
        properties.setRequestLockMaxHold(Duration.ZERO);

        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(provider.getIfAvailable()).thenReturn(redis);
        when(redis.opsForValue()).thenReturn(valueOps);

        List<String> setKeys = new ArrayList<>();
        List<List<String>> releaseKeys = new ArrayList<>();
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenAnswer(inv -> {
            setKeys.add(inv.getArgument(0));
            return true;
        });
        when(redis.execute(
                any(RedisScript.class),
                anyList(),
                ArgumentMatchers.<Object>any()
        )).thenAnswer(inv -> {
            releaseKeys.add(inv.getArgument(1));
            return 1L;
        });

        WidgetSessionRequestCoordinator redisCoordinator = track(
                new WidgetSessionRequestCoordinator(provider, properties,
                        new WidgetProtectionMetrics(new SimpleMeterRegistry()), 20L)
        );

        try (var custom = redisCoordinator.tryAcquireKey("lock:integration:user-7");
             var session = redisCoordinator.tryAcquire("s-99")) {
            assertThat(custom.acquired()).isTrue();
            assertThat(session.acquired()).isTrue();
        }

        assertThat(setKeys).containsExactly(
                "custom:prefix:lock:integration:user-7",
                "custom:prefix:lock:session:s-99"
        );
        assertThat(releaseKeys).containsExactlyInAnyOrder(
                List.of("custom:prefix:lock:integration:user-7"),
                List.of("custom:prefix:lock:session:s-99")
        );

        WidgetProtectionProperties localProps = new WidgetProtectionProperties();
        localProps.setRedisEnabled(false);
        WidgetSessionRequestCoordinator localCoordinator = track(
                new WidgetSessionRequestCoordinator(null, localProps,
                        new WidgetProtectionMetrics(new SimpleMeterRegistry()))
        );
        AtomicBoolean secondAcquired = new AtomicBoolean(true);
        try (var customLocal = localCoordinator.tryAcquireKey("lock:integration:user-7");
             var sessionLocal = localCoordinator.tryAcquire("user-7")) {
            assertThat(customLocal.acquired()).isTrue();
            assertThat(sessionLocal.acquired()).isTrue();
            try (var duplicateCustom = localCoordinator.tryAcquireKey("lock:integration:user-7")) {
                secondAcquired.set(duplicateCustom.acquired());
            }
        }
        assertThat(secondAcquired.get()).isFalse();
        try (var reacquired = localCoordinator.tryAcquireKey("lock:integration:user-7")) {
            assertThat(reacquired.acquired()).isTrue();
        }
    }

    @Test
    void widgetProtectionPropertiesExposeWave1Defaults() {
        WidgetProtectionProperties defaults = new WidgetProtectionProperties();
        assertThat(defaults.getRequestLockTtl()).isEqualTo(Duration.ofSeconds(90));
        assertThat(defaults.getRequestLockMaxHold()).isEqualTo(Duration.ofSeconds(180));
        assertThat(defaults.getMaxMessagesPerWindowPerIntegrationUser()).isEqualTo(20);
        assertThat(defaults.getMaxSessionCreationsPerWindowPerIntegrationUser()).isEqualTo(10);
        assertThat(defaults.getMaxFeedbackPerWindowPerClient()).isEqualTo(20);
        assertThat(defaults.getMaxFeedbackPerWindowPerSession()).isEqualTo(12);
        assertThat(defaults.getMaxAuthFailuresPerWindowPerClient()).isEqualTo(30);
    }

    private WidgetSessionRequestCoordinator track(WidgetSessionRequestCoordinator coordinator) {
        coordinators.add(coordinator);
        return coordinator;
    }
}
