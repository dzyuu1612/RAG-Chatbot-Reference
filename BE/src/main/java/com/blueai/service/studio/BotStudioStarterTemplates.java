package com.blueai.service.studio;

import com.blueai.view.studio.BotStudioDtos.CustomizationInput;
import com.blueai.view.studio.BotStudioDtos.DialogNodeInput;
import com.blueai.view.studio.BotStudioDtos.EntityInput;
import com.blueai.view.studio.BotStudioDtos.EntityValueInput;
import com.blueai.view.studio.BotStudioDtos.IntentInput;
import com.blueai.model.studio.Bot;
import com.blueai.model.studio.DialogNextStep;
import com.blueai.model.studio.DialogNodeType;

import java.util.List;
import java.util.Locale;

/**
 * Starter intents, entities, dialog nodes, customization defaults, and string normalization helpers for Bot Studio.
 */
public final class BotStudioStarterTemplates {

    private BotStudioStarterTemplates() {}

    static List<IntentInput> starterIntents() {
        return List.of(
                new IntentInput("greeting", "Các lời chào", List.of("xin chào", "chào bạn", "hello", "hi", "bạn ơi")),
                new IntentInput("store_hours", "Hỏi giờ mở cửa theo chi nhánh", List.of(
                        "mấy giờ cửa hàng mở cửa", "chi nhánh mấy giờ đóng cửa", "giờ làm việc thế nào",
                        "hôm nay shop mở đến mấy giờ", "cho tôi hỏi giờ hoạt động", "cửa hàng còn mở không")));
    }

    static List<EntityInput> starterEntities() {
        return List.of(new EntityInput(
                "location",
                "Chi nhánh hoặc thành phố",
                List.of(
                        new EntityValueInput("Hà Nội", List.of("HN", "thủ đô")),
                        new EntityValueInput("HCM", List.of("TP.HCM", "Hồ Chí Minh", "Sài Gòn", "SG")),
                        new EntityValueInput("Đà Nẵng", List.of("DN")))));
    }

    static List<DialogNodeInput> starterNodes() {
        return List.of(
                new DialogNodeInput(
                        "Welcome", DialogNodeType.WELCOME, null, null, null, null, null,
                        "Xin chào! Mình có thể giúp bạn tra cứu giờ mở cửa theo chi nhánh.", null,
                        DialogNextStep.WAIT_FOR_REPLY, null, null, 0),
                new DialogNodeInput(
                        "Greeting", DialogNodeType.ROUTE, null, "greeting", null, null, null,
                        "Chào bạn! Bạn muốn hỏi giờ mở cửa của chi nhánh nào?", null,
                        DialogNextStep.WAIT_FOR_REPLY, null, null, 10),
                new DialogNodeInput(
                        "Shop hours", DialogNodeType.ROUTE, null, "store_hours", null, null, null,
                        "", null,
                        DialogNextStep.SKIP_USER_INPUT, null, null, 20),
                new DialogNodeInput(
                        "Hà Nội hours", DialogNodeType.ROUTE, "Shop hours", "store_hours", "location", "Hà Nội", null,
                        "Chi nhánh Hà Nội mở cửa từ 08:00 đến 21:00 mỗi ngày.", null,
                        DialogNextStep.WAIT_FOR_REPLY, null, null, 30),
                new DialogNodeInput(
                        "HCM hours", DialogNodeType.ROUTE, "Shop hours", "store_hours", "location", "HCM", null,
                        "Chi nhánh HCM mở cửa từ 08:00 đến 22:00 mỗi ngày.", null,
                        DialogNextStep.WAIT_FOR_REPLY, null, null, 40),
                new DialogNodeInput(
                        "Đà Nẵng hours", DialogNodeType.ROUTE, "Shop hours", "store_hours", "location", "Đà Nẵng", null,
                        "Chi nhánh Đà Nẵng mở cửa từ 08:30 đến 21:00 mỗi ngày.", null,
                        DialogNextStep.WAIT_FOR_REPLY, null, null, 50),
                new DialogNodeInput(
                        "Ask location", DialogNodeType.ROUTE, "Shop hours", "store_hours", null, null, "location",
                        "Chi nhánh {{location}} hiện chưa có lịch hoạt động được cấu hình.",
                        "Bạn muốn hỏi giờ mở cửa của chi nhánh nào?",
                        DialogNextStep.WAIT_FOR_REPLY, null,
                        "Mình chưa nhận ra chi nhánh đó. Bạn hãy chọn Hà Nội, HCM hoặc Đà Nẵng nhé.", 90),
                new DialogNodeInput(
                        "Anything else", DialogNodeType.FALLBACK, null, null, null, null, null,
                        "Mình chưa hiểu yêu cầu. Hiện tại bạn có thể hỏi giờ mở cửa của Hà Nội, HCM hoặc Đà Nẵng.", null,
                        DialogNextStep.WAIT_FOR_REPLY, null, null, 999));
    }

    static CustomizationInput customization(Bot bot) {
        return new CustomizationInput(
                bot.getIdentityRole(), bot.getTonePreset(), bot.getAnswerLength(), bot.getResponseStructure(),
                bot.getProactivity(), bot.getCitationPolicy(), bot.getNoSourcePolicy(), bot.getPreferredTerms(),
                bot.getForbiddenTerms(), bot.getFallbackMessage(), bot.getEscalationMessage(), bot.getResponseProfile()
        ).withDefaults();
    }

    static CustomizationInput customization(CustomizationInput value) {
        return (value == null ? CustomizationInput.defaults() : value).withDefaults();
    }

    static String key(String value) {
        return value.trim().toLowerCase(Locale.ROOT);
    }

    static String trimToNull(String value) {
        return isBlank(value) ? null : value.trim();
    }

    static String blankToDefault(String value, String defaultValue) {
        return isBlank(value) ? defaultValue : value.trim();
    }

    static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    static String valueOrDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
