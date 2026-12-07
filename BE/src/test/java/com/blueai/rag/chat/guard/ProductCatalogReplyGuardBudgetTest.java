package com.blueai.rag.chat.guard;

import com.blueai.rag.chat.service.GroundedReplyComposer;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.RagChatReplyBuilder;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.rag.chat.service.RagRestClientFactory;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.rag.chat.RagChatProperties;
import com.blueai.rag.context.ResolvedConversationContext;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.blueai.rag.conversation.repository.ConversationMessageRepository;
import com.blueai.rag.document.model.RagDocument;
import com.blueai.rag.document.repository.RagDocumentRepository;
import com.blueai.studio.service.BotSnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProductCatalogReplyGuardBudgetTest {

    private static final ReplyLanguagePolicy.State VI = new ReplyLanguagePolicy.State("vi", true);
    private static final ReplyLanguagePolicy.State EN = new ReplyLanguagePolicy.State("en", true);

    private static ProductFacts fact(String sku, Set<String> countries, String price, String currency, String env) {
        return new ProductFacts(
                sku,
                "Travel eSIM " + sku,
                countries,
                7,
                new ProductFacts.DataAllowance(BigDecimal.valueOf(3072), "MB", ProductFacts.DataAllowance.Period.TOTAL),
                new BigDecimal(price),
                currency,
                new ProductFacts.Provenance("https://catalog.test", env, "snap-1", Instant.now())
        );
    }

    private static ProductConversationState stateWithBudgetAndQuantity(
            String budgetAmount,
            String budgetCurrency,
            boolean budgetPending,
            Integer quantity,
            String selectedSku) {
        ProductSalesRequirements requirements = new ProductSalesRequirements(
                null, Set.of(), quantity, false, Set.of(), List.of());
        return new ProductConversationState(
                1, Set.of("JP"), List.of(7), false, false, false, false,
                null, null, budgetAmount, budgetCurrency, budgetPending,
                null, false, selectedSku, false, List.of(),
                requirements, null, null, null, Map.of());
    }

    private static RagChatReplyBuilder replyBuilder(RagCompletionClient completionClient) {
        RagChatProperties properties = new RagChatProperties();
        properties.setConversationalModeEnabled(true);
        RagDocumentRepository documentRepository = mock(RagDocumentRepository.class);
        RagRestClientFactory restClientFactory = mock(RagRestClientFactory.class);
        ObjectMapper mapper = new ObjectMapper();
        return new RagChatReplyBuilder(
                mock(ConversationMessageRepository.class),
                documentRepository,
                properties,
                restClientFactory,
                completionClient,
                mock(ApplicationEventPublisher.class),
                mapper,
                "worker-key",
                () -> null,
                () -> new GroundedReplyComposer(completionClient, mapper),
                () -> null,
                () -> null);
    }

    private static RagChatReplyBuilder widgetOrderBuilder(RagCompletionClient completionClient) {
        RagChatProperties properties = new RagChatProperties();
        properties.setConversationalModeEnabled(true);
        properties.setRetrievalBaseUrl("http://rag.test");
        RagDocumentRepository documentRepository = mock(RagDocumentRepository.class);
        User owner = new User("owner@test.local", "pw", "Owner", UserRole.ADMIN);
        RagDocument readyDoc = new RagDocument(owner, "Sales_SOP.txt", "key", "text/plain", 10, 100, 10);
        readyDoc.markReady(1);
        RagDocument spiedDoc = org.mockito.Mockito.spy(readyDoc);
        when(spiedDoc.getId()).thenReturn("doc-1");
        when(documentRepository.findByIdAndOwner_Id("doc-1", "owner-1")).thenReturn(Optional.of(spiedDoc));

        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo("http://rag.test/v1/retrieval/search"))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess(
                        "{\"matches\":[{\"documentId\":\"doc-1\",\"chunkId\":\"c-1\",\"content\":\"Dial *#06# to check EID.\",\"score\":0.9}]}",
                        MediaType.APPLICATION_JSON));
        RagRestClientFactory restClientFactory = mock(RagRestClientFactory.class);
        when(restClientFactory.create()).thenAnswer(inv -> builder.clone());
        ObjectMapper mapper = new ObjectMapper();
        return new RagChatReplyBuilder(
                mock(ConversationMessageRepository.class),
                documentRepository,
                properties,
                restClientFactory,
                completionClient,
                mock(ApplicationEventPublisher.class),
                mapper,
                "worker-key",
                () -> null,
                () -> new GroundedReplyComposer(completionClient, mapper),
                () -> null,
                () -> null);
    }

    @Test
    void allowsConfirmedStatedBudgetInConsultationReplyWhileRejectingPendingOrMismatchedBudget() {
        var f1 = fact("BLU-ESIM-JP-7D", Set.of("JP"), "86000", "VND", "PRODUCTION");
        var confirmedState = stateWithBudgetAndQuantity("1200000", "VND", false, null, null);
        var confirmedGrounding = new ProductAdvisor.Grounding(
                "PRODUCT CATALOGUE", List.of(), ProductAdvisor.Status.MATCHES,
                List.of(f1), Set.of(), new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null), confirmedState);

        String dottedBudgetReply = "Với ngân sách dưới 1.200.000 VND, bạn có thể chọn gói BLU-ESIM-JP-7D giá 86.000 VND.";
        var verifiedDotted = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered(dottedBudgetReply), confirmedGrounding, VI);
        assertThat(verifiedDotted.status()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(verifiedDotted.text()).isEqualTo(dottedBudgetReply);

        String commaBudgetReply = "Within your 1,200,000 VND budget, BLU-ESIM-JP-7D is 86,000 VND.";
        var verifiedComma = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered(commaBudgetReply), confirmedGrounding, EN);
        assertThat(verifiedComma.status()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(verifiedComma.text()).isEqualTo(commaBudgetReply);

        String wrongCurrencyBudget = "Với ngân sách dưới 1.200.000 USD, bạn có thể chọn gói BLU-ESIM-JP-7D giá 86.000 VND.";
        var rejectedCurrency = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered(wrongCurrencyBudget), confirmedGrounding, VI);
        assertThat(rejectedCurrency.text()).doesNotContain("1.200.000 USD").contains("BLU-ESIM-JP-7D");

        var pendingState = stateWithBudgetAndQuantity("1200000", "VND", true, null, null);
        var pendingGrounding = new ProductAdvisor.Grounding(
                "PRODUCT CATALOGUE", List.of(), ProductAdvisor.Status.MATCHES,
                List.of(f1), Set.of(), new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null), pendingState);
        var rejectedPending = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered(dottedBudgetReply), pendingGrounding, VI);
        assertThat(rejectedPending.text()).doesNotContain("1.200.000 VND").contains("BLU-ESIM-JP-7D");
    }

    @Test
    void allowsQuantityBudgetMultiplesAndCleanDivisionsWhileRejectingHallucinatedPrices() {
        var f1 = fact("BLU-ESIM-JP-7D", Set.of("JP"), "86000", "VND", "PRODUCTION");
        var qty2State = stateWithBudgetAndQuantity("1200000", "VND", false, 2, null);
        var qty2Grounding = new ProductAdvisor.Grounding(
                "PRODUCT CATALOGUE", List.of(), ProductAdvisor.Status.MATCHES,
                List.of(f1), Set.of(), new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null), qty2State);

        String twoXFactTotalReply = "Gói BLU-ESIM-JP-7D giá 86.000 VND/eSIM, tổng 2 eSIM là 172.000 VND.";
        var verifiedTwoX = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered(twoXFactTotalReply), qty2Grounding, VI);
        assertThat(verifiedTwoX.status()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(verifiedTwoX.text()).isEqualTo(twoXFactTotalReply);

        String budgetMultipliedAndSplit = "Với ngân sách 600.000 VND/người (tổng 2.400.000 VND cho 2 người), gói BLU-ESIM-JP-7D giá 86.000 VND rất phù hợp.";
        var verifiedBudgetQty = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered(budgetMultipliedAndSplit), qty2Grounding, VI);
        assertThat(verifiedBudgetQty.status()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(verifiedBudgetQty.text()).isEqualTo(budgetMultipliedAndSplit);

        String hallucinatedPriceReply = "Gói BLU-ESIM-JP-7D ưu đãi còn 999.000 VND.";
        var rejectedHallucinated = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered(hallucinatedPriceReply), qty2Grounding, VI);
        assertThat(rejectedHallucinated.text()).doesNotContain("999.000").contains("BLU-ESIM-JP-7D");

        var qty3NonDivisibleState = stateWithBudgetAndQuantity("1000000", "VND", false, 3, null);
        var qty3Grounding = new ProductAdvisor.Grounding(
                "PRODUCT CATALOGUE", List.of(), ProductAdvisor.Status.MATCHES,
                List.of(f1), Set.of(), new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null), qty3NonDivisibleState);
        var rejectedIndivisibleSplit = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("Ngân sách 333.333 VND/người, chọn BLU-ESIM-JP-7D giá 86.000 VND."),
                qty3Grounding, VI);
        assertThat(rejectedIndivisibleSplit.text()).doesNotContain("333.333").contains("BLU-ESIM-JP-7D");
    }

    @Test
    @SuppressWarnings("unchecked")
    void consultationAndOrderSelectionDirectivesIncludeQuantityBudgetAndSingleCountryNotice() {
        RagCompletionClient completionClient = mock(RagCompletionClient.class);
        when(completionClient.complete(anyList())).thenReturn(
                "Gói BLU-ESIM-GL-7D giá 86.000 VND/eSIM, tổng 2 eSIM là 172.000 VND.",
                "Bạn đã chọn BLU-ESIM-GL-7D giá 86.000 VND.");
        RagChatReplyBuilder builder = replyBuilder(completionClient);

        var multiCountryFact = fact("BLU-ESIM-GL-7D", Set.of("JP", "KR", "SG"), "86000", "VND", "PRODUCTION");
        var state = stateWithBudgetAndQuantity("1200000", "VND", false, 2, "BLU-ESIM-GL-7D");
        var consultationGrounding = new ProductAdvisor.Grounding(
                "PRODUCT CATALOGUE",
                List.of(),
                ProductAdvisor.Status.MATCHES,
                List.of(multiCountryFact),
                Set.of(),
                new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null),
                state);

        String consultationDirective = builder.buildCatalogConsultationDirective(consultationGrounding);
        assertThat(consultationDirective)
                .contains("- Customer quantity: 2 eSIMs/travelers. For every recommended plan, clearly show both the unit price per eSIM and the exact total price for 2 eSIMs (unit price x 2). Prefer highlighting the top 2-4 best-matching options cleanly.")
                .contains("- Customer stated budget: 1200000 VND.")
                .contains("- Single-country notice: No single-country-only plan is currently available for this query in the synced catalog; the verified options above are multi-country/Global plans that include this destination. Mention this briefly and naturally.");

        var singleCountryGrounding = new ProductAdvisor.Grounding(
                "PRODUCT CATALOGUE",
                List.of(),
                ProductAdvisor.Status.MATCHES,
                List.of(fact("BLU-ESIM-JP-7D", Set.of("JP"), "86000", "VND", "PRODUCTION")),
                Set.of(),
                new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null),
                state);
        assertThat(builder.buildCatalogConsultationDirective(singleCountryGrounding))
                .doesNotContain("Single-country notice:");

        var orderGrounding = new ProductAdvisor.Grounding(
                "PRODUCT CATALOGUE",
                List.of(),
                ProductAdvisor.Status.MATCHES,
                List.of(multiCountryFact),
                Set.of(ProductAdvisor.Detail.ORDER_SELECTION),
                new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null),
                state);
        String orderDirective = builder.buildOrderSelectionLockDirective(
                multiCountryFact,
                orderGrounding.selectedProductVariables(VI),
                orderGrounding.continuation());
        assertThat(orderDirective)
                .contains("- Quantity: 2 eSIMs")
                .contains("- Verified total for 2 eSIMs: 172000 VND")
                .contains("172000 VND")
                .contains("checkout summary");

        var context = new ResolvedConversationContext(
                "esim nhat ban 2 nguoi", List.of(), null, List.of(), List.of(), List.of(), false);
        builder.composeTier1CatalogConsultation(
                "owner-1", "Tư vấn 2 eSIM Nhật", context, consultationGrounding, null, "BlueAI", null, VI);
        builder.composeOrderSelectionHandoff(
                "owner-1", "Chọn gói này cho 2 eSIM", context, orderGrounding, null, "BlueAI", null, VI);

        ArgumentCaptor<List<LlmChatMessage>> promptsCaptor = ArgumentCaptor.forClass(List.class);
        org.mockito.Mockito.verify(completionClient, org.mockito.Mockito.times(2)).complete(promptsCaptor.capture());

        String consultSystemPrompt = promptsCaptor.getAllValues().get(0).getFirst().content();
        assertThat(consultSystemPrompt)
                .contains("- Customer quantity: 2 eSIMs/travelers.")
                .contains("- Customer stated budget: 1200000 VND.")
                .contains("- Single-country notice:");

        String orderSystemPrompt = promptsCaptor.getAllValues().get(1).getFirst().content();
        assertThat(orderSystemPrompt)
                .contains("- Quantity: 2 eSIMs")
                .contains("- Verified total for 2 eSIMs: 172000 VND");

        RagCompletionClient widgetCompletion = mock(RagCompletionClient.class);
        when(widgetCompletion.complete(anyList())).thenReturn("Bạn đã chọn BLU-ESIM-GL-7D giá 86.000 VND.");
        RagChatReplyBuilder widgetBuilder = widgetOrderBuilder(widgetCompletion);
        BotSnapshot snapshot = new BotSnapshot(
                1, "bot-1", "owner-1", "BlueAI", "", 1L, "vi-VN", "Asia/Ho_Chi_Minh",
                true, "", null, List.of(), List.of(), List.of(), true, List.of("doc-1"));
        widgetBuilder.composeWidgetOrderSelectionHandoff(snapshot, "Chọn gói này", List.of(), VI, orderGrounding);

        ArgumentCaptor<List<LlmChatMessage>> widgetPromptsCaptor = ArgumentCaptor.forClass(List.class);
        org.mockito.Mockito.verify(widgetCompletion).complete(widgetPromptsCaptor.capture());
        assertThat(widgetPromptsCaptor.getValue().getFirst().content())
                .contains("- Quantity: 2 eSIMs")
                .contains("- Verified total for 2 eSIMs: 172000 VND");
    }
}
