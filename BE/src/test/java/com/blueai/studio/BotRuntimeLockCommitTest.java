package com.blueai.studio;

import com.blueai.BlueAiAuthApplication;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.auth.repository.RefreshTokenRepository;
import com.blueai.auth.repository.UserRepository;
import com.blueai.hubcore.service.HubCoreRuntimeContextService;
import com.blueai.quota.AiUsageActor;
import com.blueai.rag.chat.locale.BilingualReplyService;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.rag.chat.service.GroundedReplyComposer;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.RagChatService;
import com.blueai.rag.chat.service.RagRestClientFactory;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.blueai.rag.document.model.RagDocument;
import com.blueai.rag.document.repository.RagDocumentRepository;
import com.blueai.studio.config.WidgetProtectionProperties;
import com.blueai.studio.dto.BotStudioDtos.BotConfigurationResponse;
import com.blueai.studio.dto.BotStudioDtos.CreateBotRequest;
import com.blueai.studio.dto.BotStudioDtos.CreateWidgetSessionResponse;
import com.blueai.studio.dto.BotStudioDtos.RuntimeFeedbackRequest;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageRequest;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageResponse;
import com.blueai.studio.dto.BotStudioDtos.SaveConfigurationRequest;
import com.blueai.studio.model.BotCreationTemplate;
import com.blueai.studio.model.BotSession;
import com.blueai.studio.model.BotTurn;
import com.blueai.studio.repository.BotDialogNodeRepository;
import com.blueai.studio.repository.BotEntityDefinitionRepository;
import com.blueai.studio.repository.BotEntityValueRepository;
import com.blueai.studio.repository.BotIntentRepository;
import com.blueai.studio.repository.BotReleaseRepository;
import com.blueai.studio.repository.BotRepository;
import com.blueai.studio.repository.BotSessionRepository;
import com.blueai.studio.repository.BotTurnRepository;
import com.blueai.studio.service.BotRuntimeService;
import com.blueai.studio.service.BotSnapshot;
import com.blueai.studio.service.BotStudioService;
import com.blueai.studio.service.DialogRuntimeService;
import com.blueai.studio.service.WidgetConversationContextStore;
import com.blueai.studio.service.WidgetProtectionMetrics;
import com.blueai.studio.service.WidgetRateLimiter;
import com.blueai.studio.service.WidgetSessionRequestCoordinator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@SpringBootTest(
        classes = BlueAiAuthApplication.class,
        properties = "spring.datasource.url=jdbc:h2:mem:bot-runtime-lock-commit-test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE"
)
@ActiveProfiles("test")
class BotRuntimeLockCommitTest {

    @Autowired private UserRepository userRepository;
    @Autowired private RefreshTokenRepository refreshTokenRepository;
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
    @Autowired private RagDocumentRepository ragDocumentRepository;
    @MockitoBean private RagRestClientFactory ragRestClientFactory;

    private MockRestServiceServer ragServer;

    @DynamicPropertySource
    static void ragProperties(DynamicPropertyRegistry registry) {
        registry.add("app.rag.retrieval-base-url", () -> "http://kb-lock-stub.test");
        registry.add("app.rag.llm-base-url", () -> "http://kb-lock-stub.test");
        registry.add("app.rag.llm-api-key", () -> "kb-lock-stub-key");
        registry.add("app.rag.llm-model", () -> "kb-lock-stub-model");
    }

    @BeforeEach
    void initRagStub() {
        RestClient.Builder builder = RestClient.builder();
        ragServer = MockRestServiceServer.bindTo(builder).ignoreExpectOrder(true).build();
        when(ragRestClientFactory.create()).thenAnswer(invocation -> builder.clone());
    }

    @BeforeEach
    @AfterEach
    void cleanDatabase() {
        jdbcTemplate.update("DELETE FROM studio_bot_api_sessions");
        jdbcTemplate.update("DELETE FROM studio_bot_api_keys");
        jdbcTemplate.update("DELETE FROM studio_bot_api_settings");
        jdbcTemplate.update("DELETE FROM bot_hubcore_configs");
        jdbcTemplate.update("DELETE FROM ai_integration_bot_sessions");
        jdbcTemplate.update("DELETE FROM ai_integration_bot_grants");
        jdbcTemplate.update("DELETE FROM customer_interactions");
        jdbcTemplate.update("DELETE FROM customers");
        jdbcTemplate.update("DELETE FROM customer_ingestion_keys");
        turnRepository.deleteAllInBatch();
        sessionRepository.deleteAllInBatch();
        releaseRepository.deleteAllInBatch();
        dialogNodeRepository.deleteAllInBatch();
        jdbcTemplate.update("DELETE FROM studio_bot_entity_synonyms");
        entityValueRepository.deleteAllInBatch();
        entityDefinitionRepository.deleteAllInBatch();
        jdbcTemplate.update("DELETE FROM studio_bot_intent_examples");
        intentRepository.deleteAllInBatch();
        jdbcTemplate.update("DELETE FROM password_reset_tokens");
        refreshTokenRepository.deleteAllInBatch();
        ragDocumentRepository.deleteAllInBatch();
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
    void kbWidgetBotResolvesDocumentOwnerWithZeroActiveTransactionsAndZeroLeasedHikariConnectionsDuringRetrievalAndLlmIo()
            throws Exception {
        User docAuthor = userRepository.saveAndFlush(new User(
                "kb-doc-author-" + UUID.randomUUID() + "@example.test",
                "unused-password-hash",
                "KB Document Author",
                UserRole.ADMIN
        ));
        User botOwner = userRepository.saveAndFlush(new User(
                "kb-bot-owner-" + UUID.randomUUID() + "@example.test",
                "unused-password-hash",
                "KB Bot Owner",
                UserRole.ADMIN
        ));
        RagDocument readyDoc = new RagDocument(
                docAuthor,
                "EnterprisePolicy.txt",
                docAuthor.getId() + "/EnterprisePolicy.txt",
                "text/plain",
                256,
                1000,
                150
        );
        readyDoc.markReady(1);
        readyDoc = ragDocumentRepository.saveAndFlush(readyDoc);
        final String docId = readyDoc.getId();

        BotConfigurationResponse created = studioService.create(
                botOwner.getId(),
                new CreateBotRequest("KB Zero-Tx Bot " + UUID.randomUUID(), "Demo", "vi-VN",
                        "Asia/Ho_Chi_Minh", true, null)
        );
        studioService.save(botOwner.getId(), created.bot().id(), new SaveConfigurationRequest(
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
                List.of(docId)
        ));
        studioService.publish(botOwner.getId(), created.bot().id());

        AtomicBoolean txActiveDuringRetrieval = new AtomicBoolean(true);
        AtomicInteger activePoolDuringRetrieval = new AtomicInteger(-1);
        AtomicBoolean txActiveDuringCompletion = new AtomicBoolean(true);
        AtomicInteger activePoolDuringCompletion = new AtomicInteger(-1);
        AtomicReference<String> observedActorDuringCompletion = new AtomicReference<>();

        String retrievalPayload = objectMapper.writeValueAsString(Map.of(
                "matches", List.of(Map.of(
                        "documentId", docId,
                        "chunkId", "doc-chunk-1",
                        "content", "KB_ZERO_TX_EVIDENCE_FACT",
                        "score", 0.94
                ))
        ));
        String completionPayload = """
                {"choices":[{"message":{"role":"assistant","content":"Chính sách bảo hành áp dụng 24 tháng toàn quốc. [S1]"}}]}
                """;

        ragServer.expect(once(), requestTo("http://kb-lock-stub.test/v1/retrieval/search"))
                .andExpect(jsonPath("$.allowedDocumentIds[0]").value(docId))
                .andRespond(request -> {
                    txActiveDuringRetrieval.set(TransactionSynchronizationManager.isActualTransactionActive());
                    activePoolDuringRetrieval.set(hikariDataSource.getHikariPoolMXBean().getActiveConnections());
                    return withSuccess(retrievalPayload, MediaType.APPLICATION_JSON).createResponse(request);
                });

        ragServer.expect(once(), requestTo("http://kb-lock-stub.test/v1/chat/completions"))
                .andRespond(request -> {
                    txActiveDuringCompletion.set(TransactionSynchronizationManager.isActualTransactionActive());
                    activePoolDuringCompletion.set(hikariDataSource.getHikariPoolMXBean().getActiveConnections());
                    observedActorDuringCompletion.set(AiUsageActor.current());
                    jsonPath("$.messages[0].content", containsString("KB_ZERO_TX_EVIDENCE_FACT")).match(request);
                    return withSuccess(completionPayload, MediaType.APPLICATION_JSON).createResponse(request);
                });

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

        CreateWidgetSessionResponse session = runtimeService.createSession(created.bot().publicKey(), "127.0.0.88");
        RuntimeMessageResponse reply = runtimeService.message(
                session.sessionId(),
                session.accessToken(),
                new RuntimeMessageRequest("req-kb-zero-tx-1", "Chính sách bảo hành bao lâu?"),
                "127.0.0.88"
        );

        ragServer.verify();
        assertThat(reply.result().fallback()).isFalse();
        assertThat(reply.result().message()).contains("24 tháng");
        assertThat(reply.result().requestId()).isEqualTo("req-kb-zero-tx-1");
        assertThat(txActiveDuringRetrieval.get())
                .as("No DB transaction may be active during synchronous RAG /v1/retrieval/search HTTP I/O")
                .isFalse();
        assertThat(activePoolDuringRetrieval.get())
                .as("Zero Hikari connections may be leased during synchronous RAG /v1/retrieval/search HTTP I/O")
                .isZero();
        assertThat(txActiveDuringCompletion.get())
                .as("No DB transaction may be active during synchronous LLM /v1/chat/completions HTTP I/O")
                .isFalse();
        assertThat(activePoolDuringCompletion.get())
                .as("Zero Hikari connections may be leased during synchronous LLM /v1/chat/completions HTTP I/O")
                .isZero();
        assertThat(observedActorDuringCompletion.get()).isEqualTo(botOwner.getId());

        // Verify feedback + Studio userMessages state persistence remain intact across Phase 1->2->3
        runtimeService.submitFeedback(
                session.sessionId(),
                session.accessToken(),
                new RuntimeFeedbackRequest("req-kb-zero-tx-1", "up")
        );
        BotSession saved = sessionRepository.findById(session.sessionId()).orElseThrow();
        assertThat(saved.getTurnCount()).isEqualTo(1);
        assertThat(saved.getStateJson()).contains("req-kb-zero-tx-1").contains("Chính sách bảo hành bao lâu?").contains("up");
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
                new RuntimeMessageRequest("req-tx-free-1", "Giá gói HC-PROBE-1 là bao nhiêu?"),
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
