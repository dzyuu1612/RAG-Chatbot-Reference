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

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ResourceBundle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class KhmerLanguageSupportTest {
    private static final String FLAG = "blueai.chat.khmer-enabled";
    private String previous;

    private static ReplyLanguagePolicy.State km() {
        return new ReplyLanguagePolicy.State("km-KH", false);
    }

    @BeforeEach
    void enableKhmer() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @Test
    void featureFlagDefaultsToFalseAndCanonicalizesKhmerAliases() {
        System.clearProperty(FLAG);
        try {
            assertThat(ReplyLanguages.khmerEnabled()).isFalse();
            assertThat(ReplyLanguages.canonical("km")).isEqualTo("vi");
            assertThat(ReplyLanguages.canonical("km-KH")).isEqualTo("vi");
            assertThat(ReplyLanguagePolicy.detect("សួស្តី តើមាន eSIM ទៅជប៉ុនទេ?")).isNull();
            assertThat(ReplyLanguagePolicy.isKhmerLanguageOnlyRequest("ឆ្លើយជាភាសាខ្មែរ")).isFalse();

            System.setProperty(FLAG, "true");
            assertThat(ReplyLanguages.khmerEnabled()).isTrue();
            for (String alias : List.of("km", "km-KH")) {
                assertThat(ReplyLanguages.canonical(alias)).isEqualTo("km-KH");
                assertThat(ReplyLanguages.name(alias)).isEqualTo("Khmer");
            }
        } finally {
            System.setProperty(FLAG, "true");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "សួស្តី",
            "ជម្រាបសួរ",
            "សុំទិញ eSIM ទៅជប៉ុន 7 ថ្ងៃ",
            "តើត្រូវដំឡើង eSIM លើ iPhone ដូចម្តេច?"
    })
    void detectsKhmerQueriesAndGreetings(String message) {
        assertThat(ReplyLanguagePolicy.detect(message)).isEqualTo("km-KH");
        assertThat(ReplyLanguagePolicy.resolve(message, null, List.of())).isEqualTo(km());
    }

    @Test
    void handlesNeutralSlotsClauseSplitAndSwitches() {
        var en = new ReplyLanguagePolicy.State("en", false);
        for (String slot : List.of("7 ថ្ងៃ", "២ សប្តាហ៍", "កូរ៉េ\u200Bខាង\u200Bត្បូង", "អរគុណ", "10 GB")) {
            assertThat(ReplyLanguagePolicy.detect(slot)).isNull();
            assertThat(ReplyLanguagePolicy.resolve(slot, en, List.of())).isEqualTo(en);
        }

        // Clause split on Khmer Khan ។
        var switched = ReplyLanguagePolicy.resolve("សុំទិន្នន័យ។ សូមឆ្លើយជាភាសាខ្មែរ។", en, List.of());
        assertThat(switched).isEqualTo(new ReplyLanguagePolicy.State("km-KH", true));

        assertThat(ReplyLanguagePolicy.isKhmerLanguageOnlyRequest("ភាសាខ្មែរ")).isTrue();
        assertThat(ReplyLanguagePolicy.isKhmerLanguageOnlyRequest("Answer in Khmer please")).isTrue();
        assertThat(ReplyLanguagePolicy.isKhmerLanguageOnlyRequest("កុំប្រើភាសាខ្មែរ")).isFalse();
    }

    @Test
    void enforcesOutputAssessmentInstructionAndGenderNeutralFallbacks() {
        var kmPinned = new ReplyLanguagePolicy.State("km-KH", true);
        assertThat(OutputLanguageAssessment.assess("សូមបើក រ៉ូមីងទិន្នន័យ នៅក្នុង ការកំណត់។", kmPinned, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MATCH);
        assertThat(OutputLanguageAssessment.assess("Please open Settings.", kmPinned, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        assertThat(OutputLanguageAssessment.assess("សូមបើក ការកំណត់។", new ReplyLanguagePolicy.State("en", false), List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MISMATCH);

        String instruction = ReplyLanguagePolicy.instruction(kmPinned);
        assertThat(instruction).contains("លោកអ្នក", "ការកំណត់", "រ៉ូមីងទិន្នន័យ", "បន្ថែម eSIM", "KH", "KHR");

        for (var reply : List.of(
                GroundedReplyComposer.safeFallback(kmPinned),
                GroundedReplyComposer.insufficient(kmPinned))) {
            assertThat(OutputLanguageAssessment.assess(reply.text(), kmPinned, List.of()))
                    .isEqualTo(OutputLanguageAssessment.Result.MATCH);
            assertThat(reply.text()).doesNotContain("បាទ", "ចាស", "ចា៎");
        }

        String normalized = UiTerminology.normalize(
                "សូមបើក Cài đặt > Di động > Chuyển vùng dữ liệu រួចពិនិត្យ Kết nối > Quản lý SIM > Các mạng di động។",
                kmPinned, List.of());
        assertThat(normalized).contains("ការកំណត់", "សេវាទូរសព្ទ", "រ៉ូមីងទិន្នន័យ", "ការតភ្ជាប់", "កម្មវិធីគ្រប់គ្រងស៊ីម", "បណ្តាញទូរសព្ទចល័ត")
                .doesNotContain("Cài đặt", "Chuyển vùng dữ liệu");

        assertThat(NetworkControlAdvice.conflatesControls("បើក រ៉ូមីងទិន្នន័យ ឬ អនុញ្ញាតឱ្យប្តូរទិន្នន័យចល័ត។")).isTrue();
        assertThat(NetworkControlAdvice.conflatesControls("បើក រ៉ូមីងទិន្នន័យ។ វាមិនមែនជាការកំណត់ដូចគ្នានឹង ប្តូរទិន្នន័យចល័ត ទេ។")).isFalse();

        var completion = mock(RagCompletionClient.class);
        when(completion.complete(anyList())).thenReturn("Please check Settings.", "{\"translation\":\"សូមពិនិត្យ ការកំណត់។\"}");
        var repaired = new GroundedReplyComposer(completion, new ObjectMapper())
                .compose(List.of(new LlmChatMessage("user", "ពិនិត្យដូចម្តេច?")), kmPinned,
                        List.of(new RagSourceResponse("doc", "guide.txt", "c1", 1.0, "eSIM KHR 40000", "USER_DOCUMENT", "READY")));
        assertThat(repaired.status()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(repaired.repaired()).isTrue();
        assertThat(RagChatReplyBuilder.orderSelectionRetrievalQuery("ទិញ", kmPinned)).contains("EID", "*#06#");
    }

    @Test
    void bilingualReplyServiceSupportsKhmerQuantitiesAndSnapshot() {
        var completion = mock(RagCompletionClient.class);
        var replies = new BilingualReplyService(completion, new ObjectMapper());
        var kmPinned = new ReplyLanguagePolicy.State("km-KH", true);

        assertThat(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "orig", "km"))
                .isEqualTo(ResourceBundle.getBundle("com.blueai.rag.chat.messages", Locale.forLanguageTag("km-KH")).getString("spam"));

        String source = "Gói có 10 GB trong 7 ngày, 24 giờ, 2 tuần, 1 tháng, giá 40000 KHR (៛).";
        String validKm = "កញ្ចប់មាន ១០ GB សម្រាប់ ៧ ថ្ងៃ, ២៤ ម៉ោង, ២ សប្តាហ៍, ១ ខែ, តម្លៃ ៤០០០០ KHR (៛)។";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + validKm + "\"}");
        assertThat(replies.localize(source, kmPinned)).isEqualTo(validKm);

        var node = new BotStudioDtos.DialogNodeInput(
                "welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                "Xin chào", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0,
                DialogContextReusePolicy.NONE, null, null, null,
                Map.of("km", new BotStudioDtos.DialogReplyInput("សួស្តីលោកអ្នក!", null, null)));
        var snapshot = new BotSnapshot(1, "bot", "owner", "Bot", "", 1, "vi", "Asia/Ho_Chi_Minh",
                false, "", null, List.of(), List.of(), List.of(node));
        assertThat(replies.dialogSnapshot(snapshot, kmPinned).dialogNodes().getFirst().responseText())
                .isEqualTo("សួស្តីលោកអ្នក!");
    }

    @ParameterizedTest
    @CsvSource({"km", "km-KH"})
    void previewContextAndDialogRuntimeStripZwspAndMatchShortKhmerPhrases(String locale) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var ctx = new BotStudioDtos.PreviewContext(
                    null, null, null, Map.of(), null, Map.of(), null, locale, true);
            assertThat(factory.getValidator().validate(ctx)).isEmpty();
        }

        var runtime = new DialogRuntimeService();
        var bot = new BotSnapshot(3, "bot", "owner", "Test", "", 1, "vi-VN", "Asia/Ho_Chi_Minh",
                true, "", null,
                List.of(new BotStudioDtos.IntentInput("consult", "Consult", List.of("ទិញស៊ីម"))),
                List.of(new BotStudioDtos.EntityInput("country", "Country",
                        List.of(new BotStudioDtos.EntityValueInput("KR", List.of("កូរ៉េខាងត្បូង"))))),
                List.of(new BotStudioDtos.DialogNodeInput("AskCountry", DialogNodeType.ROUTE, null, "consult", null, null,
                        "country", "Selected {{country}}", "Which country?", DialogNextStep.WAIT_FOR_REPLY,
                        null, null, 1, DialogContextReusePolicy.CONFIRMED_ONLY)));
        assertThat(runtime.evaluate(bot, null, "សួស្តី").trace().route()).isNotEqualTo("CORE");
        assertThat(runtime.evaluate(bot, null, "ឆ្លើយជាភាសាខ្មែរ").trace().route()).isNotEqualTo("CORE");
        assertThat(runtime.evaluate(bot, null, "ដំឡើងeSIMដូចម្តេច?").trace().route()).isEqualTo("CORE");

        // Input containing ZWSP U+200B must still match unspaced Khmer entity.
        var res = runtime.evaluate(bot, null, "សុំទិញស៊ីមទៅកូរ៉េ\u200Bខាង\u200Bត្បូង");
        assertThat(res.recognizedEntities()).containsEntry("country", "KR");

        // Short Khmer phrase similarity ("ទេ" 2 chars)
        var shortBot = new BotSnapshot(3, "bot", "owner", "Test", "", 1, "vi-VN", "Asia/Ho_Chi_Minh",
                true, "", null,
                List.of(new BotStudioDtos.IntentInput("deny", "Deny", List.of("ទេ"))),
                List.of(),
                List.of(new BotStudioDtos.DialogNodeInput("Deny", DialogNodeType.ROUTE, null, "deny", null, null,
                        null, "Matched Khmer", null, DialogNextStep.WAIT_FOR_REPLY,
                        null, null, 1, DialogContextReusePolicy.NONE)));
        assertThat(runtime.evaluate(shortBot, null, "អត់ទេ").matchedIntent()).isEqualTo("deny");

        var hints = Map.of("country", new com.blueai.studio.service.DialogContextBridge.Suggestion("KR", "Linked"));
        var offered = runtime.evaluate(bot, null, "ទិញស៊ីម", hints);
        assertThat(offered.trace().route()).isEqualTo("CONTEXT_CONFIRMATION");
        assertThat(runtime.evaluate(bot, offered.context(), "យល់ព្រម", hints).message()).isEqualTo("Selected KR");
        assertThat(runtime.evaluate(bot, offered.context(), "មិនមែន", hints).message()).isEqualTo("Which country?");
        assertThat(runtime.evaluate(bot, offered.context(), "បោះបង់", hints).context().pendingEntity()).isNull();
    }
}
