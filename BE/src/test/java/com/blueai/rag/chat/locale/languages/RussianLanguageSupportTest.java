package com.blueai.rag.chat.locale.languages;

import com.blueai.rag.chat.locale.BilingualReplyService;
import com.blueai.rag.chat.service.GroundedReplyComposer;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.locale.OutputLanguageAssessment;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.rag.chat.locale.ReplyLanguages;
import com.blueai.rag.chat.locale.UiTerminology;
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

    @Test
    void supportsImperfectiveAndLatinSwitchesWhileRejectingNegations() {
        var en = new ReplyLanguagePolicy.State("en", true);
        for (String command : List.of(
                "Отвечайте по-русски.",
                "Пишите на русском, пожалуйста.",
                "Перейдите на русский язык.",
                "На русском, пожалуйста.",
                "Please write in Russian.",
                "Répondez en russe, s'il vous plaît.")) {
            assertThat(ReplyLanguagePolicy.resolve(command, en, List.of()))
                    .as("switch command: %s", command)
                    .isEqualTo(new ReplyLanguagePolicy.State("ru-RU", true));
        }
        for (String negated : List.of(
                "Не пишите на русском.",
                "Не надо по-русски.",
                "Please don't write in Russian.",
                "Ne répondez pas en russe.")) {
            assertThat(ReplyLanguagePolicy.resolve(negated, en, List.of()))
                    .as("negated command: %s", negated)
                    .isEqualTo(en);
        }
        assertThat(RussianLanguage.isSlot("в японию")).isTrue();
        assertThat(RussianLanguage.isSlot("10 гб")).isTrue();
        assertThat(RussianLanguage.isSlot("1 месяц")).isTrue();
        assertThat(RussianLanguage.isSlot("следующая страница")).isTrue();
    }

    @Test
    void translatesRussianQuantitiesAndPreservesRubles() {
        var ru = new ReplyLanguagePolicy.State("ru-RU", true);
        var completion = mock(RagCompletionClient.class);
        var replies = new BilingualReplyService(completion, new ObjectMapper());
        String source = "Gói có 10 GB, 500 MB, 1 TB trong 7 ngày, 2 giờ, 3 tuần, 1 tháng, giá 1500 RUB (1500 ₽).";
        String russian = "Тариф включает 10 ГБ, 500 МБ, 1 ТБ на 7 дней, 2 часа, 3 недели, 1 месяц, цена 1500 RUB (1500 ₽).";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + russian + "\"}");
        assertThat(replies.localize(source, ru)).isEqualTo(russian);

        when(completion.complete(anyList())).thenReturn("{\"translation\":\"Тариф включает 10 ГБ, 500 МБ, 1 ТБ на 7 месяцев, 2 часа, 3 недели, 1 месяц, цена 1500 RUB (1500 ₽).\"}");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> replies.localize(source, ru))
                .isInstanceOf(com.blueai.auth.exception.ApiException.class);
    }
}
