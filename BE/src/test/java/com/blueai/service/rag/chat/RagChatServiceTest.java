package com.blueai.service.rag.chat;

import com.blueai.config.auth.ApiException;
import com.blueai.model.auth.User;
import com.blueai.model.auth.UserStatus;
import com.blueai.repository.auth.UserRepository;
import com.blueai.service.product.ProductAdvisor;
import com.blueai.model.product.ProductConversationState;
import com.blueai.config.rag.chat.RagChatProperties;
import com.blueai.view.rag.chat.AskQuestionRequest;
import com.blueai.service.rag.context.ConversationContextService;
import com.blueai.model.rag.conversation.AnswerStatus;
import com.blueai.model.rag.conversation.Conversation;
import com.blueai.repository.rag.conversation.ConversationMessageRepository;
import com.blueai.repository.rag.conversation.ConversationRepository;
import com.blueai.repository.rag.document.RagDocumentRepository;
import com.blueai.view.studio.BotStudioDtos.PreviewContext;
import com.blueai.view.studio.BotStudioDtos.RuntimeResponse;
import com.blueai.repository.studio.BotReleaseRepository;
import com.blueai.repository.studio.BotRepository;
import com.blueai.model.studio.BotSnapshot;
import com.blueai.service.studio.DialogRuntimeService;
import com.blueai.service.studio.WidgetRateLimiter;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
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
}
