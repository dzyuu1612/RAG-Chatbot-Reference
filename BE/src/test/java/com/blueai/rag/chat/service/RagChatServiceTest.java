package com.blueai.rag.chat.service;

import com.blueai.rag.chat.locale.BilingualReplyService;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.auth.exception.ApiException;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserStatus;
import com.blueai.auth.repository.UserRepository;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductFacts;
import com.blueai.rag.chat.RagChatProperties;
import com.blueai.rag.chat.dto.AskQuestionRequest;
import com.blueai.rag.context.ConversationContextService;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.blueai.rag.conversation.model.Conversation;
import com.blueai.rag.conversation.repository.ConversationRepository;
import com.blueai.rag.conversation.repository.ConversationMessageRepository;
import com.blueai.rag.document.repository.RagDocumentRepository;
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.dto.BotStudioDtos.PreviewRequest;
import com.blueai.studio.dto.BotStudioDtos.RuntimeResponse;
import com.blueai.studio.repository.BotReleaseRepository;
import com.blueai.studio.repository.BotRepository;
import com.blueai.studio.service.BotSnapshot;
import com.blueai.studio.service.DialogRuntimeService;
import com.blueai.studio.service.WidgetRateLimiter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class RagChatServiceTest {
    private final UserRepository userRepository = mock(UserRepository.class);
    private final ConversationRepository conversationRepository = mock(ConversationRepository.class);
    private final ConversationMessageRepository messageRepository = mock(ConversationMessageRepository.class);
    private final RagDocumentRepository documentRepository = mock(RagDocumentRepository.class);
    private final RagRestClientFactory restClientFactory = mock(RagRestClientFactory.class);
    private final ConversationContextService contextService = mock(ConversationContextService.class);
    private final RagCompletionClient completionClient = mock(RagCompletionClient.class);
    private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
    private final BotRepository botRepository = mock(BotRepository.class);
    private final BotReleaseRepository releaseRepository = mock(BotReleaseRepository.class);
    private final DialogRuntimeService dialogRuntimeService = new DialogRuntimeService();
    private final WidgetRateLimiter rateLimiter = mock(WidgetRateLimiter.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final BilingualReplyService bilingualReplies = new BilingualReplyService(completionClient, objectMapper);

    private RagChatService service() {
        return new RagChatService(
                userRepository,
                conversationRepository,
                messageRepository,
                documentRepository,
                new RagChatProperties(),
                restClientFactory,
                contextService,
                completionClient,
                eventPublisher,
                botRepository,
                releaseRepository,
                dialogRuntimeService,
                objectMapper,
                "worker-key",
                rateLimiter,
                30,
                bilingualReplies);
    }

    @Test
    void checkoutDialogReplyHandlesNullContextAndClearsStaleCheckoutState() {
        var service = service();
        var language = new ReplyLanguagePolicy.State("fr-FR", true);
        var staleProductState = new ProductConversationState(
                1, Set.of("JP"), List.of(7), false, false, false, false,
                null, null, null, null, false, null, false,
                "OLD-SKU-1", true, List.of("OLD-SKU-1"), null, null);
        var invalidCheckout = new ProductAdvisor.Grounding(
                "", List.of(), ProductAdvisor.Status.NEEDS_DETAILS, List.of(),
                Set.of(ProductAdvisor.Detail.SELECTION),
                new ProductAdvisor.RequestInfo(Set.of("JP"), 7, null),
                staleProductState);
        var dialogResult = new RuntimeResponse("Prompt", "order_checkout", Map.of(), "Checkout - Confirm Plan", null, false, true);
        var snapshot = new BotSnapshot(1, "bot", "owner", "Bot", "", 1, "vi-VN", "Asia/Ho_Chi_Minh",
                true, "", null, List.of(), List.of(), List.of());

        var nullOriginalReply = service.checkoutDialogReply(dialogResult, null, language, snapshot, invalidCheckout);
        assertThat(nullOriginalReply.answerStatus()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        assertThat(nullOriginalReply.context().replyLanguage()).isEqualTo("fr-FR");
        assertThat(nullOriginalReply.context().pendingEntity()).isNull();
        assertThat(nullOriginalReply.context().waitingNode()).isNull();
        assertThat(nullOriginalReply.context().productState().selectedSku()).isNull();

        var staleContext = new PreviewContext(
                "order_checkout", "device_esim_ready", "order_checkout",
                Map.of("device_esim_ready", "supported"), "Checkout - Confirm Plan",
                Map.of(), null, "fr-FR", true, staleProductState);
        var clearedReply = service.checkoutDialogReply(dialogResult, staleContext, language, snapshot, invalidCheckout);
        assertThat(clearedReply.context().pendingEntity()).isNull();
        assertThat(clearedReply.context().waitingNode()).isNull();
        assertThat(clearedReply.context().pendingIntent()).isNull();
        assertThat(clearedReply.context().variables()).isEmpty();
        assertThat(clearedReply.context().productState().selectedSku()).isNull();
        assertThat(clearedReply.context().productState().countries()).containsExactly("JP");
    }

    @Test
    void askDefersRateLimitToBindLocaleForShortRussianAndThaiSlots() throws Exception {
        String ruFlag = "blueai.chat.russian-enabled";
        String thFlag = "blueai.chat.thai-enabled";
        String prevRu = System.getProperty(ruFlag);
        String prevTh = System.getProperty(thFlag);
        System.setProperty(ruFlag, "true");
        System.setProperty(thFlag, "true");
        var previousAttrs = RequestContextHolder.getRequestAttributes();
        try {
            User activeUser = mock(User.class);
            when(activeUser.getStatus()).thenReturn(UserStatus.ACTIVE);
            when(userRepository.findById("owner-1")).thenReturn(Optional.of(activeUser));
            when(botRepository.findByActiveTrueOrderByUpdatedAtDesc()).thenReturn(List.of());
            when(rateLimiter.clientKey("owner-1")).thenReturn("owner-1");
            doThrow(new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMITED", "Too many requests", 12L))
                    .when(rateLimiter).check(anyString(), anyInt(), any(Duration.class), anyString(), anyString());

            var service = service();
            for (var testCase : List.of(
                    Map.entry("ru-RU", "10 GB"),
                    Map.entry("ru-RU", "в Японию"),
                    Map.entry("ru-RU", "10 ГБ"),
                    Map.entry("th-TH", "10 GB"),
                    Map.entry("th-TH", "2 อาทิตย์ค่ะ"))) {
                Conversation conversation = mock(Conversation.class);
                String stateJson = objectMapper.writeValueAsString(Map.of(
                        "context", new PreviewContext(null, null, null, Map.of(), null, Map.of(), null, testCase.getKey(), true)));
                when(conversation.getDialogStateJson()).thenReturn(stateJson);
                when(conversationRepository.findByIdAndOwner_Id("conv-1", "owner-1")).thenReturn(Optional.of(conversation));

                var request = new MockHttpServletRequest("POST", "/api/rag/ask");
                RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
                assertThatThrownBy(() -> service.ask("owner-1", "conv-1", new AskQuestionRequest(testCase.getValue())))
                        .isInstanceOf(ApiException.class)
                        .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("RAG_RATE_LIMITED"));
                assertThat(request.getAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE))
                        .as("bound locale for slot '%s'", testCase.getValue())
                        .isEqualTo(testCase.getKey());
            }
        } finally {
            RequestContextHolder.setRequestAttributes(previousAttrs);
            if (prevRu == null) System.clearProperty(ruFlag); else System.setProperty(ruFlag, prevRu);
            if (prevTh == null) System.clearProperty(thFlag); else System.setProperty(thFlag, prevTh);
        }
    }

    @Test
    void answerWidgetKbOnlyClearsProductStateOnCancelAndOffTopicWhilePreservingDeviceFollowups() {
        var props = new RagChatProperties();
        props.setConversationalModeEnabled(true);
        var service = new RagChatService(
                userRepository, conversationRepository, messageRepository, documentRepository,
                props, restClientFactory, contextService, completionClient, eventPublisher,
                botRepository, releaseRepository, dialogRuntimeService, objectMapper,
                "worker-key", rateLimiter, 30, bilingualReplies);

        User activeUser = mock(User.class);
        when(activeUser.getStatus()).thenReturn(UserStatus.ACTIVE);
        when(userRepository.findById("owner-1")).thenReturn(Optional.of(activeUser));
        when(completionClient.complete(anyList())).thenReturn("Dạ, mình đã ghi nhận và hỗ trợ bạn ngay nhé.");

        var snapshot = new BotSnapshot(1, "bot", "owner-1", "Bot", "", 1, "vi-VN", "Asia/Ho_Chi_Minh",
                true, "", null, List.of(), List.of(), List.of());
        var staleState = new ProductConversationState(
                1, Set.of("JP"), List.of(5), false, false, false, false,
                null, null, null, null, false, null, false,
                null, false, List.of("BLU-ESIM-JP-5D"), null, null);
        var vi = new ReplyLanguagePolicy.State("vi", false);
        var en = new ReplyLanguagePolicy.State("en", false);

        for (String cancelOrOffTopic : List.of(
                "Thôi hủy không mua nữa, kết thúc cuộc trò chuyện.",
                "stop buying",
                "cancel",
                "What is the weather in Tokyo tomorrow and can you write Python code to sort a list?")) {
            var reply = service.answerWidgetKbOnly(snapshot, cancelOrOffTopic, List.of(), vi, staleState);
            assertThat(reply.productState()).as("cleared for: %s", cancelOrOffTopic).isNull();
        }

        for (String validFollowUp : List.of(
                "mình sử dụng iphone lock",
                "Đi Thái Lan tháng 12 thời tiết thế nào?")) {
            var reply = service.answerWidgetKbOnly(snapshot, validFollowUp, List.of(), vi, staleState);
            assertThat(reply.productState()).as("preserved for: %s", validFollowUp).isSameAs(staleState);
        }

        assertThat(RagChatReplyBuilder.shouldClearProductStateOnKbTurn("chính sách hủy đơn thế nào?")).isFalse();
        assertThat(RagChatReplyBuilder.shouldClearProductStateOnKbTurn("cancellation policy")).isFalse();
    }

    @Test
    void pureEmojiAndGibberishShortCircuitWithoutCallingLlmAcrossWidgetAndPreview() {
        var props = new RagChatProperties();
        props.setConversationalModeEnabled(true);
        var service = new RagChatService(
                userRepository, conversationRepository, messageRepository, documentRepository,
                props, restClientFactory, contextService, completionClient, eventPublisher,
                botRepository, releaseRepository, dialogRuntimeService, objectMapper,
                "worker-key", rateLimiter, 30, bilingualReplies);

        User activeUser = mock(User.class);
        when(activeUser.getStatus()).thenReturn(UserStatus.ACTIVE);
        when(userRepository.findById("owner-1")).thenReturn(Optional.of(activeUser));

        var snapshot = new BotSnapshot(1, "bot", "owner-1", "Bot", "", 1, "vi-VN", "Asia/Ho_Chi_Minh",
                true, "", null, List.of(), List.of(), List.of());
        var vi = new ReplyLanguagePolicy.State("vi", false);

        var emojiWidget = service.answerWidgetKbOnly(snapshot, "😊👍❓", List.of(), vi, null);
        assertThat(emojiWidget.reply().status()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        assertThat(emojiWidget.reply().text()).isNotBlank();

        var emojiTurn = service.answerForWidgetTurn(snapshot, "😊👍❓", List.of(), vi, null);
        assertThat(emojiTurn.reply().status()).isEqualTo(AnswerStatus.NEEDS_DETAILS);

        var emojiTier3 = service.resolveTier3CatalogForWidgetTurn(snapshot, "😊👍❓", List.of(), null);
        assertThat(emojiTier3.outcome()).isEqualTo(com.blueai.product.pipeline.tier3.ProductCatalogToolAgent.Outcome.PASS_TO_KB);

        var emojiPreview = service.previewWithSnapshot("owner-1", snapshot, new PreviewRequest("😊👍❓", null));
        assertThat(emojiPreview.answerStatus()).isEqualTo(AnswerStatus.NEEDS_DETAILS);

        var gibWidget = service.answerWidgetKbOnly(snapshot, "asdfghjkl qwerty zxcvbnm ???", List.of(), vi, null);
        assertThat(gibWidget.reply().status()).isEqualTo(AnswerStatus.INSUFFICIENT_EVIDENCE);

        var gibPreview = service.previewWithSnapshot("owner-1", snapshot, new PreviewRequest("asdfghjkl qwerty zxcvbnm ???", null));
        assertThat(gibPreview.answerStatus()).isEqualTo(AnswerStatus.INSUFFICIENT_EVIDENCE);
        assertThat(gibPreview.fallback()).isTrue();

        verifyNoInteractions(completionClient);
        assertThat(RagChatService.isGibberish("BLU-ESIM-JP-7D")).isFalse();
        assertThat(RagChatService.isGibberish("iPhone 15 Pro")).isFalse();
        assertThat(RagChatService.isPureEmojiOrPunctuation("😊👍❓")).isTrue();
        assertThat(RagChatService.isPureEmojiOrPunctuation("10GB")).isFalse();
    }

    @Test
    void orderSelectionLockDirectiveForbidsOrderConfirmedClaimAndGuidesPaymentAndSupport() {
        User activeUser = mock(User.class);
        when(activeUser.getStatus()).thenReturn(UserStatus.ACTIVE);
        when(userRepository.findById("owner-1")).thenReturn(Optional.of(activeUser));

        var replyBuilder = new RagChatReplyBuilder(
                messageRepository, documentRepository, new RagChatProperties(), restClientFactory,
                completionClient, eventPublisher, objectMapper, "worker-key",
                () -> null, () -> null, () -> null, () -> null);

        var selected = new ProductFacts(
                "BLU-ESIM-JP-7D", "Japan 7D", Set.of("JP"), 7,
                new ProductFacts.DataAllowance(java.math.BigDecimal.valueOf(3072), "MB", ProductFacts.DataAllowance.Period.TOTAL),
                java.math.BigDecimal.valueOf(150000), "VND",
                new ProductFacts.Provenance("https://catalog.test", "SANDBOX", "snap-1", java.time.Instant.now()));
        var grounding = new ProductAdvisor.Grounding(
                "PRODUCT CATALOGUE", List.of(), ProductAdvisor.Status.MATCHES,
                List.of(selected), Set.of(ProductAdvisor.Detail.ORDER_SELECTION));

        var captured = org.mockito.ArgumentCaptor.forClass(List.class);
        when(completionClient.complete(captured.capture())).thenReturn(
                "Mình đã ghi nhận gói BLU-ESIM-JP-7D giá 150.000 VND. Bạn có thể tiến hành thanh toán hoặc liên hệ CSKH qua Zalo/Hotline nếu cần hỗ trợ. Dữ liệu SANDBOX.");

        // Direct check on buildSystemPrompt + order selection lock via composeOrderSelectionHandoff
        var context = new com.blueai.rag.context.ResolvedConversationContext(
                "mua gói này", List.of(), "", List.of(), List.of(), List.of(), false);
        replyBuilder.composeOrderSelectionHandoff(
                "owner-1", "mua gói này", context, grounding, null, "Bot", "", new ReplyLanguagePolicy.State("vi", false));

        @SuppressWarnings("unchecked")
        List<LlmChatMessage> sent = captured.getValue();
        String systemPrompt = sent.getFirst().content();
        assertThat(systemPrompt).contains(
                "SELECTED_PRODUCT_CHECKOUT_LOCK",
                "noted the selected SKU and package details",
                "Zalo, Hotline, or a live support agent",
                "NEVER write \"xác nhận đơn hàng\", \"đơn hàng đã được xác nhận\"");
    }
}
