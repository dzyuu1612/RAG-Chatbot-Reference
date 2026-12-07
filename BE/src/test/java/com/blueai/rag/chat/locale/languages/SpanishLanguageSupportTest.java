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
class SpanishLanguageSupportTest {
    private static final String FLAG = "blueai.chat.spanish-enabled";
    private String previous;

    private static ReplyLanguagePolicy.State es() {
        return new ReplyLanguagePolicy.State("es-ES", false);
    }

    @BeforeEach
    void enableSpanish() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @Test
    void featureFlagDefaultsToFalseAndCanonicalizesSpanishAliases() {
        System.clearProperty(FLAG);
        assertThat(ReplyLanguages.spanishEnabled()).isFalse();
        assertThat(ReplyLanguages.canonical("es")).isEqualTo("vi");
        assertThat(ReplyLanguages.canonical("es-419")).isEqualTo("vi");
        assertThat(ReplyLanguages.canonical("es-MX")).isEqualTo("vi");
        assertThat(ReplyLanguages.canonical("es-ES")).isEqualTo("vi");

        System.setProperty(FLAG, "true");
        assertThat(ReplyLanguages.spanishEnabled()).isTrue();
        for (String alias : List.of("es", "es-419", "es-MX", "es-ES")) {
            assertThat(ReplyLanguages.canonical(alias)).isEqualTo("es-ES");
            assertThat(ReplyLanguages.name(alias)).isEqualTo("Spanish");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "¿Cómo puedo instalar mi eSIM en iPhone?",
            "Necesito un paquete de datos ilimitado para mi viaje a Japón",
            "Quiero comprar una tarifa barata para dos semanas",
            "¡Hola! Tengo problemas con la itinerancia de datos",
            "¿Cuánto cuesta el mejor paquete disponible?",
            "Hola",
            "Buenos días",
            "Buenas tardes",
            "Buenas noches",
            "Qué tal",
            "Buenas"
    })
    void detectsSpanishQueriesAndGreetingsWithoutAi(String message) {
        assertThat(ReplyLanguagePolicy.resolve(message, null, List.of())).isEqualTo(es());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "7 días", "2 semanas", "1 mes", "10gb", "5 gigas",
            "Sí", "No", "Vale", "Gracias", "España", "Japón", "México",
            "iPhone 15", "JP-FIRST-86K"
    })
    void neutralSlotsKeepExistingConversationLanguage(String slot) {
        assertThat(ReplyLanguagePolicy.detect(slot)).isNull();
        var en = new ReplyLanguagePolicy.State("en", false);
        var fr = new ReplyLanguagePolicy.State("fr-FR", false);
        var es = new ReplyLanguagePolicy.State("es-ES", false);
        assertThat(ReplyLanguagePolicy.resolve(slot, en, List.of())).isEqualTo(en);
        assertThat(ReplyLanguagePolicy.resolve(slot, fr, List.of())).isEqualTo(fr);
        assertThat(ReplyLanguagePolicy.resolve(slot, es, List.of())).isEqualTo(es);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Answer in Spanish",
            "Please reply in Spanish",
            "Trả lời bằng tiếng Tây Ban Nha nhé",
            "Responde en español",
            "Habla en español",
            "En español por favor",
            "En castellano",
            "Cambia a español",
            "¿Puedes responder en español?"
    })
    void explicitSpanishRequestsPinEsEsAndRemainSticky(String request) {
        assertThat(ReplyLanguagePolicy.isSpanishLanguageOnlyRequest(request)).isTrue();
        var vi = new ReplyLanguagePolicy.State("vi", true);
        var pinned = ReplyLanguagePolicy.resolve(request, vi, List.of());
        assertThat(pinned).isEqualTo(new ReplyLanguagePolicy.State("es-ES", true));
        assertThat(ReplyLanguagePolicy.resolve("How do I enable roaming?", pinned, List.of())).isEqualTo(pinned);
        assertThat(ReplyLanguagePolicy.resolve("Vale", pinned, List.of())).isEqualTo(pinned);
    }

    @Test
    void spanishSwitchCommandsToAllSupportedLanguagesAndInlineSwitchWork() {
        var esPinned = new ReplyLanguagePolicy.State("es-ES", true);
        String ruFlag = "blueai.chat.russian-enabled";
        String thFlag = "blueai.chat.thai-enabled";
        String twFlag = "blueai.chat.traditional-chinese-enabled";
        String prevRu = System.getProperty(ruFlag);
        String prevTh = System.getProperty(thFlag);
        String prevTw = System.getProperty(twFlag);
        System.setProperty(ruFlag, "true");
        System.setProperty(thFlag, "true");
        System.setProperty(twFlag, "true");
        try {
            Map<String, String> switches = Map.of(
                    "Responde en inglés", "en",
                    "Habla en vietnamita por favor", "vi",
                    "Cambia a chino simplificado", "zh-CN",
                    "Responde en chino tradicional", "zh-TW",
                    "Habla en coreano", "ko-KR",
                    "Responde en japonés", "ja-JP",
                    "Cambia a francés", "fr-FR",
                    "Responde en ruso", "ru-RU",
                    "Habla en tailandés", "th-TH"
            );
            switches.forEach((cmd, expectedCode) -> {
                assertThat(ReplyLanguagePolicy.isSpanishLanguageOnlyRequest(cmd)).as(cmd).isTrue();
                assertThat(ReplyLanguagePolicy.resolve(cmd, esPinned, List.of()).code()).as(cmd).isEqualTo(expectedCode);
            });

            String inline = "Responde en español, ¿cómo instalo mi eSIM?";
            assertThat(ReplyLanguagePolicy.isSpanishLanguageOnlyRequest(inline)).isFalse();
            assertThat(ReplyLanguagePolicy.resolve(inline, new ReplyLanguagePolicy.State("en", true), List.of()))
                    .isEqualTo(esPinned);
        } finally {
            if (prevRu == null) System.clearProperty(ruFlag); else System.setProperty(ruFlag, prevRu);
            if (prevTh == null) System.clearProperty(thFlag); else System.setProperty(thFlag, prevTh);
            if (prevTw == null) System.clearProperty(twFlag); else System.setProperty(twFlag, prevTw);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "No en español",
            "Sin español",
            "No respondas en español",
            "No hables en español",
            "Please do not answer in Spanish",
            "¿Qué significa « Responde en español »?"
    })
    void negationsAndQuotesDoNotSwitchToSpanish(String message) {
        var en = new ReplyLanguagePolicy.State("en", true);
        assertThat(ReplyLanguagePolicy.isSpanishLanguageOnlyRequest(message)).isFalse();
        assertThat(ReplyLanguagePolicy.resolve(message, en, List.of())).isEqualTo(en);
    }

    @Test
    void disablingSpanishIgnoresAliasesAndPreferences() {
        var previousSpanish = new ReplyLanguagePolicy.State("es", true);
        var english = new ReplyLanguagePolicy.State("en", true);
        System.setProperty(FLAG, "false");
        assertThat(ReplyLanguagePolicy.detect("Hola")).isNull();
        assertThat(ReplyLanguagePolicy.detect("¿Cómo instalo mi eSIM en iPhone?")).isNull();
        assertThat(ReplyLanguagePolicy.detect("Necesito confirmar mi reserva por favor")).isNull();
        assertThat(ReplyLanguagePolicy.resolve("Spanish please", english, List.of())).isEqualTo(english);
        assertThat(ReplyLanguagePolicy.resolve("Responde en español.", english, List.of())).isEqualTo(english);
        assertThat(ReplyLanguagePolicy.resolve("Sí", previousSpanish, List.of()))
                .isEqualTo(new ReplyLanguagePolicy.State("vi", false));
        assertThat(ReplyLanguagePolicy.isSpanishLanguageOnlyRequest("Responde en español.")).isFalse();
        assertThat(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "", "es"))
                .isEqualTo(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "", "vi"));
    }

    @Test
    void outputAssessmentAcceptsValidSpanishAndRejectsForeignLeaks() {
        for (String valid : List.of(
                "Hola",
                "Gracias",
                "Buenos días",
                "De acuerdo",
                "Por favor, abre Ajustes y activa Itinerancia de datos.",
                "Añadir",
                "Señal")) {
            assertThat(OutputLanguageAssessment.assess(valid, es(), List.of()))
                    .as(valid).isEqualTo(OutputLanguageAssessment.Result.MATCH);
        }
        assertThat(OutputLanguageAssessment.assess(
                "Comprueba que tu dispositivo sea compatible con eSIM marcando *#06# para ver su EID.", es(), List.of()))
                .isNotEqualTo(OutputLanguageAssessment.Result.MISMATCH);

        for (String foreign : List.of(
                "Please open Settings on your phone.",
                "Veuillez ouvrir les réglages sur votre téléphone.",
                "Hãy mở Cài đặt và bật Chuyển vùng dữ liệu.",
                "Abre Ajustes. Please enable Data Roaming.")) {
            assertThat(OutputLanguageAssessment.assess(foreign, es(), List.of()))
                    .as(foreign).isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        }
    }

    @Test
    void instructionIncludesGlossaryAndAntiAssumptionRules() {
        String instruction = ReplyLanguagePolicy.instruction(es());
        assertThat(instruction).contains(
                "Ajustes", "Datos móviles", "Opciones de datos móviles", "Itinerancia de datos",
                "Activar esta línea", "Permitir cambio de datos móviles", "eSIM de viaje",
                "Modo avión", "Añadir eSIM", "Escanear código QR", "Conexiones",
                "Administrador de SIM", "Redes móviles", "ES", "MX", "EUR", "MXN");
    }

    @Test
    void propertyBundlesAreUtf8WithoutBomAndHaveExactKeyParityWithFrench() throws Exception {
        for (String path : List.of(
                "/com/blueai/rag/chat/messages_es.properties",
                "/com/blueai/rag/chat/ui_terms_es.properties")) {
            try (InputStream stream = getClass().getResourceAsStream(path)) {
                assertThat(stream).as(path).isNotNull();
                byte[] bytes = stream.readAllBytes();
                assertThat(bytes.length).isGreaterThan(0);
                assertThat(bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF)
                        .as("No UTF-8 BOM in %s", path).isFalse();
            }
        }

        var frMessages = loadProps("/com/blueai/rag/chat/messages_fr.properties");
        var esMessages = loadProps("/com/blueai/rag/chat/messages_es.properties");
        assertThat(esMessages.keySet()).containsExactlyInAnyOrderElementsOf(frMessages.keySet()).hasSize(15);
        for (Object value : esMessages.values()) {
            assertThat(OutputLanguageAssessment.assess(value.toString(), es(), List.of()))
                    .as("messages_es value: %s", value).isEqualTo(OutputLanguageAssessment.Result.MATCH);
        }

        var frTerms = loadProps("/com/blueai/rag/chat/ui_terms_fr.properties");
        var esTerms = loadProps("/com/blueai/rag/chat/ui_terms_es.properties");
        assertThat(esTerms.keySet()).containsExactlyInAnyOrderElementsOf(frTerms.keySet()).hasSize(23);
    }

    @ParameterizedTest
    @ValueSource(strings = {"es", "es-419", "es-MX", "es-ES"})
    void errorAliasesReturnIdenticalLocalizedSpanishMessages(String locale) {
        assertThat(BilingualReplyService.localizedError("AI_TOKEN_QUOTA_EXHAUSTED", "orig", locale))
                .contains("cuota")
                .isEqualTo(BilingualReplyService.localizedError("AI_TOKEN_QUOTA_EXHAUSTED", "ignored", "es-ES"));
    }

    @Test
    void bilingualServiceHandlesBuiltInsQuantitiesHandoffAndDialogSnapshotFallback() {
        var completion = mock(RagCompletionClient.class);
        var replies = new BilingualReplyService(completion, new ObjectMapper());
        var es = new ReplyLanguagePolicy.State("es-ES", true);

        assertThat(replies.localize("Xin chào! Mình có thể giúp gì cho bạn?", es, false))
                .isEqualTo(ResourceBundle.getBundle("com.blueai.rag.chat.messages", Locale.forLanguageTag("es-ES"))
                        .getString("greeting"));
        assertThat(replies.localize("Bạn muốn hỏi về gói eSIM nào?", es, false)).contains("español");

        String source = "Gói có 10 GB, 500 MB, 1 TB trong 7 ngày, 24 giờ, 2 tuần và 3 tháng.";
        String validEs = "El paquete incluye 10 GB, 500 MB y 1 TB durante 7 días, 24 horas, 2 semanas y 3 meses.";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + validEs + "\"}");
        assertThat(replies.localize(source, es)).isEqualTo(validEs);

        String wrongUnits = "El paquete incluye 10 GB, 500 MB y 1 TB durante 7 días, 24 horas, 2 semanas y 3 días.";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + wrongUnits + "\"}");
        assertThatThrownBy(() -> replies.localize(source, es)).isInstanceOf(ApiException.class);

        var node = new BotStudioDtos.DialogNodeInput(
                "welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                "Xin chào", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0,
                DialogContextReusePolicy.NONE, null, null, null,
                Map.of("es", new BotStudioDtos.DialogReplyInput("¡Hola, bienvenido!", null, null)));
        var snapshot = new BotSnapshot(1, "bot", "owner", "Bot", "", 1, "vi", "Asia/Ho_Chi_Minh",
                false, "", null, List.of(), List.of(), List.of(node));
        assertThat(replies.dialogSnapshot(snapshot, es).dialogNodes().getFirst().responseText())
                .isEqualTo("¡Hola, bienvenido!");

        var latamNode = new BotStudioDtos.DialogNodeInput(
                "welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                "Xin chào", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0,
                DialogContextReusePolicy.NONE, null, null, null,
                Map.of("es-419", new BotStudioDtos.DialogReplyInput("¡Hola LatAm!", null, null)));
        var latamSnapshot = new BotSnapshot(1, "bot", "owner", "Bot", "", 1, "vi", "Asia/Ho_Chi_Minh",
                false, "", null, List.of(), List.of(), List.of(latamNode));
        assertThat(replies.dialogSnapshot(latamSnapshot, es).dialogNodes().getFirst().responseText())
                .isEqualTo("¡Hola LatAm!");

        var mxNode = new BotStudioDtos.DialogNodeInput(
                "welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                "Xin chào", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0,
                DialogContextReusePolicy.NONE, null, null, null,
                Map.of("es-MX", new BotStudioDtos.DialogReplyInput("¡Hola México!", null, null)));
        var mxSnapshot = new BotSnapshot(1, "bot", "owner", "Bot", "", 1, "vi", "Asia/Ho_Chi_Minh",
                false, "", null, List.of(), List.of(), List.of(mxNode));
        assertThat(replies.dialogSnapshot(mxSnapshot, es).dialogNodes().getFirst().responseText())
                .isEqualTo("¡Hola México!");
    }

    @Test
    void groundedComposerUiTerminologyNetworkControlAdviceAndRagBuilderWorkForSpanish() {
        var es = new ReplyLanguagePolicy.State("es-ES", true);
        for (var reply : List.of(
                GroundedReplyComposer.safeFallback(es),
                GroundedReplyComposer.insufficient(es))) {
            assertThat(OutputLanguageAssessment.assess(reply.text(), es, List.of()))
                    .isEqualTo(OutputLanguageAssessment.Result.MATCH);
        }

        String normalized = UiTerminology.normalize(
                "Abre Cài đặt > Di động > Chuyển vùng dữ liệu y también Kết nối > Quản lý SIM > Các mạng di động.",
                es, List.of());
        assertThat(normalized).isEqualTo(
                "Abre Ajustes > Datos móviles > Itinerancia de datos y también Conexiones > Administrador de SIM > Redes móviles.");

        assertThat(NetworkControlAdvice.conflatesControls(
                "Activa itinerancia de datos o permitir cambio de datos móviles.")).isTrue();
        assertThat(NetworkControlAdvice.conflatesControls(
                "Activa itinerancia de datos. Esto es diferente de permitir cambio de datos móviles.")).isFalse();
        assertThat(NetworkControlAdvice.conflatesControls(
                "Activa itinerancia de datos; no son intercambiables con permitir cambio de datos móviles.")).isFalse();

        var completion = mock(RagCompletionClient.class);
        when(completion.complete(anyList())).thenReturn("Activa itinerancia de datos o permitir cambio de datos móviles.");
        var clarified = new GroundedReplyComposer(completion, new ObjectMapper())
                .compose(List.of(new LlmChatMessage("user", "¿Cómo lo configuro?")), es, List.of(
                        new RagSourceResponse("doc", "guide.txt", "c1", 1.0, "EUR 10", "USER_DOCUMENT", "READY")));
        assertThat(clarified.status()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        assertThat(OutputLanguageAssessment.assess(clarified.text(), es, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MATCH);

        assertThat(RagChatReplyBuilder.orderSelectionRetrievalQuery("Quiero comprar", es))
                .contains("compatibilidad eSIM", "EID");
    }

    @ParameterizedTest
    @CsvSource({"es", "es-ES"})
    void previewContextValidationAcceptsEsAndEsEs(String locale) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            var ctx = new BotStudioDtos.PreviewContext(
                    null, null, null, Map.of(), null, Map.of(), null, locale, true);
            assertThat(validator.validate(ctx)).isEmpty();
        }
    }

    @Test
    void dialogMessagePolicyAndRuntimeServiceSupportSpanish() {
        var runtime = new DialogRuntimeService();
        var bot = new BotSnapshot(3, "bot", "owner", "Test", "", 1, "vi-VN", "Asia/Ho_Chi_Minh",
                true, "", null,
                List.of(new BotStudioDtos.IntentInput("consult", "Consult", List.of("quiero esim"))),
                List.of(new BotStudioDtos.EntityInput("country", "Country",
                        List.of(new BotStudioDtos.EntityValueInput("JP", List.of("japon"))))),
                List.of(new BotStudioDtos.DialogNodeInput("AskCountry", DialogNodeType.ROUTE, null, "consult", null, null,
                        "country", "Selected {{country}}", "Which country?", DialogNextStep.WAIT_FOR_REPLY,
                        null, null, 1, DialogContextReusePolicy.CONFIRMED_ONLY)));
        for (String greeting : List.of("Hola", "Buenos días", "Buenas tardes", "Buenas noches", "Qué tal", "Buenas")) {
            var res = runtime.evaluate(bot, null, greeting);
            assertThat(res.trace().route()).as("greeting %s", greeting).isNotEqualTo("CORE");
        }
        assertThat(runtime.evaluate(bot, null, "Responde en español").trace().route()).isNotEqualTo("CORE");
        assertThat(runtime.evaluate(bot, null, "¿Cómo instalo mi eSIM en iPhone?").trace().route()).isEqualTo("CORE");
        assertThat(runtime.evaluate(bot, null, "Necesito ayuda no funciona sin señal").trace().route()).isEqualTo("CORE");

        var hints = Map.of("country", new com.blueai.studio.service.DialogContextBridge.Suggestion("JP", "Linked session"));
        var offered = runtime.evaluate(bot, null, "quiero esim", hints);
        assertThat(offered.trace().route()).isEqualTo("CONTEXT_CONFIRMATION");

        for (String cancel : List.of("cancelar", "reiniciar", "empezar de nuevo")) {
            assertThat(runtime.evaluate(bot, offered.context(), cancel, hints).context().pendingEntity()).isNull();
        }
        for (String confirm : List.of("sí", "correcto", "confirmar", "de acuerdo", "vale", "exacto")) {
            assertThat(runtime.evaluate(bot, offered.context(), confirm, hints).message()).isEqualTo("Selected JP");
        }
        for (String reject : List.of("no", "no es correcto", "incorrecto", "no estoy de acuerdo")) {
            assertThat(runtime.evaluate(bot, offered.context(), reject, hints).message()).isEqualTo("Which country?");
        }
    }

    @Test
    void latinHolderPreservesEnglishDetectionForCognateInputs() {
        List<String> englishCognates = List.of(
                "QA connection isolation",
                "What mobile connectivity works best in Tokyo?",
                "Sign me up for the budget Tokyo connectivity option");
        System.clearProperty("blueai.chat.spanish-enabled");
        for (String text : englishCognates) {
            assertThat(ReplyLanguagePolicy.detect(text)).as("es disabled: %s", text).isEqualTo("en");
        }
        System.setProperty("blueai.chat.spanish-enabled", "true");
        for (String text : englishCognates) {
            assertThat(ReplyLanguagePolicy.detect(text)).as("es enabled: %s", text).isEqualTo("en");
        }
        assertThat(ReplyLanguagePolicy.detect("Necesito conectividad móvil económica para Tokio")).isEqualTo("es-ES");
        assertThat(ReplyLanguagePolicy.detect("Je voudrais une connexion mobile économique pour Tokyo")).isEqualTo("fr-FR");
    }

    @Test
    void spanishAndPortugueseShortTokensAndDistinctCuesStayIsolated() {
        String ptFlag = "blueai.chat.portuguese-enabled";
        String prevPt = System.getProperty(ptFlag);
        System.setProperty(ptFlag, "true");
        try {
            assertThat(SpanishLanguage.countDistinctCues(java.util.Set.of("dias", "para", "viajar", "comprar", "funciona"))).isZero();
            assertThat(OutputLanguageAssessment.assess("Por favor, abre Ajustes.", es(), List.of()))
                    .isEqualTo(OutputLanguageAssessment.Result.MATCH);
            assertThat(OutputLanguageAssessment.assess(
                    "Ha llegado al final de esta lista. Indique un destino, una duración o un presupuesto para filtrar.",
                    es(), List.of()))
                    .isEqualTo(OutputLanguageAssessment.Result.MATCH);
            assertThat(OutputLanguageAssessment.assess("Por favor, abra as Definições.", new ReplyLanguagePolicy.State("pt-PT", false), List.of()))
                    .isEqualTo(OutputLanguageAssessment.Result.MATCH);
            assertThat(ReplyLanguagePolicy.detect("Quero comprar um plano barato para viajar")).isEqualTo("pt-PT");
            assertThat(ReplyLanguagePolicy.detect("Quiero comprar una tarifa barata para viajar")).isEqualTo("es-ES");
            assertThat(ReplyLanguagePolicy.resolve("Responde en portugués", new ReplyLanguagePolicy.State("es-ES", true), List.of()).code())
                    .isEqualTo("pt-PT");
        } finally {
            if (prevPt == null) System.clearProperty(ptFlag); else System.setProperty(ptFlag, prevPt);
        }
    }

    @Test
    void spanishSwitchToGermanRespectsGermanFeatureFlag() {
        String deFlag = "blueai.chat.german-enabled";
        String prevDe = System.getProperty(deFlag);
        System.clearProperty(deFlag);
        try {
            assertThat(ReplyLanguagePolicy.resolve("Responde en alemán", new ReplyLanguagePolicy.State("es-ES", true), List.of()).code())
                    .isEqualTo("es-ES");
            System.setProperty(deFlag, "true");
            assertThat(ReplyLanguagePolicy.resolve("Responde en alemán", new ReplyLanguagePolicy.State("es-ES", true), List.of()).code())
                    .isEqualTo("de-DE");
        } finally {
            if (prevDe == null) System.clearProperty(deFlag); else System.setProperty(deFlag, prevDe);
        }
    }

    @Test
    void spanishSwitchToItalianRespectsItalianFeatureFlag() {
        String itFlag = "blueai.chat.italian-enabled";
        String prevIt = System.getProperty(itFlag);
        System.clearProperty(itFlag);
        try {
            assertThat(ReplyLanguagePolicy.resolve("Responde en italiano", new ReplyLanguagePolicy.State("es-ES", true), List.of()).code())
                    .isEqualTo("es-ES");
            System.setProperty(itFlag, "true");
            assertThat(ReplyLanguagePolicy.resolve("Responde en italiano", new ReplyLanguagePolicy.State("es-ES", true), List.of()).code())
                    .isEqualTo("it-IT");
        } finally {
            if (prevIt == null) System.clearProperty(itFlag); else System.setProperty(itFlag, prevIt);
        }
    }

    private static Properties loadProps(String path) throws Exception {
        var props = new Properties();
        try (InputStream stream = SpanishLanguageSupportTest.class.getResourceAsStream(path)) {
            assertThat(stream).as(path).isNotNull();
            props.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        return props;
    }
}
