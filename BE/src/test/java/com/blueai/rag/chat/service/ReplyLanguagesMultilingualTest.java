package com.blueai.rag.chat.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class ReplyLanguagesMultilingualTest {
    private static final String HINDI_FLAG = "blueai.chat.hindi-enabled";
    private static final String LAO_FLAG = "blueai.chat.lao-enabled";
    private static final String KHMER_FLAG = "blueai.chat.khmer-enabled";
    private static final String ARABIC_FLAG = "blueai.chat.arabic-enabled";
    private static final List<String> FLAGS = List.of(HINDI_FLAG, LAO_FLAG, KHMER_FLAG, ARABIC_FLAG);

    private static final List<String> HINDI_ALIASES = List.of("hi", "hi-IN");
    private static final List<String> LAO_ALIASES = List.of("lo", "lo-LA");
    private static final List<String> KHMER_ALIASES = List.of("km", "km-KH");
    private static final List<String> ARABIC_ALIASES = List.of(
            "ar-SA", "ar", "ar-AE", "ar-EG", "ar-QA", "ar-KW", "ar-MA", "ar-BH",
            "ar-OM", "ar-JO", "ar-LB", "ar-IQ", "ar-TN", "ar-DZ", "ar-001");

    private final Map<String, String> previousFlags = new LinkedHashMap<>();

    @BeforeEach
    void captureAndClearFlags() {
        previousFlags.clear();
        for (String flag : FLAGS) {
            previousFlags.put(flag, System.getProperty(flag));
            System.clearProperty(flag);
        }
    }

    @AfterEach
    void restoreFlags() {
        for (String flag : FLAGS) {
            String previous = previousFlags.get(flag);
            if (previous == null) System.clearProperty(flag);
            else System.setProperty(flag, previous);
        }
    }

    @Test
    void newFeatureFlagsDefaultToFalseAndFallBackToVietnamese() {
        assertThat(ReplyLanguages.hindiEnabled()).isFalse();
        assertThat(ReplyLanguages.laoEnabled()).isFalse();
        assertThat(ReplyLanguages.khmerEnabled()).isFalse();
        assertThat(ReplyLanguages.arabicEnabled()).isFalse();

        for (List<String> aliases : List.of(HINDI_ALIASES, LAO_ALIASES, KHMER_ALIASES, ARABIC_ALIASES)) {
            for (String alias : aliases) {
                assertThat(ReplyLanguages.canonical(alias)).as("disabled alias %s", alias).isEqualTo("vi");
                assertThat(ReplyLanguages.name(alias)).as("disabled name %s", alias).isEqualTo("Vietnamese");
            }
        }
    }

    @Test
    void enablingEachFlagCanonicalizesAliasesAndResolvesDisplayNames() {
        assertCanonicalAndName(HINDI_FLAG, ReplyLanguages::hindiEnabled, HINDI_ALIASES, "hi-IN", "Hindi");
        assertCanonicalAndName(LAO_FLAG, ReplyLanguages::laoEnabled, LAO_ALIASES, "lo-LA", "Lao");
        assertCanonicalAndName(KHMER_FLAG, ReplyLanguages::khmerEnabled, KHMER_ALIASES, "km-KH", "Khmer");
        assertCanonicalAndName(ARABIC_FLAG, ReplyLanguages::arabicEnabled, ARABIC_ALIASES, "ar-SA", "Arabic");
    }

    @Test
    void unknownAndNullLocalesFallBackToVietnamese() {
        for (String flag : FLAGS) {
            System.setProperty(flag, "true");
        }
        assertThat(ReplyLanguages.canonical(null)).isEqualTo("vi");
        assertThat(ReplyLanguages.canonical("")).isEqualTo("vi");
        assertThat(ReplyLanguages.canonical("xx-YY")).isEqualTo("vi");
        assertThat(ReplyLanguages.name("xx-YY")).isEqualTo("Vietnamese");
    }

    private static void assertCanonicalAndName(
            String flag,
            java.util.function.BooleanSupplier enabledCheck,
            List<String> aliases,
            String expectedCanonical,
            String expectedName) {
        System.setProperty(flag, "true");
        try {
            assertThat(enabledCheck.getAsBoolean()).isTrue();
            for (String alias : aliases) {
                assertThat(ReplyLanguages.canonical(alias)).as("enabled alias %s", alias).isEqualTo(expectedCanonical);
                assertThat(ReplyLanguages.name(alias)).as("enabled name %s", alias).isEqualTo(expectedName);
            }
        } finally {
            System.clearProperty(flag);
        }
    }
}
