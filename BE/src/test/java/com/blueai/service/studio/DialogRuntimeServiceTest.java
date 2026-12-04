package com.blueai.service.studio;

import com.blueai.view.studio.BotStudioDtos.DialogNodeInput;
import com.blueai.view.studio.BotStudioDtos.EntityInput;
import com.blueai.view.studio.BotStudioDtos.EntityValueInput;
import com.blueai.view.studio.BotStudioDtos.IntentInput;
import com.blueai.model.studio.DialogContextReusePolicy;
import com.blueai.model.studio.DialogNextStep;
import com.blueai.model.studio.DialogNodeType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import com.blueai.model.studio.BotSnapshot;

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
}
