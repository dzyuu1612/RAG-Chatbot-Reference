package com.blueai.studio;

import com.blueai.studio.dto.BotStudioDtos.DialogNodeInput;
import com.blueai.studio.dto.BotStudioDtos.EntityInput;
import com.blueai.studio.dto.BotStudioDtos.EntityValueInput;
import com.blueai.studio.dto.BotStudioDtos.IntentInput;
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.dto.BotStudioDtos.RuntimeResponse;
import com.blueai.studio.model.DialogContextReusePolicy;
import com.blueai.studio.model.DialogNextStep;
import com.blueai.studio.model.DialogNodeType;
import com.blueai.studio.service.BotSnapshot;
import com.blueai.studio.service.DialogConfigurationValidator;
import com.blueai.studio.service.DialogRuntimeService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OrderCheckoutDialogRuntimeTest {

    private final DialogRuntimeService runtime = new DialogRuntimeService();

    private static final Map<String, String> SAMPLE_SYSTEM_VARS = Map.of(
            "selected_sku", "ESIM-JP-7D-10GB",
            "selected_plan_name", "Japan 7 Ngày 10GB",
            "selected_price", "290.000 VND",
            "selected_days", "7",
            "selected_data", "10GB",
            "selected_coverage", "Nhật Bản",
            "selected_sandbox_note", " (Dữ liệu đơn hàng sandbox, chưa thu tiền thật)"
    );

    @Test
    void evaluateWithSystemVariablesInterpolatesCheckoutPlaceholders() {
        BotSnapshot bot = checkoutSnapshot();

        RuntimeResponse confirmStep = runtime.evaluate(bot, null, "chốt gói này", Map.of(), SAMPLE_SYSTEM_VARS);
        assertThat(confirmStep.fallback()).isFalse();
        assertThat(confirmStep.matchedNode()).isEqualTo("Checkout - Confirm Plan");
        assertThat(confirmStep.matchedIntent()).isEqualTo("order_checkout");
        assertThat(confirmStep.context().pendingEntity()).isEqualTo("device_esim_ready");
        assertThat(confirmStep.message())
                .contains("ESIM-JP-7D-10GB", "Japan 7 Ngày 10GB", "290.000 VND", "Dữ liệu đơn hàng sandbox")
                .doesNotContain("{{selected_");
        assertThat(runtime.isOrderCheckoutResponse(bot, confirmStep)).isTrue();

        RuntimeResponse readyStep = runtime.evaluate(bot, confirmStep.context(), "máy hỗ trợ esim", Map.of(), SAMPLE_SYSTEM_VARS);
        assertThat(readyStep.fallback()).isFalse();
        assertThat(readyStep.matchedNode()).isEqualTo("Checkout - Ready");
        assertThat(readyStep.context().pendingEntity()).isNull();
        assertThat(readyStep.message())
                .contains("ESIM-JP-7D-10GB", "Japan 7 Ngày 10GB", "290.000 VND", "Dữ liệu đơn hàng sandbox")
                .doesNotContain("{{selected_");
        assertThat(runtime.isOrderCheckoutResponse(bot, readyStep)).isTrue();

        RuntimeResponse checkDeviceStep = runtime.evaluate(bot, confirmStep.context(), "chưa chắc máy có hỗ trợ không", Map.of(), SAMPLE_SYSTEM_VARS);
        assertThat(checkDeviceStep.fallback()).isFalse();
        assertThat(checkDeviceStep.matchedNode()).isEqualTo("Checkout - Check Device First");
        assertThat(checkDeviceStep.message())
                .contains("ESIM-JP-7D-10GB", "Japan 7 Ngày 10GB", "290.000 VND", "*#06#")
                .doesNotContain("{{selected_");
        assertThat(runtime.isOrderCheckoutResponse(bot, checkDeviceStep)).isTrue();
    }

    @Test
    void systemVariablesDoNotSatisfyRequiredEntityOrLeakIntoRecognizedEntitiesOrContext() {
        BotSnapshot bot = checkoutSnapshot();
        Map<String, String> injectedVars = Map.of(
                "device_esim_ready", "supported",
                "selected_sku", "ESIM-JP-7D-10GB",
                "selected_plan_name", "Japan 7 Ngày 10GB",
                "selected_price", "290.000 VND",
                "selected_sandbox_note", " (Sandbox)"
        );

        RuntimeResponse step = runtime.evaluate(bot, null, "tôi muốn đặt mua", Map.of(), injectedVars);

        assertThat(step.matchedNode()).isEqualTo("Checkout - Confirm Plan");
        assertThat(step.context().pendingEntity()).isEqualTo("device_esim_ready");
        assertThat(step.recognizedEntities())
                .doesNotContainKeys("device_esim_ready", "selected_sku", "selected_plan_name", "selected_price", "selected_sandbox_note");
        assertThat(step.context().variables())
                .doesNotContainKeys("device_esim_ready", "selected_sku", "selected_plan_name", "selected_price", "selected_sandbox_note");
        assertThat(step.message()).doesNotContain("sẵn sàng chốt gói");

        RuntimeResponse fourArgDefault = runtime.evaluate(bot, null, "tôi muốn đặt mua", Map.of());
        assertThat(fourArgDefault.matchedNode()).isEqualTo("Checkout - Confirm Plan");
        assertThat(fourArgDefault.message()).contains("{{selected_sku}}");
    }

    @Test
    void userRecognizedVariablesTakePrecedenceOverSystemVariablesDuringRendering() {
        BotSnapshot bot = new BotSnapshot(
                2, "bot-precedence", "owner", "Order Precedence", "", 1,
                "vi-VN", "Asia/Ho_Chi_Minh", true, "", null,
                List.of(new IntentInput("order_checkout", "Checkout", List.of("đặt mua gói"))),
                List.of(new EntityInput("selected_sku", "SKU", List.of(
                        new EntityValueInput("USER-OVERRIDE-SKU", List.of("user override sku"))
                ))),
                List.of(new DialogNodeInput(
                        "Checkout - Custom", DialogNodeType.ROUTE, null, "order_checkout",
                        null, null, null,
                        "Đang chốt {{selected_sku}} - {{selected_plan_name}}",
                        null, DialogNextStep.WAIT_FOR_REPLY, null, null, 10, DialogContextReusePolicy.NONE
                ))
        );

        RuntimeResponse response = runtime.evaluate(
                bot,
                null,
                "đặt mua gói user override sku",
                Map.of(),
                Map.of("selected_sku", "SYS-SKU", "selected_plan_name", "Gói Hệ Thống")
        );

        assertThat(response.message()).isEqualTo("Đang chốt USER-OVERRIDE-SKU - Gói Hệ Thống");
        assertThat(response.context().variables()).containsEntry("selected_sku", "USER-OVERRIDE-SKU");
        assertThat(response.context().variables()).doesNotContainKey("selected_plan_name");
    }

    @Test
    void isOrderCheckoutResponseDistinguishesCheckoutRoutesFromConsultationAndFallback() {
        BotSnapshot bot = checkoutSnapshot();

        RuntimeResponse consult = runtime.evaluate(bot, null, "tư vấn esim du lịch", Map.of(), SAMPLE_SYSTEM_VARS);
        assertThat(consult.fallback()).isFalse();
        assertThat(consult.matchedNode()).isEqualTo("Consultation");
        assertThat(consult.matchedIntent()).isEqualTo("consult_esim_general");
        assertThat(runtime.isOrderCheckoutResponse(bot, consult)).isFalse();

        RuntimeResponse fallback = runtime.evaluate(bot, null, "thời tiết hôm nay thế nào", Map.of(), SAMPLE_SYSTEM_VARS);
        assertThat(fallback.fallback()).isTrue();
        assertThat(fallback.matchedNode()).isEqualTo("Fallback");
        assertThat(runtime.isOrderCheckoutResponse(bot, fallback)).isFalse();

        RuntimeResponse welcome = runtime.welcome(bot);
        assertThat(welcome.matchedNode()).isEqualTo("Welcome");
        assertThat(runtime.isOrderCheckoutResponse(bot, welcome)).isFalse();

        RuntimeResponse byIntentOnly = new RuntimeResponse(
                "Đã nhận yêu cầu đặt hàng", "dat_hang", Map.of(), "Plain Order Route",
                new PreviewContext(null, null, "dat_hang", Map.of()), false
        );
        assertThat(runtime.isOrderCheckoutResponse(bot, byIntentOnly)).isTrue();

        RuntimeResponse byPlaceholderOnly = new RuntimeResponse(
                "Gói ESIM-JP-7D-10GB", "custom_action", Map.of(), "Checkout - Confirm Plan",
                new PreviewContext(null, null, "custom_action", Map.of()), false
        );
        assertThat(runtime.isOrderCheckoutResponse(bot, byPlaceholderOnly)).isTrue();

        RuntimeResponse externalCore = new RuntimeResponse(
                "Trả lời từ AI", "order_checkout", Map.of(), "BlueAI Core",
                new PreviewContext(null, null, "order_checkout", Map.of()), false
        );
        assertThat(runtime.isOrderCheckoutResponse(bot, externalCore)).isFalse();
        assertThat(runtime.isOrderCheckoutResponse(null, byIntentOnly)).isFalse();
        assertThat(runtime.isOrderCheckoutResponse(bot, null)).isFalse();
    }

    @Test
    void checkoutBlueprintPassesDialogConfigurationValidatorWithoutErrors() {
        BotSnapshot bot = checkoutSnapshot();
        var diagnostics = new DialogConfigurationValidator().analyze(bot.dialogNodes(), bot.entities());
        assertThat(diagnostics).noneMatch(d -> d.severity() == DialogConfigurationValidator.Severity.ERROR);
    }

    private BotSnapshot checkoutSnapshot() {
        List<IntentInput> intents = List.of(
                new IntentInput("consult_esim_general", "Tư vấn chung về eSIM", List.of("tư vấn esim du lịch", "tư vấn gói esim")),
                new IntentInput("order_checkout", "Chốt đơn / đặt mua gói eSIM đã chọn", List.of("chốt gói này", "tôi muốn đặt mua", "mua gói này", "đặt hàng"))
        );

        List<EntityInput> entities = List.of(
                new EntityInput("device_esim_ready", "Trạng thái thiết bị hỗ trợ eSIM", List.of(
                        new EntityValueInput("supported", List.of("máy hỗ trợ esim", "hỗ trợ esim", "có esim", "đã hỗ trợ", "supported")),
                        new EntityValueInput("unknown_or_unsupported", List.of("chưa chắc", "chưa chắc máy có hỗ trợ không", "không rõ", "chưa hỗ trợ", "không hỗ trợ"))
                ))
        );

        List<DialogNodeInput> nodes = List.of(
                new DialogNodeInput(
                        "Welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                        "Xin chào! Mình có thể tư vấn gói eSIM hoặc hỗ trợ chốt đơn {{selected_sku}}.",
                        null, DialogNextStep.WAIT_FOR_REPLY, null, null, 0, DialogContextReusePolicy.NONE
                ),
                new DialogNodeInput(
                        "Consultation", DialogNodeType.ROUTE, null, "consult_esim_general", null, null, null,
                        "Bạn đang cần tư vấn eSIM đi quốc gia nào và trong bao nhiêu ngày?",
                        null, DialogNextStep.WAIT_FOR_REPLY, null, null, 10, DialogContextReusePolicy.NONE
                ),
                new DialogNodeInput(
                        "Checkout - Confirm Plan", DialogNodeType.ROUTE, null, "order_checkout",
                        null, null, "device_esim_ready",
                        "",
                        "Bạn đã chọn gói {{selected_plan_name}} (mã {{selected_sku}}, giá {{selected_price}}). Thiết bị của bạn đã hỗ trợ eSIM chưa?{{selected_sandbox_note}}",
                        DialogNextStep.SKIP_USER_INPUT, null,
                        "Mình chưa rõ máy của bạn có hỗ trợ eSIM cho gói {{selected_plan_name}} ({{selected_sku}}) hay chưa. Bạn trả lời 'hỗ trợ eSIM' hoặc 'chưa chắc' nhé.",
                        20, DialogContextReusePolicy.NONE
                ),
                new DialogNodeInput(
                        "Checkout - Ready", DialogNodeType.ROUTE, "Checkout - Confirm Plan", "order_checkout",
                        "device_esim_ready", "supported", null,
                        "Sẵn sàng chốt đơn gói {{selected_plan_name}} (mã {{selected_sku}}, giá {{selected_price}}). Vui lòng để lại email nhận mã eSIM.{{selected_sandbox_note}}",
                        null, DialogNextStep.WAIT_FOR_REPLY, null, null, 30, DialogContextReusePolicy.NONE
                ),
                new DialogNodeInput(
                        "Checkout - Check Device First", DialogNodeType.ROUTE, "Checkout - Confirm Plan", "order_checkout",
                        "device_esim_ready", "unknown_or_unsupported", null,
                        "Trước khi chốt gói {{selected_plan_name}} ({{selected_sku}}, giá {{selected_price}}), bạn hãy bấm *#06# để kiểm tra máy có mã EID (eSIM) không nhé.{{selected_sandbox_note}}",
                        null, DialogNextStep.WAIT_FOR_REPLY, null, null, 40, DialogContextReusePolicy.NONE
                ),
                new DialogNodeInput(
                        "Plain Order Route", DialogNodeType.ROUTE, null, "dat_hang",
                        null, null, null,
                        "Đã ghi nhận yêu cầu đặt hàng.",
                        null, DialogNextStep.WAIT_FOR_REPLY, null, null, 50, DialogContextReusePolicy.NONE
                ),
                new DialogNodeInput(
                        "Fallback", DialogNodeType.FALLBACK, null, null, null, null, null,
                        "Mình chưa hiểu yêu cầu này ({{selected_sku}}).",
                        null, DialogNextStep.WAIT_FOR_REPLY, null, null, 999, DialogContextReusePolicy.NONE
                )
        );

        return new BotSnapshot(
                2, "order-checkout-test", "owner", "Order Checkout Bot", "Test snapshot", 1,
                "vi-VN", "Asia/Ho_Chi_Minh", false, "", null, intents, entities, nodes
        );
    }
}
