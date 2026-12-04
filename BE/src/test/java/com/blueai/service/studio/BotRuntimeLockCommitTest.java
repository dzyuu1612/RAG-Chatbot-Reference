package com.blueai.service.studio;

import com.blueai.BlueAiAuthApplication;
import com.blueai.model.auth.User;
import com.blueai.model.auth.UserRole;
import com.blueai.model.hubcore.HubCoreReleasePolicy;
import com.blueai.model.quota.AiUsageActor;
import com.blueai.model.rag.chat.LlmChatMessage;
import com.blueai.model.rag.conversation.AnswerStatus;
import com.blueai.model.studio.BotSnapshot;
import com.blueai.repository.auth.RefreshTokenRepository;
import com.blueai.repository.auth.UserRepository;
import com.blueai.repository.customer.CustomerInteractionRepository;
import com.blueai.repository.customer.CustomerRepository;
import com.blueai.repository.hubcore.BotHubCoreConfigRepository;
import com.blueai.service.hubcore.HubCoreRuntimeContextService;
import com.blueai.service.rag.chat.BilingualReplyService;
import com.blueai.service.rag.chat.GroundedReplyComposer;
import com.blueai.service.rag.chat.RagChatService;
import com.blueai.service.rag.chat.ReplyLanguagePolicy;
import com.blueai.config.studio.WidgetProtectionProperties;
import com.blueai.view.studio.BotStudioDtos.BotConfigurationResponse;
import com.blueai.view.studio.BotStudioDtos.CreateBotRequest;
import com.blueai.view.studio.BotStudioDtos.CreateWidgetSessionResponse;
import com.blueai.view.studio.BotStudioDtos.RuntimeMessageRequest;
import com.blueai.view.studio.BotStudioDtos.RuntimeMessageResponse;
import com.blueai.view.studio.BotStudioDtos.SaveConfigurationRequest;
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
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = BlueAiAuthApplication.class,
        properties = "spring.datasource.url=jdbc:h2:mem:bot-runtime-lock-commit-test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE"
)
@ActiveProfiles("test")
class BotRuntimeLockCommitTest {

    @Autowired private UserRepository userRepository;
    @Autowired private RefreshTokenRepository refreshTokenRepository;
    @Autowired private BotHubCoreConfigRepository botHubCoreConfigRepository;
    @Autowired private CustomerInteractionRepository customerInteractionRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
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
    @Autowired private HikariDataSource hikariDataSource;

    @BeforeEach
    @AfterEach
    void cleanDatabase() {
        jdbcTemplate.update("DELETE FROM studio_bot_api_sessions");
        jdbcTemplate.update("DELETE FROM studio_bot_api_keys");
        jdbcTemplate.update("DELETE FROM studio_bot_api_settings");
        botHubCoreConfigRepository.deleteAllInBatch();
        jdbcTemplate.update("DELETE FROM ai_integration_bot_sessions");
        jdbcTemplate.update("DELETE FROM ai_integration_bot_grants");
        turnRepository.deleteAllInBatch();
        sessionRepository.deleteAllInBatch();
        releaseRepository.deleteAllInBatch();
        dialogNodeRepository.deleteAllInBatch();
        jdbcTemplate.update("DELETE FROM studio_bot_entity_synonyms");
        entityValueRepository.deleteAllInBatch();
        entityDefinitionRepository.deleteAllInBatch();
        jdbcTemplate.update("DELETE FROM studio_bot_intent_examples");
        intentRepository.deleteAllInBatch();
        customerInteractionRepository.deleteAllInBatch();
        customerRepository.deleteAllInBatch();
        jdbcTemplate.update("DELETE FROM customer_ingestion_keys");
        jdbcTemplate.update("DELETE FROM password_reset_tokens");
        refreshTokenRepository.deleteAllInBatch();
        botRepository.deleteAllInBatch();
        userRepository.deleteAllInBatch();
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
            private final Map<TransactionStatus, Boolean> readOnlyFlags = new IdentityHashMap<>();

            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                TransactionStatus status = platformTransactionManager.getTransaction(definition);
                synchronized (readOnlyFlags) {
                    readOnlyFlags.put(status, definition != null && definition.isReadOnly());
                }
                return status;
            }

            @Override
            public void commit(TransactionStatus status) {
                boolean readOnly;
                synchronized (readOnlyFlags) {
                    readOnly = Boolean.TRUE.equals(readOnlyFlags.remove(status));
                }
                platformTransactionManager.commit(status);
                if (readOnly) {
                    return;
                }
                try (var probe = requestCoordinator.tryAcquire(sessionId)) {
                    assertThat(probe.acquired())
                            .as("LockHandle must still be held when the Phase 3 write DB transaction commits")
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
                synchronized (readOnlyFlags) {
                    readOnlyFlags.remove(status);
                }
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

    @Test
    void outboundHubCoreAndAiIoExecutesWithZeroActiveDbTransactionsAndZeroLeasedHikariConnections() {
        User owner = userRepository.saveAndFlush(new User(
                "tx-free-" + UUID.randomUUID() + "@example.test",
                "unused-password-hash",
                "Tx Free Owner",
                UserRole.ADMIN
        ));
        BotConfigurationResponse created = studioService.create(
                owner.getId(),
                new CreateBotRequest("Tx Free Core Bot " + UUID.randomUUID(), "Demo", "vi-VN",
                        "Asia/Ho_Chi_Minh", true, null)
        );
        studioService.save(owner.getId(), created.bot().id(), new SaveConfigurationRequest(
                created.bot().draftRevision(),
                created.bot().name(),
                "Demo",
                "vi-VN",
                "Asia/Ho_Chi_Minh",
                true,
                null,
                created.intents(),
                created.entities(),
                created.dialogNodes(),
                null,
                false,
                List.of()
        ));
        studioService.publish(owner.getId(), created.bot().id());

        AtomicBoolean txActiveDuringResolve = new AtomicBoolean(true);
        AtomicBoolean txActiveDuringCompose = new AtomicBoolean(true);
        AtomicInteger activePoolDuringResolve = new AtomicInteger(-1);
        AtomicInteger activePoolDuringCompose = new AtomicInteger(-1);
        AtomicReference<String> observedActor = new AtomicReference<>();

        HubCoreRuntimeContextService probeHubCore = new HubCoreRuntimeContextService(null, null, null, objectMapper) {
            @Override
            public HubCoreGrounding resolveRuntimeContext(BotSnapshot snapshot, String userQuery) {
                txActiveDuringResolve.set(TransactionSynchronizationManager.isActualTransactionActive());
                activePoolDuringResolve.set(hikariDataSource.getHikariPoolMXBean().getActiveConnections());
                observedActor.set(AiUsageActor.current());
                return new HubCoreGrounding(
                        true,
                        true,
                        List.of(Map.of("sku", "HC-PROBE-1", "price", 199000)),
                        List.of(),
                        "[{\"sku\":\"HC-PROBE-1\",\"price\":199000}]"
                );
            }

            @Override
            public GroundedReplyComposer.Reply composeGroundedHubCoreReply(
                    BotSnapshot snapshot,
                    String question,
                    List<LlmChatMessage> history,
                    ReplyLanguagePolicy.State language,
                    HubCoreGrounding grounding
            ) {
                txActiveDuringCompose.set(TransactionSynchronizationManager.isActualTransactionActive());
                activePoolDuringCompose.set(hikariDataSource.getHikariPoolMXBean().getActiveConnections());
                return new GroundedReplyComposer.Reply("Phản hồi HubCore ngoài transaction.", AnswerStatus.ANSWERED, false);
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
                platformTransactionManager
        );
        runtimeService.setHubCoreRuntimeContextService(probeHubCore);

        CreateWidgetSessionResponse session = runtimeService.createSession(created.bot().publicKey(), "127.0.0.77");
        RuntimeMessageResponse reply = runtimeService.message(
                session.sessionId(),
                session.accessToken(),
                new RuntimeMessageRequest("req-out-of-tx-1", "Tra cứu gói HC-PROBE-1"),
                "127.0.0.77"
        );

        assertThat(reply.result().message()).isEqualTo("Phản hồi HubCore ngoài transaction.");
        assertThat(txActiveDuringResolve.get()).isFalse();
        assertThat(txActiveDuringCompose.get()).isFalse();
        assertThat(activePoolDuringResolve.get()).isZero();
        assertThat(activePoolDuringCompose.get()).isZero();
        assertThat(observedActor.get()).isEqualTo(owner.getId());
        assertThat(sessionRepository.findById(session.sessionId()).orElseThrow().getTurnCount()).isEqualTo(1);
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
