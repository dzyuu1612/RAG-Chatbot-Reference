package com.blueai.studio.service;

import com.blueai.BlueAiAuthApplication;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.auth.repository.RefreshTokenRepository;
import com.blueai.auth.repository.UserRepository;
import com.blueai.rag.document.repository.RagDocumentRepository;
import com.blueai.studio.dto.BotStudioDtos.BotConfigurationResponse;
import com.blueai.studio.dto.BotStudioDtos.CreateBotRequest;
import com.blueai.studio.dto.BotStudioDtos.CreateWidgetSessionResponse;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageRequest;
import com.blueai.studio.model.BotCreationTemplate;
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
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(
        classes = BlueAiAuthApplication.class,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:bot-runtime-feedback-rate-limit;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
                "app.widget.protection.max-feedback-per-window-per-session=3"
        }
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BotRuntimeFeedbackRateLimitTest {

    @Autowired private MockMvc mockMvc;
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
    @Autowired private BotRuntimeService runtimeService;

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
    void feedbackEndpointEnforcesPerSessionRateLimitAndIsolatesOtherSessions() throws Exception {
        User owner = userRepository.saveAndFlush(new User(
                "feedback-rl-" + UUID.randomUUID() + "@example.test",
                "unused-password-hash",
                "Feedback Limit Admin",
                UserRole.ADMIN
        ));
        BotConfigurationResponse created = studioService.create(
                owner.getId(),
                new CreateBotRequest("Feedback Limit Bot " + UUID.randomUUID(), "Demo", "vi-VN",
                        "Asia/Ho_Chi_Minh", false, BotCreationTemplate.RAG_DIALOG_DEMO)
        );
        studioService.publish(owner.getId(), created.bot().id());
        String publicKey = created.bot().publicKey();

        CreateWidgetSessionResponse sessionA = runtimeService.createSession(publicKey, "127.0.0.10");
        runtimeService.message(
                sessionA.sessionId(),
                sessionA.accessToken(),
                new RuntimeMessageRequest("fb-turn-a", "xin chào"),
                "127.0.0.10"
        );

        CreateWidgetSessionResponse sessionB = runtimeService.createSession(publicKey, "127.0.0.11");
        runtimeService.message(
                sessionB.sessionId(),
                sessionB.accessToken(),
                new RuntimeMessageRequest("fb-turn-b", "xin chào"),
                "127.0.0.11"
        );

        String bodyA = "{\"requestId\":\"fb-turn-a\",\"rating\":\"up\"}";
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/v1/runtime/sessions/{sessionId}/feedback", sessionA.sessionId())
                            .header("X-Widget-Token", sessionA.accessToken())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(bodyA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.sessionId").value(sessionA.sessionId()))
                    .andExpect(jsonPath("$.rating").value("up"));
        }

        mockMvc.perform(post("/api/v1/runtime/sessions/{sessionId}/feedback", sessionA.sessionId())
                        .header("X-Widget-Token", sessionA.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bodyA))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("WIDGET_RATE_LIMITED"));

        mockMvc.perform(post("/api/v1/runtime/sessions/{sessionId}/feedback", sessionB.sessionId())
                        .header("X-Widget-Token", sessionB.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"fb-turn-b\",\"rating\":\"down\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionId").value(sessionB.sessionId()))
                .andExpect(jsonPath("$.rating").value("down"));
    }

    @Test
    void feedbackEndpointEnforcesPerClientRateLimitAcrossSessions() throws Exception {
        User owner = userRepository.saveAndFlush(new User(
                "feedback-client-rl-" + UUID.randomUUID() + "@example.test",
                "unused-password-hash",
                "Feedback Client Limit Admin",
                UserRole.ADMIN
        ));
        BotConfigurationResponse created = studioService.create(
                owner.getId(),
                new CreateBotRequest("Feedback Client Bot " + UUID.randomUUID(), "Demo", "vi-VN",
                        "Asia/Ho_Chi_Minh", false, BotCreationTemplate.RAG_DIALOG_DEMO)
        );
        studioService.publish(owner.getId(), created.bot().id());
        String publicKey = created.bot().publicKey();

        // Create 8 distinct sessions from different IPs, then send 20 feedbacks from the SAME client IP
        // (maxFeedbackPerWindowPerClient default = 20, maxFeedbackPerWindowPerSession = 3).
        java.util.List<CreateWidgetSessionResponse> sessions = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) {
            CreateWidgetSessionResponse session = runtimeService.createSession(publicKey, "127.0.2." + (10 + i));
            runtimeService.message(
                    session.sessionId(),
                    session.accessToken(),
                    new RuntimeMessageRequest("fb-client-turn-" + i, "xin chào"),
                    "127.0.2." + (10 + i)
            );
            sessions.add(session);
        }

        // Send 20 valid feedbacks from remoteAddr 198.51.100.77 across sessions 0..6 (3 per session, < per-session cap of 3)
        int sent = 0;
        for (int s = 0; s < 7 && sent < 20; s++) {
            CreateWidgetSessionResponse session = sessions.get(s);
            for (int r = 0; r < 3 && sent < 20; r++) {
                mockMvc.perform(post("/api/v1/runtime/sessions/{sessionId}/feedback", session.sessionId())
                                .header("X-Widget-Token", session.accessToken())
                                .with(req -> {
                                    req.setRemoteAddr("198.51.100.77");
                                    return req;
                                })
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"requestId\":\"fb-client-turn-" + s + "\",\"rating\":\"up\"}"))
                        .andExpect(status().isOk());
                sent++;
            }
        }

        // 21st feedback from the SAME client IP on a fresh 8th session hits feedback-client limit (429)
        CreateWidgetSessionResponse eighth = sessions.get(7);
        mockMvc.perform(post("/api/v1/runtime/sessions/{sessionId}/feedback", eighth.sessionId())
                        .header("X-Widget-Token", eighth.accessToken())
                        .with(req -> {
                            req.setRemoteAddr("198.51.100.77");
                            return req;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"fb-client-turn-7\",\"rating\":\"up\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("WIDGET_RATE_LIMITED"));
    }
}
