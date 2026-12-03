package com.blueai.rag.chat.service;

import com.blueai.rag.conversation.model.AnswerStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class RussianLanguageSupportTest {
    private static final String FLAG = "blueai.chat.russian-enabled";
    private String previous;

    @BeforeEach
    void enableRussian() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Привет!", "Как установить eSIM на iPhone 15?", "Нужна eSIM",
            "Хочу купить eSIM с 5G для поездки во Вьетнам."})
    void readsCyrillicAndMixedTechnicalTerms(String text) {
        assertThat(ReplyLanguagePolicy.detect(text)).isEqualTo("ru-RU");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Доброго дня, як підключити eSIM?", "Як падключыць eSIM на тэлефоне?",
            "Как да инсталирам eSIM на телефона си?", "Како да купим eSIM за путовање?",
            "Сапарға eSIM қалай сатып аламын?", "privet", "na 7 dney"})
    void doesNotMistakeOtherLanguagesForRussian(String text) {
        assertThat(ReplyLanguagePolicy.detect(text)).isNotEqualTo("ru-RU");
    }

    @Test
    void keepsTheLanguageOnShortTurnsAndAllowsExplicitSwitches() {
        var en = new ReplyLanguagePolicy.State("en", true);
        assertThat(ReplyLanguagePolicy.resolve("What does «Ответьте по-русски» mean?", en, List.of())).isEqualTo(en);
        var ru = ReplyLanguagePolicy.resolve("Ответьте по-русски, пожалуйста.", en, List.of());
        assertThat(ru).isEqualTo(new ReplyLanguagePolicy.State("ru-RU", true));
        for (String slot : List.of("да", "7 дней", "2", "VN-PLAN-123")) {
            assertThat(ReplyLanguagePolicy.resolve(slot, ru, List.of())).isEqualTo(ru);
        }
        assertThat(ReplyLanguagePolicy.resolve("Ответьте по-английски.", ru, List.of())).isEqualTo(en);
        assertThat(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "upstream", "ru"))
                .isEqualTo(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "upstream", "ru-RU"))
                .contains("Подождите").doesNotContain("upstream");
        System.setProperty(FLAG, "false");
        assertThat(ReplyLanguages.canonical("ru-RU")).isEqualTo("vi");
        assertThat(ReplyLanguagePolicy.resolve("да", ru, List.of()).code()).isEqualTo("vi");
    }

    @Test
    void handlesMenuLabelsAndFailsSafelyOnForeignOutput() {
        var ru = new ReplyLanguagePolicy.State("ru", false);
        var candidate = "Откройте настройки iPhone и включите «Chuyển vùng dữ liệu».";
        var normalized = UiTerminology.normalize(candidate, ru, List.of());
        assertThat(normalized).contains("Роуминг данных").doesNotContain("Chuyển vùng dữ liệu");
        assertThat(OutputLanguageAssessment.assess(normalized, ru, List.of()))
                .isNotEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        assertThat(OutputLanguageAssessment.assess("Turn on mobile data in Settings.", ru, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        assertThat(OutputLanguageAssessment.assess("Доброго дня, як підключити eSIM?", ru, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MISMATCH);

        var provider = mock(RagCompletionClient.class);
        when(provider.complete(anyList())).thenReturn(" ");
        var reply = new GroundedReplyComposer(provider, new ObjectMapper())
                .compose(List.of(new LlmChatMessage("user", "Как установить eSIM?")), ru, List.of());
        assertThat(reply.status()).isEqualTo(AnswerStatus.SAFE_FALLBACK);
        assertThat(reply.text()).contains("Попробуйте");
    }
}
