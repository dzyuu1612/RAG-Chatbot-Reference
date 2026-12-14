package com.blueai.studio.service;

import com.blueai.BlueAiAuthApplication;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.auth.repository.RefreshTokenRepository;
import com.blueai.auth.repository.UserRepository;
import com.blueai.rag.document.repository.RagDocumentRepository;
import com.blueai.studio.dto.BotStudioDtos.BotConfigurationResponse;
import com.blueai.studio.dto.BotStudioDtos.CreateBotRequest;
import com.blueai.studio.model.Bot;
import com.blueai.studio.model.BotCreationTemplate;
import com.blueai.studio.model.BotRelease;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(
        classes = BlueAiAuthApplication.class,
        properties = "spring.datasource.url=jdbc:h2:mem:widget-cleanup-test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE"
)
@ActiveProfiles("test")
class WidgetSessionCleanupServiceTest {

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserRepository userRepository;
    @Autowired private RefreshTokenRepository refreshTokenRepository;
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
    @Autowired private WidgetSessionCleanupService cleanupService;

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
    void deletesExpiredSessionsAndTurnsWhilePreservingActiveSessions() {
        User owner = userRepository.saveAndFlush(new User(
                "cleanup-" + UUID.randomUUID() + "@example.test",
                "hash", "Cleanup Admin", UserRole.ADMIN
        ));
        BotConfigurationResponse created = studioService.create(
                owner.getId(),
                new CreateBotRequest("Cleanup Bot " + UUID.randomUUID(), "Demo", "vi-VN",
                        "Asia/Ho_Chi_Minh", false, BotCreationTemplate.RAG_DIALOG_DEMO)
        );
        studioService.publish(owner.getId(), created.bot().id());
        Bot bot = botRepository.findById(created.bot().id()).orElseThrow();
        BotRelease release = releaseRepository.findByIdAndBot_Id(bot.getPublishedReleaseId(), bot.getId()).orElseThrow();

        BotSession expired1 = sessionRepository.saveAndFlush(new BotSession(
                bot, release.getId(), WidgetRuntimeSupport.sha256Hex("t1"),
                "{\"dialogContext\":null,\"history\":[]}", Instant.now().minusSeconds(120)));
        BotSession expired2 = sessionRepository.saveAndFlush(new BotSession(
                bot, release.getId(), WidgetRuntimeSupport.sha256Hex("t2"),
                "{\"dialogContext\":null,\"history\":[]}", Instant.now().minusSeconds(60)));
        BotSession active = sessionRepository.saveAndFlush(new BotSession(
                bot, release.getId(), WidgetRuntimeSupport.sha256Hex("t3"),
                "{\"dialogContext\":null,\"history\":[]}", Instant.now().plusSeconds(600)));

        turnRepository.saveAndFlush(new BotTurn(expired1, "req-e1", WidgetRuntimeSupport.sha256Hex("hi"), "{}"));
        turnRepository.saveAndFlush(new BotTurn(expired2, "req-e2", WidgetRuntimeSupport.sha256Hex("hi"), "{}"));
        turnRepository.saveAndFlush(new BotTurn(active, "req-a1", WidgetRuntimeSupport.sha256Hex("hi"), "{}"));

        cleanupService.deleteExpiredSessions();

        assertThat(sessionRepository.findById(expired1.getId())).isEmpty();
        assertThat(sessionRepository.findById(expired2.getId())).isEmpty();
        assertThat(sessionRepository.findById(active.getId())).isPresent();
        assertThat(turnRepository.findBySession_IdAndRequestId(active.getId(), "req-a1")).isPresent();
    }

    @Test
    void capsCleanupLoopAtTwentyBatchIterationsPerRun() {
        BotSessionRepository mockSessionRepo = mock(BotSessionRepository.class);
        BotTurnRepository mockTurnRepo = mock(BotTurnRepository.class);
        List<String> fullBatch = IntStream.range(0, WidgetSessionCleanupService.BATCH_SIZE)
                .mapToObj(i -> "s-" + i)
                .toList();
        when(mockSessionRepo.findExpiredIdsBefore(any(Instant.class), any(Pageable.class)))
                .thenReturn(fullBatch);
        when(mockSessionRepo.deleteByIdIn(anyCollection()))
                .thenReturn(WidgetSessionCleanupService.BATCH_SIZE);

        WidgetSessionCleanupService bounded = new WidgetSessionCleanupService(mockSessionRepo, mockTurnRepo);
        bounded.deleteExpiredSessions();

        verify(mockSessionRepo, times(WidgetSessionCleanupService.MAX_BATCHES_PER_RUN))
                .findExpiredIdsBefore(any(Instant.class), any(Pageable.class));
        verify(mockTurnRepo, times(WidgetSessionCleanupService.MAX_BATCHES_PER_RUN))
                .deleteBySessionIdIn(fullBatch);
        verify(mockSessionRepo, times(WidgetSessionCleanupService.MAX_BATCHES_PER_RUN))
                .deleteByIdIn(fullBatch);
    }
}
