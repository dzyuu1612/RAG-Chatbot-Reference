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
class PortugueseLanguageSupportTest {
    private static final String FLAG = "blueai.chat.portuguese-enabled";
    private String previous;

    private static ReplyLanguagePolicy.State pt() {
        return new ReplyLanguagePolicy.State("pt-PT", false);
    }

    @BeforeEach
    void enablePortuguese() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @Test
    void featureFlagDefaultsToFalseAndCanonicalizesPortugueseAliases() {
        System.clearProperty(FLAG);
        assertThat(ReplyLanguages.portugueseEnabled()).isFalse();
        assertThat(ReplyLanguages.canonical("pt")).isEqualTo("vi");
        assertThat(ReplyLanguages.canonical("pt-BR")).isEqualTo("vi");
        assertThat(ReplyLanguages.canonical("pt-PT")).isEqualTo("vi");

        System.setProperty(FLAG, "true");
        assertThat(ReplyLanguages.portugueseEnabled()).isTrue();
        for (String alias : List.of("pt", "pt-BR", "pt-PT")) {
            assertThat(ReplyLanguages.canonical(alias)).isEqualTo("pt-PT");
            assertThat(ReplyLanguages.name(alias)).isEqualTo("Portuguese");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Como posso instalar o meu eSIM no iPhone?",
            "Preciso de um pacote de dados ilimitado para a minha viagem ao Japão",
            "Quero comprar um plano barato para duas semanas",
            "Olá! Tenho problemas com o roaming de dados",
            "Quanto custa o melhor pacote disponível?",
            "Olá",
            "Oi",
            "Bom dia",
            "Boa tarde",
            "Boa noite",
            "Tudo bem"
    })
    void detectsPortugueseQueriesAndGreetingsWithoutAi(String message) {
        assertThat(ReplyLanguagePolicy.resolve(message, null, List.of())).isEqualTo(pt());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "7 dias", "2 semanas", "1 mês", "10gb", "5 gigas", "20 eur", "100 brl",
            "Sim", "Não", "Obrigado", "Obrigada", "De acordo",
            "Portugal", "Brasil", "Japão", "Vietname", "Suíça",
            "iPhone 15", "JP-FIRST-86K"
    })
    void neutralSlotsKeepExistingConversationLanguage(String slot) {
        assertThat(ReplyLanguagePolicy.detect(slot)).isNull();
        var en = new ReplyLanguagePolicy.State("en", false);
        var fr = new ReplyLanguagePolicy.State("fr-FR", false);
        var es = new ReplyLanguagePolicy.State("es-ES", false);
        var pt = new ReplyLanguagePolicy.State("pt-PT", false);
        assertThat(ReplyLanguagePolicy.resolve(slot, en, List.of())).isEqualTo(en);
        assertThat(ReplyLanguagePolicy.resolve(slot, fr, List.of())).isEqualTo(fr);
        assertThat(ReplyLanguagePolicy.resolve(slot, es, List.of())).isEqualTo(es);
        assertThat(ReplyLanguagePolicy.resolve(slot, pt, List.of())).isEqualTo(pt);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Answer in Portuguese",
            "Trả lời bằng tiếng Bồ Đào Nha",
            "En portugais",
            "En portugués",
            "Responde em português",
            "Fala em português",
            "Em português por favor",
            "Muda para português",
            "Português",
            "Portugues"
    })
    void explicitPortugueseRequestsPinPtPtAndRemainSticky(String request) {
        assertThat(ReplyLanguagePolicy.isPortugueseLanguageOnlyRequest(request)).isTrue();
        var vi = new ReplyLanguagePolicy.State("vi", true);
        var pinned = ReplyLanguagePolicy.resolve(request, vi, List.of());
        assertThat(pinned).isEqualTo(new ReplyLanguagePolicy.State("pt-PT", true));
        assertThat(ReplyLanguagePolicy.resolve("How do I enable roaming?", pinned, List.of())).isEqualTo(pinned);
        assertThat(ReplyLanguagePolicy.resolve("Obrigado", pinned, List.of())).isEqualTo(pinned);
    }

    @Test
    void portugueseSwitchCommandsToAllSupportedLanguagesAndInlineSwitchWork() {
        var ptPinned = new ReplyLanguagePolicy.State("pt-PT", true);
        String ruFlag = "blueai.chat.russian-enabled";
        String thFlag = "blueai.chat.thai-enabled";
        String twFlag = "blueai.chat.traditional-chinese-enabled";
        String esFlag = "blueai.chat.spanish-enabled";
        String prevRu = System.getProperty(ruFlag);
        String prevTh = System.getProperty(thFlag);
        String prevTw = System.getProperty(twFlag);
        String prevEs = System.getProperty(esFlag);
        System.setProperty(ruFlag, "true");
        System.setProperty(thFlag, "true");
        System.setProperty(twFlag, "true");
        System.setProperty(esFlag, "true");
        try {
            Map<String, String> switches = Map.ofEntries(
                    Map.entry("Responde em inglês", "en"),
                    Map.entry("Fala em vietnamita por favor", "vi"),
                    Map.entry("Muda para chinês simplificado", "zh-CN"),
                    Map.entry("Responde em chinês tradicional", "zh-TW"),
                    Map.entry("Fala em coreano", "ko-KR"),
                    Map.entry("Responde em japonês", "ja-JP"),
                    Map.entry("Muda para francês", "fr-FR"),
                    Map.entry("Responde em russo", "ru-RU"),
                    Map.entry("Fala em tailandês", "th-TH"),
                    Map.entry("Responde em espanhol", "es-ES"),
                    Map.entry("Muda para castelhano", "es-ES")
            );
            switches.forEach((cmd, expectedCode) -> {
                assertThat(ReplyLanguagePolicy.isPortugueseLanguageOnlyRequest(cmd)).as(cmd).isTrue();
                assertThat(ReplyLanguagePolicy.resolve(cmd, ptPinned, List.of()).code()).as(cmd).isEqualTo(expectedCode);
            });

            String inline = "Responde em português, como instalo o meu eSIM?";
            assertThat(ReplyLanguagePolicy.isPortugueseLanguageOnlyRequest(inline)).isFalse();
            assertThat(ReplyLanguagePolicy.resolve(inline, new ReplyLanguagePolicy.State("en", true), List.of()))
                    .isEqualTo(ptPinned);
        } finally {
            if (prevRu == null) System.clearProperty(ruFlag); else System.setProperty(ruFlag, prevRu);
            if (prevTh == null) System.clearProperty(thFlag); else System.setProperty(thFlag, prevTh);
            if (prevTw == null) System.clearProperty(twFlag); else System.setProperty(twFlag, prevTw);
            if (prevEs == null) System.clearProperty(esFlag); else System.setProperty(esFlag, prevEs);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Não em português",
            "Sem português",
            "Não respondas em português",
            "Não fales em português",
            "Not Portuguese",
            "Please do not answer in Portuguese",
            "Không tiếng Bồ Đào Nha",
            "O que significa « Responde em português »?"
    })
    void negationsAndQuotesDoNotSwitchToPortuguese(String message) {
        var en = new ReplyLanguagePolicy.State("en", true);
        assertThat(ReplyLanguagePolicy.isPortugueseLanguageOnlyRequest(message)).isFalse();
        assertThat(ReplyLanguagePolicy.resolve(message, en, List.of())).isEqualTo(en);
    }

    @Test
    void disablingPortugueseIgnoresAliasesAndPreferences() {
        var previousPortuguese = new ReplyLanguagePolicy.State("pt", true);
        var english = new ReplyLanguagePolicy.State("en", true);
        System.setProperty(FLAG, "false");
        assertThat(ReplyLanguagePolicy.detect("Olá")).isNull();
        assertThat(ReplyLanguagePolicy.detect("Como instalo o meu eSIM no iPhone?")).isNull();
        assertThat(ReplyLanguagePolicy.detect("Preciso de confirmar a minha reserva por favor")).isNull();
        assertThat(ReplyLanguagePolicy.resolve("Portuguese please", english, List.of())).isEqualTo(english);
        assertThat(ReplyLanguagePolicy.resolve("Responde em português.", english, List.of())).isEqualTo(english);
        assertThat(ReplyLanguagePolicy.resolve("Sim", previousPortuguese, List.of()))
                .isEqualTo(new ReplyLanguagePolicy.State("vi", false));
        assertThat(ReplyLanguagePolicy.isPortugueseLanguageOnlyRequest("Responde em português.")).isFalse();
        assertThat(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "", "pt"))
                .isEqualTo(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "", "vi"));
    }

    @Test
    void orthographicCueMatchesPortugueseAndNeverFalsePositivesOnVietnameseOrFrench() {
        for (String ptText : List.of(
                "Qual é o preço da ativação?",
                "Verifique as definições de ligação",
                "Não temos ligação neste avião",
                "Opções de configuração no Japão e na França",
                "Cartão para o Vietnã e a Suíça",
                "Orçamento de duração do pacote")) {
            assertThat(PortugueseLanguage.hasPortugueseOrthographicCue(ptText)).as(ptText).isTrue();
        }
        for (String nonPt : List.of(
                "đã", "mã", "rõ", "Đã kiểm tra mã QR rõ ràng",
                "ça va", "français", "garçon", "plain text")) {
            assertThat(PortugueseLanguage.hasPortugueseOrthographicCue(nonPt)).as(nonPt).isFalse();
        }
        assertThat(ReplyLanguagePolicy.detect("Đã kiểm tra mã QR rõ ràng")).isEqualTo("vi");
    }

    @Test
    void spanishAndPortugueseDoNotCollideWhenBothEnabled() {
        String esFlag = "blueai.chat.spanish-enabled";
        String prevEs = System.getProperty(esFlag);
        System.setProperty(esFlag, "true");
        try {
            for (String ptText : List.of(
                    "Quero comprar um plano barato para viajar",
                    "Como faço para ativar o eSIM?",
                    "Preciso de cobertura para viajar duas semanas",
                    "Quanto custa um pacote de dados para o Japão?")) {
                assertThat(ReplyLanguagePolicy.detect(ptText)).as("PT: %s", ptText).isEqualTo("pt-PT");
            }
            for (String esText : List.of(
                    "Quiero comprar una tarifa barata para viajar",
                    "¿Cómo puedo instalar mi eSIM en iPhone?",
                    "Necesito cobertura para viajar dos semanas",
                    "¿Cuánto cuesta un paquete de datos para Japón?",
                    "Ha llegado al final de esta lista. Indique un destino, una duración o un presupuesto para filtrar.")) {
                assertThat(ReplyLanguagePolicy.detect(esText)).as("ES: %s", esText).isEqualTo("es-ES");
            }
            assertThat(OutputLanguageAssessment.assess(
                    "Ha llegado al final de esta lista. Indique un destino, una duración o un presupuesto para filtrar.",
                    new ReplyLanguagePolicy.State("es-ES", false), List.of()))
                    .isEqualTo(OutputLanguageAssessment.Result.MATCH);
            assertThat(OutputLanguageAssessment.assess(
                    "Ha llegado al final de esta lista. Indique un destino, una duración o un presupuesto para filtrar.",
                    pt(), List.of()))
                    .isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        } finally {
            if (prevEs == null) System.clearProperty(esFlag); else System.setProperty(esFlag, prevEs);
        }
    }

    @Test
    void outputAssessmentAcceptsValidPortugueseAndRejectsForeignLeaks() {
        for (String valid : List.of(
                "Olá",
                "Oi",
                "Obrigado",
                "Obrigada",
                "Bom dia",
                "Boa tarde",
                "Boa noite",
                "De acordo",
                "Por favor",
                "Por favor, abra as Definições e ative o Roaming de dados.",
                "Ativação",
                "Definições")) {
            assertThat(OutputLanguageAssessment.assess(valid, pt(), List.of()))
                    .as(valid).isEqualTo(OutputLanguageAssessment.Result.MATCH);
        }
        assertThat(OutputLanguageAssessment.assess(
                "Verifique se o seu telemóvel é compatível com eSIM marcando *#06# para ver o EID.", pt(), List.of()))
                .isNotEqualTo(OutputLanguageAssessment.Result.MISMATCH);

        for (String foreign : List.of(
                "Please open Settings on your phone.",
                "Veuillez ouvrir les réglages sur votre téléphone.",
                "Hãy mở Cài đặt và bật Chuyển vùng dữ liệu.",
                "Abre Ajustes y activa la itinerancia de datos.",
                "Abra as Definições. Please enable Data Roaming.")) {
            assertThat(OutputLanguageAssessment.assess(foreign, pt(), List.of()))
                    .as(foreign).isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        }
    }

    @Test
    void instructionIncludesGlossaryAndAntiAssumptionRules() {
        String instruction = ReplyLanguagePolicy.instruction(pt());
        assertThat(instruction).contains(
                "Definições / Configurações", "Dados móveis / Celular", "Roaming de dados",
                "Ativar esta linha", "Permitir alternância de dados móveis", "eSIM de viagem",
                "Modo de avião", "Adicionar eSIM", "Ler código QR", "Ligações / Conexões",
                "Gestor de SIM", "Redes móveis", "PT", "BR", "Portugal", "Brasil", "EUR", "BRL");
    }

    @Test
    void propertyBundlesAreUtf8WithoutBomAndHaveExactKeyParityWithFrench() throws Exception {
        for (String path : List.of(
                "/com/blueai/rag/chat/messages_pt.properties",
                "/com/blueai/rag/chat/ui_terms_pt.properties")) {
            try (InputStream stream = getClass().getResourceAsStream(path)) {
                assertThat(stream).as(path).isNotNull();
                byte[] bytes = stream.readAllBytes();
                assertThat(bytes.length).isGreaterThan(0);
                assertThat(bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF)
                        .as("No UTF-8 BOM in %s", path).isFalse();
            }
        }

        var frMessages = loadProps("/com/blueai/rag/chat/messages_fr.properties");
        var ptMessages = loadProps("/com/blueai/rag/chat/messages_pt.properties");
        assertThat(ptMessages.keySet()).containsExactlyInAnyOrderElementsOf(frMessages.keySet()).hasSize(15);
        for (Object value : ptMessages.values()) {
            assertThat(OutputLanguageAssessment.assess(value.toString(), pt(), List.of()))
                    .as("messages_pt value: %s", value).isEqualTo(OutputLanguageAssessment.Result.MATCH);
        }

        var frTerms = loadProps("/com/blueai/rag/chat/ui_terms_fr.properties");
        var ptTerms = loadProps("/com/blueai/rag/chat/ui_terms_pt.properties");
        assertThat(ptTerms.keySet()).containsExactlyInAnyOrderElementsOf(frTerms.keySet()).hasSize(23);
    }

    @ParameterizedTest
    @ValueSource(strings = {"pt", "pt-BR", "pt-PT"})
    void errorAliasesReturnIdenticalLocalizedPortugueseMessages(String locale) {
        assertThat(BilingualReplyService.localizedError("AI_TOKEN_QUOTA_EXHAUSTED", "orig", locale))
                .contains("quota")
                .isEqualTo(BilingualReplyService.localizedError("AI_TOKEN_QUOTA_EXHAUSTED", "ignored", "pt-PT"));
    }

    @Test
    void bilingualServiceHandlesBuiltInsQuantitiesHandoffAndDialogSnapshotFallback() {
        var completion = mock(RagCompletionClient.class);
        var replies = new BilingualReplyService(completion, new ObjectMapper());
        var pt = new ReplyLanguagePolicy.State("pt-PT", true);

        assertThat(replies.localize("Xin chào! Mình có thể giúp gì cho bạn?", pt, false))
                .isEqualTo(ResourceBundle.getBundle("com.blueai.rag.chat.messages", Locale.forLanguageTag("pt-PT"))
                        .getString("greeting"));
        assertThat(replies.localize("Bạn muốn hỏi về gói eSIM nào?", pt, false)).contains("português");

        String source = "Gói có 10 GB, 500 MB, 1 TB trong 7 ngày, 24 giờ, 2 tuần và 1 tháng với giá 100 BRL (R$ 100).";
        String validPt = "O pacote inclui 10 GB, 500 MB e 1 TB durante 7 dias, 24 horas, 2 semanas e 1 mês por 100 BRL (R$ 100).";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + validPt + "\"}");
        assertThat(replies.localize(source, pt)).isEqualTo(validPt);

        String wrongUnits = "O pacote inclui 10 GB, 500 MB e 1 TB durante 7 dias, 24 horas, 2 semanas e 1 dia por 100 BRL (R$ 100).";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + wrongUnits + "\"}");
        assertThatThrownBy(() -> replies.localize(source, pt)).isInstanceOf(ApiException.class);

        for (String alias : List.of("pt", "pt-BR")) {
            var node = new BotStudioDtos.DialogNodeInput(
                    "welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                    "Xin chào", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0,
                    DialogContextReusePolicy.NONE, null, null, null,
                    Map.of(alias, new BotStudioDtos.DialogReplyInput("Olá, bem-vindo!", null, null)));
            var snapshot = new BotSnapshot(1, "bot", "owner", "Bot", "", 1, "vi", "Asia/Ho_Chi_Minh",
                    false, "", null, List.of(), List.of(), List.of(node));
            assertThat(replies.dialogSnapshot(snapshot, pt).dialogNodes().getFirst().responseText())
                    .as("alias %s", alias).isEqualTo("Olá, bem-vindo!");
        }
    }

    @Test
    void groundedComposerUiTerminologyNetworkControlAdviceAndRagBuilderWorkForPortuguese() {
        var pt = new ReplyLanguagePolicy.State("pt-PT", true);
        for (var reply : List.of(
                GroundedReplyComposer.safeFallback(pt),
                GroundedReplyComposer.insufficient(pt))) {
            assertThat(OutputLanguageAssessment.assess(reply.text(), pt, List.of()))
                    .isEqualTo(OutputLanguageAssessment.Result.MATCH);
        }

        String normalized = UiTerminology.normalize(
                "Abra Cài đặt > Di động > Chuyển vùng dữ liệu e também Kết nối > Quản lý SIM > Các mạng di động.",
                pt, List.of());
        assertThat(normalized).isEqualTo(
                "Abra Definições > Dados móveis > Roaming de dados e também Ligações > Gestor de SIM > Redes móveis.");

        assertThat(NetworkControlAdvice.conflatesControls(
                "Ative o roaming de dados ou permitir alternância de dados móveis.")).isTrue();
        assertThat(NetworkControlAdvice.conflatesControls(
                "Ative o roaming de dados ou permitir comutação de dados móveis.")).isTrue();
        assertThat(NetworkControlAdvice.conflatesControls(
                "Ative o roaming de dados ou permitir troca de dados móveis.")).isTrue();
        assertThat(NetworkControlAdvice.conflatesControls(
                "Ative o roaming de dados. Isto é diferente de permitir alternância de dados móveis.")).isFalse();
        assertThat(NetworkControlAdvice.conflatesControls(
                "Ative o roaming de dados; não são intercambiáveis com permitir alternância de dados móveis.")).isFalse();

        var completion = mock(RagCompletionClient.class);
        when(completion.complete(anyList())).thenReturn("Ative o roaming de dados ou permitir alternância de dados móveis.");
        var clarified = new GroundedReplyComposer(completion, new ObjectMapper())
                .compose(List.of(new LlmChatMessage("user", "Como configuro?")), pt, List.of(
                        new RagSourceResponse("doc", "guide.txt", "c1", 1.0, "EUR 10", "USER_DOCUMENT", "READY")));
        assertThat(clarified.status()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        assertThat(OutputLanguageAssessment.assess(clarified.text(), pt, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MATCH);

        assertThat(RagChatReplyBuilder.orderSelectionRetrievalQuery("Quero comprar", pt))
                .contains("compatibilidade eSIM", "EID");
    }

    @ParameterizedTest
    @CsvSource({"pt", "pt-PT", "pt-BR"})
    void previewContextValidationAcceptsPtPtPtAndPtBr(String locale) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            var ctx = new BotStudioDtos.PreviewContext(
                    null, null, null, Map.of(), null, Map.of(), null, locale, true);
            assertThat(validator.validate(ctx)).isEmpty();
        }
    }

    @Test
    void dialogMessagePolicyAndRuntimeServiceSupportPortuguese() {
        var runtime = new DialogRuntimeService();
        var bot = new BotSnapshot(3, "bot", "owner", "Test", "", 1, "vi-VN", "Asia/Ho_Chi_Minh",
                true, "", null,
                List.of(new BotStudioDtos.IntentInput("consult", "Consult", List.of("quero esim"))),
                List.of(new BotStudioDtos.EntityInput("country", "Country",
                        List.of(new BotStudioDtos.EntityValueInput("JP", List.of("japao"))))),
                List.of(new BotStudioDtos.DialogNodeInput("AskCountry", DialogNodeType.ROUTE, null, "consult", null, null,
                        "country", "Selected {{country}}", "Which country?", DialogNextStep.WAIT_FOR_REPLY,
                        null, null, 1, DialogContextReusePolicy.CONFIRMED_ONLY)));
        for (String greeting : List.of("Olá", "Oi", "Bom dia", "Boa tarde", "Boa noite", "Tudo bem")) {
            var res = runtime.evaluate(bot, null, greeting);
            assertThat(res.trace().route()).as("greeting %s", greeting).isNotEqualTo("CORE");
        }
        assertThat(runtime.evaluate(bot, null, "Responde em português").trace().route()).isNotEqualTo("CORE");
        assertThat(runtime.evaluate(bot, null, "Como instalo o meu eSIM no iPhone?").trace().route()).isEqualTo("CORE");
        assertThat(runtime.evaluate(bot, null, "Preciso de ajuda nao funciona sem sinal").trace().route()).isEqualTo("CORE");

        var hints = Map.of("country", new com.blueai.studio.service.DialogContextBridge.Suggestion("JP", "Linked session"));
        var offered = runtime.evaluate(bot, null, "quero esim", hints);
        assertThat(offered.trace().route()).isEqualTo("CONTEXT_CONFIRMATION");

        for (String cancel : List.of("cancelar", "reiniciar", "começar de novo", "recomeçar")) {
            assertThat(runtime.evaluate(bot, offered.context(), cancel, hints).context().pendingEntity()).isNull();
        }
        for (String confirm : List.of("sim", "correto", "certo", "concordo", "de acordo", "exato", "combinado")) {
            assertThat(runtime.evaluate(bot, offered.context(), confirm, hints).message()).isEqualTo("Selected JP");
        }
        for (String reject : List.of("não", "incorreto", "não está correto", "não concordo", "errado")) {
            assertThat(runtime.evaluate(bot, offered.context(), reject, hints).message()).isEqualTo("Which country?");
        }
    }

    @Test
    void latinHolderPreservesEnglishDetectionForCognateInputs() {
        List<String> englishCognates = List.of(
                "QA connection isolation",
                "What mobile connectivity works best in Tokyo?",
                "Sign me up for the budget Tokyo connectivity option");
        System.clearProperty(FLAG);
        for (String text : englishCognates) {
            assertThat(ReplyLanguagePolicy.detect(text)).as("pt disabled: %s", text).isEqualTo("en");
        }
        System.setProperty(FLAG, "true");
        for (String text : englishCognates) {
            assertThat(ReplyLanguagePolicy.detect(text)).as("pt enabled: %s", text).isEqualTo("en");
        }
        assertThat(ReplyLanguagePolicy.detect("Preciso de conectividade móvel económica para Tóquio")).isEqualTo("pt-PT");
        assertThat(ReplyLanguagePolicy.detect("Je voudrais une connexion mobile économique pour Tokyo")).isEqualTo("fr-FR");
    }

    @Test
    void portugueseSwitchToGermanRespectsGermanFeatureFlag() {
        String deFlag = "blueai.chat.german-enabled";
        String prevDe = System.getProperty(deFlag);
        System.clearProperty(deFlag);
        try {
            assertThat(ReplyLanguagePolicy.resolve("Responde em alemão", new ReplyLanguagePolicy.State("pt-PT", true), List.of()).code())
                    .isEqualTo("pt-PT");
            System.setProperty(deFlag, "true");
            assertThat(ReplyLanguagePolicy.resolve("Responde em alemão", new ReplyLanguagePolicy.State("pt-PT", true), List.of()).code())
                    .isEqualTo("de-DE");
        } finally {
            if (prevDe == null) System.clearProperty(deFlag); else System.setProperty(deFlag, prevDe);
        }
    }

    @Test
    void portugueseSwitchToItalianRespectsItalianFeatureFlag() {
        String itFlag = "blueai.chat.italian-enabled";
        String prevIt = System.getProperty(itFlag);
        System.clearProperty(itFlag);
        try {
            assertThat(ReplyLanguagePolicy.resolve("Responde em italiano", new ReplyLanguagePolicy.State("pt-PT", true), List.of()).code())
                    .isEqualTo("pt-PT");
            System.setProperty(itFlag, "true");
            assertThat(ReplyLanguagePolicy.resolve("Responde em italiano", new ReplyLanguagePolicy.State("pt-PT", true), List.of()).code())
                    .isEqualTo("it-IT");
        } finally {
            if (prevIt == null) System.clearProperty(itFlag); else System.setProperty(itFlag, prevIt);
        }
    }

    private static Properties loadProps(String path) throws Exception {
        var props = new Properties();
        try (InputStream stream = PortugueseLanguageSupportTest.class.getResourceAsStream(path)) {
            assertThat(stream).as(path).isNotNull();
            props.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        return props;
    }
}
