package com.blueai.rag.chat.locale.languages;

import com.blueai.rag.chat.locale.BilingualReplyService;
import com.blueai.rag.chat.service.GroundedReplyComposer;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.guard.NetworkControlAdvice;
import com.blueai.rag.chat.locale.OutputLanguageAssessment;
import com.blueai.rag.chat.guard.ProtectedFacts;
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

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ResourceBundle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class HindiLanguageSupportTest {
    private static final String FLAG = "blueai.chat.hindi-enabled";
    private String previous;

    private static ReplyLanguagePolicy.State hi() {
        return new ReplyLanguagePolicy.State("hi-IN", false);
    }

    @BeforeEach
    void enableHindi() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @Test
    void featureFlagDefaultsToFalseAndCanonicalizesHindiAliases() {
        System.clearProperty(FLAG);
        try {
            assertThat(ReplyLanguages.hindiEnabled()).isFalse();
            assertThat(ReplyLanguages.canonical("hi")).isEqualTo("vi");
            assertThat(ReplyLanguages.canonical("hi-IN")).isEqualTo("vi");
            assertThat(ReplyLanguagePolicy.detect("नमस्ते! मुझे जापान के लिए eSIM चाहिए।")).isNull();
            assertThat(ReplyLanguagePolicy.isHindiLanguageOnlyRequest("हिंदी में जवाब दें")).isFalse();

            System.setProperty(FLAG, "true");
            assertThat(ReplyLanguages.hindiEnabled()).isTrue();
            for (String alias : List.of("hi", "hi-IN")) {
                assertThat(ReplyLanguages.canonical(alias)).isEqualTo("hi-IN");
                assertThat(ReplyLanguages.name(alias)).isEqualTo("Hindi");
            }
        } finally {
            System.setProperty(FLAG, "true");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "नमस्ते",
            "नमस्कार जी",
            "मुझे जापान के लिए 7 दिन का eSIM चाहिए।",
            "कृपया डेटा रोमिंग चालू करने के चरण बताएं।",
            "iPhone 16 पर eSIM कैसे इंस्टॉल करें?",
            "क्या यह प्लान थाईलैंड में चलेगा?"
    })
    void detectsHindiQueriesAndGreetings(String message) {
        assertThat(ReplyLanguagePolicy.detect(message)).isEqualTo("hi-IN");
        assertThat(ReplyLanguagePolicy.resolve(message, null, List.of())).isEqualTo(hi());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "मला जपानसाठी ई-सिम हवा आहे",
            "तुम्हाला डेटा रोमिंग सुरू करावे लागेल",
            "जापानको लागि eSIM चाहिन्छ",
            "हाम्रो नेटवर्कमा सिग्नल छैन"
    })
    void rejectsMarathiAndNepaliInDetectAndOutputAssessment(String sisterText) {
        assertThat(ReplyLanguagePolicy.detect(sisterText)).isNull();
        assertThat(OutputLanguageAssessment.assess(sisterText, hi(), List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
    }

    @Test
    void handlesLatinRatioNeutralSlotsAndClauseSplitDanda() {
        assertThat(ReplyLanguagePolicy.detect("Please explain what नमस्ते means in English.")).isEqualTo("en");

        var en = new ReplyLanguagePolicy.State("en", false);
        for (String slot : List.of("७ दिन", "10 जीबी", "जापान", "हाँ", "ठीक है", "7 दिन")) {
            assertThat(ReplyLanguagePolicy.detect(slot)).isNull();
            assertThat(ReplyLanguagePolicy.resolve(slot, en, List.of())).isEqualTo(en);
        }

        // Danda । clause split must pick up explicit language switch after sentence break.
        var switched = ReplyLanguagePolicy.resolve("मुझे डेटा चाहिए। हिंदी में जवाब दें।", en, List.of());
        assertThat(switched).isEqualTo(new ReplyLanguagePolicy.State("hi-IN", true));

        assertThat(ReplyLanguagePolicy.isHindiLanguageOnlyRequest("हिंदी में जवाब दें")).isTrue();
        assertThat(ReplyLanguagePolicy.isHindiLanguageOnlyRequest("Answer in Hindi please")).isTrue();
        assertThat(ReplyLanguagePolicy.isHindiLanguageOnlyRequest("हिंदी में जवाब मत दें")).isFalse();
        assertThat(ReplyLanguagePolicy.isHindiLanguageOnlyRequest("What does «हिंदी में जवाब दें» mean?")).isFalse();
    }

    @Test
    void crossLanguageSwitchesCanTargetHindiAndSwitchOutOfHindi() {
        String[] flags = {
                "blueai.chat.thai-enabled", "blueai.chat.russian-enabled",
                "blueai.chat.spanish-enabled", "blueai.chat.portuguese-enabled",
                "blueai.chat.german-enabled", "blueai.chat.italian-enabled",
                "blueai.chat.arabic-enabled"
        };
        Map<String, String> prev = new java.util.HashMap<>();
        for (String f : flags) {
            prev.put(f, System.getProperty(f));
            System.setProperty(f, "true");
        }
        try {
            var en = new ReplyLanguagePolicy.State("en", true);
            for (String cmd : List.of(
                    "ตอบเป็นภาษาฮินดี",
                    "Отвечайте на хинди",
                    "Responde en hindi",
                    "Responde em hindi",
                    "Antworte auf Hindi",
                    "Rispondi in hindi",
                    "أجب بالهندية"
            )) {
                assertThat(ReplyLanguagePolicy.resolve(cmd, en, List.of()).code()).as(cmd).isEqualTo("hi-IN");
            }
            var hiPinned = new ReplyLanguagePolicy.State("hi-IN", true);
            assertThat(ReplyLanguagePolicy.resolve("अंग्रेजी में जवाब दें", hiPinned, List.of()).code()).isEqualTo("en");
            assertThat(ReplyLanguagePolicy.resolve("थाई में जवाब दें", hiPinned, List.of()).code()).isEqualTo("th-TH");
        } finally {
            prev.forEach((k, v) -> {
                if (v == null) System.clearProperty(k);
                else System.setProperty(k, v);
            });
        }
    }

    @Test
    void enforcesOutputAssessmentProtectedFactsInstructionAndRepair() {
        var hiPinned = new ReplyLanguagePolicy.State("hi-IN", true);
        assertThat(OutputLanguageAssessment.assess("कृपया सेटिंग्स में डेटा रोमिंग चालू करें। 4G LTE और OTP समर्थित हैं।", hiPinned, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MATCH);
        assertThat(OutputLanguageAssessment.assess("Please open Settings and turn on Data Roaming.", hiPinned, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        assertThat(OutputLanguageAssessment.assess("कृपया सेटिंग्स खोलें।", new ReplyLanguagePolicy.State("en", false), List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MISMATCH);

        // ProtectedFacts must not mask "भारत" inside "भारतीय"
        assertThat(ProtectedFacts.maskAuthorizedTerms("भारतीय योजना और भारत।", List.of("भारत")))
                .startsWith("भारतीय")
                .endsWith("    ।");

        String instruction = ReplyLanguagePolicy.instruction(hiPinned);
        assertThat(instruction).contains("आप", "सेटिंग्स", "मोबाइल सेवा", "डेटा रोमिंग", "eSIM जोड़ें", "IN", "INR");

        for (var reply : List.of(
                GroundedReplyComposer.safeFallback(hiPinned),
                GroundedReplyComposer.insufficient(hiPinned))) {
            assertThat(OutputLanguageAssessment.assess(reply.text(), hiPinned, List.of()))
                    .isEqualTo(OutputLanguageAssessment.Result.MATCH);
        }

        String normalized = UiTerminology.normalize(
                "कृपया Cài đặt > Di động > Chuyển vùng dữ liệu खोलें और Kết nối > Quản lý SIM > Các mạng di động देखें।",
                hiPinned, List.of());
        assertThat(normalized).contains("सेटिंग्स", "मोबाइल सेवा", "डेटा रोमिंग", "कनेक्शन", "SIM मैनेजर", "मोबाइल नेटवर्क")
                .doesNotContain("Cài đặt", "Chuyển vùng dữ liệu");

        assertThat(NetworkControlAdvice.conflatesControls("डेटा रोमिंग या मोबाइल डेटा स्विचिंग की अनुमति दें चालू करें।")).isTrue();
        assertThat(NetworkControlAdvice.conflatesControls("डेटा रोमिंग चालू करें। यह मोबाइल डेटा स्विचिंग से अलग सेटिंग है।")).isFalse();

        var completion = mock(RagCompletionClient.class);
        when(completion.complete(anyList())).thenReturn("Please check your phone.", "{\"translation\":\"कृपया अपने फ़ोन की जांच करें।\"}");
        var repaired = new GroundedReplyComposer(completion, new ObjectMapper())
                .compose(List.of(new LlmChatMessage("user", "कैसे जांचें?")), hiPinned,
                        List.of(new RagSourceResponse("doc", "guide.txt", "c1", 1.0, "eSIM INR 500", "USER_DOCUMENT", "READY")));
        assertThat(repaired.status()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(repaired.repaired()).isTrue();
        assertThat(repaired.text()).contains("फ़ोन");

        assertThat(RagChatReplyBuilder.orderSelectionRetrievalQuery("मुझे खरीदना है", hiPinned))
                .contains("EID", "*#06#");
    }

    @Test
    void bilingualReplyServiceSupportsHindiErrorsQuantitiesNativeDigitsAndSnapshot() {
        var completion = mock(RagCompletionClient.class);
        var replies = new BilingualReplyService(completion, new ObjectMapper());
        var hiPinned = new ReplyLanguagePolicy.State("hi-IN", true);

        assertThat(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "orig", "hi"))
                .isEqualTo(ResourceBundle.getBundle("com.blueai.rag.chat.messages", Locale.forLanguageTag("hi-IN")).getString("spam"));
        assertThat(replies.localize("Xin chào! Mình có thể giúp gì cho bạn?", hiPinned, false))
                .isEqualTo(ResourceBundle.getBundle("com.blueai.rag.chat.messages", Locale.forLanguageTag("hi-IN")).getString("greeting"));
        assertThat(replies.localize("Bạn muốn hỏi về gói eSIM nào?", hiPinned, false)).contains("ग्राहक सहायता");

        String source = "Gói có 10 GB trong 7 ngày, 24 giờ, 2 tuần và 1 tháng, giá 1000 INR (₹).";
        String validHi = "पैकेज में ७ दिनों, २४ घंटे, २ सप्ताह और १ महीने के लिए १० GB डेटा है, कीमत १००० INR (₹) है।";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + validHi + "\"}");
        assertThat(replies.localize(source, hiPinned)).isEqualTo(validHi);

        var node = new BotStudioDtos.DialogNodeInput(
                "welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                "Xin chào", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0,
                DialogContextReusePolicy.NONE, null, null, null,
                Map.of("hi", new BotStudioDtos.DialogReplyInput("नमस्ते जी!", null, null)));
        var snapshot = new BotSnapshot(1, "bot", "owner", "Bot", "", 1, "vi", "Asia/Ho_Chi_Minh",
                false, "", null, List.of(), List.of(), List.of(node));
        assertThat(replies.dialogSnapshot(snapshot, hiPinned).dialogNodes().getFirst().responseText())
                .isEqualTo("नमस्ते जी!");
    }

    @ParameterizedTest
    @CsvSource({"hi", "hi-IN"})
    void previewContextAndDialogRuntimeSupportHindi(String locale) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var ctx = new BotStudioDtos.PreviewContext(
                    null, null, null, Map.of(), null, Map.of(), null, locale, true);
            assertThat(factory.getValidator().validate(ctx)).isEmpty();
        }

        var runtime = new DialogRuntimeService();
        var bot = new BotSnapshot(3, "bot", "owner", "Test", "", 1, "vi-VN", "Asia/Ho_Chi_Minh",
                true, "", null,
                List.of(new BotStudioDtos.IntentInput("consult", "Consult", List.of("ईसिम प्लान"))),
                List.of(new BotStudioDtos.EntityInput("country", "Country",
                        List.of(new BotStudioDtos.EntityValueInput("JP", List.of("जापान"))))),
                List.of(new BotStudioDtos.DialogNodeInput("AskCountry", DialogNodeType.ROUTE, null, "consult", null, null,
                        "country", "Selected {{country}}", "Which country?", DialogNextStep.WAIT_FOR_REPLY,
                        null, null, 1, DialogContextReusePolicy.CONFIRMED_ONLY)));
        assertThat(runtime.evaluate(bot, null, "नमस्ते!").trace().route()).isNotEqualTo("CORE");
        assertThat(runtime.evaluate(bot, null, "हिंदी में जवाब दें").trace().route()).isNotEqualTo("CORE");
        assertThat(runtime.evaluate(bot, null, "eSIM कैसे इंस्टॉल करें?").trace().route()).isEqualTo("CORE");

        var hints = Map.of("country", new com.blueai.studio.service.DialogContextBridge.Suggestion("JP", "Linked"));
        var offered = runtime.evaluate(bot, null, "ईसिम प्लान", hints);
        assertThat(offered.trace().route()).isEqualTo("CONTEXT_CONFIRMATION");
        assertThat(runtime.evaluate(bot, offered.context(), "हाँ", hints).message()).isEqualTo("Selected JP");
        assertThat(runtime.evaluate(bot, offered.context(), "नहीं", hints).message()).isEqualTo("Which country?");
        assertThat(runtime.evaluate(bot, offered.context(), "रद्द करें", hints).context().pendingEntity()).isNull();
    }
}
