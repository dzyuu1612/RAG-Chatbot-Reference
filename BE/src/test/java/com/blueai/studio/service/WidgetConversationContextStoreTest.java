package com.blueai.studio.service;

import com.blueai.studio.config.WidgetProtectionProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WidgetConversationContextStoreTest {

    @Test
    void replaysOnlyTheSameRecentMessageAndCountsRepeatedAttempts() {
        WidgetProtectionProperties properties = new WidgetProtectionProperties();
        properties.setDuplicateReplayLimit(2);
        WidgetConversationContextStore store = new WidgetConversationContextStore(
                null,
                properties,
                new ObjectMapper(),
                new WidgetProtectionMetrics(new SimpleMeterRegistry())
        );

        store.recordResponse("session-1", "digest-a", "{\"requestId\":\"first\"}", "Cửa hàng mở cửa mấy giờ?");

        WidgetConversationContextStore.DuplicateResult first = store.recordDuplicateAttempt("session-1", "digest-a");
        WidgetConversationContextStore.DuplicateResult second = store.recordDuplicateAttempt("session-1", "digest-a");
        WidgetConversationContextStore.DuplicateResult changed = store.recordDuplicateAttempt("session-1", "digest-b");

        assertThat(first.isDuplicate()).isTrue();
        assertThat(first.repeatCount()).isEqualTo(1);
        assertThat(second.repeatCount()).isEqualTo(2);
        assertThat(changed.isDuplicate()).isFalse();
    }

    @Test
    void detectsAlternatingAbAbSpamAndEvictsAfterSixDistinctEntries() {
        WidgetProtectionProperties properties = new WidgetProtectionProperties();
        properties.setDuplicateReplayLimit(2);
        WidgetConversationContextStore store = new WidgetConversationContextStore(
                null,
                properties,
                new ObjectMapper(),
                new WidgetProtectionMetrics(new SimpleMeterRegistry())
        );

        store.recordResponse("session-ab", "digest-a", "{\"requestId\":\"a\"}", "Message A");
        store.recordResponse("session-ab", "digest-b", "{\"requestId\":\"b\"}", "Message B");

        assertThat(store.recordDuplicateAttempt("session-ab", "digest-a").repeatCount()).isEqualTo(1);
        assertThat(store.recordDuplicateAttempt("session-ab", "digest-b").repeatCount()).isEqualTo(1);
        assertThat(store.recordDuplicateAttempt("session-ab", "digest-a").repeatCount()).isEqualTo(2);
        assertThat(store.recordDuplicateAttempt("session-ab", "digest-b").repeatCount()).isEqualTo(2);
        assertThat(store.recordDuplicateAttempt("session-ab", "digest-a").repeatCount()).isEqualTo(3);

        // Push 6 more distinct entries (c..h) to evict digest-a and digest-b from the 6-slot ring buffer
        for (char ch = 'c'; ch <= 'h'; ch++) {
            store.recordResponse("session-ab", "digest-" + ch, "{\"requestId\":\"" + ch + "\"}", "Message " + ch);
        }
        assertThat(store.recordDuplicateAttempt("session-ab", "digest-a").isDuplicate()).isFalse();
        assertThat(store.recordDuplicateAttempt("session-ab", "digest-b").isDuplicate()).isFalse();
        assertThat(store.recordDuplicateAttempt("session-ab", "digest-c").isDuplicate()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void ignoresLegacyRedisContextFieldsDuringRollingUpgrade() {
        WidgetProtectionProperties properties = new WidgetProtectionProperties();
        properties.setRedisEnabled(true);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("blueai:widget:context:session-legacy")).thenReturn(
                "{\"messageDigest\":\"old\",\"responseJson\":\"{}\",\"duplicateCount\":1,\"clarificationCount\":0}"
        );
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("redis", redis);

        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        WidgetConversationContextStore store = new WidgetConversationContextStore(
                beanFactory.getBeanProvider(StringRedisTemplate.class),
                properties,
                mapper,
                new WidgetProtectionMetrics(new SimpleMeterRegistry())
        );

        WidgetConversationContextStore.DuplicateResult result = store.recordDuplicateAttempt("session-legacy", "old");
        assertThat(result.isDuplicate()).isFalse();
    }

    @Test
    void recognizesClarificationLanguageWithoutTreatingItAsDuplicate() {
        WidgetConversationContextStore store = new WidgetConversationContextStore(
                null,
                new WidgetProtectionProperties(),
                new ObjectMapper(),
                new WidgetProtectionMetrics(new SimpleMeterRegistry())
        );

        assertThat(store.isClarification("Mình chưa hiểu, hãy cho một ví dụ cụ thể.")).isTrue();
        assertThat(store.isClarification("Tôi muốn mua gói mới.")).isFalse();
    }
}
