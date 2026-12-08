package com.blueai.rag.chat.service;

import com.blueai.product.model.ProductConversationState;
import com.blueai.rag.context.ConversationHistoryMessage;
import com.blueai.rag.context.ResolvedConversationContext;
import com.blueai.rag.conversation.model.MessageRole;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class TripPlannerQueryEnricherTest {

    @Test
    void enrichesPronounFollowUpFromRecentUserHistory() {
        List<LlmChatMessage> history = List.of(
                new LlmChatMessage("user", "Mình thích nghỉ dưỡng biển ở Thái Lan 5 ngày"),
                new LlmChatMessage("assistant", "Bạn có thể cân nhắc Phuket hoặc Koh Samui.")
        );

        String enriched = TripPlannerQueryEnricher.enrichForKbRetrieval(
                "Ở đó có luật hay kiêng kỵ gì cần lưu ý không?", history, true, false);

        assertThat(enriched)
                .startsWith("Ở đó có luật hay kiêng kỵ gì cần lưu ý không?")
                .contains("Thái Lan", "Thailand", "travel laws customs etiquette");
    }

    @Test
    void enrichesFromSingleDestinationAssistantMessageAndSkipsAmbiguousAssistantList() {
        List<LlmChatMessage> singleDestinationHistory = List.of(
                new LlmChatMessage("user", "Gợi ý giúp mình một nơi thư giãn 4 ngày"),
                new LlmChatMessage("assistant", "Nhật Bản có suối nước nóng và nhịp sống rất dễ chịu.")
        );
        String singleEnriched = TripPlannerQueryEnricher.enrichForKbRetrieval(
                "Ở đó có quy định gì về hút thuốc hoặc hình xăm không?", singleDestinationHistory, true, false);
        assertThat(singleEnriched).contains("Nhật Bản", "Japan", "travel laws customs etiquette");

        List<LlmChatMessage> multiDestinationHistory = List.of(
                new LlmChatMessage("user", "Gợi ý giúp mình vài nơi đi xả stress"),
                new LlmChatMessage("assistant", "Bạn có thể chọn Thái Lan, Nhật Bản, Hàn Quốc hoặc Singapore.")
        );
        String multiQuestion = "Ở đó có quy định gì cần lưu ý không?";
        assertThat(TripPlannerQueryEnricher.enrichForKbRetrieval(multiQuestion, multiDestinationHistory, true, false))
                .isEqualTo(multiQuestion);
    }

    @Test
    void limitsHistoryScanToThreeMessagesAndCapsAtTwoCountries() {
        List<LlmChatMessage> olderThanThree = List.of(
                new LlmChatMessage("user", "Mình muốn đi Thái Lan"),
                new LlmChatMessage("assistant", "Rất tuyệt!"),
                new LlmChatMessage("user", "Mình đi cuối tuần"),
                new LlmChatMessage("assistant", "Bạn thích hoạt động gì?")
        );
        String followUp = "Ở đó có lưu ý gì không?";
        assertThat(TripPlannerQueryEnricher.enrichForKbRetrieval(followUp, olderThanThree, true, false))
                .isEqualTo(followUp);

        String threeCountries = TripPlannerQueryEnricher.enrichForKbRetrieval(
                "Lịch trình và luật ở Thái Lan, Nhật Bản, Hàn Quốc thế nào?", List.of(), true, false);
        assertThat(threeCountries).contains("travel laws customs etiquette");
        long englishCount = List.of("Japan", "South Korea", "Thailand").stream()
                .filter(threeCountries::contains)
                .count();
        assertThat(englishCount).isEqualTo(2);
    }

    @Test
    void leavesNonConversationalContextRecallAndPolicyOrSupportQueriesUnchanged() {
        List<LlmChatMessage> thailandHistory = List.of(
                new LlmChatMessage("user", "Mình đi Thái Lan 5 ngày")
        );

        String localLawQuestion = "Ở đó có luật cấm vape không?";
        assertThat(TripPlannerQueryEnricher.enrichForKbRetrieval(localLawQuestion, thailandHistory, false, false))
                .isEqualTo(localLawQuestion);
        assertThat(TripPlannerQueryEnricher.enrichForKbRetrieval(localLawQuestion, thailandHistory, true, true))
                .isEqualTo(localLawQuestion);

        for (String untouched : List.of(
                "chính sách hoàn tiền",
                "mình sử dụng iphone lock",
                "tư vấn gói eSIM Thái Lan 5 ngày",
                "cài đặt eSIM trên iPhone")) {
            assertThat(TripPlannerQueryEnricher.enrichForKbRetrieval(untouched, thailandHistory, true, false))
                    .isEqualTo(untouched);
        }
    }

    @Test
    void convertsResolvedContextHistoryAndClearsIncompleteProductStateOnTripCue() {
        ResolvedConversationContext context = new ResolvedConversationContext(
                "Ở đó có quy định nhập cảnh gì không?",
                List.of(
                        new ConversationHistoryMessage(MessageRole.USER, "Mình chọn đi Thụy Sĩ 7 ngày"),
                        new ConversationHistoryMessage(MessageRole.ASSISTANT, "Thụy Sĩ rất đẹp.")
                ),
                "",
                List.of(),
                List.of(),
                List.of(),
                false);

        assertThat(TripPlannerQueryEnricher.toLlmHistory(context)).containsExactly(
                new LlmChatMessage("user", "Mình chọn đi Thụy Sĩ 7 ngày"),
                new LlmChatMessage("assistant", "Thụy Sĩ rất đẹp.")
        );
        assertThat(TripPlannerQueryEnricher.enrichForKbRetrieval(context.retrievalQuery(), context, true))
                .contains("Thụy Sĩ", "Switzerland", "travel laws customs etiquette");

        ProductConversationState incomplete = new ProductConversationState(
                1, Set.of(), List.of(5), false, false, false, false,
                null, null, null, null, false, null, false, null, false, List.of());
        ProductConversationState withCountry = new ProductConversationState(
                1, Set.of("TH"), List.of(5), false, false, false, false,
                null, null, null, null, false, null, false, null, false, List.of());
        ProductConversationState withDisplayed = incomplete.withDisplayedSkus(List.of("TH-5GB-30D"));
        ProductConversationState withSelected = incomplete.withSelectedSku("TH-5GB-30D");

        String tripQuestion = "Gợi ý giúp mình lịch trình du lịch 5 ngày";
        assertThat(TripPlannerQueryEnricher.shouldClearIncompleteProductState(tripQuestion, incomplete)).isTrue();
        assertThat(TripPlannerQueryEnricher.shouldClearIncompleteProductState("chính sách hoàn tiền", incomplete)).isFalse();
        assertThat(TripPlannerQueryEnricher.shouldClearIncompleteProductState(tripQuestion, null)).isFalse();
        assertThat(TripPlannerQueryEnricher.shouldClearIncompleteProductState(tripQuestion, withCountry)).isFalse();
        assertThat(TripPlannerQueryEnricher.shouldClearIncompleteProductState(tripQuestion, withDisplayed)).isFalse();
        assertThat(TripPlannerQueryEnricher.shouldClearIncompleteProductState(tripQuestion, withSelected)).isFalse();
    }
}
