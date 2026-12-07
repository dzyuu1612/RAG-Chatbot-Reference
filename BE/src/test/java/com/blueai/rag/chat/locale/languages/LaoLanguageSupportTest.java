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
class LaoLanguageSupportTest {
    private static final String FLAG = "blueai.chat.lao-enabled";
    private String previous;

    private static ReplyLanguagePolicy.State lo() {
        return new ReplyLanguagePolicy.State("lo-LA", false);
    }

    @BeforeEach
    void enableLao() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @Test
    void featureFlagDefaultsToFalseAndCanonicalizesLaoAliases() {
        System.clearProperty(FLAG);
        try {
            assertThat(ReplyLanguages.laoEnabled()).isFalse();
            assertThat(ReplyLanguages.canonical("lo")).isEqualTo("vi");
            assertThat(ReplyLanguages.canonical("lo-LA")).isEqualTo("vi");
            assertThat(ReplyLanguagePolicy.detect("ສະບາຍດີ ຂໍຊື້ eSIM ໄປຍີ່ປຸ່ນ")).isNull();
            assertThat(ReplyLanguagePolicy.isLaoLanguageOnlyRequest("ຕອບເປັນພາສາລາວ")).isFalse();

            System.setProperty(FLAG, "true");
            assertThat(ReplyLanguages.laoEnabled()).isTrue();
            for (String alias : List.of("lo", "lo-LA")) {
                assertThat(ReplyLanguages.canonical(alias)).isEqualTo("lo-LA");
                assertThat(ReplyLanguages.name(alias)).isEqualTo("Lao");
            }
        } finally {
            System.setProperty(FLAG, "true");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ສະບາຍດີ",
            "ສະບາຍດີເຈົ້າ!",
            "ຂໍຊື້ eSIM ໄປຍີ່ປຸ່ນ 7 ມື້",
            "ຕິດຕັ້ງ eSIM ແນວໃດເຈົ້າ?"
    })
    void detectsLaoQueriesAndGreetings(String message) {
        assertThat(ReplyLanguagePolicy.detect(message)).isEqualTo("lo-LA");
        assertThat(ReplyLanguagePolicy.resolve(message, null, List.of())).isEqualTo(lo());
    }

    @Test
    void resolvesThaiVsLaoByLetterCountAndKeepsNeutralSlotsSticky() {
        String thFlag = "blueai.chat.thai-enabled";
        String prevTh = System.getProperty(thFlag);
        System.setProperty(thFlag, "true");
        try {
            // Predominantly Lao with 1 Thai loanword must resolve to lo-LA, not be hijacked by th-TH.
            assertThat(ReplyLanguagePolicy.detect("ຂໍຊື້ eSIM ໄປຫວຽດນາມ แพ็กเกจ 7 ມື້")).isEqualTo("lo-LA");
            // Predominantly Thai with 1 Lao word resolves to th-TH.
            assertThat(ReplyLanguagePolicy.detect("ขอซื้อแพ็กเกจไปญี่ปุ่น ມື້ 7 วันค่ะ")).isEqualTo("th-TH");
        } finally {
            if (prevTh == null) System.clearProperty(thFlag);
            else System.setProperty(thFlag, prevTh);
        }

        var en = new ReplyLanguagePolicy.State("en", false);
        for (String slot : List.of("7 ມື້", "2 ອາທິດເຈົ້າ", "ຍີ່ປຸ່ນ", "ໂອເຄ", "10 GB")) {
            assertThat(ReplyLanguagePolicy.detect(slot)).isNull();
            assertThat(ReplyLanguagePolicy.resolve(slot, en, List.of())).isEqualTo(en);
        }

        assertThat(ReplyLanguagePolicy.isLaoLanguageOnlyRequest("ພາສາລາວ")).isTrue();
        assertThat(ReplyLanguagePolicy.isLaoLanguageOnlyRequest("Answer in Lao please")).isTrue();
        assertThat(ReplyLanguagePolicy.isLaoLanguageOnlyRequest("ບໍ່ຕ້ອງຕອບເປັນພາສາລາວ")).isFalse();
    }

    @Test
    void enforcesSymmetricThaiLaoOutputAssessmentAndZeroThaiInstruction() {
        var loPinned = new ReplyLanguagePolicy.State("lo-LA", true);
        var thPinned = new ReplyLanguagePolicy.State("th-TH", true);

        assertThat(OutputLanguageAssessment.assess("ກະລຸນາເປີດ ໂຣມມິງຂໍ້ມູນ ໃນ ການຕັ້ງຄ່າ.", loPinned, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MATCH);
        // Any Thai char inside Lao reply is MISMATCH.
        assertThat(OutputLanguageAssessment.assess("ກະລຸນາເປີດ ໂຣມມິງຂໍ້ມູນ ครับ", loPinned, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        // Any Lao char inside Thai reply is MISMATCH.
        assertThat(OutputLanguageAssessment.assess("กรุณาเปิดดาต้าโรมมิ่ง ເຈົ້າ", thPinned, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MISMATCH);

        String instruction = ReplyLanguagePolicy.instruction(loPinned);
        assertThat(instruction).contains("ທ່ານ", "ເຈົ້າ", "ການຕັ້ງຄ່າ", "ໂຣມມິງຂໍ້ມູນ", "LA", "LAK");
        assertThat(instruction.codePoints().anyMatch(cp -> cp >= 0x0E00 && cp <= 0x0E7F))
                .as("Lao instruction must contain zero Thai characters").isFalse();

        for (var reply : List.of(
                GroundedReplyComposer.safeFallback(loPinned),
                GroundedReplyComposer.insufficient(loPinned))) {
            assertThat(OutputLanguageAssessment.assess(reply.text(), loPinned, List.of()))
                    .isEqualTo(OutputLanguageAssessment.Result.MATCH);
            assertThat(reply.text().codePoints().anyMatch(cp -> cp >= 0x0E00 && cp <= 0x0E7F)).isFalse();
        }

        String normalized = UiTerminology.normalize(
                "ກະລຸນາເປີດ Cài đặt > Di động > Chuyển vùng dữ liệu ແລ້ວກວດເບິ່ງ Kết nối > Quản lý SIM > Các mạng di động.",
                loPinned, List.of());
        assertThat(normalized).contains("ການຕັ້ງຄ່າ", "ເຊລລູລາ", "ໂຣມມິງຂໍ້ມູນ", "ການເຊື່ອມຕໍ່", "ຕົວຈັດການ SIM", "ເຄືອຂ່າຍມືຖື")
                .doesNotContain("Cài đặt", "Chuyển vùng dữ liệu");

        assertThat(NetworkControlAdvice.conflatesControls("ເປີດ ໂຣມມິງຂໍ້ມູນ ຫຼື ອະນຸຍາດການສະຫຼັບຂໍ້ມູນເຊລລູລາ.")).isTrue();
        assertThat(NetworkControlAdvice.conflatesControls("ເປີດ ໂຣມມິງຂໍ້ມູນ. ນີ້ແມ່ນການຕັ້ງຄ່າທີ່ຕ່າງກັນກັບ ສະຫຼັບຂໍ້ມູນເຊລລູລາ.")).isFalse();

        var completion = mock(RagCompletionClient.class);
        when(completion.complete(anyList())).thenReturn("Please check Settings.", "{\"translation\":\"ກະລຸນາກວດສອບ ການຕັ້ງຄ່າ.\"}");
        var repaired = new GroundedReplyComposer(completion, new ObjectMapper())
                .compose(List.of(new LlmChatMessage("user", "ກວດສອບແນວໃດ?")), loPinned,
                        List.of(new RagSourceResponse("doc", "guide.txt", "c1", 1.0, "eSIM LAK 50000", "USER_DOCUMENT", "READY")));
        assertThat(repaired.status()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(repaired.repaired()).isTrue();
        assertThat(RagChatReplyBuilder.orderSelectionRetrievalQuery("ຂໍຊື້", loPinned)).contains("EID", "*#06#");
    }

    @Test
    void bilingualReplyServiceSupportsLaoQuantitiesAndSnapshot() {
        var completion = mock(RagCompletionClient.class);
        var replies = new BilingualReplyService(completion, new ObjectMapper());
        var loPinned = new ReplyLanguagePolicy.State("lo-LA", true);

        assertThat(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "orig", "lo"))
                .isEqualTo(ResourceBundle.getBundle("com.blueai.rag.chat.messages", Locale.forLanguageTag("lo-LA")).getString("spam"));

        String source = "Gói có 10 GB trong 7 ngày, 24 giờ, 2 tuần, 1 tháng, giá 50000 LAK (₭).";
        String validLo = "ແພັກເກັດມີ ໑໐ GB ສຳລັບ ໗ ມື້, ໒໔ ຊົ່ວໂມງ, ໒ ອາທິດ, ໑ ເດືອນ, ລາຄາ ໕໐໐໐໐ LAK (₭).";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + validLo + "\"}");
        assertThat(replies.localize(source, loPinned)).isEqualTo(validLo);

        var node = new BotStudioDtos.DialogNodeInput(
                "welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                "Xin chào", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0,
                DialogContextReusePolicy.NONE, null, null, null,
                Map.of("lo", new BotStudioDtos.DialogReplyInput("ສະບາຍດີເຈົ້າ!", null, null)));
        var snapshot = new BotSnapshot(1, "bot", "owner", "Bot", "", 1, "vi", "Asia/Ho_Chi_Minh",
                false, "", null, List.of(), List.of(), List.of(node));
        assertThat(replies.dialogSnapshot(snapshot, loPinned).dialogNodes().getFirst().responseText())
                .isEqualTo("ສະບາຍດີເຈົ້າ!");
    }

    @ParameterizedTest
    @CsvSource({"lo", "lo-LA"})
    void previewContextAndDialogRuntimeHandleLaoUnspacedEntitiesAndShortSimilarity(String locale) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var ctx = new BotStudioDtos.PreviewContext(
                    null, null, null, Map.of(), null, Map.of(), null, locale, true);
            assertThat(factory.getValidator().validate(ctx)).isEmpty();
        }

        var runtime = new DialogRuntimeService();
        var bot = new BotSnapshot(3, "bot", "owner", "Test", "", 1, "vi-VN", "Asia/Ho_Chi_Minh",
                true, "", null,
                List.of(new BotStudioDtos.IntentInput("consult", "Consult", List.of("ຊື້ຊິມ"))),
                List.of(new BotStudioDtos.EntityInput("country", "Country",
                        List.of(new BotStudioDtos.EntityValueInput("KH", List.of("ກຳປູເຈຍ"))))),
                List.of(new BotStudioDtos.DialogNodeInput("AskCountry", DialogNodeType.ROUTE, null, "consult", null, null,
                        "country", "Selected {{country}}", "Which country?", DialogNextStep.WAIT_FOR_REPLY,
                        null, null, 1, DialogContextReusePolicy.CONFIRMED_ONLY)));
        assertThat(runtime.evaluate(bot, null, "ສະບາຍດີເຈົ້າ!").trace().route()).isNotEqualTo("CORE");
        assertThat(runtime.evaluate(bot, null, "ຕອບເປັນພາສາລາວ").trace().route()).isNotEqualTo("CORE");
        assertThat(runtime.evaluate(bot, null, "ຕິດຕັ້ງeSIMແນວໃດ?").trace().route()).isEqualTo("CORE");

        // Unspaced Lao entity + \u0ecd\u0eb2 NFKC repair: "ຂໍຊື້ຊິມໄປກຳປູເຈຍ"
        var res = runtime.evaluate(bot, null, "ຂໍຊື້ຊິມໄປກ\u0ecd\u0eb2ປູເຈຍ");
        assertThat(res.recognizedEntities()).containsEntry("country", "KH");

        // Short Lao phrase similarity ("ລາວ" 3 chars)
        var shortBot = new BotSnapshot(3, "bot", "owner", "Test", "", 1, "vi-VN", "Asia/Ho_Chi_Minh",
                true, "", null,
                List.of(new BotStudioDtos.IntentInput("greet", "Greet", List.of("ລາວ"))),
                List.of(),
                List.of(new BotStudioDtos.DialogNodeInput("Greet", DialogNodeType.ROUTE, null, "greet", null, null,
                        null, "Matched Lao", null, DialogNextStep.WAIT_FOR_REPLY,
                        null, null, 1, DialogContextReusePolicy.NONE)));
        assertThat(runtime.evaluate(shortBot, null, "ພາສາລາວ").matchedIntent()).isEqualTo("greet");

        var hints = Map.of("country", new com.blueai.studio.service.DialogContextBridge.Suggestion("KH", "Linked"));
        var offered = runtime.evaluate(bot, null, "ຊື້ຊິມ", hints);
        assertThat(offered.trace().route()).isEqualTo("CONTEXT_CONFIRMATION");
        assertThat(runtime.evaluate(bot, offered.context(), "ຢືນຢັນ", hints).message()).isEqualTo("Selected KH");
        assertThat(runtime.evaluate(bot, offered.context(), "ບໍ່ແມ່ນ", hints).message()).isEqualTo("Which country?");
        assertThat(runtime.evaluate(bot, offered.context(), "ຍົກເລີກ", hints).context().pendingEntity()).isNull();
    }
}
