package com.blueai.rag.chat.locale.languages;

import com.blueai.rag.chat.locale.BilingualReplyService;
import com.blueai.rag.chat.service.GroundedReplyComposer;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.guard.NetworkControlAdvice;
import com.blueai.rag.chat.locale.OutputLanguageAssessment;
import com.blueai.rag.chat.service.RagChatReplyBuilder;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.rag.chat.locale.ReplyLanguages;
import com.blueai.rag.chat.locale.UiTerminology;
import com.blueai.auth.exception.ApiException;
import com.blueai.rag.chat.dto.RagSourceResponse;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.blueai.studio.dto.BotStudioDtos;
import com.blueai.studio.model.DialogContextReusePolicy;
import com.blueai.studio.model.DialogNextStep;
import com.blueai.studio.model.DialogNodeType;
import com.blueai.studio.service.BotSnapshot;
import com.blueai.studio.service.DialogRuntimeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.ResourceBundle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class ItalianLanguageSupportTest {
    private static final String FLAG = "blueai.chat.italian-enabled";
    private String previous;

    private static ReplyLanguagePolicy.State it() {
        return new ReplyLanguagePolicy.State("it-IT", false);
    }

    @BeforeEach
    void enableItalian() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @Test
    void featureFlagDefaultsToFalseAndCanonicalizesItalianAliases() {
        System.clearProperty(FLAG);
        try {
            assertThat(ReplyLanguages.italianEnabled()).isFalse();
            assertThat(ReplyLanguages.canonical("it")).isEqualTo("vi");
            assertThat(ReplyLanguages.canonical("it-CH")).isEqualTo("vi");
            assertThat(ReplyLanguages.canonical("it-IT")).isEqualTo("vi");

            System.setProperty(FLAG, "true");
            assertThat(ReplyLanguages.italianEnabled()).isTrue();
            for (String alias : List.of("it", "it-CH", "it-IT")) {
                assertThat(ReplyLanguages.canonical(alias)).isEqualTo("it-IT");
                assertThat(ReplyLanguages.name(alias)).isEqualTo("Italian");
            }
        } finally {
            System.setProperty(FLAG, "true");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Come posso installare la mia eSIM sull'iPhone?",
            "Ho bisogno di un pacchetto dati illimitato per il mio viaggio in Giappone",
            "Vorrei acquistare una tariffa economica per due settimane",
            "Ciao! Ho problemi con il roaming dati",
            "Qual è il miglior pacchetto disponibile?",
            "La eSIM da viaggio funziona in Svizzera e in Italia?",
            "Potrebbe consigliarmi una tariffa per 10 giorni?",
            "Ciao",
            "Buongiorno",
            "Buonasera",
            "Salve"
    })
    void detectsItalianQueriesAndGreetingsWithoutAi(String message) {
        assertThat(ReplyLanguagePolicy.resolve(message, null, List.of())).isEqualTo(it());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "7 giorni", "2 settimane", "1 mese", "3 ore", "10 GB", "200 CHF", "100 franchi", "50 euro", "20 EUR",
            "Sì", "Si", "No", "OK", "Grazie", "Grazie mille", "D'accordo", "Va bene", "Perfetto", "Certo",
            "Italia", "Giappone", "Corea del Sud", "Svizzera", "Roma", "Milano", "Venezia", "Firenze", "Napoli", "Zurigo",
            "iPhone 15", "JP-FIRST-86K"
    })
    void neutralSlotsKeepExistingConversationLanguage(String slot) {
        assertThat(ReplyLanguagePolicy.detect(slot)).isNull();
        var en = new ReplyLanguagePolicy.State("en", false);
        var fr = new ReplyLanguagePolicy.State("fr-FR", false);
        var es = new ReplyLanguagePolicy.State("es-ES", false);
        var pt = new ReplyLanguagePolicy.State("pt-PT", false);
        var it = new ReplyLanguagePolicy.State("it-IT", false);
        assertThat(ReplyLanguagePolicy.resolve(slot, en, List.of())).isEqualTo(en);
        assertThat(ReplyLanguagePolicy.resolve(slot, fr, List.of())).isEqualTo(fr);
        assertThat(ReplyLanguagePolicy.resolve(slot, es, List.of())).isEqualTo(es);
        assertThat(ReplyLanguagePolicy.resolve(slot, pt, List.of())).isEqualTo(pt);
        assertThat(ReplyLanguagePolicy.resolve(slot, it, List.of())).isEqualTo(it);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Answer in Italian",
            "Trả lời bằng tiếng Ý",
            "En italien",
            "Répondez en italien",
            "Responde en italiano",
            "Responde em italiano",
            "Antworte auf Italienisch",
            "Auf Italienisch bitte",
            "Rispondi in italiano",
            "Risponda per favore in italiano",
            "Per favore in italiano",
            "Può rispondermi in italiano?",
            "Puoi rispondere in italiano?",
            "In italiano per favore",
            "Italiano",
            "Passa all'italiano",
            "Cambia in italiano"
    })
    void explicitItalianRequestsPinItItAndRemainSticky(String request) {
        assertThat(ReplyLanguagePolicy.isItalianLanguageOnlyRequest(request)).isTrue();
        var vi = new ReplyLanguagePolicy.State("vi", true);
        var pinned = ReplyLanguagePolicy.resolve(request, vi, List.of());
        assertThat(pinned).isEqualTo(new ReplyLanguagePolicy.State("it-IT", true));
        assertThat(ReplyLanguagePolicy.resolve("How do I enable roaming?", pinned, List.of())).isEqualTo(pinned);
        assertThat(ReplyLanguagePolicy.resolve("Grazie mille", pinned, List.of())).isEqualTo(pinned);
    }

    @Test
    void italianSwitchCommandsToAllSupportedLanguagesAndInlineSwitchWork() {
        var itPinned = new ReplyLanguagePolicy.State("it-IT", true);
        String ruFlag = "blueai.chat.russian-enabled";
        String thFlag = "blueai.chat.thai-enabled";
        String twFlag = "blueai.chat.traditional-chinese-enabled";
        String esFlag = "blueai.chat.spanish-enabled";
        String ptFlag = "blueai.chat.portuguese-enabled";
        String deFlag = "blueai.chat.german-enabled";
        String prevRu = System.getProperty(ruFlag);
        String prevTh = System.getProperty(thFlag);
        String prevTw = System.getProperty(twFlag);
        String prevEs = System.getProperty(esFlag);
        String prevPt = System.getProperty(ptFlag);
        String prevDe = System.getProperty(deFlag);
        System.setProperty(ruFlag, "true");
        System.setProperty(thFlag, "true");
        System.setProperty(twFlag, "true");
        System.setProperty(esFlag, "true");
        System.setProperty(ptFlag, "true");
        System.setProperty(deFlag, "true");
        try {
            Map<String, String> switches = Map.ofEntries(
                    Map.entry("Rispondi in italiano", "it-IT"),
                    Map.entry("Risponda in inglese", "en"),
                    Map.entry("Per favore in vietnamita", "vi"),
                    Map.entry("Passa al cinese semplificato", "zh-CN"),
                    Map.entry("Risponda in cinese tradizionale", "zh-TW"),
                    Map.entry("Parla coreano", "ko-KR"),
                    Map.entry("Può rispondere in giapponese?", "ja-JP"),
                    Map.entry("In francese per favore", "fr-FR"),
                    Map.entry("Rispondi in spagnolo", "es-ES"),
                    Map.entry("Per favore in portoghese", "pt-PT"),
                    Map.entry("Passa al tedesco", "de-DE"),
                    Map.entry("Rispondi in russo", "ru-RU"),
                    Map.entry("Per favore in tailandese", "th-TH"),
                    Map.entry("In thai per favore", "th-TH")
            );
            switches.forEach((cmd, expectedCode) -> {
                assertThat(ReplyLanguagePolicy.isItalianLanguageOnlyRequest(cmd)).as(cmd).isTrue();
                assertThat(ReplyLanguagePolicy.resolve(cmd, itPinned, List.of()).code()).as(cmd).isEqualTo(expectedCode);
            });

            String inlineVerbFirst = "Rispondi in italiano, come installo la mia eSIM?";
            assertThat(ReplyLanguagePolicy.isItalianLanguageOnlyRequest(inlineVerbFirst)).isFalse();
            assertThat(ReplyLanguagePolicy.resolve(inlineVerbFirst, new ReplyLanguagePolicy.State("en", true), List.of()))
                    .isEqualTo(itPinned);

            String inlinePolite = "In italiano per favore, come installo la mia eSIM?";
            assertThat(ReplyLanguagePolicy.isItalianLanguageOnlyRequest(inlinePolite)).isFalse();
            assertThat(ReplyLanguagePolicy.resolve(inlinePolite, new ReplyLanguagePolicy.State("en", true), List.of()))
                    .isEqualTo(itPinned);

            assertThat(ReplyLanguagePolicy.resolve("Répondez en italien", new ReplyLanguagePolicy.State("fr-FR", true), List.of()).code())
                    .isEqualTo("it-IT");
        } finally {
            if (prevRu == null) System.clearProperty(ruFlag); else System.setProperty(ruFlag, prevRu);
            if (prevTh == null) System.clearProperty(thFlag); else System.setProperty(thFlag, prevTh);
            if (prevTw == null) System.clearProperty(twFlag); else System.setProperty(twFlag, prevTw);
            if (prevEs == null) System.clearProperty(esFlag); else System.setProperty(esFlag, prevEs);
            if (prevPt == null) System.clearProperty(ptFlag); else System.setProperty(ptFlag, prevPt);
            if (prevDe == null) System.clearProperty(deFlag); else System.setProperty(deFlag, prevDe);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Non in italiano",
            "Per favore non rispondere in italiano",
            "Senza italiano",
            "Mai in italiano",
            "Niente italiano",
            "Nessun italiano",
            "Nessuna risposta in italiano",
            "Invece di italiano in inglese",
            "Not Italian",
            "Please do not answer in Italian",
            "Không tiếng Ý",
            "Pas en italien",
            "No en italiano",
            "Não em italiano",
            "Nicht auf Italienisch",
            "Cosa significa « Rispondi in italiano »?"
    })
    void negationsAndQuotesDoNotSwitchToItalian(String message) {
        var en = new ReplyLanguagePolicy.State("en", true);
        assertThat(ReplyLanguagePolicy.isItalianLanguageOnlyRequest(message)).isFalse();
        assertThat(ReplyLanguagePolicy.resolve(message, en, List.of())).isEqualTo(en);
    }

    @Test
    void disablingItalianIgnoresAliasesAndPreferences() {
        var previousItalian = new ReplyLanguagePolicy.State("it", true);
        var english = new ReplyLanguagePolicy.State("en", true);
        System.setProperty(FLAG, "false");
        assertThat(ReplyLanguagePolicy.detect("Ciao")).isNull();
        assertThat(ReplyLanguagePolicy.detect("Come posso installare la mia eSIM sull'iPhone?")).isNull();
        assertThat(ReplyLanguagePolicy.detect("Vorrei acquistare un pacchetto dati per il mio viaggio")).isNull();
        assertThat(ReplyLanguagePolicy.resolve("Italian please", english, List.of())).isEqualTo(english);
        assertThat(ReplyLanguagePolicy.resolve("Rispondi in italiano.", english, List.of())).isEqualTo(english);
        assertThat(ReplyLanguagePolicy.resolve("Sì", previousItalian, List.of()))
                .isEqualTo(new ReplyLanguagePolicy.State("vi", false));
        assertThat(ReplyLanguagePolicy.isItalianLanguageOnlyRequest("Rispondi in italiano.")).isFalse();
        assertThat(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "", "it"))
                .isEqualTo(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "", "vi"));
    }

    @Test
    void orthographicCueMatchesItalianAndExcludesVietnameseSpanishPortugueseGerman() {
        for (String itText : List.of(
                "Qual è la validità e la compatibilità del pacchetto?",
                "Perché non funziona più la connessione?",
                "È già attivo, però può verificare così?",
                "Sì, ciò è disponibile lì.",
                "Non può attivarlo così, però funziona")) {
            assertThat(ItalianLanguage.hasItalianOrthographicCue(itText)).as(itText).isTrue();
        }
        for (String nonIt : List.of(
                "Đã kiểm tra mã QR rõ ràng",
                "Español con señal ¿por qué?",
                "Configuração e ativação em São Paulo",
                "Für Österreich und große Straße",
                "plain ascii text")) {
            assertThat(ItalianLanguage.hasItalianOrthographicCue(nonIt)).as(nonIt).isFalse();
        }
        assertThat(ReplyLanguagePolicy.detect("Đã kiểm tra mã QR rõ ràng")).isEqualTo("vi");
    }

    @Test
    void outputAssessmentAcceptsValidItalianAndRejectsForeignLeaks() {
        for (String valid : List.of(
                "Ciao",
                "Buongiorno",
                "Salve",
                "Grazie mille",
                "D'accordo",
                "Va bene",
                "Perfetto",
                "Certo",
                "Sì",
                "No",
                "Impostazioni",
                "Attivazione",
                "Apra le Impostazioni e attivi il Roaming dati.",
                "Il pacchetto costa 25 CHF.",
                "Disponibile per 7 giorni.")) {
            assertThat(OutputLanguageAssessment.assess(valid, it(), List.of()))
                    .as(valid).isEqualTo(OutputLanguageAssessment.Result.MATCH);
        }
        assertThat(OutputLanguageAssessment.assess(
                "Verifichi se il telefono è compatibile con la eSIM componendo *#06# per visualizzare l'EID.",
                it(), List.of()))
                .isNotEqualTo(OutputLanguageAssessment.Result.MISMATCH);

        for (String foreign : List.of(
                "Please open Settings on your phone.",
                "Veuillez ouvrir les réglages sur votre téléphone.",
                "Hãy mở Cài đặt và bật Chuyển vùng dữ liệu.",
                "Abre Ajustes y activa la itinerancia de datos.",
                "Abra as Definições e ative o Roaming de dados.",
                "Öffnen Sie die Einstellungen und aktivieren Sie das Datenroaming.",
                "Apra le Impostazioni. Please enable Data Roaming.")) {
            assertThat(OutputLanguageAssessment.assess(foreign, it(), List.of()))
                    .as(foreign).isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        }
    }

    @Test
    void instructionIncludesFormalLeiGlossaryAndAntiAssumptionRules() {
        String instruction = ReplyLanguagePolicy.instruction(it());
        assertThat(instruction).contains(
                "Lei", "Impostazioni", "Cellulare", "Dati cellulare", "Opzioni dati cellulare",
                "Roaming dati", "Attiva questa linea", "Consenti commutazione dati cellulare",
                "eSIM da viaggio", "Modalità aereo", "Aggiungi eSIM", "Scansiona codice QR",
                "Connessioni", "Gestione SIM", "Reti mobili",
                "IT", "CH", "SM", "Italia", "Svizzera", "San Marino", "EUR", "CHF", "Vietnam");
    }

    @Test
    void propertyBundlesAreUtf8WithoutBomAndHaveExactKeyParityWithFrench() throws Exception {
        for (String path : List.of(
                "/com/blueai/rag/chat/messages_it.properties",
                "/com/blueai/rag/chat/ui_terms_it.properties")) {
            try (InputStream stream = getClass().getResourceAsStream(path)) {
                assertThat(stream).as(path).isNotNull();
                byte[] bytes = stream.readAllBytes();
                assertThat(bytes.length).isGreaterThan(0);
                assertThat(bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF)
                        .as("No UTF-8 BOM in %s", path).isFalse();
            }
        }

        var frMessages = loadProps("/com/blueai/rag/chat/messages_fr.properties");
        var itMessages = loadProps("/com/blueai/rag/chat/messages_it.properties");
        assertThat(itMessages.keySet()).containsExactlyInAnyOrderElementsOf(frMessages.keySet()).hasSize(15);
        for (Object value : itMessages.values()) {
            assertThat(OutputLanguageAssessment.assess(value.toString(), it(), List.of()))
                    .as("messages_it value: %s", value).isEqualTo(OutputLanguageAssessment.Result.MATCH);
        }

        var frTerms = loadProps("/com/blueai/rag/chat/ui_terms_fr.properties");
        var itTerms = loadProps("/com/blueai/rag/chat/ui_terms_it.properties");
        assertThat(itTerms.keySet()).containsExactlyInAnyOrderElementsOf(frTerms.keySet()).hasSize(23);
    }

    @ParameterizedTest
    @ValueSource(strings = {"it", "it-CH", "it-IT"})
    void errorAliasesReturnIdenticalLocalizedItalianMessages(String locale) {
        assertThat(BilingualReplyService.localizedError("AI_TOKEN_QUOTA_EXHAUSTED", "orig", locale))
                .contains("quota")
                .isEqualTo(BilingualReplyService.localizedError("AI_TOKEN_QUOTA_EXHAUSTED", "ignored", "it-IT"));
    }

    @Test
    void bilingualServiceHandlesBuiltInsQuantitiesHandoffAndDialogSnapshotFallback() {
        var completion = mock(RagCompletionClient.class);
        var replies = new BilingualReplyService(completion, new ObjectMapper());
        var itPinned = new ReplyLanguagePolicy.State("it-IT", true);

        assertThat(replies.localize("Xin chào! Mình có thể giúp gì cho bạn?", itPinned, false))
                .isEqualTo(ResourceBundle.getBundle("com.blueai.rag.chat.messages", Locale.ITALIAN)
                        .getString("greeting"));
        assertThat(replies.localize("Bạn muốn hỏi về gói eSIM nào?", itPinned, false)).contains("italiano");

        String source = "Gói có 10 GB, 500 MB, 1 TB trong 7 ngày, 24 giờ, 2 tuần và 1 tháng với giá 100 CHF.";
        String validIt = "Il pacchetto include 10 GB, 500 MB e 1 TB per 7 giorni, 24 ore, 2 settimane e 1 mese al prezzo di 100 CHF.";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + validIt + "\"}");
        assertThat(replies.localize(source, itPinned)).isEqualTo(validIt);

        String wrongUnits = "Il pacchetto include 10 GB, 500 MB e 1 TB per 7 giorni, 24 ore, 2 settimane e 1 giorno al prezzo di 100 CHF.";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + wrongUnits + "\"}");
        assertThatThrownBy(() -> replies.localize(source, itPinned)).isInstanceOf(ApiException.class);

        for (String alias : List.of("it", "it-CH")) {
            var node = new BotStudioDtos.DialogNodeInput(
                    "welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                    "Xin chào", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0,
                    DialogContextReusePolicy.NONE, null, null, null,
                    Map.of(alias, new BotStudioDtos.DialogReplyInput("Ciao, benvenuto!", null, null)));
            var snapshot = new BotSnapshot(1, "bot", "owner", "Bot", "", 1, "vi", "Asia/Ho_Chi_Minh",
                    false, "", null, List.of(), List.of(), List.of(node));
            assertThat(replies.dialogSnapshot(snapshot, itPinned).dialogNodes().getFirst().responseText())
                    .as("alias %s", alias).isEqualTo("Ciao, benvenuto!");
        }

        // Precedence: it-IT > it > it-CH
        var multiNode = new BotStudioDtos.DialogNodeInput(
                "welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                "Xin chào", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0,
                DialogContextReusePolicy.NONE, null, null, null,
                Map.of(
                        "it-CH", new BotStudioDtos.DialogReplyInput("Salve CH", null, null),
                        "it", new BotStudioDtos.DialogReplyInput("Salve IT", null, null)));
        var multiSnap = new BotSnapshot(1, "bot", "owner", "Bot", "", 1, "vi", "Asia/Ho_Chi_Minh",
                false, "", null, List.of(), List.of(), List.of(multiNode));
        assertThat(replies.dialogSnapshot(multiSnap, itPinned).dialogNodes().getFirst().responseText())
                .isEqualTo("Salve IT");
    }

    @Test
    void groundedComposerUiTerminologyNetworkControlAdviceAndRagBuilderWorkForItalian() {
        var itPinned = new ReplyLanguagePolicy.State("it-IT", true);
        for (var reply : List.of(
                GroundedReplyComposer.safeFallback(itPinned),
                GroundedReplyComposer.insufficient(itPinned))) {
            assertThat(OutputLanguageAssessment.assess(reply.text(), itPinned, List.of()))
                    .isEqualTo(OutputLanguageAssessment.Result.MATCH);
        }

        String normalized = UiTerminology.normalize(
                "Per favore apra Cài đặt > Di động > Chuyển vùng dữ liệu e poi controlli Kết nối > Quản lý SIM > Các mạng di động.",
                itPinned, List.of());
        assertThat(normalized).isEqualTo(
                "Per favore apra Impostazioni > Cellulare > Roaming dati e poi controlli Connessioni > Gestione SIM > Reti mobili.");

        assertThat(NetworkControlAdvice.conflatesControls(
                "Attivi Roaming dati o Consenti commutazione dati cellulare.")).isTrue();
        assertThat(NetworkControlAdvice.conflatesControls(
                "Attivi Roaming dati oppure Consenti commutazione dati cellulare.")).isTrue();
        assertThat(NetworkControlAdvice.conflatesControls(
                "Attivi Roaming dati. È un'impostazione diversa da Consenti commutazione dati cellulare.")).isFalse();
        assertThat(NetworkControlAdvice.conflatesControls(
                "Attivi Roaming dati; non è intercambiabile con Consenti commutazione dati cellulare.")).isFalse();

        var completion = mock(RagCompletionClient.class);
        when(completion.complete(anyList())).thenReturn("Attivi Roaming dati oppure Consenti commutazione dati cellulare.");
        var clarified = new GroundedReplyComposer(completion, new ObjectMapper())
                .compose(List.of(new LlmChatMessage("user", "Come la configuro?")), itPinned, List.of(
                        new RagSourceResponse("doc", "guide.txt", "c1", 1.0, "EUR 10", "USER_DOCUMENT", "READY")));
        assertThat(clarified.status()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        assertThat(OutputLanguageAssessment.assess(clarified.text(), itPinned, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MATCH);

        assertThat(RagChatReplyBuilder.orderSelectionRetrievalQuery("Vorrei acquistare", itPinned))
                .contains("compatibilità eSIM", "EID");
    }

    @ParameterizedTest
    @CsvSource({"it", "it-IT", "it-CH"})
    void previewContextValidationAcceptsItVariants(String locale) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            var ctx = new BotStudioDtos.PreviewContext(
                    null, null, null, Map.of(), null, Map.of(), null, locale, true);
            assertThat(validator.validate(ctx)).isEmpty();
        }
    }

    @Test
    void dialogMessagePolicyAndRuntimeServiceSupportItalian() {
        var runtime = new DialogRuntimeService();
        var bot = new BotSnapshot(3, "bot", "owner", "Test", "", 1, "vi-VN", "Asia/Ho_Chi_Minh",
                true, "", null,
                List.of(new BotStudioDtos.IntentInput("consult", "Consult", List.of("tariffa esim"))),
                List.of(new BotStudioDtos.EntityInput("country", "Country",
                        List.of(new BotStudioDtos.EntityValueInput("JP", List.of("giappone"))))),
                List.of(new BotStudioDtos.DialogNodeInput("AskCountry", DialogNodeType.ROUTE, null, "consult", null, null,
                        "country", "Selected {{country}}", "Which country?", DialogNextStep.WAIT_FOR_REPLY,
                        null, null, 1, DialogContextReusePolicy.CONFIRMED_ONLY)));
        for (String greeting : List.of("Ciao", "Buongiorno", "Buonasera", "Salve")) {
            var res = runtime.evaluate(bot, null, greeting);
            assertThat(res.trace().route()).as("greeting %s", greeting).isNotEqualTo("CORE");
        }
        assertThat(runtime.evaluate(bot, null, "Rispondi in italiano").trace().route()).isNotEqualTo("CORE");
        assertThat(runtime.evaluate(bot, null, "Come installo la eSIM sul telefono?").trace().route()).isEqualTo("CORE");
        assertThat(runtime.evaluate(bot, null, "Ho bisogno di aiuto non funziona senza rete").trace().route()).isEqualTo("CORE");

        var hints = Map.of("country", new com.blueai.studio.service.DialogContextBridge.Suggestion("JP", "Linked session"));
        var offered = runtime.evaluate(bot, null, "tariffa esim", hints);
        assertThat(offered.trace().route()).isEqualTo("CONTEXT_CONFIRMATION");

        for (String cancel : List.of("annulla", "annullare", "ricomincia", "ricominciare", "ripartire", "da capo")) {
            assertThat(runtime.evaluate(bot, offered.context(), cancel, hints).context().pendingEntity()).isNull();
        }
        for (String confirm : List.of("sì", "si", "corretto", "confermo", "conferma", "confermare", "d'accordo", "va bene", "esatto", "perfetto", "giusto", "certo")) {
            assertThat(runtime.evaluate(bot, offered.context(), confirm, hints).message()).isEqualTo("Selected JP");
        }
        for (String reject : List.of("no", "sbagliato", "errato", "non corretto", "non è corretto", "non sono d'accordo", "non confermo")) {
            assertThat(runtime.evaluate(bot, offered.context(), reject, hints).message()).isEqualTo("Which country?");
        }
    }

    @Test
    void latinHolderPreservesEnglishCognatesAndDisambiguatesRomanceLanguages() {
        List<String> englishCognates = List.of(
                "QA connection isolation",
                "What mobile connectivity works best in Tokyo?",
                "Sign me up for the budget Tokyo connectivity option",
                "What is the mobile budget plan option in Europe?",
                "Please check my phone line and SIM signal");
        System.clearProperty(FLAG);
        for (String text : englishCognates) {
            assertThat(ReplyLanguagePolicy.detect(text)).as("it disabled: %s", text).isEqualTo("en");
        }
        System.setProperty(FLAG, "true");
        for (String text : englishCognates) {
            assertThat(ReplyLanguagePolicy.detect(text)).as("it enabled: %s", text).isEqualTo("en");
        }
        String esFlag = "blueai.chat.spanish-enabled";
        String ptFlag = "blueai.chat.portuguese-enabled";
        String prevEs = System.getProperty(esFlag);
        String prevPt = System.getProperty(ptFlag);
        System.setProperty(esFlag, "true");
        System.setProperty(ptFlag, "true");
        try {
            assertThat(ReplyLanguagePolicy.detect("Vorrei acquistare un pacchetto dati economico per il mio viaggio")).isEqualTo("it-IT");
            assertThat(ReplyLanguagePolicy.detect("Je voudrais une connexion mobile économique pour Tokyo")).isEqualTo("fr-FR");
            assertThat(ReplyLanguagePolicy.detect("Quiero comprar una tarifa barata para viajar")).isEqualTo("es-ES");
            assertThat(ReplyLanguagePolicy.detect("Quero comprar um plano barato para viajar")).isEqualTo("pt-PT");
        } finally {
            if (prevEs == null) System.clearProperty(esFlag); else System.setProperty(esFlag, prevEs);
            if (prevPt == null) System.clearProperty(ptFlag); else System.setProperty(ptFlag, prevPt);
        }
    }

    private static Properties loadProps(String path) throws Exception {
        var props = new Properties();
        try (InputStream stream = ItalianLanguageSupportTest.class.getResourceAsStream(path)) {
            assertThat(stream).as(path).isNotNull();
            props.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        return props;
    }
}
