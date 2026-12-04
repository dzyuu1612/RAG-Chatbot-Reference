package com.blueai.rag.chat.service;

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
}
