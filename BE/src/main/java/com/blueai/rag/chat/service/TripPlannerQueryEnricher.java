package com.blueai.rag.chat.service;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.locale.ProductLabels;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.pipeline.tier1.ProductCountryMatcher;
import com.blueai.product.pipeline.tier1.ProductCueFilter;
import com.blueai.rag.context.ConversationHistoryMessage;
import com.blueai.rag.context.ResolvedConversationContext;
import com.blueai.rag.conversation.model.MessageRole;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Enriches conversational KB retrieval queries with destination names (from current turn or recent history)
 * for trip-planning and local-law/culture queries while leaving support, policy, and eSIM-setup queries intact.
 */
final class TripPlannerQueryEnricher {

    private static final int MAX_HISTORY_MESSAGES = 3;
    private static final int MAX_ENRICHED_COUNTRIES = 2;
    private static final String ANCHOR_MARKER = "\nChủ đề hội thoại gần đây:";

    private static final Pattern SUPPORT_OR_POLICY_CUE = Pattern.compile(
            "\\b(?:chinh sach|hoan tien|huy don|bao hanh|thanh toan|hoa don|cai dat|kich hoat|"
                    + "khoa mang|carrier lock|iphone lock|ma qr|qr code|ho tro|cskh|hotline|zalo|"
                    + "refund|cancellation|warranty|payment|invoice|install|activate|activation|"
                    + "apn|eid|imei|iccid|smdp|customer support|troubleshooting)\\b"
                    + "|(?<![a-z0-9])blu-esim-[a-z0-9._-]{1,140}");

    private static final Pattern TRAVEL_KB_CUE = Pattern.compile(
            "\\b(?:o do|ben do|nuoc do|noi do|cho do|dat nuoc do|quoc gia do|"
                    + "luat|phap luat|quy dinh|phong tuc|van hoa|kieng ky|cam ky|luu y|canh bao|"
                    + "hanh ly|nhap canh|xuat canh|hai quan|hoan thue|mien thue|thue|"
                    + "hut thuoc|thuoc la|thuoc la dien tu|vape|ruou bia|do uong co con|"
                    + "mac gi|trang phuc|an mac|chua|den chua|tip|tien boa|phat|muc phat|tien phat|"
                    + "visa|thi thuc|ho chieu|o dau|an gi|choi gi|di dau|lich trinh|du lich|nghi duong|"
                    + "chuyen di|diem den|khuay khoa|xa stress|khach san|resort|san bay|tau dien|di chuyen|"
                    + "there|that country|that place|local law|local laws|local rule|local rules|"
                    + "etiquette|customs|culture|cultural|taboo|dress code|tipping|tax free|tax-free|"
                    + "smoking|vaping|e-cigarette|alcohol|fine|fines|penalty|baggage|luggage|immigration)\\b"
                    + "|태국|일본|스위스|법률|규정|문화|예절|금기|전자담배|흡연|입국|세관|팁");

    private static final Pattern TRAVEL_FOLLOWUP_CUE = Pattern.compile(
            "\\b(?:o do|ben do|nuoc do|noi do|cho do|dat nuoc do|quoc gia do|"
                    + "luu y|kieng ky|cam ky|luat|phap luat|quy dinh|phong tuc|van hoa|"
                    + "lich trinh|mac gi|an gi|choi gi|o dau|di dau|hanh ly|nhap canh|hoan thue|"
                    + "hut thuoc|vape|tip|chua|visa|phat|there|that country|that place|"
                    + "etiquette|rules|customs|culture|local law|local laws|dress code|tipping|smoking|vaping)\\b"
                    + "|법률|규정|문화|예절|금기");

    private TripPlannerQueryEnricher() {
    }

    static List<LlmChatMessage> toLlmHistory(ResolvedConversationContext context) {
        if (context == null || context.recentHistory() == null || context.recentHistory().isEmpty()) {
            return List.of();
        }
        List<LlmChatMessage> messages = new ArrayList<>(context.recentHistory().size());
        for (ConversationHistoryMessage item : context.recentHistory()) {
            messages.add(new LlmChatMessage(
                    item.role() == MessageRole.USER ? "user" : "assistant",
                    item.content()));
        }
        return messages;
    }

    static String enrichForKbRetrieval(
            String question, ResolvedConversationContext context, boolean conversationalMode) {
        return enrichForKbRetrieval(
                question,
                toLlmHistory(context),
                conversationalMode,
                context != null && context.contextRecall());
    }

    static String enrichForKbRetrieval(
            String question, List<LlmChatMessage> history, boolean conversationalMode, boolean contextRecall) {
        if (!conversationalMode || contextRecall || question == null || question.isBlank()) {
            return question;
        }
        String currentTurn = stripContextualAnchor(question);
        String norm = ProductCatalogService.normalize(currentTurn);
        boolean hasTravelCue = ProductCueFilter.hasTripPlanningCue(currentTurn)
                || TRAVEL_KB_CUE.matcher(norm).find();
        if (!hasTravelCue) {
            return question;
        }
        if ((SUPPORT_OR_POLICY_CUE.matcher(norm).find() || ProductCueFilter.hasExplicitConnectivityCue(currentTurn))
                && !TRAVEL_KB_CUE.matcher(norm).find()) {
            return question;
        }

        List<String> isoCodes = resolveDestinationCodes(currentTurn, norm, history);
        if (isoCodes.isEmpty()) {
            return question;
        }

        Set<String> countryTokens = new LinkedHashSet<>();
        for (String code : isoCodes) {
            String viName = ProductLabels.country(code, "vi");
            if (viName != null && !viName.isBlank()) {
                countryTokens.add(viName.trim());
            }
            String enName = Locale.of("", code).getDisplayCountry(Locale.ENGLISH);
            if (enName != null && !enName.isBlank()) {
                countryTokens.add(enName.trim());
            }
        }
        if (countryTokens.isEmpty()) {
            return question;
        }
        return question + " " + String.join(" ", countryTokens) + " travel laws customs etiquette";
    }

    static boolean shouldClearIncompleteProductState(String question, ProductConversationState state) {
        return state != null
                && (state.countries() == null || state.countries().isEmpty())
                && (state.displayedSkus() == null || state.displayedSkus().isEmpty())
                && (state.selectedSku() == null || state.selectedSku().isBlank())
                && ProductCueFilter.hasTripPlanningCue(question);
    }

    private static List<String> resolveDestinationCodes(
            String currentTurn, String normalizedTurn, List<LlmChatMessage> history) {
        Set<String> direct = ProductCountryMatcher.countryCodes(currentTurn);
        if (!direct.isEmpty()) {
            return direct.stream().limit(MAX_ENRICHED_COUNTRIES).toList();
        }
        if (!TRAVEL_FOLLOWUP_CUE.matcher(normalizedTurn).find() || history == null || history.isEmpty()) {
            return List.of();
        }
        List<LlmChatMessage> recent = recentNonBlankMessages(history);
        for (LlmChatMessage msg : recent) {
            if ("user".equalsIgnoreCase(msg.role())) {
                Set<String> codes = ProductCountryMatcher.countryCodes(msg.content());
                if (!codes.isEmpty()) {
                    return codes.stream().limit(MAX_ENRICHED_COUNTRIES).toList();
                }
            }
        }
        for (LlmChatMessage msg : recent) {
            if ("assistant".equalsIgnoreCase(msg.role())) {
                Set<String> codes = ProductCountryMatcher.countryCodes(msg.content());
                if (codes.size() == 1) {
                    return List.copyOf(codes);
                }
            }
        }
        return List.of();
    }

    private static List<LlmChatMessage> recentNonBlankMessages(List<LlmChatMessage> history) {
        List<LlmChatMessage> recent = new ArrayList<>(MAX_HISTORY_MESSAGES);
        for (int i = history.size() - 1; i >= 0 && recent.size() < MAX_HISTORY_MESSAGES; i--) {
            LlmChatMessage msg = history.get(i);
            if (msg != null && msg.content() != null && !msg.content().isBlank()) {
                recent.add(msg);
            }
        }
        return recent;
    }

    private static String stripContextualAnchor(String question) {
        int idx = question.indexOf(ANCHOR_MARKER);
        return idx >= 0 ? question.substring(0, idx) : question;
    }
}
