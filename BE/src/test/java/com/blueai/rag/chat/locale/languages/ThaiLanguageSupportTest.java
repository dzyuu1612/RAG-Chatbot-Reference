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
class ThaiLanguageSupportTest {
    private static final String FLAG = "blueai.chat.thai-enabled";
    private String previous;

    @BeforeEach
    void enableThai() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @ParameterizedTest
    @ValueSource(strings = {"สวัสดีค่ะ", "ติดตั้ง eSIM บน iPhone 16 ยังไง", "อยากซื้อ eSIM 5G ไปเวียดนาม ๗วัน"})
    void recognizesThaiScriptWithTechnicalTokens(String message) {
        assertThat(ReplyLanguagePolicy.detect(message)).isEqualTo("th-TH");
    }

    @Test
    void retainsLocaleAndSupportsExplicitSwitchesWithoutTransliterating() {
        var english = new ReplyLanguagePolicy.State("en", true);
        assertThat(ReplyLanguagePolicy.resolve("What does «ตอบเป็นภาษาไทย» mean?", english, List.of())).isEqualTo(english);
        var thai = ReplyLanguagePolicy.resolve("กรุณาตอบเป็นภาษาไทยค่ะ", english, List.of());
        assertThat(thai).isEqualTo(new ReplyLanguagePolicy.State("th", true));
        assertThat(ReplyLanguagePolicy.resolve("๗วันค่ะ", thai, List.of())).isEqualTo(thai);
        assertThat(ReplyLanguagePolicy.resolve("ตอบเป็นภาษาอังกฤษค่ะ", thai, List.of())).isEqualTo(english);
        assertThat(ReplyLanguagePolicy.detect("pai Vietnam 7 wan")).isNotEqualTo("th-TH");
        assertThat(ReplyLanguagePolicy.detect("๗")).isNull();
        assertThat(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "upstream", "th"))
                .contains("กรุณารอ").doesNotContain("upstream");

        System.setProperty(FLAG, "false");
        assertThat(ReplyLanguages.canonical("th-TH")).isEqualTo("vi");
        assertThat(ReplyLanguagePolicy.resolve("๗วันค่ะ", thai, List.of()).code()).isEqualTo("vi");
    }

    @Test
    void fixesMenuLabelsAndFailsSafelyIfRepairReturnsForeignProse() {
        var thai = new ReplyLanguagePolicy.State("th-TH", false);
        String mixed = "เปิดเมนู Chuyển vùng dữ liệu บน iPhone แล้วกด *#06# เพื่อดู EID";
        String localized = UiTerminology.normalize(mixed, thai, List.of());
        assertThat(localized).contains("ดาต้าโรมมิ่ง", "*#06#", "EID").doesNotContain("Chuyển vùng dữ liệu");
        assertThat(OutputLanguageAssessment.assess(localized, thai, List.of())).isNotEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        assertThat(OutputLanguageAssessment.assess("Please check that your device supports eSIM.", thai, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        assertThat(OutputLanguageAssessment.assess("กรุณาตรวจสอบ iPhone. Please check that your device supports eSIM.", thai, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        var provider = mock(RagCompletionClient.class);
        when(provider.complete(anyList())).thenReturn("Please check that your device supports eSIM.", "{}");
        var answer = new GroundedReplyComposer(provider, new ObjectMapper())
                .compose(List.of(new LlmChatMessage("user", "ติดตั้ง eSIM ยังไง")), thai, List.of());
        assertThat(answer.status()).isEqualTo(AnswerStatus.SAFE_FALLBACK);
        assertThat(answer.text()).contains("กรุณาลอง");
    }

    @Test
    void handlesNullTextCompoundSlotsPoliteEndingsAndInlineClauseSwitches() {
        assertThat(ThaiLanguage.text(null)).isEmpty();
        for (String slot : List.of("2 อาทิตย์ค่ะ", "10 GBค่ะ", "500 MB ค่ะ", "สิบห้าวันค่ะ", "ยี่สิบเอ็ดวัน", "สามสิบเอ็ดวัน", "สองสามวัน")) {
            assertThat(ThaiLanguage.isQuantitySlot(slot)).as("slot: %s", slot).isTrue();
        }
        var en = new ReplyLanguagePolicy.State("en", true);
        for (String onlySwitch : List.of("ภาษาไทยค่ะ.", "ภาษาไทยนะคะ", "ตอบเป็นภาษาไทยนะครับ")) {
            assertThat(ReplyLanguagePolicy.isThaiLanguageOnlyRequest(onlySwitch)).isTrue();
            assertThat(ReplyLanguagePolicy.resolve(onlySwitch, en, List.of()))
                    .isEqualTo(new ReplyLanguagePolicy.State("th-TH", true));
        }
        String inline = "ตอบเป็นภาษาไทยครับ มีแพ็กเกจไปญี่ปุ่นไหม";
        assertThat(ReplyLanguagePolicy.isThaiLanguageOnlyRequest(inline)).isFalse();
        assertThat(ReplyLanguagePolicy.resolve(inline, en, List.of()))
                .isEqualTo(new ReplyLanguagePolicy.State("th-TH", true));
        assertThat(ReplyLanguagePolicy.resolve("ไม่ต้องตอบเป็นภาษาไทย", en, List.of())).isEqualTo(en);
    }

    @Test
    void enforcesOutputAssessmentPreservesQuantitiesAndSupportsThaiSnapshotFallback() {
        var thai = new ReplyLanguagePolicy.State("th-TH", true);
        var completion = mock(RagCompletionClient.class);
        var replies = new BilingualReplyService(completion, new ObjectMapper());

        String source = "Gói có 10 GB trong 7 ngày, 24 giờ, 2 tuần, 3 tháng, giá 500 THB (500 ฿).";
        String mixedProse = "กรุณาตรวจสอบ 10 GB 7 วัน 24 ชั่วโมง 2 สัปดาห์ 3 เดือน 500 THB (500 ฿). Please enable Data Roaming in Settings.";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + mixedProse + "\"}");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> replies.localize(source, thai))
                .isInstanceOf(com.blueai.auth.exception.ApiException.class);

        String validThai = "แพ็กเกจมี 10 GB ใช้ได้ 7 วัน 24 ชั่วโมง 2 อาทิตย์ และ 3 เดือน ราคา 500 THB (500 ฿)";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + validThai + "\"}");
        assertThat(replies.localize(source, thai)).isEqualTo(validThai);

        // "7 วันที่ญี่ปุ่น" contains "วันที่" and must not trigger a 7-day quantity mismatch against a date-only sentence.
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"กำหนดการ 7 วันที่ญี่ปุ่นพร้อมแพ็กเกจ 10 GBค่ะ\"}");
        assertThat(replies.localize("Lịch trình ngày 7 tại Nhật Bản với gói 10 GB.", thai))
                .isEqualTo("กำหนดการ 7 วันที่ญี่ปุ่นพร้อมแพ็กเกจ 10 GBค่ะ");

        var node = new com.blueai.studio.dto.BotStudioDtos.DialogNodeInput(
                "welcome", com.blueai.studio.model.DialogNodeType.WELCOME, null, null, null, null, null,
                "Xin chào", null, com.blueai.studio.model.DialogNextStep.WAIT_FOR_REPLY, null, null, 0,
                com.blueai.studio.model.DialogContextReusePolicy.NONE, null, null, null,
                java.util.Map.of("th", new com.blueai.studio.dto.BotStudioDtos.DialogReplyInput("สวัสดีค่ะ", null, null)));
        var snapshot = new com.blueai.studio.service.BotSnapshot(
                1, "bot", "owner", "Bot", "", 1, "vi", "Asia/Ho_Chi_Minh", false, "", null, List.of(), List.of(), List.of(node));
        assertThat(replies.dialogSnapshot(snapshot, thai).dialogNodes().getFirst().responseText()).isEqualTo("สวัสดีค่ะ");
    }

    @Test
    void thaiInstructionIncludesMenuGlossaryAndForbidsVietnameseCopy() {
        assertThat(ReplyLanguagePolicy.instruction(new ReplyLanguagePolicy.State("th-TH", false)))
                .contains("การตั้งค่า", "เซลลูลาร์", "ดาต้าโรมมิ่ง", "เพิ่ม eSIM", "ห้ามตอบเป็นภาษาเวียดนาม");
        for (String code : List.of("vi", "en")) {
            assertThat(ReplyLanguagePolicy.instruction(new ReplyLanguagePolicy.State(code, false)))
                    .doesNotContain("ดาต้าโรมมิ่ง");
        }
    }
}
