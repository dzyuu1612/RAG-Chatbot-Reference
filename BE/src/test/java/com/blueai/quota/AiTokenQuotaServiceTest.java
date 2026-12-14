package com.blueai.quota;

import com.blueai.auth.exception.ApiException;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiTokenQuotaServiceTest {
    JdbcTemplate jdbc;
    AiTokenQuotaService quota;
    AiQuotaProperties properties;
    AtomicReference<Instant> now;

    @BeforeEach void setup() {
        var source = source();
        new ResourceDatabasePopulator(
                new ClassPathResource("db/migration/V15__ai_token_quota.sql"),
                new ClassPathResource("db/migration/V21__p0_quota_index_and_hardening.sql")
        ).execute(source);
        jdbc = new JdbcTemplate(source);
        properties = new AiQuotaProperties();
        properties.setEnabled(true);
        properties.setFiveHourTokens(1000);
        properties.setWeeklyTokens(3000);
        properties.setChatRpm(1000);
        properties.setChatRpd(10000);
        now = new AtomicReference<>(Instant.parse("2026-11-17T03:00:00Z"));
        Clock clock = new Clock() {
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return this; }
            public Instant instant() { return now.get(); }
        };
        quota = new AiTokenQuotaService(jdbc, properties, new DataSourceTransactionManager(source), clock);
    }

    DriverManagerDataSource source() {
        return new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
    }

    AiTokenQuotaService.Reservation reserve(String actor, long input, int output) {
        try (var ignored = AiUsageActor.forOwner(actor)) { return quota.reserve("COMPLETION", input, output); }
    }

    @Test void snapshotDoesNotStartWindowsAndActualUsageIsSettledOnlyOnce() {
        assertThat(quota.snapshot("one").fiveHour().resetsAt()).isNull();
        var request = reserve("one", 200, 100);
        assertThat(quota.snapshot("one").fiveHour().reserved()).isEqualTo(300);
        quota.confirm(request, 50, 20, 90); // Includes thinking tokens in provider total.
        quota.confirm(request, 50, 20, 90);
        var view = quota.snapshot("one");
        assertThat(view.fiveHour().used()).isEqualTo(90);
        assertThat(view.weekly().used()).isEqualTo(90);
        assertThat(view.fiveHour().reserved()).isZero();
        assertThat(view.fiveHour().remaining()).isEqualTo(910);
        assertThat(quota.snapshot("two").fiveHour().used()).isZero();
    }

    @Test void bothBudgetsMustAdmitAndReleaseRefundsUnusedCapacity() {
        var one = reserve("one", 800, 100);
        assertThatThrownBy(() -> reserve("one", 101, 0)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.getCode()).isEqualTo("AI_TOKEN_QUOTA_EXHAUSTED"));
        quota.release(one);
        assertThat(quota.snapshot("one").fiveHour().remaining()).isEqualTo(1000);
        properties.setWeeklyTokens(50);
        assertThatThrownBy(() -> reserve("one", 51, 0)).isInstanceOf(ApiException.class);
    }

    @Test void fiveHourAndSevenDayWindowsResetIndependentlyAndLateSettlementStaysInOriginalWindow() {
        var pending = reserve("one", 200, 0);
        quota.confirm(reserve("one", 100, 0), 100, 0, 100);
        now.set(now.get().plus(Duration.ofHours(5)));
        quota.reconcileExpired();
        // The expired pending request becomes an estimate in its original weekly window.
        var view = quota.snapshot("one");
        assertThat(view.fiveHour().used()).isZero();
        assertThat(view.fiveHour().resetsAt()).isNull();
        assertThat(view.weekly().used()).isEqualTo(300);
        quota.confirm(pending, 30, 0, 30);
        assertThat(quota.snapshot("one").fiveHour().used()).isZero();
        assertThat(quota.snapshot("one").weekly().used()).isEqualTo(130);
        assertThat(quota.snapshot("one").weekly().uncertain()).isZero();
        now.set(now.get().plus(Duration.ofDays(7)));
        assertThat(quota.snapshot("one").weekly().used()).isZero();
    }

    @Test void ambiguousFailureHasBoundedHoldAndExplicitEstimate() {
        reserve("one", 300, 100);
        now.set(now.get().plusSeconds(301));
        // snapshot() is strictly read-only and does not trigger background expiry settlement on GET
        var beforeReconcile = quota.snapshot("one");
        assertThat(beforeReconcile.fiveHour().reserved()).isEqualTo(400);
        assertThat(beforeReconcile.fiveHour().used()).isZero();
        quota.reconcileExpired();
        var view = quota.snapshot("one");
        assertThat(view.fiveHour().reserved()).isZero();
        assertThat(view.fiveHour().used()).isEqualTo(400);
        assertThat(view.fiveHour().uncertain()).isEqualTo(400);
        quota.reconcileExpired();
        assertThat(quota.snapshot("one").fiveHour().used()).isEqualTo(400);
    }

    @Test void snapshotIsStrictlyReadOnlyAndWorkerConfirmRejectsNonEmbeddingUserOperations() {
        var untouched = quota.snapshot("never-seen-user");
        assertThat(untouched.enabled()).isTrue();
        assertThat(untouched.fiveHour().used()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_quota_accounts", Integer.class))
                .as("read-only snapshot must never insert rows into ai_quota_accounts")
                .isZero();

        var userCompletion = reserve("one", 120, 40);
        assertThatThrownBy(() -> quota.confirmWorkerEmbedding(userCompletion, 10, "COUNT_TOKENS"))
                .isInstanceOfSatisfying(ApiException.class,
                        err -> assertThat(err.getCode()).isEqualTo("WORKER_EMBEDDING_RESERVATION_REQUIRED"));
        assertThat(quota.snapshot("one").fiveHour().reserved()).isEqualTo(160);

        var workerEmbedding = quota.reserveWorkerEmbedding(80);
        quota.confirmWorkerEmbedding(workerEmbedding, 25, "COUNT_TOKENS");
        assertThat(jdbc.queryForObject("SELECT status FROM ai_token_operations WHERE id=?", String.class, workerEmbedding.id()))
                .isEqualTo("COUNTED");
    }

    @Test void concurrentTabsCannotOverbookAnAccount() throws Exception {
        try (var executor = Executors.newFixedThreadPool(8)) {
            List<Callable<Boolean>> calls = new ArrayList<>();
            for (int i = 0; i < 20; i++) calls.add(() -> {
                try { reserve("one", 100, 0); return true; }
                catch (ApiException exhausted) { return false; }
            });
            var results = executor.invokeAll(calls);
            int admitted = 0;
            for (var result : results) if (result.get()) admitted++;
            assertThat(admitted).isEqualTo(10);
            assertThat(quota.snapshot("one").fiveHour().reserved()).isEqualTo(1000);
        }
    }

    @Test void globalProjectLimitIsSharedAcrossUsersAndRejectsWithoutStartingTheirWindow() {
        properties.setChatRpm(1);
        quota.confirm(reserve("one", 20, 0), 20, 0, 20);
        assertThatThrownBy(() -> reserve("two", 20, 0)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.getCode()).isEqualTo("AI_PROJECT_RATE_LIMITED"));
        assertThat(quota.snapshot("two").fiveHour().resetsAt()).isNull();
        now.set(now.get().plusSeconds(60));
        assertThat(reserve("two", 20, 0)).isNotNull();
    }

    @Test void systemIndexingDoesNotConsumeUserAllocationAndModelsHaveSeparateCounters() {
        properties.setChatRpm(1);
        reserve("one", 20, 0);
        var system = quota.reserve("EMBEDDING", 20, 0);
        quota.confirm(system, 10, 0, 10);
        assertThat(quota.snapshot("one").fiveHour().reserved()).isEqualTo(20);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_token_operations WHERE user_id IS NULL", Integer.class)).isEqualTo(1);
    }

    @Test void countedEmbeddingInputIsRecordedWithItsMeasurementSource() {
        var request = reserve("one", 100, 0);
        quota.confirmCountedInput(request, 6);
        quota.confirmCountedInput(request, 6);
        assertThat(quota.snapshot("one").fiveHour().used()).isEqualTo(6);
        assertThat(jdbc.queryForObject("SELECT measurement FROM ai_token_operations WHERE id=?", String.class, request.id())).isEqualTo("COUNT_TOKENS");
    }

    @Test void projectDailyLimitResetsAtPacificMidnightWithoutRefillingTheUserBudget() {
        properties.setChatRpd(1);
        now.set(Instant.parse("2026-11-17T07:59:59Z"));
        quota.confirm(reserve("one", 10, 0), 10, 0, 10);
        assertThatThrownBy(() -> reserve("two", 10, 0)).isInstanceOf(ApiException.class);
        now.set(Instant.parse("2026-11-17T08:00:00Z"));
        quota.confirm(reserve("one", 10, 0), 10, 0, 10);
        assertThat(quota.snapshot("one").fiveHour().used()).isEqualTo(20);
    }

    @Test void releaseRefundsProjectWindowRequestsAndInputTokensIdempotently() {
        properties.setEmbeddingRpm(1);
        properties.setEmbeddingRpd(1);
        properties.setEmbeddingTpm(100);
        var reserved = quota.reserve("EMBEDDING", 100, 0);
        assertThatThrownBy(() -> quota.reserve("EMBEDDING", 1, 0))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.getCode()).isEqualTo("AI_PROJECT_RATE_LIMITED"));

        quota.release(reserved);
        quota.release(reserved);

        var windows = jdbc.queryForList(
                "SELECT window_kind, requests, input_tokens FROM ai_project_windows WHERE model=?",
                properties.getEmbeddingModel());
        assertThat(windows).hasSize(2);
        assertThat(windows).allSatisfy(row -> {
            assertThat(((Number) row.get("requests")).longValue()).isZero();
            assertThat(((Number) row.get("input_tokens")).longValue()).isZero();
        });
        assertThat(quota.reserve("EMBEDDING", 100, 0)).isNotNull();
    }

    @Test void publicWidgetAndPublishedBotKeyPlanesIsolateAccountsAndProjectWindows() {
        properties.setChatRpm(2);
        properties.setWidgetChatRpm(2);
        properties.setBotKeyChatRpm(2);
        properties.setFiveHourTokens(500);
        properties.setWidgetFiveHourTokens(500);
        properties.setBotKeyFiveHourTokens(500);

        AiTokenQuotaService.Reservation w1;
        AiTokenQuotaService.Reservation w2;
        try (var ignored = AiUsageActor.forPublicWidget("admin-1", "bot-A", "COMPLETION")) {
            assertThat(AiUsageActor.current()).isEqualTo("admin-1");
            assertThat(AiUsageActor.isPublicWidget()).isTrue();
            assertThat(AiUsageActor.isolatedPlaneKey()).isEqualTo("widget:bot-A");
            w1 = quota.reserve("COMPLETION", 150, 50);
            w2 = quota.reserve("COMPLETION", 150, 50);
            assertThatThrownBy(() -> quota.reserve("COMPLETION", 50, 50))
                    .isInstanceOfSatisfying(ApiException.class,
                            err -> assertThat(err.getCode()).isEqualTo("AI_PROJECT_RATE_LIMITED"));
        }
        quota.confirm(w1, 100, 30, 130);
        quota.confirm(w2, 120, 40, 160);

        // Published bot key has its own isolated plane & budget
        AiTokenQuotaService.Reservation k1;
        try (var ignored = AiUsageActor.forPublishedBotKey("admin-1", "key-1", "COMPLETION")) {
            assertThat(AiUsageActor.current()).isEqualTo("admin-1");
            assertThat(AiUsageActor.isPublishedBotKey()).isTrue();
            assertThat(AiUsageActor.isolatedPlaneKey()).isEqualTo("botkey:key-1");
            k1 = quota.reserve("COMPLETION", 150, 50);
        }
        quota.confirm(k1, 80, 20, 100);

        // Owner internal usage proceeds unaffected
        try (var ignored = AiUsageActor.forOwner("admin-1", "COMPLETION")) {
            var internal = quota.reserve("COMPLETION", 100, 50);
            quota.confirm(internal, 60, 20, 80);
        }

        assertThat(quota.snapshot("admin-1").fiveHour().used()).isEqualTo(80);
        assertThat(quota.widgetBotSnapshot("bot-A").fiveHour().used()).isEqualTo(290);
        assertThat(quota.publishedBotKeySnapshot("key-1").fiveHour().used()).isEqualTo(100);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM ai_project_windows WHERE model=?",
                Integer.class,
                AiTokenQuotaService.PUBLIC_WIDGET_MODEL_PREFIX + properties.getChatModel()
        )).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM ai_project_windows WHERE model=?",
                Integer.class,
                AiTokenQuotaService.PUBLISHED_BOT_KEY_MODEL_PREFIX + properties.getChatModel()
        )).isEqualTo(2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void usesRedisFastPathForProjectWindowsAndFallsBackToMysqlWhenUnavailable() {
        var source = source();
        new ResourceDatabasePopulator(
                new ClassPathResource("db/migration/V15__ai_token_quota.sql"),
                new ClassPathResource("db/migration/V21__p0_quota_index_and_hardening.sql")
        ).execute(source);
        JdbcTemplate localJdbc = new JdbcTemplate(source);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(redis);

        AiTokenQuotaService redisQuota = new AiTokenQuotaService(
                localJdbc, properties, new DataSourceTransactionManager(source),
                Clock.fixed(now.get(), ZoneOffset.UTC), provider, true, "blueai:test:");

        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(1L, 0L));
        when(redis.execute(any(RedisScript.class), anyList(), any(), any())).thenReturn(1L);

        AiTokenQuotaService.Reservation res;
        try (var ignored = AiUsageActor.forOwner("redis-user")) {
            res = redisQuota.reserve("COMPLETION", 100, 50);
        }
        assertThat(localJdbc.queryForObject("SELECT COUNT(*) FROM ai_project_windows", Integer.class))
                .as("Redis fast-path avoids writing ai_project_windows rows")
                .isZero();
        redisQuota.confirm(res, 60, 20, 80);
        verify(redis, times(2)).execute(any(RedisScript.class), anyList(), any(), any());

        // Redis rejection triggers 429 without touching MySQL ai_project_windows
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(0L, 2L));
        try (var ignored = AiUsageActor.forOwner("redis-user")) {
            assertThatThrownBy(() -> redisQuota.reserve("COMPLETION", 100, 50))
                    .isInstanceOfSatisfying(ApiException.class,
                            err -> assertThat(err.getCode()).isEqualTo("AI_PROJECT_RATE_LIMITED"));
        }

        // Redis outage falls back cleanly to MySQL ai_project_windows
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new DataAccessResourceFailureException("Redis down"));
        try (var ignored = AiUsageActor.forOwner("redis-user")) {
            assertThat(redisQuota.reserve("COMPLETION", 100, 50)).isNotNull();
        }
        assertThat(localJdbc.queryForObject("SELECT COUNT(*) FROM ai_project_windows", Integer.class)).isEqualTo(2);
    }

    @Test void usageDataAccessDefaultsPoolSizeTo12() throws Exception {
        var hikari = new HikariDataSource();
        hikari.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        hikari.setUsername("sa");
        hikari.setPassword("");
        try (hikari) {
            var access = new AiUsageDataAccess(hikari);
            try {
                var field = AiUsageDataAccess.class.getDeclaredField("source");
                field.setAccessible(true);
                HikariDataSource usageSource = (HikariDataSource) field.get(access);
                assertThat(usageSource.getMaximumPoolSize()).isEqualTo(12);
            } finally {
                access.destroy();
            }
        }
    }
}
