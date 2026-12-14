package com.blueai.studio.service;

import com.blueai.BlueAiAuthApplication;
import com.blueai.auth.exception.ApiException;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.auth.repository.RefreshTokenRepository;
import com.blueai.auth.repository.UserRepository;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.blueai.rag.document.repository.RagDocumentRepository;
import com.blueai.studio.config.WidgetProtectionProperties;
import com.blueai.studio.dto.BotStudioDtos.BotConfigurationResponse;
import com.blueai.studio.dto.BotStudioDtos.CreateBotRequest;
import com.blueai.studio.dto.BotStudioDtos.PublicRuntimeOutput;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageResponse;
import com.blueai.studio.model.Bot;
import com.blueai.studio.model.BotCreationTemplate;
import com.blueai.studio.model.BotRelease;
import com.blueai.studio.model.BotSession;
import com.blueai.studio.repository.BotDialogNodeRepository;
import com.blueai.studio.repository.BotEntityDefinitionRepository;
import com.blueai.studio.repository.BotEntityValueRepository;
import com.blueai.studio.repository.BotIntentRepository;
import com.blueai.studio.repository.BotReleaseRepository;
import com.blueai.studio.repository.BotRepository;
import com.blueai.studio.repository.BotSessionRepository;
import com.blueai.studio.repository.BotTurnRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(
        classes = BlueAiAuthApplication.class,
        properties = "spring.datasource.url=jdbc:h2:mem:bot-runtime-tx-boundary-test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE"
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
    @Autowired private RagDocumentRepository ragDocumentRepository;
    @Autowired private BotStudioService studioService;
    @Autowired private WidgetProtectionProperties protectionProperties;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private BotRuntimeTransactionBoundary txBoundary;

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
    void commitTurnThrowsConflictWhenExpectedVersionDoesNotMatchWithoutOverwritingState() {
        BotSession session = createPublishedSession();
        String sessionId = session.getId();
        String releaseId = session.getReleaseId();

        String staleRequestId = "req-stale-" + UUID.randomUUID();
        String staleDigest = WidgetRuntimeSupport.sha256Hex("stale message");
        BotRuntimeTransactionBoundary.Phase1Context stalePhase1 =
                txBoundary.loadPhase1Context(sessionId, staleRequestId, staleDigest);
        assertThat(stalePhase1.sessionVersion()).isEqualTo(session.getVersion());

        String winnerRequestId = "req-winner-" + UUID.randomUUID();
        String winnerDigest = WidgetRuntimeSupport.sha256Hex("winner message");
        RuntimeMessageResponse winnerResponse = sampleResponse(winnerRequestId, sessionId, releaseId, "winner reply");
        String winnerStateJson = "{\"dialogContext\":null,\"history\":[],\"feedback\":{},\"userMessages\":{\"winner\":\"winner-state-marker\"}}";

        BotRuntimeTransactionBoundary.TurnOutcome winnerOutcome = txBoundary.commitTurn(
                sessionId,
                winnerRequestId,
                winnerDigest,
                txBoundary.writeJson(winnerResponse),
                winnerResponse,
                winnerStateJson,
                stalePhase1.sessionVersion(),
                true
        );
        assertThat(winnerOutcome.recordContext()).isTrue();

        RuntimeMessageResponse staleResponse = sampleResponse(staleRequestId, sessionId, releaseId, "stale reply");
        String staleResponseJson = txBoundary.writeJson(staleResponse);
        String staleStateJson = "{\"dialogContext\":null,\"history\":[],\"feedback\":{},\"userMessages\":{\"stale\":\"stale-state-marker\"}}";

        assertThatThrownBy(() -> txBoundary.commitTurn(
                sessionId,
                staleRequestId,
                staleDigest,
                staleResponseJson,
                staleResponse,
                staleStateJson,
                stalePhase1.sessionVersion(),
                true
        ))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException apiException = (ApiException) error;
                    assertThat(apiException.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(apiException.getCode()).isEqualTo("WIDGET_SESSION_CONFLICT");
                });

        BotSession reloaded = sessionRepository.findById(sessionId).orElseThrow();
        assertThat(reloaded.getTurnCount()).isEqualTo(1);
        assertThat(reloaded.getVersion()).isGreaterThan(stalePhase1.sessionVersion());
        assertThat(reloaded.getStateJson())
                .contains("winner-state-marker")
                .doesNotContain("stale-state-marker");
        assertThat(turnRepository.findBySession_IdAndRequestId(sessionId, staleRequestId)).isEmpty();
    }

    @Test
    void persistDuplicateReplayTurnRecoversFromDataIntegrityViolationAsIdempotentReplay() {
        BotSession session = createPublishedSession();
        String sessionId = session.getId();
        String releaseId = session.getReleaseId();
        String requestId = "req-dup-race-" + UUID.randomUUID();
        String digest = WidgetRuntimeSupport.sha256Hex("hello");
        RuntimeMessageResponse winner = sampleResponse(requestId, sessionId, releaseId, "winner reply");
        String winnerJson = txBoundary.writeJson(winner);

        assertThat(txBoundary.persistDuplicateReplayTurn(sessionId, requestId, digest, winnerJson)).isNull();
        RuntimeMessageResponse replayed = txBoundary.persistDuplicateReplayTurn(sessionId, requestId, digest, winnerJson);
        assertThat(replayed).isNotNull();
        assertThat(replayed.requestId()).isEqualTo(requestId);
        assertThat(replayed.result().message()).isEqualTo("winner reply");
    }

    @Test
    void commitFeedbackAndUserMessagesAreCappedToThirtyMostRecentEntries() {
        BotSession session = createPublishedSession();
        String sessionId = session.getId();
        String releaseId = session.getReleaseId();

        for (int i = 1; i <= 35; i++) {
            String reqId = "req-cap-" + i;
            String msg = "message-" + i;
            String digest = WidgetRuntimeSupport.sha256Hex(msg);
            RuntimeMessageResponse resp = sampleResponse(reqId, sessionId, releaseId, "reply-" + i);
            BotRuntimeTransactionBoundary.Phase1Context phase1 =
                    txBoundary.loadPhase1Context(sessionId, reqId, digest);
            Map<String, String> updatedUserMessages = WidgetRuntimeSupport.putBoundedRecent(
                    phase1.state().userMessages(), reqId, msg, WidgetRuntimeSupport.MAX_PERSISTED_STATE_ENTRIES);
            String stateJson = txBoundary.writeJson(new BotRuntimeService.WidgetState(
                    phase1.state().dialogContext(), phase1.state().history(),
                    phase1.state().feedback(), updatedUserMessages));
            txBoundary.commitTurn(sessionId, reqId, digest, txBoundary.writeJson(resp), resp, stateJson,
                    phase1.sessionVersion(), true);
            txBoundary.commitFeedback(sessionId, reqId, "up");
        }

        BotSession reloaded = sessionRepository.findById(sessionId).orElseThrow();
        BotRuntimeService.WidgetState state = WidgetRuntimeSupport.readWidgetState(objectMapper, reloaded.getStateJson());
        assertThat(state.userMessages()).hasSize(30);
        assertThat(state.userMessages()).doesNotContainKey("req-cap-1").doesNotContainKey("req-cap-5");
        assertThat(state.userMessages()).containsKey("req-cap-6").containsKey("req-cap-35");
        assertThat(state.feedback()).hasSize(30);
        assertThat(state.feedback()).doesNotContainKey("req-cap-1").doesNotContainKey("req-cap-5");
        assertThat(state.feedback()).containsKey("req-cap-6").containsKey("req-cap-35");
    }

    @Test
    void commitTurnWithCountTowardTurnLimitFalsePreservesTurnCountAndBypassesTurnLimit() {
        BotSession session = createPublishedSession();
        String sessionId = session.getId();
        String releaseId = session.getReleaseId();

        String firstReqId = "req-counted-" + UUID.randomUUID();
        String firstDigest = WidgetRuntimeSupport.sha256Hex("first counted turn");
        RuntimeMessageResponse firstResp = sampleResponse(firstReqId, sessionId, releaseId, "counted reply");
        txBoundary.commitTurn(
                sessionId,
                firstReqId,
                firstDigest,
                txBoundary.writeJson(firstResp),
                firstResp,
                "{\"dialogContext\":null,\"history\":[],\"feedback\":{},\"userMessages\":{\"k1\":\"counted\"}}"
        );
        BotSession afterFirst = sessionRepository.findById(sessionId).orElseThrow();
        assertThat(afterFirst.getTurnCount()).isEqualTo(1);

        int originalMax = protectionProperties.getMaxMessagesPerSession();
        protectionProperties.setMaxMessagesPerSession(1);
        try {
            String uncountedReqId = "req-uncounted-" + UUID.randomUUID();
            String uncountedDigest = WidgetRuntimeSupport.sha256Hex("uncounted integration turn");

            assertThatThrownBy(() -> txBoundary.loadPhase1Context(sessionId, uncountedReqId, uncountedDigest))
                    .isInstanceOf(ApiException.class)
                    .satisfies(error -> assertThat(((ApiException) error).getCode()).isEqualTo("SESSION_TURN_LIMIT"));

            BotRuntimeTransactionBoundary.Phase1Context phase1 =
                    txBoundary.loadPhase1Context(sessionId, uncountedReqId, uncountedDigest, false);
            assertThat(phase1.sessionVersion()).isEqualTo(afterFirst.getVersion());

            RuntimeMessageResponse uncountedResp =
                    sampleResponse(uncountedReqId, sessionId, releaseId, "uncounted reply");
            String updatedStateJson =
                    "{\"dialogContext\":null,\"history\":[],\"feedback\":{},\"userMessages\":{\"k2\":\"uncounted-state-marker\"}}";

            BotRuntimeTransactionBoundary.TurnOutcome outcome = txBoundary.commitTurn(
                    sessionId,
                    uncountedReqId,
                    uncountedDigest,
                    txBoundary.writeJson(uncountedResp),
                    uncountedResp,
                    updatedStateJson,
                    phase1.sessionVersion(),
                    false
            );
            assertThat(outcome.recordContext()).isTrue();

            BotSession afterUncounted = sessionRepository.findById(sessionId).orElseThrow();
            assertThat(afterUncounted.getTurnCount()).isEqualTo(1);
            assertThat(afterUncounted.getStateJson()).contains("uncounted-state-marker");
            assertThat(turnRepository.findBySession_IdAndRequestId(sessionId, uncountedReqId)).isPresent();
        } finally {
            protectionProperties.setMaxMessagesPerSession(originalMax);
        }
    }

    private BotSession createPublishedSession() {
        User owner = userRepository.saveAndFlush(new User(
                "boundary-lock-" + UUID.randomUUID() + "@example.test",
                "unused-password-hash",
                "Boundary Lock Admin",
                UserRole.ADMIN
        ));
        BotConfigurationResponse created = studioService.create(
                owner.getId(),
                new CreateBotRequest("Boundary Lock Bot " + UUID.randomUUID(), "Demo", "vi-VN",
                        "Asia/Ho_Chi_Minh", false, BotCreationTemplate.RAG_DIALOG_DEMO)
        );
        studioService.publish(owner.getId(), created.bot().id());
        Bot bot = botRepository.findById(created.bot().id()).orElseThrow();
        BotRelease release = releaseRepository.findByIdAndBot_Id(bot.getPublishedReleaseId(), bot.getId()).orElseThrow();
        return sessionRepository.saveAndFlush(new BotSession(
                bot,
                release.getId(),
                WidgetRuntimeSupport.sha256Hex("token-" + UUID.randomUUID()),
                "{\"dialogContext\":null,\"history\":[],\"feedback\":{},\"userMessages\":{}}",
                Instant.now().plusSeconds(600)
        ));
    }

    private static RuntimeMessageResponse sampleResponse(String requestId, String sessionId, String releaseId, String text) {
        return new RuntimeMessageResponse(
                requestId,
                sessionId,
                releaseId,
                1L,
                new PublicRuntimeOutput(text, false, AnswerStatus.ANSWERED, requestId)
        );
    }
}
