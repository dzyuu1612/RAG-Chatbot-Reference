package com.blueai.service.studio;

import com.blueai.BlueAiAuthApplication;
import com.blueai.model.auth.User;
import com.blueai.model.auth.UserRole;
import com.blueai.repository.auth.UserRepository;
import com.blueai.service.rag.chat.BilingualReplyService;
import com.blueai.service.rag.chat.RagChatService;
import com.blueai.config.studio.WidgetProtectionProperties;
import com.blueai.view.studio.BotStudioDtos.BotConfigurationResponse;
import com.blueai.view.studio.BotStudioDtos.CreateBotRequest;
import com.blueai.view.studio.BotStudioDtos.CreateWidgetSessionResponse;
import com.blueai.view.studio.BotStudioDtos.RuntimeMessageRequest;
import com.blueai.view.studio.BotStudioDtos.RuntimeMessageResponse;
import com.blueai.model.studio.BotCreationTemplate;
import com.blueai.model.studio.BotSession;
import com.blueai.model.studio.BotTurn;
import com.blueai.repository.studio.BotDialogNodeRepository;
import com.blueai.repository.studio.BotEntityDefinitionRepository;
import com.blueai.repository.studio.BotEntityValueRepository;
import com.blueai.repository.studio.BotIntentRepository;
import com.blueai.repository.studio.BotReleaseRepository;
import com.blueai.repository.studio.BotRepository;
import com.blueai.repository.studio.BotSessionRepository;
import com.blueai.repository.studio.BotTurnRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = BlueAiAuthApplication.class)
@ActiveProfiles("test")
class BotRuntimeLockCommitTest {

    @Autowired private UserRepository userRepository;
    @Autowired private BotRepository botRepository;
    @Autowired private BotReleaseRepository releaseRepository;
    @Autowired private BotSessionRepository sessionRepository;
    @Autowired private BotTurnRepository turnRepository;
    @Autowired private BotDialogNodeRepository dialogNodeRepository;
    @Autowired private BotEntityValueRepository entityValueRepository;
    @Autowired private BotEntityDefinitionRepository entityDefinitionRepository;
    @Autowired private BotIntentRepository intentRepository;
    @Autowired private BotStudioService studioService;
    @Autowired private DialogRuntimeService dialogRuntimeService;
    @Autowired private WidgetRateLimiter rateLimiter;
    @Autowired private WidgetConversationContextStore contextStore;
    @Autowired private WidgetSessionRequestCoordinator requestCoordinator;
    @Autowired private WidgetProtectionProperties protectionProperties;
    @Autowired private WidgetProtectionMetrics protectionMetrics;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private RagChatService ragChatService;
    @Autowired private BilingualReplyService bilingualReplies;
    @Autowired private PlatformTransactionManager platformTransactionManager;

    @BeforeEach
    @AfterEach
    void cleanDatabase() {
        turnRepository.deleteAll();
        sessionRepository.deleteAll();
        releaseRepository.deleteAll();
        dialogNodeRepository.deleteAll();
        entityValueRepository.deleteAll();
        entityDefinitionRepository.deleteAll();
        intentRepository.deleteAll();
        botRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void widgetMessageCommitsSessionStateAndTurnBeforeReleasingLockHandle() {
        CreateWidgetSessionResponse session = createPublishedDialogSession();
        verifyCommitOccursBeforeLockClose(session, true);
    }

    @Test
    void integrationMessageCommitsSessionStateAndTurnBeforeReleasingLockHandle() {
        CreateWidgetSessionResponse session = createPublishedDialogSession();
        verifyCommitOccursBeforeLockClose(session, false);
    }

    private void verifyCommitOccursBeforeLockClose(CreateWidgetSessionResponse session, boolean widget) {
        String sessionId = session.sessionId();
        String requestId = "req-" + UUID.randomUUID();
        List<String> events = new ArrayList<>();

        TransactionTemplate freshReadTx = new TransactionTemplate(platformTransactionManager);
        freshReadTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        freshReadTx.setReadOnly(true);

        PlatformTransactionManager observingTxManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return platformTransactionManager.getTransaction(definition);
            }

            @Override
            public void commit(TransactionStatus status) {
                platformTransactionManager.commit(status);
                try (var probe = requestCoordinator.tryAcquire(sessionId)) {
                    assertThat(probe.acquired())
                            .as("LockHandle must still be held when the DB transaction commits")
                            .isFalse();
                }
                freshReadTx.executeWithoutResult(ignored -> {
                    BotSession committedSession = sessionRepository.findById(sessionId).orElseThrow();
                    assertThat(committedSession.getTurnCount()).isEqualTo(1);
                    assertThat(committedSession.getStateJson()).contains("xin chào");
                    BotTurn committedTurn = turnRepository.findBySession_IdAndRequestId(sessionId, requestId)
                            .orElseThrow();
                    assertThat(committedTurn.getResponseJson()).contains(requestId);
                });
                events.add("committed-while-locked");
            }

            @Override
            public void rollback(TransactionStatus status) {
                platformTransactionManager.rollback(status);
            }
        };

        BotRuntimeService runtimeService = new BotRuntimeService(
                botRepository,
                releaseRepository,
                sessionRepository,
                turnRepository,
                dialogRuntimeService,
                rateLimiter,
                contextStore,
                requestCoordinator,
                protectionProperties,
                protectionMetrics,
                objectMapper,
                ragChatService,
                bilingualReplies,
                observingTxManager
        );

        RuntimeMessageRequest request = new RuntimeMessageRequest(requestId, "xin chào");
        RuntimeMessageResponse response = widget
                ? runtimeService.message(sessionId, session.accessToken(), request, "127.0.0.55")
                : runtimeService.integrationMessage(sessionId, session.accessToken(), request);

        assertThat(response.requestId()).isEqualTo(requestId);
        assertThat(events).containsExactly("committed-while-locked");
        try (var after = requestCoordinator.tryAcquire(sessionId)) {
            assertThat(after.acquired())
                    .as("LockHandle must be released after runtime message returns")
                    .isTrue();
        }
    }

    private CreateWidgetSessionResponse createPublishedDialogSession() {
        User owner = userRepository.saveAndFlush(new User(
                "lock-test-" + UUID.randomUUID() + "@example.test",
                "unused-password-hash",
                "Lock Test Admin",
                UserRole.ADMIN
        ));
        BotConfigurationResponse created = studioService.create(
                owner.getId(),
                new CreateBotRequest("Lock Test Bot " + UUID.randomUUID(), "Demo", "vi-VN",
                        "Asia/Ho_Chi_Minh", false, BotCreationTemplate.RAG_DIALOG_DEMO)
        );
        studioService.publish(owner.getId(), created.bot().id());
        BotRuntimeService baselineRuntime = new BotRuntimeService(
                botRepository,
                releaseRepository,
                sessionRepository,
                turnRepository,
                dialogRuntimeService,
                rateLimiter,
                contextStore,
                requestCoordinator,
                protectionProperties,
                protectionMetrics,
                objectMapper,
                ragChatService,
                bilingualReplies,
                platformTransactionManager
        );
        return baselineRuntime.createSession(created.bot().publicKey(), "127.0.0.55");
    }
}
