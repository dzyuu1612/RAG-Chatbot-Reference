package com.blueai.studio.controller;

import com.blueai.BlueAiAuthApplication;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.auth.repository.RefreshTokenRepository;
import com.blueai.auth.repository.UserRepository;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.rag.chat.service.RagRestClientFactory;
import com.blueai.studio.model.BotSession;
import com.blueai.studio.repository.BotDialogNodeRepository;
import com.blueai.studio.repository.BotEntityDefinitionRepository;
import com.blueai.studio.repository.BotEntityValueRepository;
import com.blueai.studio.repository.BotIntentRepository;
import com.blueai.studio.repository.BotReleaseRepository;
import com.blueai.studio.repository.BotRepository;
import com.blueai.studio.repository.BotSessionRepository;
import com.blueai.studio.repository.BotTurnRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BlueAiAuthApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class WidgetRuntimeHardeningIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private RefreshTokenRepository refreshTokenRepository;
    @Autowired private BotRepository botRepository;
    @Autowired private BotIntentRepository intentRepository;
    @Autowired private BotEntityDefinitionRepository entityRepository;
    @Autowired private BotEntityValueRepository entityValueRepository;
    @Autowired private BotDialogNodeRepository dialogNodeRepository;
    @Autowired private BotReleaseRepository releaseRepository;
    @Autowired private BotSessionRepository sessionRepository;
    @Autowired private BotTurnRepository turnRepository;
    @MockitoBean private RagRestClientFactory clientFactory;
    @MockitoBean private RagCompletionClient completion;

    @BeforeEach
    @AfterEach
    void cleanDatabase() {
        turnRepository.deleteAll();
        sessionRepository.deleteAll();
        releaseRepository.deleteAll();
        dialogNodeRepository.deleteAll();
        entityValueRepository.deleteAll();
        entityRepository.deleteAll();
        intentRepository.deleteAll();
        botRepository.deleteAll();
        refreshTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void widgetCorsExposesContentLanguageAndRetryAfterAcrossRuntimeEndpoints() throws Exception {
        for (String path : List.of(
                "/api/v1/widget/demo-key/sessions",
                "/api/v1/runtime/sessions/demo-session/messages",
                "/api/v1/runtime/sessions/demo-session/feedback")) {
            mockMvc.perform(options(path)
                            .header("Origin", "https://vietnam.travel")
                            .header("Access-Control-Request-Method", "POST")
                            .header("Access-Control-Request-Headers", "content-type,x-widget-token"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Access-Control-Expose-Headers", containsString("Retry-After")))
                    .andExpect(header().string("Access-Control-Expose-Headers", containsString("Content-Language")));
        }
    }

    @Test
    void widgetSessionLocalizationFeedbackAndStudioSessionLogsWorkEndToEnd() throws Exception {
        String adminToken = registerAdminAndGetAccessToken("studio.logs.admin@example.com");
        String otherAdminToken = registerAdminAndGetAccessToken("studio.logs.other@example.com");
        String userToken = registerUserAndGetAccessToken("studio.logs.user@example.com");

        String createBotResp = mockMvc.perform(post("/api/v1/studio/bots")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"CSKH Logs Bot\",\"includeStarterTemplate\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode createdBot = objectMapper.readTree(createBotResp);
        String botId = createdBot.path("bot").path("id").asText();
        String publicKey = createdBot.path("bot").path("publicKey").asText();

        mockMvc.perform(post("/api/v1/studio/bots/{botId}/publish", botId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());

        // 1. Query param ?lang=ja-JP localizes welcome and sets Content-Language
        String jaSessionResp = mockMvc.perform(post("/api/v1/widget/{publicKey}/sessions", publicKey)
                        .queryParam("lang", "ja-JP"))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.CONTENT_LANGUAGE, "ja-JP"))
                .andExpect(jsonPath("$.welcome.message").value("こんにちは。どのようなことでお困りですか？"))
                .andReturn().getResponse().getContentAsString();
        JsonNode jaSession = objectMapper.readTree(jaSessionResp);
        String jaSessionId = jaSession.path("sessionId").asText();
        String jaAccessToken = jaSession.path("accessToken").asText();

        // 2. Accept-Language header fallback when ?lang is absent or auto
        mockMvc.perform(post("/api/v1/widget/{publicKey}/sessions", publicKey)
                        .queryParam("lang", "auto")
                        .header("Accept-Language", "fr-FR,en;q=0.9"))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.CONTENT_LANGUAGE, "fr-FR"))
                .andExpect(jsonPath("$.welcome.message").value("Bonjour! Comment puis-je vous aider?"));

        // 3. Send a message (Vietnamese -> switches Content-Language to vi) & another fallback turn
        when(completion.complete(anyList())).thenReturn("Xin chào, mình có thể hỗ trợ gì?");
        mockMvc.perform(post("/api/v1/runtime/sessions/{sessionId}/messages", jaSessionId)
                        .header("X-Widget-Token", jaAccessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"req-ja-1\",\"message\":\"xin chào\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_LANGUAGE, "vi"))
                .andExpect(jsonPath("$.result.requestId").value("req-ja-1"));

        // 4. Widget CSAT feedback endpoint persists into BotSession.stateJson
        mockMvc.perform(post("/api/v1/runtime/sessions/{sessionId}/feedback", jaSessionId)
                        .header("X-Widget-Token", jaAccessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"req-ja-1\",\"rating\":\"down\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionId").value(jaSessionId))
                .andExpect(jsonPath("$.requestId").value("req-ja-1"))
                .andExpect(jsonPath("$.rating").value("down"));

        BotSession storedSession = sessionRepository.findById(jaSessionId).orElseThrow();
        assertThat(storedSession.getStateJson()).contains("\"req-ja-1\":\"down\"");

        // Invalid token -> 401; unknown requestId -> 404
        mockMvc.perform(post("/api/v1/runtime/sessions/{sessionId}/feedback", jaSessionId)
                        .header("X-Widget-Token", "wrong-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"req-ja-1\",\"rating\":\"up\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/runtime/sessions/{sessionId}/feedback", jaSessionId)
                        .header("X-Widget-Token", jaAccessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"missing-req\",\"rating\":\"up\"}"))
                .andExpect(status().isNotFound());

        // 5. Studio CSKH Session Logs summary + detail endpoints
        mockMvc.perform(get("/api/v1/studio/bots/{botId}/sessions", botId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].sessionId").exists())
                .andExpect(jsonPath("$[?(@.sessionId=='" + jaSessionId + "')].negativeFeedbackCount").value(1))
                .andExpect(jsonPath("$[?(@.sessionId=='" + jaSessionId + "')].lastUserMessage").value("xin chào"));

        mockMvc.perform(get("/api/v1/studio/bots/{botId}/sessions/{sessionId}", botId, jaSessionId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionId").value(jaSessionId))
                .andExpect(jsonPath("$.negativeFeedbackCount").value(1))
                .andExpect(jsonPath("$.turns[0].requestId").value("req-ja-1"))
                .andExpect(jsonPath("$.turns[0].userMessage").value("xin chào"))
                .andExpect(jsonPath("$.turns[0].feedback").value("down"));

        // Non-admin user gets 403 on studio endpoint; other admin shares workspace access, non-owner bot check still enforced
        mockMvc.perform(get("/api/v1/studio/bots/{botId}/sessions", botId)
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/studio/bots/{botId}/sessions/{sessionId}", botId, "non-existent")
                        .header("Authorization", "Bearer " + otherAdminToken))
                .andExpect(status().isNotFound());
    }

    private String registerAdminAndGetAccessToken(String email) throws Exception {
        registerUserAndGetAccessToken(email);
        User user = userRepository.findByEmail(email).orElseThrow();
        user.changeRole(UserRole.ADMIN);
        userRepository.saveAndFlush(user);
        String resp = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"StrongPassword123!\"}".formatted(email)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(resp).path("accessToken").asText();
    }

    private String registerUserAndGetAccessToken(String email) throws Exception {
        String resp = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"StrongPassword123!\",\"fullName\":\"Logs User\"}"
                                .formatted(email)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(resp).path("accessToken").asText();
    }
}
