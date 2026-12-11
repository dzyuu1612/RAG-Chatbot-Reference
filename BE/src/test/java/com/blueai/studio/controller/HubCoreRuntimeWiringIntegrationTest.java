package com.blueai.studio.controller;

import com.blueai.BlueAiAuthApplication;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.auth.repository.UserRepository;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BlueAiAuthApplication.class, properties = {
        "app.hubcore.allow-loopback-in-dev=true"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class HubCoreRuntimeWiringIntegrationTest {

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:hubcore-runtime-wiring-test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @MockitoBean private RagCompletionClient completionClient;

    private HttpServer mockHubCoreServer;
    private int hubCorePort;
    private final AtomicInteger upstreamStatus = new AtomicInteger(200);
    private final AtomicReference<List<LlmChatMessage>> capturedLlmMessages = new AtomicReference<>(List.of());
    private User adminOwner;

    @BeforeEach
    void setUp() throws Exception {
        adminOwner = userRepository.saveAndFlush(new User(
                UUID.randomUUID() + "@hubcore-wire.test", "unused", "Wire Admin", UserRole.ADMIN));
        upstreamStatus.set(200);
        capturedLlmMessages.set(List.of());

        mockHubCoreServer = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        hubCorePort = mockHubCoreServer.getAddress().getPort();
        mockHubCoreServer.createContext("/api/v1/context", exchange -> {
            int code = upstreamStatus.get();
            if (code != 200) {
                byte[] err = "{\"error\":\"down\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(code, err.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(err);
                }
                return;
            }
            String payload = """
                    {
                      "items": [
                        {
                          "scope": "products",
                          "sku": "HC-JP-UNLIMITED",
                          "planName": "Gói eSIM Nhật Bản Cao Cấp",
                          "sellingPrice": 299000,
                          "costPrice": 95000,
                          "internalMargin": 0.68
                        },
                        {
                          "scope": "orders",
                          "sku": "ORD-HIDDEN-999",
                          "sellingPrice": 500000
                        }
                      ]
                    }
                    """;
            byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        mockHubCoreServer.start();

        when(completionClient.complete(anyList())).thenAnswer(invocation -> {
            List<LlmChatMessage> msgs = List.copyOf(invocation.getArgument(0));
            capturedLlmMessages.set(msgs);
            return "Theo dữ liệu HubCore hiện tại, gói HC-JP-UNLIMITED có giá 299000 VND.";
        });
    }

    @AfterEach
    void tearDown() {
        if (mockHubCoreServer != null) {
            mockHubCoreServer.stop(0);
        }
        for (String table : List.of(
                "studio_bot_api_sessions", "studio_bot_api_keys", "studio_bot_api_settings",
                "bot_hubcore_configs", "ai_integration_bot_sessions", "ai_integration_bot_grants",
                "studio_bot_turns", "studio_bot_sessions", "studio_bot_releases",
                "studio_bot_dialog_nodes", "studio_bot_entity_synonyms", "studio_bot_entity_values",
                "studio_bot_entities", "studio_bot_intent_examples", "studio_bot_intents", "studio_bots",
                "customer_interactions", "customers", "customer_ingestion_keys",
                "password_reset_tokens", "refresh_tokens", "app_users"
        )) {
            jdbcTemplate.update("DELETE FROM " + table);
        }
    }

    @Test
    void studioPreviewAndPublishedWidgetAndPublishedApiInjectGovernedHubCoreAndDegradeGracefully() throws Exception {
        String botId = createBot("HubCore Wired Agent");
        mockMvc.perform(put("/api/v1/studio/bots/{botId}/hubcore", botId)
                        .with(adminJwt(adminOwner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "enabled": true,
                                  "hubCoreUrl": "http://127.0.0.1:%d",
                                  "apiKey": "hc_live_secret_wire_1234",
                                  "authHeaderName": "X-Api-Key",
                                  "endpointPath": "/api/v1/context",
                                  "allowedScopes": ["products"],
                                  "allowedFields": ["sku", "planName", "sellingPrice"],
                                  "blockedFields": ["costPrice", "internalMargin"],
                                  "maxRecords": 1,
                                  "timeoutMs": 4000
                                }
                                """.formatted(hubCorePort)))
                .andExpect(status().isOk());

        // 1. Studio preview resolves HubCore policy + falls back to governed HubCore reply
        mockMvc.perform(post("/api/v1/studio/bots/{botId}/preview", botId)
                        .with(adminJwt(adminOwner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"Giá gói HC-JP-UNLIMITED trên HubCore là bao nhiêu?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fallback").value(false))
                .andExpect(jsonPath("$.trace.route").value("HUBCORE"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("299000")));

        assertThat(capturedLlmMessages.get().getFirst().content())
                .contains("HC-JP-UNLIMITED", "299000")
                .doesNotContain("costPrice", "95000", "internalMargin", "ORD-HIDDEN-999");

        // 2. Publish snapshots HubCoreReleasePolicy into BotRelease
        JsonNode publishJson = objectMapper.readTree(mockMvc.perform(
                        post("/api/v1/studio/bots/{botId}/publish", botId).with(adminJwt(adminOwner)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        String publicKey = publishJson.path("publicKey").asText();

        // 3. Widget session + message with sourceUrl & customerContext preserves Content-Language and injects HubCore
        JsonNode sessionRes = objectMapper.readTree(mockMvc.perform(
                        post("/api/v1/widget/{publicKey}/sessions", publicKey)
                                .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isCreated())
                .andExpect(header().string("Content-Language", "vi"))
                .andReturn().getResponse().getContentAsString());
        String sessionId = sessionRes.path("sessionId").asText();
        String accessToken = sessionRes.path("accessToken").asText();

        capturedLlmMessages.set(List.of());
        mockMvc.perform(post("/api/v1/runtime/sessions/{sessionId}/messages", sessionId)
                        .header("X-Widget-Token", accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "requestId": "hc-widget-1",
                                  "message": "Kiểm tra giúp tôi gói HC-JP-UNLIMITED",
                                  "sourceUrl": "https://partner-site.example/pricing",
                                  "customerContext": {"email": "hubcore-lead@partner.example", "plan": "vip"}
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Language", "vi"))
                .andExpect(jsonPath("$.result.fallback").value(false))
                .andExpect(jsonPath("$.result.message").value(org.hamcrest.Matchers.containsString("299000")));

        assertThat(capturedLlmMessages.get().getFirst().content())
                .contains("HC-JP-UNLIMITED", "299000")
                .doesNotContain("costPrice", "95000", "internalMargin", "ORD-HIDDEN-999");

        // 4. Published API (/api/v1/published/chat) also uses HubCoreReleasePolicy from release
        String apiKey = objectMapper.readTree(mockMvc.perform(
                        get("/api/v1/studio/bots/{botId}/api-key", botId).with(adminJwt(adminOwner)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("apiKey").asText();

        capturedLlmMessages.set(List.of());
        mockMvc.perform(post("/api/v1/published/chat")
                        .header("Authorization", "Bearer " + apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "userId": "pub-hc-user-1",
                                  "message": "Giá gói HC-JP-UNLIMITED bao nhiêu?",
                                  "messageId": "pub-hc-msg-1",
                                  "sourceUrl": "https://partner-site.example/chat",
                                  "customerContext": {"tier": "enterprise"}
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fallback").value(false))
                .andExpect(jsonPath("$.answer").value(org.hamcrest.Matchers.containsString("299000")));

        // 5. Graceful degradation when HubCore returns 503: widget chat still returns 200 without crashing
        upstreamStatus.set(503);
        mockMvc.perform(post("/api/v1/runtime/sessions/{sessionId}/messages", sessionId)
                        .header("X-Widget-Token", accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "requestId": "hc-widget-503",
                                  "message": "Câu hỏi khi HubCore bảo trì"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.message").isNotEmpty());
    }

    private String createBot(String name) throws Exception {
        JsonNode created = objectMapper.readTree(mockMvc.perform(post("/api/v1/studio/bots")
                        .with(adminJwt(adminOwner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s %s",
                                  "locale": "vi-VN",
                                  "timezone": "Asia/Ho_Chi_Minh",
                                  "includeStarterTemplate": true
                                }
                                """.formatted(name, UUID.randomUUID())))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        String botId = created.path("bot").path("id").asText();
        ObjectNode saveBody = objectMapper.createObjectNode()
                .put("expectedRevision", created.path("bot").path("draftRevision").asLong())
                .put("name", created.path("bot").path("name").asText())
                .put("locale", "vi-VN")
                .put("timezone", "Asia/Ho_Chi_Minh")
                .put("blueAiCoreEnabled", true)
                .put("dialogEnabled", false);
        saveBody.set("intents", created.path("intents"));
        saveBody.set("entities", created.path("entities"));
        saveBody.set("dialogNodes", created.path("dialogNodes"));

        mockMvc.perform(put("/api/v1/studio/bots/{botId}/configuration", botId)
                        .with(adminJwt(adminOwner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(saveBody)))
                .andExpect(status().isOk());
        return botId;
    }

    private static RequestPostProcessor adminJwt(User user) {
        return jwt().jwt(j -> j.subject(user.getId()))
                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }
}
