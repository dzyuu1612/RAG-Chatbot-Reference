package com.blueai.studio.service;

import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import com.blueai.studio.dto.BotStudioDtos.DialogNodeInput;
import com.blueai.studio.dto.BotStudioDtos.EntityInput;
import com.blueai.studio.dto.BotStudioDtos.EntityValueInput;
import com.blueai.studio.dto.BotStudioDtos.IntentInput;
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.model.DialogContextReusePolicy;
import com.blueai.studio.model.DialogNextStep;
import com.blueai.studio.model.DialogNodeType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class DialogRuntimeServiceTest {
    private final DialogRuntimeService runtime = new DialogRuntimeService();

    private BotSnapshot snapshot() {
        List<IntentInput> intents = List.of(
                new IntentInput("consult", "Consult", List.of("อยากไป", "хочу eSIM", "plan")),
                new IntentInput("checkout", "Checkout", List.of("สั่งซื้อ"))
        );
        List<EntityInput> entities = List.of(
                new EntityInput("country", "Country", List.of(
                        new EntityValueInput("JP", List.of("ญี่ปุ่น", "япония"))
                )),
                new EntityInput("device", "Device", List.of(
                        new EntityValueInput("supported", List.of("รองรับ esim"))
                )),
                new EntityInput("sku", "SKU", List.of(
                        new EntityValueInput("JP-FIRST-86K", List.of("jp-first-86k")),
                        new EntityValueInput("JP-FIRST", List.of("jp-first"))
                ))
        );
        List<DialogNodeInput> nodes = List.of(
                new DialogNodeInput("AskCountry", DialogNodeType.ROUTE, null, "consult", null, null,
                        "country", "Selected {{country}}", "Which country?", DialogNextStep.WAIT_FOR_REPLY,
                        null, null, 1, DialogContextReusePolicy.CONFIRMED_ONLY)
        );
        return new BotSnapshot(3, "bot", "owner", "Test", "", 1, "vi-VN", "Asia/Ho_Chi_Minh",
                true, "", null, intents, entities, nodes);
    }

    @Test
    void supportsRussianAndThaiCancelConfirmAndDenyPhrasesIncludingJapaneseConfirmDeny() {
        var bot = snapshot();
        var hints = Map.of("country", new DialogContextBridge.Suggestion("JP", "Linked session"));
        var offered = runtime.evaluate(bot, null, "хочу eSIM", hints);
        assertThat(offered.trace().route()).isEqualTo("CONTEXT_CONFIRMATION");

        for (String cancel : List.of("отмена", "отменить", "ยกเลิก", "ยกเลิกค่ะ", "เริ่มใหม่")) {
            var cancelled = runtime.evaluate(bot, offered.context(), cancel, hints);
            assertThat(cancelled.context().pendingEntity()).as("cancel: %s", cancel).isNull();
            assertThat(cancelled.context().suggestedVariables()).isEmpty();
        }

        for (String confirm : List.of("да", "подтверждаю", "ใช่ค่ะ", "ยืนยัน", "ตกลงครับ", "はい", "確認")) {
            var confirmed = runtime.evaluate(bot, offered.context(), confirm, hints);
            assertThat(confirmed.message()).as("confirm: %s", confirm).isEqualTo("Selected JP");
            assertThat(confirmed.trace().confirmedEntities()).containsEntry("country", "JP");
        }

        for (String deny : List.of("нет", "неверно", "ไม่ใช่ค่ะ", "ไม่ครับ", "ไม่ถูกต้อง", "いいえ", "違います")) {
            var denied = runtime.evaluate(bot, offered.context(), deny, hints);
            assertThat(denied.message()).as("deny: %s", deny).isEqualTo("Which country?");
            assertThat(denied.context().suggestedVariables()).isEmpty();
        }
    }

    @Test
    void matchesThaiEntityAliasesInsideSpacelessSentencesAndPreservesSkuBoundaries() {
        var bot = snapshot();
        var offered = runtime.evaluate(bot, null, "อยากไป");
        assertThat(offered.context().pendingEntity()).isEqualTo("country");

        var matchedCountry = runtime.evaluate(bot, offered.context(), "อยากไปญี่ปุ่นครับ");
        assertThat(matchedCountry.recognizedEntities()).containsEntry("country", "JP");
        assertThat(matchedCountry.message()).isEqualTo("Selected JP");

        var matchedDevice = runtime.evaluate(bot, null, "มือถือรองรับ esimค่ะ");
        assertThat(matchedDevice.recognizedEntities()).containsEntry("device", "supported");

        var matchedSku = runtime.evaluate(bot, null, "แพ็กเกจjp-first-86kค่ะ");
        assertThat(matchedSku.recognizedEntities()).containsEntry("sku", "JP-FIRST-86K");
    }

    @Test
    void naturalCancelPhrasesResetContextUnlessDestinationOrQuestionIsPresent() {
        var bot = snapshot();
        var pending = new PreviewContext("consult", "country", "consult", Map.of("extra", "1"), "AskCountry");
        for (String cancel : List.of(
                "thôi hủy", "hủy không mua", "thôi không mua nữa",
                "kết thúc cuộc trò chuyện", "cancel order", "stop buying")) {
            var cancelled = runtime.evaluate(bot, pending, cancel);
            assertThat(cancelled.context().pendingEntity()).as("cancel: %s", cancel).isNull();
            assertThat(cancelled.context().variables()).as("vars: %s", cancel).isEmpty();
            assertThat(cancelled.message()).startsWith("Đã hủy yêu cầu hiện tại");
        }

        var withDestination = runtime.evaluate(bot, pending, "thôi hủy nhật bản япония");
        assertThat(withDestination.recognizedEntities()).containsEntry("country", "JP");

        var cancelQuestion = runtime.evaluate(bot, pending, "how to cancel order?");
        assertThat(cancelQuestion.trace().route()).isEqualTo("CORE");
    }

    @Test
    void shortIntentExampleDoesNotHijackLongKbQuestion() {
        List<IntentInput> intents = List.of(
                new IntentInput("quote", "Quote", List.of("báo giá")),
                new IntentInput("greeting", "Greeting", List.of("xin chào"))
        );
        List<DialogNodeInput> nodes = List.of(
                new DialogNodeInput("QuoteNode", DialogNodeType.ROUTE, null, "quote", null, null, null,
                        "Đây là báo giá mẫu.", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 1),
                new DialogNodeInput("GreetNode", DialogNodeType.ROUTE, null, "greeting", null, null, null,
                        "Chào bạn!", null, DialogNextStep.WAIT_FOR_REPLY, null, null, 2)
        );
        var bot = new BotSnapshot(3, "bot", "owner", "Test", "", 1, "vi-VN", "Asia/Ho_Chi_Minh",
                true, "", null, intents, List.of(), nodes);

        var longKbQuestion = runtime.evaluate(bot, null,
                "xin chào cho tôi hỏi chính sách hoàn tiền và báo giá có bao gồm thuế VAT hay không ạ");
        assertThat(longKbQuestion.matchedIntent()).isNull();
        assertThat(longKbQuestion.trace().route()).isEqualTo("CORE");
    }

    @Test
    void welcomeOverloadLocalizesAcrossAllCanonicalLanguages() {
        List<String> flagKeys = List.of(
                "blueai.chat.traditional-chinese-enabled",
                "blueai.chat.russian-enabled",
                "blueai.chat.thai-enabled",
                "blueai.chat.spanish-enabled",
                "blueai.chat.portuguese-enabled",
                "blueai.chat.german-enabled",
                "blueai.chat.italian-enabled",
                "blueai.chat.hindi-enabled",
                "blueai.chat.lao-enabled",
                "blueai.chat.khmer-enabled",
                "blueai.chat.arabic-enabled"
        );
        Map<String, String> previous = new java.util.HashMap<>();
        for (String key : flagKeys) {
            previous.put(key, System.getProperty(key));
            System.setProperty(key, "true");
        }
        try {
            var botNoNodes = new BotSnapshot(3, "bot", "owner", "Test", "", 1, "vi-VN", "Asia/Ho_Chi_Minh",
                    true, "", null, List.of(), List.of(), List.of());
            for (String code : List.of("vi", "en", "zh-CN", "zh-TW", "ko-KR", "ja-JP", "fr-FR", "es-ES",
                    "pt-PT", "de-DE", "it-IT", "ru-RU", "th-TH", "hi-IN", "lo-LA", "km-KH", "ar-SA")) {
                var welcomed = runtime.welcome(botNoNodes, new ReplyLanguagePolicy.State(code, false));
                assertThat(welcomed.message()).as("welcome %s", code).isNotBlank();
                assertThat(welcomed.context().replyLanguage()).isEqualTo(code);
                if (!"vi".equals(code)) {
                    assertThat(welcomed.message()).as("non-vi welcome %s", code).doesNotContain("Xin chào");
                }
            }
        } finally {
            previous.forEach((key, value) -> {
                if (value == null) System.clearProperty(key);
                else System.setProperty(key, value);
            });
        }
    }
}
