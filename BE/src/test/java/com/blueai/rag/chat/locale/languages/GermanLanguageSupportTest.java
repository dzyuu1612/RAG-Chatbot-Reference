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
class GermanLanguageSupportTest {
    private static final String FLAG = "blueai.chat.german-enabled";
    private String previous;

    private static ReplyLanguagePolicy.State de() {
        return new ReplyLanguagePolicy.State("de-DE", false);
    }

    @BeforeEach
    void enableGerman() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @Test
    void featureFlagDefaultsToFalseAndCanonicalizesGermanAliases() {
        System.clearProperty(FLAG);
        try {
            assertThat(ReplyLanguages.germanEnabled()).isFalse();
            assertThat(ReplyLanguages.canonical("de")).isEqualTo("vi");
            assertThat(ReplyLanguages.canonical("de-AT")).isEqualTo("vi");
            assertThat(ReplyLanguages.canonical("de-CH")).isEqualTo("vi");
            assertThat(ReplyLanguages.canonical("de-DE")).isEqualTo("vi");

            System.setProperty(FLAG, "true");
            assertThat(ReplyLanguages.germanEnabled()).isTrue();
            for (String alias : List.of("de", "de-AT", "de-CH", "de-DE")) {
                assertThat(ReplyLanguages.canonical(alias)).isEqualTo("de-DE");
                assertThat(ReplyLanguages.name(alias)).isEqualTo("German");
            }
        } finally {
            System.setProperty(FLAG, "true");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Wie kann ich meine eSIM auf dem iPhone installieren?",
            "Ich brauche ein unbegrenztes Datenpaket für meine Reise nach Japan",
            "Ich möchte einen günstigen Tarif für zwei Wochen kaufen",
            "Hallo! Ich habe Probleme mit dem Datenroaming",
            "Wie viel kostet das beste verfügbare Paket?",
            "Funktioniert die Reise-eSIM in Österreich und der Schweiz?",
            "Koennten Sie mir einen Tarif fuer 10 Tage empfehlen?",
            "Hallo",
            "Guten Morgen",
            "Guten Tag",
            "Guten Abend",
            "Servus",
            "Grüß Gott",
            "Grüezi"
    })
    void detectsGermanQueriesAndGreetingsWithoutAi(String message) {
        assertThat(ReplyLanguagePolicy.resolve(message, null, List.of())).isEqualTo(de());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "7 Tage", "2 Wochen", "1 Monat", "3 Stunden", "10 GB", "200 CHF", "100 Franken", "50 SFr.", "20 EUR",
            "Ja", "Nein", "OK", "Danke", "Vielen Dank", "Einverstanden", "Alles klar", "Stimmt", "Genau",
            "Deutschland", "Österreich", "Schweiz", "Wien", "Zürich", "München", "Berlin",
            "iPhone 15", "JP-FIRST-86K"
    })
    void neutralSlotsKeepExistingConversationLanguage(String slot) {
        assertThat(ReplyLanguagePolicy.detect(slot)).isNull();
        var en = new ReplyLanguagePolicy.State("en", false);
        var fr = new ReplyLanguagePolicy.State("fr-FR", false);
        var es = new ReplyLanguagePolicy.State("es-ES", false);
        var de = new ReplyLanguagePolicy.State("de-DE", false);
        assertThat(ReplyLanguagePolicy.resolve(slot, en, List.of())).isEqualTo(en);
        assertThat(ReplyLanguagePolicy.resolve(slot, fr, List.of())).isEqualTo(fr);
        assertThat(ReplyLanguagePolicy.resolve(slot, es, List.of())).isEqualTo(es);
        assertThat(ReplyLanguagePolicy.resolve(slot, de, List.of())).isEqualTo(de);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Answer in German",
            "Trả lời bằng tiếng Đức",
            "En allemand",
            "Répondez en allemand",
            "Responde en alemán",
            "Responde em alemão",
            "Antworte auf Deutsch",
            "Antworten Sie bitte auf Deutsch",
            "Bitte auf Deutsch antworten",
            "Kannst du auf Deutsch antworten?",
            "Können Sie mir bitte auf Deutsch antworten?",
            "Auf Deutsch bitte",
            "Deutsch bitte",
            "Deutsch",
            "Wechseln Sie zu Deutsch",
            "Zu Deutsch wechseln"
    })
    void explicitGermanRequestsPinDeDeAndRemainSticky(String request) {
        assertThat(ReplyLanguagePolicy.isGermanLanguageOnlyRequest(request)).isTrue();
        var vi = new ReplyLanguagePolicy.State("vi", true);
        var pinned = ReplyLanguagePolicy.resolve(request, vi, List.of());
        assertThat(pinned).isEqualTo(new ReplyLanguagePolicy.State("de-DE", true));
        assertThat(ReplyLanguagePolicy.resolve("How do I enable roaming?", pinned, List.of())).isEqualTo(pinned);
        assertThat(ReplyLanguagePolicy.resolve("Vielen Dank", pinned, List.of())).isEqualTo(pinned);
    }

    @Test
    void germanSwitchCommandsToAllSupportedLanguagesAndInlineSwitchWork() {
        var dePinned = new ReplyLanguagePolicy.State("de-DE", true);
        String ruFlag = "blueai.chat.russian-enabled";
        String thFlag = "blueai.chat.thai-enabled";
        String twFlag = "blueai.chat.traditional-chinese-enabled";
        String esFlag = "blueai.chat.spanish-enabled";
        String ptFlag = "blueai.chat.portuguese-enabled";
        String prevRu = System.getProperty(ruFlag);
        String prevTh = System.getProperty(thFlag);
        String prevTw = System.getProperty(twFlag);
        String prevEs = System.getProperty(esFlag);
        String prevPt = System.getProperty(ptFlag);
        System.setProperty(ruFlag, "true");
        System.setProperty(thFlag, "true");
        System.setProperty(twFlag, "true");
        System.setProperty(esFlag, "true");
        System.setProperty(ptFlag, "true");
        try {
            Map<String, String> switches = Map.ofEntries(
                    Map.entry("Antworte auf Deutsch", "de-DE"),
                    Map.entry("Antworte auf Englisch", "en"),
                    Map.entry("Bitte auf Vietnamesisch antworten", "vi"),
                    Map.entry("Wechseln Sie zu vereinfachtes Chinesisch", "zh-CN"),
                    Map.entry("Bitte auf traditionelles Chinesisch antworten", "zh-TW"),
                    Map.entry("Sprich Koreanisch", "ko-KR"),
                    Map.entry("Kannst du auf Japanisch antworten?", "ja-JP"),
                    Map.entry("Auf Französisch bitte", "fr-FR"),
                    Map.entry("Antworte auf Spanisch", "es-ES"),
                    Map.entry("Bitte auf Portugiesisch antworten", "pt-PT"),
                    Map.entry("Antworte auf Russisch", "ru-RU"),
                    Map.entry("Bitte auf Thailändisch antworten", "th-TH"),
                    Map.entry("Auf Thai antworten", "th-TH")
            );
            switches.forEach((cmd, expectedCode) -> {
                assertThat(ReplyLanguagePolicy.isGermanLanguageOnlyRequest(cmd)).as(cmd).isTrue();
                assertThat(ReplyLanguagePolicy.resolve(cmd, dePinned, List.of()).code()).as(cmd).isEqualTo(expectedCode);
            });

            String inlineVerbFirst = "Antworte auf Deutsch, wie installiere ich meine eSIM?";
            assertThat(ReplyLanguagePolicy.isGermanLanguageOnlyRequest(inlineVerbFirst)).isFalse();
            assertThat(ReplyLanguagePolicy.resolve(inlineVerbFirst, new ReplyLanguagePolicy.State("en", true), List.of()))
                    .isEqualTo(dePinned);

            String inlineModal = "Bitte auf Deutsch antworten, wie installiere ich meine eSIM?";
            assertThat(ReplyLanguagePolicy.isGermanLanguageOnlyRequest(inlineModal)).isFalse();
            assertThat(ReplyLanguagePolicy.resolve(inlineModal, new ReplyLanguagePolicy.State("en", true), List.of()))
                    .isEqualTo(dePinned);

            assertThat(ReplyLanguagePolicy.resolve("Répondez en allemand", new ReplyLanguagePolicy.State("fr-FR", true), List.of()).code())
                    .isEqualTo("de-DE");
        } finally {
            if (prevRu == null) System.clearProperty(ruFlag); else System.setProperty(ruFlag, prevRu);
            if (prevTh == null) System.clearProperty(thFlag); else System.setProperty(thFlag, prevTh);
            if (prevTw == null) System.clearProperty(twFlag); else System.setProperty(twFlag, prevTw);
            if (prevEs == null) System.clearProperty(esFlag); else System.setProperty(esFlag, prevEs);
            if (prevPt == null) System.clearProperty(ptFlag); else System.setProperty(ptFlag, prevPt);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Nicht auf Deutsch",
            "Bitte nicht auf Deutsch antworten",
            "Kein Deutsch",
            "Keine Antwort auf Deutsch",
            "Ohne Deutsch",
            "Nie auf Deutsch",
            "Niemals auf Deutsch",
            "Statt Deutsch auf Englisch",
            "Anstatt Deutsch",
            "Not German",
            "Please do not answer in German",
            "Không tiếng Đức",
            "Pas en allemand",
            "No en alemán",
            "Não em alemão",
            "Was bedeutet « Antworte auf Deutsch »?"
    })
    void negationsAndQuotesDoNotSwitchToGerman(String message) {
        var en = new ReplyLanguagePolicy.State("en", true);
        assertThat(ReplyLanguagePolicy.isGermanLanguageOnlyRequest(message)).isFalse();
        assertThat(ReplyLanguagePolicy.resolve(message, en, List.of())).isEqualTo(en);
    }

    @Test
    void disablingGermanIgnoresAliasesAndPreferences() {
        var previousGerman = new ReplyLanguagePolicy.State("de", true);
        var english = new ReplyLanguagePolicy.State("en", true);
        System.setProperty(FLAG, "false");
        assertThat(ReplyLanguagePolicy.detect("Hallo")).isNull();
        assertThat(ReplyLanguagePolicy.detect("Wie installiere ich meine eSIM auf dem iPhone?")).isNull();
        assertThat(ReplyLanguagePolicy.detect("Ich möchte ein Datenpaket für meine Reise kaufen")).isNull();
        assertThat(ReplyLanguagePolicy.resolve("German please", english, List.of())).isEqualTo(english);
        assertThat(ReplyLanguagePolicy.resolve("Antworte auf Deutsch.", english, List.of())).isEqualTo(english);
        assertThat(ReplyLanguagePolicy.resolve("Ja", previousGerman, List.of()))
                .isEqualTo(new ReplyLanguagePolicy.State("vi", false));
        assertThat(ReplyLanguagePolicy.isGermanLanguageOnlyRequest("Antworte auf Deutsch.")).isFalse();
        assertThat(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "", "de"))
                .isEqualTo(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "", "vi"));
    }

    @Test
    void orthographicCueMatchesGermanAndExcludesVietnameseAndRomanceDiaeresis() {
        for (String deText : List.of(
                "Wie hoch ist der Preis für die Aktivierung?",
                "Prüfen Sie die Einstellungen für Österreich",
                "Große Straße in München",
                "GROẞE Übersicht",
                "Gültigkeit des Pakets",
                "Günstige Tarife für die Schweiz",
                "Änderung der Verbindung")) {
            assertThat(GermanLanguage.hasOrthographicCue(deText)).as(deText).isTrue();
        }
        for (String nonDe : List.of(
                "đã", "mã", "rõ", "Đã kiểm tra mã QR rõ ràng",
                "pingüino", "vergüenza", "bilingüe", "ambigüité",
                "plain ascii text")) {
            assertThat(GermanLanguage.hasOrthographicCue(nonDe)).as(nonDe).isFalse();
        }
        assertThat(ReplyLanguagePolicy.detect("Đã kiểm tra mã QR rõ ràng")).isEqualTo("vi");
    }

    @Test
    void outputAssessmentAcceptsValidGermanAndRejectsForeignLeaks() {
        for (String valid : List.of(
                "Hallo",
                "Guten Tag",
                "Vielen Dank",
                "Einverstanden",
                "Alles klar",
                "Ja",
                "Nein",
                "Einstellungen",
                "Aktivierung",
                "Bitte öffnen Sie die Einstellungen und aktivieren Sie das Datenroaming.",
                "Die Straße kostet 25 CHF.",
                "Verfügbar für 7 Tage.")) {
            assertThat(OutputLanguageAssessment.assess(valid, de(), List.of()))
                    .as(valid).isEqualTo(OutputLanguageAssessment.Result.MATCH);
        }
        assertThat(OutputLanguageAssessment.assess(
                "Überprüfen Sie, ob Ihr Telefon mit eSIM kompatibel ist, indem Sie *#06# wählen, um die EID anzuzeigen.",
                de(), List.of()))
                .isNotEqualTo(OutputLanguageAssessment.Result.MISMATCH);

        for (String foreign : List.of(
                "Please open Settings on your phone.",
                "Veuillez ouvrir les réglages sur votre téléphone.",
                "Hãy mở Cài đặt và bật Chuyển vùng dữ liệu.",
                "Abre Ajustes y activa la itinerancia de datos.",
                "Abra as Definições e ative o Roaming de dados.",
                "Öffnen Sie die Einstellungen. Please enable Data Roaming.")) {
            assertThat(OutputLanguageAssessment.assess(foreign, de(), List.of()))
                    .as(foreign).isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        }
    }

    @Test
    void instructionIncludesFormalSieGlossaryAndAntiAssumptionRules() {
        String instruction = ReplyLanguagePolicy.instruction(de());
        assertThat(instruction).contains(
                "Sie-Form", "Einstellungen", "Mobilfunk", "Mobile Daten", "Datenoptionen",
                "Datenroaming", "Diese Leitung aktivieren", "Wechseln mobiler Daten erlauben",
                "Reise-eSIM", "Flugmodus", "eSIM hinzufügen", "QR-Code scannen",
                "Verbindungen", "SIM-Manager", "Mobile Netzwerke",
                "DE", "AT", "CH", "Deutschland", "Österreich", "Schweiz", "EUR", "CHF");
    }

    @Test
    void propertyBundlesAreUtf8WithoutBomAndHaveExactKeyParityWithFrench() throws Exception {
        for (String path : List.of(
                "/com/blueai/rag/chat/messages_de.properties",
                "/com/blueai/rag/chat/ui_terms_de.properties")) {
            try (InputStream stream = getClass().getResourceAsStream(path)) {
                assertThat(stream).as(path).isNotNull();
                byte[] bytes = stream.readAllBytes();
                assertThat(bytes.length).isGreaterThan(0);
                assertThat(bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF)
                        .as("No UTF-8 BOM in %s", path).isFalse();
            }
        }

        var frMessages = loadProps("/com/blueai/rag/chat/messages_fr.properties");
        var deMessages = loadProps("/com/blueai/rag/chat/messages_de.properties");
        assertThat(deMessages.keySet()).containsExactlyInAnyOrderElementsOf(frMessages.keySet()).hasSize(15);
        for (Object value : deMessages.values()) {
            assertThat(OutputLanguageAssessment.assess(value.toString(), de(), List.of()))
                    .as("messages_de value: %s", value).isEqualTo(OutputLanguageAssessment.Result.MATCH);
        }

        var frTerms = loadProps("/com/blueai/rag/chat/ui_terms_fr.properties");
        var deTerms = loadProps("/com/blueai/rag/chat/ui_terms_de.properties");
        assertThat(deTerms.keySet()).containsExactlyInAnyOrderElementsOf(frTerms.keySet()).hasSize(23);
    }

    @ParameterizedTest
    @ValueSource(strings = {"de", "de-AT", "de-CH", "de-DE"})
    void errorAliasesReturnIdenticalLocalizedGermanMessages(String locale) {
        assertThat(BilingualReplyService.localizedError("AI_TOKEN_QUOTA_EXHAUSTED", "orig", locale))
                .contains("Kontingents")
                .isEqualTo(BilingualReplyService.localizedError("AI_TOKEN_QUOTA_EXHAUSTED", "ignored", "de-DE"));
    }

    @Test
    void bilingualServiceHandlesBuiltInsQuantitiesHandoffAndDialogSnapshotFallback() {
        var completion = mock(RagCompletionClient.class);
        var replies = new BilingualReplyService(completion, new ObjectMapper());
        var dePinned = new ReplyLanguagePolicy.State("de-DE", true);

        assertThat(replies.localize("Xin chào! Mình có thể giúp gì cho bạn?", dePinned, false))
                .isEqualTo(ResourceBundle.getBundle("com.blueai.rag.chat.messages", Locale.GERMAN)
                        .getString("greeting"));
        assertThat(replies.localize("Bạn muốn hỏi về gói eSIM nào?", dePinned, false)).contains("Deutsch");

        String source = "Gói có 10 GB, 500 MB, 1 TB trong 7 ngày, 24 giờ, 2 tuần và 1 tháng với giá 100 CHF.";
        String validDe = "Das Paket umfasst 10 GB, 500 MB und 1 TB für 7 Tage, 24 Stunden, 2 Wochen und 1 Monat zum Preis von 100 CHF.";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + validDe + "\"}");
        assertThat(replies.localize(source, dePinned)).isEqualTo(validDe);

        String wrongUnits = "Das Paket umfasst 10 GB, 500 MB und 1 TB für 7 Tage, 24 Stunden, 2 Wochen und 1 Tag zum Preis von 100 CHF.";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + wrongUnits + "\"}");
        assertThatThrownBy(() -> replies.localize(source, dePinned)).isInstanceOf(ApiException.class);

        for (String alias : List.of("de", "de-AT", "de-CH")) {
            var node = new BotStudioDtos.DialogNodeInput(
                    "welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                    "Xin chào", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0,
                    DialogContextReusePolicy.NONE, null, null, null,
                    Map.of(alias, new BotStudioDtos.DialogReplyInput("Hallo, willkommen!", null, null)));
            var snapshot = new BotSnapshot(1, "bot", "owner", "Bot", "", 1, "vi", "Asia/Ho_Chi_Minh",
                    false, "", null, List.of(), List.of(), List.of(node));
            assertThat(replies.dialogSnapshot(snapshot, dePinned).dialogNodes().getFirst().responseText())
                    .as("alias %s", alias).isEqualTo("Hallo, willkommen!");
        }

        // Precedence: de-DE > de > de-AT > de-CH
        var multiNode = new BotStudioDtos.DialogNodeInput(
                "welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                "Xin chào", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0,
                DialogContextReusePolicy.NONE, null, null, null,
                Map.of(
                        "de-CH", new BotStudioDtos.DialogReplyInput("Grüezi", null, null),
                        "de-AT", new BotStudioDtos.DialogReplyInput("Servus", null, null),
                        "de", new BotStudioDtos.DialogReplyInput("Hallo de", null, null)));
        var multiSnap = new BotSnapshot(1, "bot", "owner", "Bot", "", 1, "vi", "Asia/Ho_Chi_Minh",
                false, "", null, List.of(), List.of(), List.of(multiNode));
        assertThat(replies.dialogSnapshot(multiSnap, dePinned).dialogNodes().getFirst().responseText())
                .isEqualTo("Hallo de");
    }

    @Test
    void groundedComposerUiTerminologyNetworkControlAdviceAndRagBuilderWorkForGerman() {
        var dePinned = new ReplyLanguagePolicy.State("de-DE", true);
        for (var reply : List.of(
                GroundedReplyComposer.safeFallback(dePinned),
                GroundedReplyComposer.insufficient(dePinned))) {
            assertThat(OutputLanguageAssessment.assess(reply.text(), dePinned, List.of()))
                    .isEqualTo(OutputLanguageAssessment.Result.MATCH);
        }

        String normalized = UiTerminology.normalize(
                "Öffnen Sie Cài đặt > Di động > Chuyển vùng dữ liệu sowie Kết nối > Quản lý SIM > Các mạng di động.",
                dePinned, List.of());
        assertThat(normalized).isEqualTo(
                "Öffnen Sie Einstellungen > Mobilfunk > Datenroaming sowie Verbindungen > SIM-Manager > Mobile Netzwerke.");

        assertThat(NetworkControlAdvice.conflatesControls(
                "Aktivieren Sie Datenroaming oder Wechseln mobiler Daten erlauben.")).isTrue();
        assertThat(NetworkControlAdvice.conflatesControls(
                "Aktivieren Sie Datenroaming beziehungsweise Wechseln mobiler Daten erlauben.")).isTrue();
        assertThat(NetworkControlAdvice.conflatesControls(
                "Aktivieren Sie Datenroaming. Dies unterscheidet sich von Wechseln mobiler Daten erlauben.")).isFalse();
        assertThat(NetworkControlAdvice.conflatesControls(
                "Aktivieren Sie Datenroaming; es ist nicht austauschbar mit Wechseln mobiler Daten erlauben.")).isFalse();

        var completion = mock(RagCompletionClient.class);
        when(completion.complete(anyList())).thenReturn("Aktivieren Sie Datenroaming oder Wechseln mobiler Daten erlauben.");
        var clarified = new GroundedReplyComposer(completion, new ObjectMapper())
                .compose(List.of(new LlmChatMessage("user", "Wie richte ich es ein?")), dePinned, List.of(
                        new RagSourceResponse("doc", "guide.txt", "c1", 1.0, "CHF 10", "USER_DOCUMENT", "READY")));
        assertThat(clarified.status()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        assertThat(OutputLanguageAssessment.assess(clarified.text(), dePinned, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MATCH);

        assertThat(RagChatReplyBuilder.orderSelectionRetrievalQuery("Ich möchte kaufen", dePinned))
                .contains("Kompatibilität eSIM", "EID");
    }

    @ParameterizedTest
    @CsvSource({"de", "de-DE", "de-AT", "de-CH"})
    void previewContextValidationAcceptsDeVariants(String locale) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            var ctx = new BotStudioDtos.PreviewContext(
                    null, null, null, Map.of(), null, Map.of(), null, locale, true);
            assertThat(validator.validate(ctx)).isEmpty();
        }
    }

    @Test
    void dialogMessagePolicyAndRuntimeServiceSupportGermanAndFoldSharpS() {
        var runtime = new DialogRuntimeService();
        var bot = new BotSnapshot(3, "bot", "owner", "Test", "", 1, "vi-VN", "Asia/Ho_Chi_Minh",
                true, "", null,
                List.of(new BotStudioDtos.IntentInput("consult", "Consult", List.of("große esim"))),
                List.of(new BotStudioDtos.EntityInput("country", "Country",
                        List.of(new BotStudioDtos.EntityValueInput("JP", List.of("japan"))))),
                List.of(new BotStudioDtos.DialogNodeInput("AskCountry", DialogNodeType.ROUTE, null, "consult", null, null,
                        "country", "Selected {{country}}", "Which country?", DialogNextStep.WAIT_FOR_REPLY,
                        null, null, 1, DialogContextReusePolicy.CONFIRMED_ONLY)));
        for (String greeting : List.of("Hallo", "Guten Morgen", "Guten Tag", "Guten Abend", "Servus", "Grüß Gott", "Grüezi")) {
            var res = runtime.evaluate(bot, null, greeting);
            assertThat(res.trace().route()).as("greeting %s", greeting).isNotEqualTo("CORE");
        }
        assertThat(runtime.evaluate(bot, null, "Antworte auf Deutsch").trace().route()).isNotEqualTo("CORE");
        assertThat(runtime.evaluate(bot, null, "Wie installiere ich meine eSIM auf dem iPhone?").trace().route()).isEqualTo("CORE");
        assertThat(runtime.evaluate(bot, null, "Ich brauche Hilfe funktioniert nicht kein Netz").trace().route()).isEqualTo("CORE");

        var hints = Map.of("country", new com.blueai.studio.service.DialogContextBridge.Suggestion("JP", "Linked session"));
        var offered = runtime.evaluate(bot, null, "grosse esim", hints);
        assertThat(offered.trace().route()).isEqualTo("CONTEXT_CONFIRMATION");

        for (String cancel : List.of("abbrechen", "abbruch", "neu starten", "neustarten", "von vorne")) {
            assertThat(runtime.evaluate(bot, offered.context(), cancel, hints).context().pendingEntity()).isNull();
        }
        for (String confirm : List.of("ja", "richtig", "stimmt", "genau", "einverstanden", "bestätigen", "bestaetigen", "alles klar")) {
            assertThat(runtime.evaluate(bot, offered.context(), confirm, hints).message()).isEqualTo("Selected JP");
        }
        for (String reject : List.of("nein", "falsch", "nicht richtig", "stimmt nicht", "nicht einverstanden")) {
            assertThat(runtime.evaluate(bot, offered.context(), reject, hints).message()).isEqualTo("Which country?");
        }
    }

    @Test
    void latinHolderPreservesEnglishDetectionForCognateInputs() {
        List<String> englishCognates = List.of(
                "QA connection isolation",
                "What mobile connectivity works best in Tokyo?",
                "Sign me up for the budget Tokyo connectivity option",
                "What is the maximal mobile budget plan option in this land?",
                "Fur coat in winter with data roaming",
                "Was it working for 1 tag on the mobile plan?");
        System.clearProperty(FLAG);
        for (String text : englishCognates) {
            assertThat(ReplyLanguagePolicy.detect(text)).as("de disabled: %s", text).isEqualTo("en");
        }
        System.setProperty(FLAG, "true");
        for (String text : englishCognates) {
            assertThat(ReplyLanguagePolicy.detect(text)).as("de enabled: %s", text).isEqualTo("en");
        }
        assertThat(ReplyLanguagePolicy.detect("Ich brauche eine günstige mobile Verbindung für Tokio")).isEqualTo("de-DE");
        assertThat(ReplyLanguagePolicy.detect("Je voudrais une connexion mobile économique pour Tokyo")).isEqualTo("fr-FR");
    }

    @Test
    void germanSwitchToItalianRespectsItalianFeatureFlag() {
        String itFlag = "blueai.chat.italian-enabled";
        String prevIt = System.getProperty(itFlag);
        System.clearProperty(itFlag);
        try {
            assertThat(ReplyLanguagePolicy.resolve("Antworte auf Italienisch", new ReplyLanguagePolicy.State("de-DE", true), List.of()).code())
                    .isEqualTo("de-DE");
            System.setProperty(itFlag, "true");
            assertThat(ReplyLanguagePolicy.resolve("Antworte auf Italienisch", new ReplyLanguagePolicy.State("de-DE", true), List.of()).code())
                    .isEqualTo("it-IT");
        } finally {
            if (prevIt == null) System.clearProperty(itFlag); else System.setProperty(itFlag, prevIt);
        }
    }

    private static Properties loadProps(String path) throws Exception {
        var props = new Properties();
        try (InputStream stream = GermanLanguageSupportTest.class.getResourceAsStream(path)) {
            assertThat(stream).as(path).isNotNull();
            props.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        return props;
    }
}
