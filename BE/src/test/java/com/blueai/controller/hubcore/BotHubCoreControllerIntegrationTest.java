package com.blueai.controller.hubcore;

import com.blueai.BlueAiAuthApplication;
import com.blueai.model.auth.User;
import com.blueai.model.auth.UserRole;
import com.blueai.model.rag.chat.LlmChatMessage;
import com.blueai.repository.auth.UserRepository;
import com.blueai.repository.hubcore.BotHubCoreConfigRepository;
import com.blueai.service.hubcore.HubCoreRuntimeContextService;
import com.blueai.service.rag.chat.RagCompletionClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BlueAiAuthApplication.class, properties = {
        "app.hubcore.allow-loopback-in-dev=true"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BotHubCoreControllerIntegrationTest {

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:hubcore-integration-test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private BotHubCoreConfigRepository hubCoreConfigRepository;
    @Autowired private HubCoreRuntimeContextService hubCoreRuntimeContextService;
    @Autowired private JdbcTemplate jdbcTemplate;
    @MockitoBean private RagCompletionClient completionClient;

    private HttpServer mockHubCoreServer;
    private int hubCorePort;
    private final AtomicReference<String> receivedApiKeyHeader = new AtomicReference<>();
    private final AtomicReference<String> receivedQueryString = new AtomicReference<>();
    private final AtomicInteger upstreamStatus = new AtomicInteger(200);
    private final AtomicReference<List<LlmChatMessage>> capturedLlmMessages = new AtomicReference<>();

    private User adminOwner;
    private User regularUser;

    @BeforeEach
    void setUp() throws Exception {
        adminOwner = userRepository.saveAndFlush(new User(
                UUID.randomUUID() + "@hubcore-admin.test", "unused", "HubCore Admin", UserRole.ADMIN));
        regularUser = userRepository.saveAndFlush(new User(
                UUID.randomUUID() + "@hubcore-user.test", "unused", "Regular User", UserRole.USER));

        upstreamStatus.set(200);
        receivedApiKeyHeader.set(null);
        receivedQueryString.set(null);
        capturedLlmMessages.set(List.of());

        mockHubCoreServer = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        hubCorePort = mockHubCoreServer.getAddress().getPort();
        mockHubCoreServer.createContext("/api/v1/context", exchange -> {
            receivedApiKeyHeader.set(exchange.getRequestHeaders().getFirst("X-Api-Key"));
            receivedQueryString.set(exchange.getRequestURI().getRawQuery());
            int statusToReturn = upstreamStatus.get();
            if (statusToReturn != 200) {
                byte[] err = "{\"error\":\"upstream unavailable\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(statusToReturn, err.length);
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
                          "internalMargin": 0.68,
                          "apiKey": "hc_internal_secret_do_not_leak"
                        },
                        {
                          "scope": "products",
                          "sku": "HC-KR-7D",
                          "planName": "Gói eSIM Hàn Quốc 7 Ngày",
                          "sellingPrice": 199000,
                          "costPrice": 70000,
                          "internalMargin": 0.65
                        },
                        {
                          "scope": "orders",
                          "sku": "ORD-HIDDEN-999",
                          "planName": "Hidden Order Scope",
                          "sellingPrice": 500000,
                          "costPrice": 200000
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
            return "Theo dữ liệu HubCore hiện tại, gói HC-JP-UNLIMITED (Gói eSIM Nhật Bản Cao Cấp) có giá 299000 VND.";
        });
    }

    @AfterEach
    void tearDown() {
        if (mockHubCoreServer != null) {
            mockHubCoreServer.stop(0);
        }
        for (String table : List.of(
                "studio_bot_api_sessions",
                "studio_bot_api_keys",
                "studio_bot_api_settings",
                "bot_hubcore_configs",
                "ai_integration_bot_sessions",
                "ai_integration_bot_grants",
                "studio_bot_turns",
                "studio_bot_sessions",
                "studio_bot_releases",
                "studio_bot_dialog_nodes",
                "studio_bot_entity_synonyms",
                "studio_bot_entity_values",
                "studio_bot_entities",
                "studio_bot_intent_examples",
                "studio_bot_intents",
                "studio_bots",
                "customer_pii_audit_logs",
                "customer_interactions",
                "customers",
                "customer_ingestion_keys",
                "password_reset_tokens",
                "refresh_tokens",
                "app_users"
        )) {
            jdbcTemplate.update("DELETE FROM " + table);
        }
    }

    @Test
    void enforcesAuthenticationAdminRoleEncryptedKeyMaskingKeyPreservationAndClear() throws Exception {
        String botId = createBot("HubCore Security Bot", false);

        mockMvc.perform(get("/api/v1/studio/bots/{botId}/hubcore", botId))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/studio/bots/{botId}/hubcore", botId)
                        .with(userJwt(regularUser)))
                .andExpect(status().isForbidden());

        // Initial default state
        mockMvc.perform(get("/api/v1/studio/bots/{botId}/hubcore", botId)
                        .with(adminJwt(adminOwner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.botId").value(botId))
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.hubCoreUrl").value(""))
                .andExpect(jsonPath("$.apiKeyConfigured").value(false))
                .andExpect(jsonPath("$.apiKeyHint").isEmpty())
                .andExpect(jsonPath("$.authHeaderName").value("X-Api-Key"))
                .andExpect(jsonPath("$.endpointPath").value("/api/v1/context"))
                .andExpect(jsonPath("$.maxRecords").value(20))
                .andExpect(jsonPath("$.timeoutMs").value(5000));

        // Save HubCore config with secret API key
        String rawSecret = "hc_live_secret_token_7f9a";
        String saveBody = """
                {
                  "enabled": true,
                  "hubCoreUrl": "http://127.0.0.1:%d",
                  "apiKey": "%s",
                  "authHeaderName": "X-Api-Key",
                  "endpointPath": "/api/v1/context",
                  "allowedScopes": ["products", "pricing"],
                  "allowedFields": ["sku", "planName", "sellingPrice"],
                  "blockedFields": ["costPrice", "internalMargin"],
                  "maxRecords": 5,
                  "timeoutMs": 4000
                }
                """.formatted(hubCorePort, rawSecret);

        String putResponse = mockMvc.perform(put("/api/v1/studio/bots/{botId}/hubcore", botId)
                        .with(adminJwt(adminOwner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(saveBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.apiKeyConfigured").value(true))
                .andExpect(jsonPath("$.apiKeyHint").value("••••7f9a"))
                .andExpect(jsonPath("$.maxRecords").value(5))
                .andReturn().getResponse().getContentAsString();

        assertThat(putResponse).doesNotContain(rawSecret);

        String storedCipher = jdbcTemplate.queryForObject(
                "SELECT encrypted_api_key FROM bot_hubcore_configs WHERE bot_id = ?", String.class, botId);
        assertThat(storedCipher).startsWith("enc:v1:").doesNotContain(rawSecret);

        // Update without apiKey and clearApiKey=false -> preserves encrypted key
        String updateWithoutKey = """
                {
                  "enabled": true,
                  "hubCoreUrl": "http://127.0.0.1:%d",
                  "apiKey": "",
                  "clearApiKey": false,
                  "authHeaderName": "X-Api-Key",
                  "endpointPath": "/api/v1/context",
                  "allowedScopes": ["products"],
                  "allowedFields": ["sku", "planName", "sellingPrice"],
                  "blockedFields": ["costPrice", "internalMargin"],
                  "maxRecords": 1,
                  "timeoutMs": 3500
                }
                """.formatted(hubCorePort);

        mockMvc.perform(put("/api/v1/studio/bots/{botId}/hubcore", botId)
                        .with(adminJwt(adminOwner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateWithoutKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiKeyConfigured").value(true))
                .andExpect(jsonPath("$.apiKeyHint").value("••••7f9a"))
                .andExpect(jsonPath("$.maxRecords").value(1));

        // Clear API key explicitly
        String clearKeyBody = """
                {
                  "enabled": false,
                  "hubCoreUrl": "http://127.0.0.1:%d",
                  "clearApiKey": true,
                  "authHeaderName": "X-Api-Key",
                  "endpointPath": "/api/v1/context",
                  "allowedScopes": ["products"],
                  "allowedFields": [],
                  "blockedFields": ["costPrice"],
                  "maxRecords": 10,
                  "timeoutMs": 3500
                }
                """.formatted(hubCorePort);

        mockMvc.perform(put("/api/v1/studio/bots/{botId}/hubcore", botId)
                        .with(adminJwt(adminOwner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(clearKeyBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiKeyConfigured").value(false))
                .andExpect(jsonPath("$.apiKeyHint").isEmpty());
    }

    @Test
    void rejectsSsrfUrlsOnUpdateAndTestPreview() throws Exception {
        String botId = createBot("SSRF Guard Bot", false);

        mockMvc.perform(put("/api/v1/studio/bots/{botId}/hubcore", botId)
                        .with(adminJwt(adminOwner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "enabled": true,
                                  "hubCoreUrl": "http://169.254.169.254",
                                  "authHeaderName": "X-Api-Key",
                                  "endpointPath": "/latest/meta-data",
                                  "maxRecords": 10,
                                  "timeoutMs": 2000
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("HUBCORE_SSRF_BLOCKED"));

        mockMvc.perform(post("/api/v1/studio/bots/{botId}/hubcore/test-preview", botId)
                        .with(adminJwt(adminOwner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "hubCoreUrl": "https://10.0.0.25",
                                  "endpointPath": "/api/v1/context"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("HUBCORE_SSRF_BLOCKED"));
    }

    @Test
    void testPreviewNeverSendsStoredSecretToDifferentOriginUnlessNewApiKeyOrClearApiKeyProvided() throws Exception {
        String botId = createBot("HubCore Origin Secret Guard Bot", false);
        String savedSecret = "hc_saved_secret_never_exfiltrate_8877";

        mockMvc.perform(put("/api/v1/studio/bots/{botId}/hubcore", botId)
                        .with(adminJwt(adminOwner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "enabled": true,
                                  "hubCoreUrl": "http://127.0.0.1:%d",
                                  "apiKey": "%s",
                                  "authHeaderName": "X-Api-Key",
                                  "endpointPath": "/api/v1/context",
                                  "maxRecords": 5,
                                  "timeoutMs": 3000
                                }
                                """.formatted(hubCorePort, savedSecret)))
                .andExpect(status().isOk());

        AtomicReference<String>rogueReceivedHeader = new AtomicReference<>("NOT_CALLED");
        HttpServer secondServer = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        int secondPort = secondServer.getAddress().getPort();
        secondServer.createContext("/api/v1/context", exchange -> {
            rogueReceivedHeader.set(String.valueOf(exchange.getRequestHeaders().getFirst("X-Api-Key")));
            byte[] ok = "{\"items\":[{\"sku\":\"OTHER-1\"}]}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, ok.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(ok);
            }
        });
        secondServer.start();
        try {
            // Overriding hubCoreUrl to a different port/origin without a new apiKey is rejected with 400
            mockMvc.perform(post("/api/v1/studio/bots/{botId}/hubcore/test-preview", botId)
                            .with(adminJwt(adminOwner))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "hubCoreUrl": "http://127.0.0.1:%d"
                                    }
                                    """.formatted(secondPort)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("HUBCORE_API_KEY_ORIGIN_MISMATCH"));
            assertThat(rogueReceivedHeader.get()).isEqualTo("NOT_CALLED");

            // Providing an explicit new apiKey allows testing the new origin without decrypting saved secret
            mockMvc.perform(post("/api/v1/studio/bots/{botId}/hubcore/test-preview", botId)
                            .with(adminJwt(adminOwner))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "hubCoreUrl": "http://127.0.0.1:%d",
                                      "apiKey": "hc_temp_override_key"
                                    }
                                    """.formatted(secondPort)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.reachable").value(true));
            assertThat(rogueReceivedHeader.get()).isEqualTo("hc_temp_override_key");
        } finally {
            secondServer.stop(0);
        }
    }

    @Test
    void testPreviewAndPublishedWidgetAndPublishedApiInjectOnlyGovernedHubCoreRecordsAndDegradeGracefully() throws Exception {
        String botId = createBot("Embedded HubCore Agent", false);
        String rawApiKey = "hc_live_governance_key_99ab";

        mockMvc.perform(put("/api/v1/studio/bots/{botId}/hubcore", botId)
                        .with(adminJwt(adminOwner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "enabled": true,
                                  "hubCoreUrl": "http://127.0.0.1:%d",
                                  "apiKey": "%s",
                                  "authHeaderName": "X-Api-Key",
                                  "endpointPath": "/api/v1/context",
                                  "allowedScopes": ["products"],
                                  "allowedFields": ["sku", "planName", "sellingPrice"],
                                  "blockedFields": ["costPrice", "internalMargin"],
                                  "maxRecords": 1,
                                  "timeoutMs": 4000
                                }
                                """.formatted(hubCorePort, rawApiKey)))
                .andExpect(status().isOk());

        // 1. Test-preview verifies stored encrypted key decryption, scope filter, allow/block filter, maxRecords=1
        String previewJson = mockMvc.perform(post("/api/v1/studio/bots/{botId}/hubcore/test-preview", botId)
                        .with(adminJwt(adminOwner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sampleQuery": "nhật bản"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reachable").value(true))
                .andExpect(jsonPath("$.statusCode").value(200))
                .andExpect(jsonPath("$.totalRawRecords").value(2))
                .andExpect(jsonPath("$.returnedRecords").value(1))
                .andExpect(jsonPath("$.filteredDataPreview.length()").value(1))
                .andExpect(jsonPath("$.filteredDataPreview[0].sku").value("HC-JP-UNLIMITED"))
                .andExpect(jsonPath("$.filteredDataPreview[0].sellingPrice").value(299000))
                .andExpect(jsonPath("$.filteredDataPreview[0].costPrice").doesNotExist())
                .andExpect(jsonPath("$.filteredDataPreview[0].apiKey").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        assertThat(receivedApiKeyHeader.get()).isEqualTo(rawApiKey);
        assertThat(receivedQueryString.get()).contains("scopes=products");
        assertThat(previewJson).contains("costPrice", "internalMargin", "apiKey") // inside strippedFields
                .doesNotContain("95000")
                .doesNotContain("hc_internal_secret_do_not_leak")
                .doesNotContain(rawApiKey);

        // 2. Studio preview uses governed HubCore data
        mockMvc.perform(post("/api/v1/studio/bots/{botId}/preview", botId)
                        .with(adminJwt(adminOwner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"message": "Giá gói eSIM Nhật Bản trên HubCore là bao nhiêu?"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fallback").value(false))
                .andExpect(jsonPath("$.message").value(
                        "Theo dữ liệu HubCore hiện tại, gói HC-JP-UNLIMITED (Gói eSIM Nhật Bản Cao Cấp) có giá 299000 VND."));

        assertThat(capturedLlmMessages.get().getFirst().content())
                .contains("HC-JP-UNLIMITED", "299000")
                .doesNotContain("costPrice", "95000", "hc_internal_secret_do_not_leak", "ORD-HIDDEN-999", "HC-KR-7D");

        // 3. Publish bot -> pins HubCoreReleasePolicy into BotSnapshot
        JsonNode publishRes = objectMapper.readTree(mockMvc.perform(post("/api/v1/studio/bots/{botId}/publish", botId)
                        .with(adminJwt(adminOwner)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        String publicKey = publishRes.path("publicKey").asText();

        // 4. Create embedded widget session & send message with widget.js sourceUrl + customerContext
        JsonNode sessionRes = objectMapper.readTree(mockMvc.perform(post("/api/v1/widget/{publicKey}/sessions", publicKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        String sessionId = sessionRes.path("sessionId").asText();
        String accessToken = sessionRes.path("accessToken").asText();

        capturedLlmMessages.set(List.of());
        mockMvc.perform(post("/api/v1/runtime/sessions/{sessionId}/messages", sessionId)
                        .header("X-Widget-Token", accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "requestId": "widget-req-1",
                                  "message": "Tư vấn gói eSIM Nhật Bản giúp mình",
                                  "sourceUrl": "https://partner-site.example/pricing",
                                  "customerContext": {
                                    "externalId": "cust-42",
                                    "name": "Nguyễn Minh",
                                    "email": "minh@partner-site.example"
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.fallback").value(false))
                .andExpect(jsonPath("$.result.message").value(
                        "Theo dữ liệu HubCore hiện tại, gói HC-JP-UNLIMITED (Gói eSIM Nhật Bản Cao Cấp) có giá 299000 VND."));

        String systemPrompt = capturedLlmMessages.get().getFirst().content();
        assertThat(systemPrompt)
                .contains("HC-JP-UNLIMITED", "299000", "<hubcore_reference_data>", "</hubcore_reference_data>")
                .doesNotContain("costPrice", "95000", "internalMargin", "hc_internal_secret_do_not_leak", "ORD-HIDDEN-999");

        // 5. Published Bot API (/api/v1/published/chat) also injects governed HubCore context
        String publishedApiKey = objectMapper.readTree(mockMvc.perform(get("/api/v1/studio/bots/{botId}/api-key", botId)
                        .param("masked", "false")
                        .with(adminJwt(adminOwner)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("apiKey").asText();

        capturedLlmMessages.set(List.of());
        mockMvc.perform(post("/api/v1/published/chat")
                        .header("Authorization", "Bearer " + publishedApiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "userId": "ext-user-1",
                                  "message": "Cho hỏi giá gói Nhật Bản",
                                  "messageId": "pub-msg-1",
                                  "sourceUrl": "https://partner-site.example/chat"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fallback").value(false))
                .andExpect(jsonPath("$.answer").value(
                        "Theo dữ liệu HubCore hiện tại, gói HC-JP-UNLIMITED (Gói eSIM Nhật Bản Cao Cấp) có giá 299000 VND."));
        assertThat(capturedLlmMessages.get().getFirst().content()).contains("HC-JP-UNLIMITED");

        // 6. Graceful degradation when HubCore returns 503: widget chat does NOT crash
        upstreamStatus.set(503);
        mockMvc.perform(post("/api/v1/runtime/sessions/{sessionId}/messages", sessionId)
                        .header("X-Widget-Token", accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "requestId": "widget-req-degraded-2",
                                  "message": "Câu hỏi khác khi HubCore đang bảo trì"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.fallback").value(true));
        assertThat(hubCoreConfigRepository.findByBotId(botId)).isPresent();
    }

    @Test
    void supportsFullBlueSimUrlAutoSplitPaginationHeaderApiKeyAndDestinationRankingEndToEnd() throws Exception {
        AtomicReference<String> blueSimHeader = new AtomicReference<>();
        AtomicReference<String> blueSimQuery = new AtomicReference<>();
        mockHubCoreServer.createContext("/api/open/v1/esim/packages", exchange -> {
            blueSimHeader.set(exchange.getRequestHeaders().getFirst("apiKey"));
            blueSimQuery.set(exchange.getRequestURI().getRawQuery());
            StringBuilder pkgJson = new StringBuilder("{\"code\":200,\"data\":{\"packageList\":[");
            for (int i = 1; i <= 30; i++) {
                if (i > 1) pkgJson.append(',');
                pkgJson.append("""
                        {"sku":"BS-AF-%d","name":"Afghanistan %dGB","locationCodes":["AF"],"sellingPrice":150000,"costPrice":70000}
                        """.formatted(i, i));
            }
            pkgJson.append("""
                    ,{"sku":"BS-JP-7D","name":"Japan 10GB 7 Days","locationCodes":["JP"],"sellingPrice":235000,"costPrice":95000}
                    ,{"sku":"BS-KR-7D","name":"Korea 10GB 7 Days","locationCodes":["KR"],"sellingPrice":210000,"costPrice":85000}
                    ]}}
                    """);
            byte[] bytes = pkgJson.toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        String botId = createBot("BlueSim OpenAPI Bot", false);
        String fullPastedUrl = "http://127.0.0.1:" + hubCorePort + "/api/open/v1/esim/packages";

        // 1. Saving full URL with default endpointPath ("/api/v1/context") auto-splits into origin + /api/open/v1/esim/packages
        mockMvc.perform(put("/api/v1/studio/bots/{botId}/hubcore", botId)
                        .with(adminJwt(adminOwner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "enabled": true,
                                  "hubCoreUrl": "%s",
                                  "apiKey": "sk_sandbox_bluesim_key_9988",
                                  "authHeaderName": "apiKey",
                                  "endpointPath": "/api/v1/context",
                                  "allowedFields": ["sku", "name", "locationCodes", "sellingPrice"],
                                  "blockedFields": ["costPrice"],
                                  "maxRecords": 2,
                                  "timeoutMs": 5000
                                }
                                """.formatted(fullPastedUrl)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hubCoreUrl").value("http://127.0.0.1:" + hubCorePort))
                .andExpect(jsonPath("$.endpointPath").value("/api/open/v1/esim/packages"))
                .andExpect(jsonPath("$.authHeaderName").value("apiKey"))
                .andExpect(jsonPath("$.apiKeyConfigured").value(true));

        // 2. Test preview with Vietnamese Japan query auto-sends page=1&size=200 + apiKey header and ranks BS-JP-7D #1!
        mockMvc.perform(post("/api/v1/studio/bots/{botId}/hubcore/test-preview", botId)
                        .with(adminJwt(adminOwner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sampleQuery": "Gói eSIM đi Nhật Bản 7 ngày"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reachable").value(true))
                .andExpect(jsonPath("$.totalRawRecords").value(32))
                .andExpect(jsonPath("$.returnedRecords").value(2))
                .andExpect(jsonPath("$.filteredDataPreview[0].sku").value("BS-JP-7D"));

        assertThat(blueSimHeader.get()).isEqualTo("sk_sandbox_bluesim_key_9988");
        assertThat(blueSimQuery.get()).contains("page=1").contains("size=200");

        // 3. Publish & verify widget runtime chat injects ranked BS-JP-7D record into LLM prompt
        JsonNode publishRes = objectMapper.readTree(mockMvc.perform(post("/api/v1/studio/bots/{botId}/publish", botId)
                        .with(adminJwt(adminOwner)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        JsonNode sessionRes = objectMapper.readTree(mockMvc.perform(post("/api/v1/widget/{publicKey}/sessions",
                        publishRes.path("publicKey").asText())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());

        capturedLlmMessages.set(List.of());
        mockMvc.perform(post("/api/v1/runtime/sessions/{sessionId}/messages", sessionRes.path("sessionId").asText())
                        .header("X-Widget-Token", sessionRes.path("accessToken").asText())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "requestId": "bluesim-widget-1",
                                  "message": "Cho mình hỏi gói eSIM đi Nhật 7 ngày giá bao nhiêu?"
                                }
                                """))
                .andExpect(status().isOk());

        assertThat(capturedLlmMessages.get().getFirst().content())
                .contains("BS-JP-7D", "235000")
                .doesNotContain("costPrice", "95000");
    }

    private String createBot(String name, boolean dialogEnabled) throws Exception {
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
        com.fasterxml.jackson.databind.node.ObjectNode saveBody = objectMapper.createObjectNode()
                .put("expectedRevision", created.path("bot").path("draftRevision").asLong())
                .put("name", created.path("bot").path("name").asText())
                .put("locale", "vi-VN")
                .put("timezone", "Asia/Ho_Chi_Minh")
                .put("blueAiCoreEnabled", true)
                .put("dialogEnabled", dialogEnabled);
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

    private static RequestPostProcessor userJwt(User user) {
        return jwt().jwt(j -> j.subject(user.getId()))
                .authorities(new SimpleGrantedAuthority("ROLE_USER"));
    }
}
