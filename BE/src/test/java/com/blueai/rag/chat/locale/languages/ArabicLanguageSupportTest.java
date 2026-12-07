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
import com.blueai.rag.chat.dto.RagSourceResponse;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.blueai.studio.dto.BotStudioDtos;
import com.blueai.studio.dto.PublicAnswerText;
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
class ArabicLanguageSupportTest {
    private static final String FLAG = "blueai.chat.arabic-enabled";
    private static final List<String> ARABIC_ALIASES = List.of(
            "ar", "ar-SA", "ar-AE", "ar-EG", "ar-QA", "ar-KW", "ar-MA",
            "ar-BH", "ar-OM", "ar-JO", "ar-LB", "ar-IQ", "ar-TN", "ar-DZ", "ar-001");
    private String previous;

    private static ReplyLanguagePolicy.State ar() {
        return new ReplyLanguagePolicy.State("ar-SA", false);
    }

    @BeforeEach
    void enableArabic() {
        previous = System.getProperty(FLAG);
        System.setProperty(FLAG, "true");
    }

    @AfterEach
    void restoreFlag() {
        if (previous == null) System.clearProperty(FLAG);
        else System.setProperty(FLAG, previous);
    }

    @Test
    void featureFlagDefaultsToFalseAndCanonicalizesAllArabicAliases() {
        System.clearProperty(FLAG);
        try {
            assertThat(ReplyLanguages.arabicEnabled()).isFalse();
            for (String alias : ARABIC_ALIASES) {
                assertThat(ReplyLanguages.canonical(alias)).as("disabled %s", alias).isEqualTo("vi");
            }
            assertThat(ReplyLanguagePolicy.detect("مرحبا! أريد باقة eSIM إلى اليابان")).isNull();
            assertThat(ReplyLanguagePolicy.isArabicLanguageOnlyRequest("أجب بالعربية")).isFalse();

            System.setProperty(FLAG, "true");
            assertThat(ReplyLanguages.arabicEnabled()).isTrue();
            for (String alias : ARABIC_ALIASES) {
                assertThat(ReplyLanguages.canonical(alias)).as("enabled %s", alias).isEqualTo("ar-SA");
                assertThat(ReplyLanguages.name(alias)).isEqualTo("Arabic");
            }
        } finally {
            System.setProperty(FLAG, "true");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "مرحباً",
            "السلام عليكم",
            "أريد شريحة eSIM للسفر إلى اليابان لمدة 7 أيام",
            "كيف أقوم بتفعيل تجوال البيانات على iPhone؟",
            "ما هو سعر باقة eSIM؟"
    })
    void detectsArabicQueriesAndGreetings(String message) {
        assertThat(ReplyLanguagePolicy.detect(message)).isEqualTo("ar-SA");
        assertThat(ReplyLanguagePolicy.resolve(message, null, List.of())).isEqualTo(ar());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "سلام، من یک سیم کارت برای سفر می‌خواهم",
            "گوشی من آیفون است",
            "مجھے جاپان کے لیے ای سم چاہیے",
            "پاکستان اور بھارت کے لیے کون سا پیکج بہتر ہے"
    })
    void rejectsPersianAndUrduInDetectAndOutputAssessment(String sisterText) {
        assertThat(ReplyLanguagePolicy.detect(sisterText)).isNull();
        assertThat(OutputLanguageAssessment.assess(sisterText, ar(), List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
    }

    @Test
    void handlesLatinRatioNeutralSlotsPunctuationSplitAndSwitches() {
        assertThat(ReplyLanguagePolicy.detect("Please explain what مرحبا means in English.")).isEqualTo("en");

        var en = new ReplyLanguagePolicy.State("en", false);
        for (String slot : List.of("٧ أيام", "يومان", "اليابان", "نعم", "لا", "٥٠ ريال سعودي", "10 GB")) {
            assertThat(ReplyLanguagePolicy.detect(slot)).isNull();
            assertThat(ReplyLanguagePolicy.resolve(slot, en, List.of())).isEqualTo(en);
        }

        // Arabic punctuation ،؛؟ splits clauses
        var switched = ReplyLanguagePolicy.resolve("لدي سؤال؛ أجب بالعربية؟", en, List.of());
        assertThat(switched).isEqualTo(new ReplyLanguagePolicy.State("ar-SA", true));

        assertThat(ReplyLanguagePolicy.isArabicLanguageOnlyRequest("تحدث بالعربية من فضلك")).isTrue();
        assertThat(ReplyLanguagePolicy.isArabicLanguageOnlyRequest("Answer in Arabic please")).isTrue();
        assertThat(ReplyLanguagePolicy.isArabicLanguageOnlyRequest("لا أريد العربية")).isFalse();
        assertThat(ReplyLanguagePolicy.isArabicLanguageOnlyRequest("What does «أجب بالعربية» mean?")).isFalse();
    }

    @Test
    void handlesOrphanedProcliticsProtectedFactsAndPublicAnswerPunctuation() {
        var arPinned = new ReplyLanguagePolicy.State("ar-SA", true);

        // Orphaned proclitics attached to masked technical/authorized terms must not break MATCH.
        assertThat(OutputLanguageAssessment.assess("نعم، وeSIM جاهزة.", arPinned, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MATCH);
        assertThat(OutputLanguageAssessment.assess("يرجى التحقق من بـBLU-ESIM-04-SOUTH والـAPN.", arPinned,
                List.of("BLU-ESIM-04-SOUTH")))
                .isEqualTo(OutputLanguageAssessment.Result.MATCH);
        assertThat(OutputLanguageAssessment.assess("السعر هو 50 SAR أو 100 AED، 4G LTE.", arPinned, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MATCH);
        assertThat(OutputLanguageAssessment.assess("شكراً لك. Please enable Data Roaming.", arPinned, List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MISMATCH);

        // ProtectedFacts: Arabic word-boundary prevents "مصر" from masking inside "مصرف",
        // while still masking "eSIM" inside "وeSIM".
        assertThat(ProtectedFacts.maskAuthorizedTerms("مصرف، مصر وeSIM", List.of("مصر", "eSIM")))
                .isEqualTo("مصرف،     و    ");

        // PublicAnswerText strips horizontal whitespace before Arabic ،؛؟
        assertThat(PublicAnswerText.toPlainText("مرحباً ، كيف حالك ؟ نعم ؛ شكراً [S1]"))
                .isEqualTo("مرحباً، كيف حالك؟ نعم؛ شكراً");
    }

    @Test
    void instructionGlossariesComposerAndNetworkControlAdviceWorkForArabic() {
        var arPinned = new ReplyLanguagePolicy.State("ar-SA", true);
        String instruction = ReplyLanguagePolicy.instruction(arPinned);
        assertThat(instruction).contains(
                "العربية الفصحى المعاصرة", "الإعدادات", "خلوي", "تجوال البيانات", "إضافة eSIM",
                "0-9", "1,183,000 VND", "SA", "AE", "EG", "SAR", "AED", "EGP");

        for (var reply : List.of(
                GroundedReplyComposer.safeFallback(arPinned),
                GroundedReplyComposer.insufficient(arPinned))) {
            assertThat(OutputLanguageAssessment.assess(reply.text(), arPinned, List.of()))
                    .isEqualTo(OutputLanguageAssessment.Result.MATCH);
        }

        String normalized = UiTerminology.normalize(
                "يرجى فتح Cài đặt > Di động > Chuyển vùng dữ liệu ثم التحقق من Kết nối > Quản lý SIM > Các mạng di động.",
                arPinned, List.of());
        assertThat(normalized).contains("الإعدادات", "خلوي", "تجوال البيانات", "الاتصالات", "مدير بطاقة SIM", "شبكات الهواتف المحمولة")
                .doesNotContain("Cài đặt", "Chuyển vùng dữ liệu");

        assertThat(NetworkControlAdvice.conflatesControls("فعّل تجوال البيانات أو السماح بتبديل البيانات الخلوية.")).isTrue();
        assertThat(NetworkControlAdvice.conflatesControls("فعّل تجوال البيانات. هو إعداد مختلف عن تبديل البيانات الخلوية.")).isFalse();

        var completion = mock(RagCompletionClient.class);
        when(completion.complete(anyList())).thenReturn("Please check Settings.", "{\"translation\":\"يرجى التحقق من الإعدادات.\"}");
        var repaired = new GroundedReplyComposer(completion, new ObjectMapper())
                .compose(List.of(new LlmChatMessage("user", "كيف أتحقق؟")), arPinned,
                        List.of(new RagSourceResponse("doc", "guide.txt", "c1", 1.0, "eSIM SAR 50", "USER_DOCUMENT", "READY")));
        assertThat(repaired.status()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(repaired.repaired()).isTrue();
        assertThat(RagChatReplyBuilder.orderSelectionRetrievalQuery("أريد الشراء", arPinned)).contains("EID", "*#06#");
    }

    @Test
    void bilingualReplyServiceSupportsArabicDualsDigitsAndAll14LegacyAliases() {
        var completion = mock(RagCompletionClient.class);
        var replies = new BilingualReplyService(completion, new ObjectMapper());
        var arPinned = new ReplyLanguagePolicy.State("ar-SA", true);

        assertThat(BilingualReplyService.localizedError("RAG_RATE_LIMITED", "orig", "ar-AE"))
                .isEqualTo(ResourceBundle.getBundle("com.blueai.rag.chat.messages", Locale.forLanguageTag("ar-SA")).getString("spam"));

        // Arabic duals (يومان/أسبوعين/شهران/ساعتان) and Eastern Arabic digits (١٠, ٥٠) must match source quantities.
        String source = "Gói có 10 GB trong 2 ngày, 2 giờ, 2 tuần, 2 tháng, giá 50 SAR.";
        String validAr = "الباقة تشمل ١٠ جيجابايت لمدة يومين وساعتين وأسبوعين وشهرين بسعر ٥٠ SAR.";
        when(completion.complete(anyList())).thenReturn("{\"translation\":\"" + validAr + "\"}");
        assertThat(replies.localize(source, arPinned)).isEqualTo(validAr);

        for (String alias : ARABIC_ALIASES) {
            if ("ar-SA".equals(alias)) continue;
            var node = new BotStudioDtos.DialogNodeInput(
                    "welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                    "Xin chào", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0,
                    DialogContextReusePolicy.NONE, null, null, null,
                    Map.of(alias, new BotStudioDtos.DialogReplyInput("مرحباً (" + alias + ")", null, null)));
            var snapshot = new BotSnapshot(1, "bot", "owner", "Bot", "", 1, "vi", "Asia/Ho_Chi_Minh",
                    false, "", null, List.of(), List.of(), List.of(node));
            assertThat(replies.dialogSnapshot(snapshot, arPinned).dialogNodes().getFirst().responseText())
                    .as("alias %s", alias).isEqualTo("مرحباً (" + alias + ")");
        }
    }

    @Test
    void previewContextAndDialogRuntimeSupportAllArabicAliasesAndFolding() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            for (String locale : ARABIC_ALIASES) {
                var ctx = new BotStudioDtos.PreviewContext(
                        null, null, null, Map.of(), null, Map.of(), null, locale, true);
                assertThat(validator.validate(ctx)).as("PreviewContext %s", locale).isEmpty();
            }
        }

        var runtime = new DialogRuntimeService();
        var bot = new BotSnapshot(3, "bot", "owner", "Test", "", 1, "vi-VN", "Asia/Ho_Chi_Minh",
                true, "", null,
                List.of(new BotStudioDtos.IntentInput("consult", "Consult", List.of("باقة سفر"))),
                List.of(new BotStudioDtos.EntityInput("country", "Country",
                        List.of(new BotStudioDtos.EntityValueInput("EG", List.of("مصر")),
                                new BotStudioDtos.EntityValueInput("DE", List.of("ألمانيا"))))),
                List.of(new BotStudioDtos.DialogNodeInput("AskCountry", DialogNodeType.ROUTE, null, "consult", null, null,
                        "country", "Selected {{country}}", "Which country?", DialogNextStep.WAIT_FOR_REPLY,
                        null, null, 1, DialogContextReusePolicy.CONFIRMED_ONLY)));
        assertThat(runtime.evaluate(bot, null, "مَرْحَـبًا").trace().route()).isNotEqualTo("CORE");
        assertThat(runtime.evaluate(bot, null, "أجب بالعربية").trace().route()).isNotEqualTo("CORE");
        assertThat(runtime.evaluate(bot, null, "كيف أثبت eSIM؟").trace().route()).isEqualTo("CORE");

        // Arabic boundary guard: "مصرف" must NOT match "مصر", while "المانيا" (without Hamza) matches "ألمانيا"
        assertThat(runtime.evaluate(bot, null, "أريد مصرف").recognizedEntities()).doesNotContainKey("country");
        assertThat(runtime.evaluate(bot, null, "باقة سفر المانيا").recognizedEntities()).containsEntry("country", "DE");

        var hints = Map.of("country", new com.blueai.studio.service.DialogContextBridge.Suggestion("EG", "Linked"));
        var offered = runtime.evaluate(bot, null, "باقة سفر", hints);
        assertThat(offered.trace().route()).isEqualTo("CONTEXT_CONFIRMATION");
        assertThat(runtime.evaluate(bot, offered.context(), "تأكيد", hints).message()).isEqualTo("Selected EG");
        assertThat(runtime.evaluate(bot, offered.context(), "لا", hints).message()).isEqualTo("Which country?");
        assertThat(runtime.evaluate(bot, offered.context(), "إلغاء", hints).context().pendingEntity()).isNull();
    }
}
