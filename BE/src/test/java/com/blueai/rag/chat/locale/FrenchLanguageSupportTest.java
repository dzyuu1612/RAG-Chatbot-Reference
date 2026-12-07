package com.blueai.rag.chat.locale;

import com.blueai.rag.chat.service.GroundedReplyComposer;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.validation.Validation;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class FrenchLanguageSupportTest {
    private static final ReplyLanguagePolicy.State FR = new ReplyLanguagePolicy.State("fr-FR", false);

    @ParameterizedTest
    @ValueSource(strings = {
            "Comment activer mon eSIM sur iPhone ?",
            "Je pars au Japon une semaine.",
            "Je prends le deuxième forfait.",
            "Bonjour"
    })
    void detectsFrenchWithoutAnAiCall(String text) {
        assertThat(ReplyLanguagePolicy.resolve(text, null, List.of())).isEqualTo(FR);
    }

    @Test
    void languageSwitchSticksToShortFollowupsAndIgnoresQuotes() {
        var vi = new ReplyLanguagePolicy.State("vi", true);
        assertThat(ReplyLanguagePolicy.resolve("Que signifie « Répondez en français » ?", vi, List.of()))
                .isEqualTo(vi);
        var french = ReplyLanguagePolicy.resolve("Répondez en français, s’il vous plaît.", vi, List.of());
        assertThat(french).isEqualTo(new ReplyLanguagePolicy.State("fr-FR", true));
        assertThat(ReplyLanguagePolicy.resolve("Oui", french, List.of())).isEqualTo(french);
        assertThat(ReplyLanguagePolicy.resolve("JP-FIRST-86K", french, List.of())).isEqualTo(french);
        assertThat(ReplyLanguagePolicy.resolve("Répondez en anglais", french, List.of()).code()).isEqualTo("en");
    }

    @Test
    void disablingFrenchIgnoresAliasesAndPreferencesButKeepsOtherLanguages() {
        var previous = new ReplyLanguagePolicy.State("fr", true);
        var english = new ReplyLanguagePolicy.State("en", true);
        String flag = "blueai.chat.french-enabled";
        String priorValue = System.getProperty(flag);
        System.setProperty(flag, "false");
        try {
            assertThat(ReplyLanguages.frenchEnabled()).isFalse();
            assertThat(ReplyLanguages.canonical("fr")).isEqualTo("vi");
            assertThat(ReplyLanguages.canonical("fr-FR")).isEqualTo("vi");
            assertThat(ReplyLanguagePolicy.detect("Bonjour")).isNull();
            assertThat(ReplyLanguagePolicy.detect("Comment activer mon eSIM ?")).isNull();
            assertThat(ReplyLanguagePolicy.detect("Pourriez-vous confirmer ma réservation ?")).isNull();
            assertThat(ReplyLanguagePolicy.resolve("French please", english, List.of())).isEqualTo(english);
            assertThat(ReplyLanguagePolicy.resolve("Répondez en français.", english, List.of())).isEqualTo(english);
            assertThat(ReplyLanguagePolicy.resolve("Oui", previous, List.of()))
                    .isEqualTo(new ReplyLanguagePolicy.State("vi", false));
            assertThat(ReplyLanguagePolicy.resolve("Please help me activate my eSIM.", previous, List.of()).code())
                    .isEqualTo("en");
            assertThat(ReplyLanguagePolicy.resolve("Oui", null, List.of(
                    new LlmChatMessage("user", "English please"),
                    new LlmChatMessage("user", "Répondez en français.")))).isEqualTo(english);
            assertThat(ReplyLanguagePolicy.isFrenchLanguageOnlyRequest("Répondez en français.")).isFalse();
            assertThat(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "", "fr"))
                    .isEqualTo(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "", "vi"));
        } finally {
            if (priorValue == null) System.clearProperty(flag);
            else System.setProperty(flag, priorValue);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"fr", "fr-FR"})
    void frenchErrorAliasesReturnTheSameLocalizedMessage(String locale) {
        assertThat(ReplyLanguages.canonical(locale)).isEqualTo("fr-FR");
        assertThat(BilingualReplyService.localizedError("AI_TOKEN_QUOTA_EXHAUSTED", "original", locale))
                .contains("quota").doesNotContain("original");
        assertThat(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "original", locale))
                .isEqualTo(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "ignored", "fr-FR"));
    }

    @Test
    void localizesSupportedMenuLabelsAndRejectsForeignProse() {
        String text = "Ouvrez Réglages, puis activez le paramètre « Chuyển vùng dữ liệu » sur votre appareil.";
        assertThat(UiTerminology.normalize(text, FR, List.of())).contains("Données à l’étranger")
                .doesNotContain("Chuyển vùng dữ liệu");
        assertThat(OutputLanguageAssessment.assess("Veuillez ouvrir les réglages.", FR, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MATCH);
        assertThat(OutputLanguageAssessment.assess(
                "Vérifiez que votre appareil accepte les eSIM en composant le code *#06# pour afficher son EID.", FR, List.of()))
                .isNotEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        assertThat(OutputLanguageAssessment.assess("Please open Settings on your phone.", FR, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
    }

    @Test
    void fallsBackInFrenchWhenTheProviderCannotSupplyAnAnswer() {
        var provider = mock(RagCompletionClient.class);
        when(provider.complete(anyList())).thenReturn(" ");
        var reply = new GroundedReplyComposer(provider, new ObjectMapper())
                .compose(List.of(new LlmChatMessage("user", "Comment activer mon eSIM ?")), FR, List.of());
        assertThat(reply.status()).isEqualTo(AnswerStatus.SAFE_FALLBACK);
        assertThat(reply.text()).contains("contactez le service client");
        assertThat(BilingualReplyService.localizedError("AI_TOKEN_QUOTA_EXHAUSTED", "", "fr-FR")).contains("quota");
    }

    @Test
    void translatesFrenchUnitsAndPreservesDistinctionBetweenMoAndMois() {
        assertThat(ReplyLanguagePolicy.isFrenchLanguageOnlyRequest("Répondez en français, s'il vous plaît")).isTrue();
        var completion = mock(RagCompletionClient.class);
        var replies = new BilingualReplyService(completion, new ObjectMapper());
        String source = "Gói có 10 GB, 500 MB, 1 TB trong 7 ngày, 24 giờ, 2 tuần và 3 tháng.";
        String french = "Le forfait comprend 10 Go, 500 Mo, 1 To pendant 7 jours, 24 heures, 2 semaines et 3 mois.";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + french + "\"}");
        assertThat(replies.localize(source, FR)).isEqualTo(french);

        String wrongUnits = "Le forfait comprend 10 Go, 500 Mo, 1 To pendant 7 jours, 24 heures, 2 semaines et 3 jours.";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + wrongUnits + "\"}");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> replies.localize(source, FR))
                .isInstanceOf(com.blueai.auth.exception.ApiException.class);

        when(completion.complete(anyList())).thenReturn("{\"translation\":\"Pour un séjour de 2 à 5 jours.\"}");
        assertThat(replies.localize("Valid for 2 to 5 days.", FR)).isEqualTo("Pour un séjour de 2 à 5 jours.");
    }

    @Test
    void previewContextValidationAcceptsSupportedLocalesAndRejectsBareZh() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            for (String locale : List.of("vi", "en", "zh-CN", "zh-TW", "zh-HK", "ko", "ko-KR", "ja", "ja-JP", "fr", "fr-FR", "es", "es-ES", "pt", "pt-PT", "pt-BR", "de", "de-DE", "de-AT", "de-CH", "it", "it-IT", "it-CH", "ru", "ru-RU", "th", "th-TH")) {
                var ctx = new com.blueai.studio.dto.BotStudioDtos.PreviewContext(
                        null, null, null, java.util.Map.of(), null, java.util.Map.of(), null, locale, true);
                assertThat(validator.validate(ctx)).isEmpty();
            }
            for (String invalid : List.of("zh", "sv-SE")) {
                var ctx = new com.blueai.studio.dto.BotStudioDtos.PreviewContext(
                        null, null, null, java.util.Map.of(), null, java.util.Map.of(), null, invalid, true);
                assertThat(validator.validate(ctx)).isNotEmpty();
            }
        }
    }
}
