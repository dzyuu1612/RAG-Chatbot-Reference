package com.blueai.rag.chat.service;

import com.blueai.auth.exception.ApiException;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.auth.model.UserStatus;
import com.blueai.auth.repository.UserRepository;
import com.blueai.rag.chat.RagChatProperties;
import com.blueai.rag.chat.dto.AskQuestionRequest;
import com.blueai.rag.chat.dto.RagAnswerResponse;
import com.blueai.rag.chat.locale.BilingualReplyService;
import com.blueai.rag.context.ConversationContextService;
import com.blueai.rag.context.ResolvedConversationContext;
import com.blueai.rag.conversation.model.Conversation;
import com.blueai.rag.conversation.model.ConversationMessage;
import com.blueai.rag.conversation.model.MessageRole;
import com.blueai.rag.conversation.repository.ConversationMessageRepository;
import com.blueai.rag.conversation.repository.ConversationRepository;
import com.blueai.rag.document.repository.RagDocumentRepository;
import com.blueai.studio.config.WidgetProtectionProperties;
import com.blueai.studio.repository.BotReleaseRepository;
import com.blueai.studio.repository.BotRepository;
import com.blueai.studio.service.DialogRuntimeService;
import com.blueai.studio.service.WidgetProtectionMetrics;
import com.blueai.studio.service.WidgetRateLimiter;
import com.blueai.studio.service.WidgetSessionRequestCoordinator;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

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

class RagChatServiceConcurrencyTest {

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
    private final WidgetSessionRequestCoordinator requestCoordinator = new WidgetSessionRequestCoordinator(
            null, new WidgetProtectionProperties(), mock(WidgetProtectionMetrics.class));

    @AfterEach
    void tearDown() {
        requestCoordinator.shutdownWatchdog();
    }

    private RagChatService createService(PlatformTransactionManager txManager) {
        RagChatTransactionBoundary boundary = new RagChatTransactionBoundary(
                userRepository,
                conversationRepository,
                messageRepository,
                contextService,
                eventPublisher,
                txManager);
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
                bilingualReplies,
                boundary,
                requestCoordinator);
    }

    @Test
    void askAndCustomAssistantDoNotHoldOuterTransactionalAnnotation() throws NoSuchMethodException {
        Method askMethod = RagChatService.class.getMethod("ask", String.class, String.class, AskQuestionRequest.class);
        Method customAssistantMethod = RagChatService.class.getMethod(
                "answerForCustomAssistant",
                String.class,
                String.class,
                com.blueai.studio.dto.BotStudioDtos.CustomizationInput.class,
                String.class,
                String.class);
        assertThat(askMethod.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(customAssistantMethod.isAnnotationPresent(Transactional.class)).isFalse();
    }

    @Test
    void askChecksQuotaBeforeConversationLookupToThrottleConversationIdProbing() {
        User activeUser = mock(User.class);
        when(activeUser.getStatus()).thenReturn(UserStatus.ACTIVE);
        when(userRepository.findById("owner-1")).thenReturn(Optional.of(activeUser));
        when(rateLimiter.clientKey("owner-1")).thenReturn("owner-1");
        doThrow(new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMITED", "Too many requests", 15L))
                .when(rateLimiter).check(anyString(), anyInt(), any(Duration.class), anyString(), anyString());

        RagChatService service = createService(null);

        assertThatThrownBy(() -> service.ask("owner-1", "nonexistent-conv-id", new AskQuestionRequest("What is eSIM?")))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(apiEx.getCode()).isEqualTo("RAG_RATE_LIMITED");
                });

        verifyNoInteractions(conversationRepository);
    }

    @Test
    void answerForCustomAssistantEnforcesCheckUserQuota() {
        User activeUser = mock(User.class);
        when(activeUser.getStatus()).thenReturn(UserStatus.ACTIVE);
        when(userRepository.findById("owner-1")).thenReturn(Optional.of(activeUser));
        when(rateLimiter.clientKey("owner-1")).thenReturn("owner-1");
        doThrow(new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMITED", "Too many requests", 10L))
                .when(rateLimiter).check(anyString(), anyInt(), any(Duration.class), anyString(), anyString());

        RagChatService service = createService(null);

        assertThatThrownBy(() -> service.answerForCustomAssistant("owner-1", "Assistant", null, "", "Xin chao"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("RAG_RATE_LIMITED"));

        verify(rateLimiter).check(anyString(), anyInt(), any(Duration.class), anyString(), anyString());
    }

    @Test
    void concurrentAskOnSameConversationReturnsConflictAndReleasesLockAfterCompletion() throws Exception {
        User user = new User("concurrent@example.com", "pw", "Concurrent User", UserRole.USER);
        Conversation conversation = new Conversation(user, "Test Conv");
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
        when(conversationRepository.findByIdAndOwner_Id(conversation.getId(), user.getId()))
                .thenReturn(Optional.of(conversation));
        when(botRepository.findByActiveTrueOrderByUpdatedAtDesc()).thenReturn(List.of());
        when(rateLimiter.clientKey(user.getId())).thenReturn(user.getId());
        when(contextService.resolve(anyString(), any(), anyString()))
                .thenReturn(new ResolvedConversationContext("Tell me about my trip", List.of(), "", List.of(), List.of(), List.of(), true));
        when(messageRepository.save(any(ConversationMessage.class))).thenAnswer(inv -> {
            ConversationMessage msg = inv.getArgument(0);
            if (msg.getRole() == MessageRole.USER) {
                return new ConversationMessage(conversation, MessageRole.USER, msg.getContent());
            }
            return msg;
        });

        CountDownLatch inLlmCall = new CountDownLatch(1);
        CountDownLatch releaseLlmCall = new CountDownLatch(1);
        when(completionClient.complete(anyList())).thenAnswer(inv -> {
            inLlmCall.countDown();
            if (!releaseLlmCall.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting to release LLM call");
            }
            return "Câu trả lời đầu tiên cho chuyến đi của bạn.";
        });

        RagChatService service = createService(null);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<RagAnswerResponse> first = executor.submit(() ->
                    service.ask(user.getId(), conversation.getId(), new AskQuestionRequest("Nhắc lại chuyến đi giúp mình")));
            assertThat(inLlmCall.await(5, TimeUnit.SECONDS)).isTrue();

            Future<Throwable> second = executor.submit(() -> {
                try {
                    service.ask(user.getId(), conversation.getId(), new AskQuestionRequest("Second concurrent question"));
                    return null;
                } catch (Throwable throwable) {
                    return throwable;
                }
            });

            Throwable conflict = second.get(5, TimeUnit.SECONDS);
            assertThat(conflict).isInstanceOf(ApiException.class);
            ApiException apiEx = (ApiException) conflict;
            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(apiEx.getCode()).isEqualTo("CONVERSATION_REQUEST_IN_PROGRESS");

            releaseLlmCall.countDown();
            RagAnswerResponse firstResponse = first.get(5, TimeUnit.SECONDS);
            assertThat(firstResponse.assistantMessage().content()).isEqualTo("Câu trả lời đầu tiên cho chuyến đi của bạn.");

            // Lock must be released once the first request completes.
            when(completionClient.complete(anyList())).thenReturn("Câu trả lời tiếp theo cho chuyến đi của bạn.");
            RagAnswerResponse thirdResponse = service.ask(
                    user.getId(), conversation.getId(), new AskQuestionRequest("Nhắc lại tiếp nhé"));
            assertThat(thirdResponse.assistantMessage().content()).isEqualTo("Câu trả lời tiếp theo cho chuyến đi của bạn.");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void askSeparatesReadTransactionAndWriteTransactionFromLlmHttpExecution() {
        User user = new User("tx@example.com", "pw", "TX User", UserRole.USER);
        Conversation conversation = new Conversation(user, "TX Conv");
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
        when(conversationRepository.findByIdAndOwner_Id(conversation.getId(), user.getId()))
                .thenReturn(Optional.of(conversation));
        when(botRepository.findByActiveTrueOrderByUpdatedAtDesc()).thenReturn(List.of());
        when(rateLimiter.clientKey(user.getId())).thenReturn(user.getId());
        when(contextService.resolve(anyString(), any(), anyString()))
                .thenReturn(new ResolvedConversationContext("Recall", List.of(), "", List.of(), List.of(), List.of(), true));
        when(messageRepository.save(any(ConversationMessage.class))).thenAnswer(inv -> inv.getArgument(0));

        List<String> txEvents = new ArrayList<>();
        AtomicBoolean txActiveDuringLlm = new AtomicBoolean(false);
        AtomicBoolean activeTx = new AtomicBoolean(false);

        PlatformTransactionManager recordingTxManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                activeTx.set(true);
                txEvents.add("BEGIN:" + (definition != null && definition.isReadOnly() ? "READ" : "WRITE"));
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
                activeTx.set(false);
                txEvents.add("COMMIT");
            }

            @Override
            public void rollback(TransactionStatus status) {
                activeTx.set(false);
                txEvents.add("ROLLBACK");
            }
        };

        when(completionClient.complete(anyList())).thenAnswer(inv -> {
            txActiveDuringLlm.set(activeTx.get());
            txEvents.add("HTTP_LLM");
            return "Thông tin đã được xác nhận theo hội thoại.";
        });

        RagChatService service = createService(recordingTxManager);
        RagAnswerResponse response = service.ask(
                user.getId(), conversation.getId(), new AskQuestionRequest("Nhắc lại thông tin giúp mình"));

        assertThat(response.assistantMessage().content()).isEqualTo("Thông tin đã được xác nhận theo hội thoại.");
        assertThat(txActiveDuringLlm.get()).isFalse();
        assertThat(txEvents).containsExactly(
                "BEGIN:READ", "COMMIT",
                "BEGIN:READ", "COMMIT",
                "HTTP_LLM",
                "BEGIN:WRITE", "COMMIT");
    }
}
