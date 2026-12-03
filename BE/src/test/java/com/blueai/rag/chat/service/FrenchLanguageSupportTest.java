package com.blueai.rag.chat.service;

import com.blueai.rag.conversation.model.AnswerStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
}
