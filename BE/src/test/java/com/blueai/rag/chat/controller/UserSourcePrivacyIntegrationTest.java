package com.blueai.rag.chat.controller;

import com.blueai.BlueAiAuthApplication;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.auth.repository.RefreshTokenRepository;
import com.blueai.auth.repository.UserRepository;
import com.blueai.rag.chat.service.RagRestClientFactory;
import com.blueai.rag.conversation.repository.ConversationMessageRepository;
import com.blueai.rag.conversation.repository.ConversationRepository;
import com.blueai.rag.document.model.RagDocument;
import com.blueai.rag.document.repository.RagDocumentRepository;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BlueAiAuthApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UserSourcePrivacyIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ConversationMessageRepository messageRepository;

    @Autowired
    private ConversationRepository conversationRepository;

    @Autowired
    private RagDocumentRepository documentRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private BotTurnRepository botTurnRepository;

    @Autowired
    private BotSessionRepository botSessionRepository;

    @Autowired
    private BotReleaseRepository botReleaseRepository;

    @Autowired
    private BotDialogNodeRepository botDialogNodeRepository;

    @Autowired
    private BotEntityValueRepository botEntityValueRepository;

    @Autowired
    private BotEntityDefinitionRepository botEntityDefinitionRepository;

    @Autowired
    private BotIntentRepository botIntentRepository;

    @Autowired
    private BotRepository botRepository;

    @MockitoBean
    private RagRestClientFactory restClientFactory;

    private MockRestServiceServer ragStub;

    @DynamicPropertySource
    static void ragProperties(DynamicPropertyRegistry registry) {
        registry.add("app.rag.retrieval-base-url", () -> "http://privacy-stub.test");
        registry.add("app.rag.llm-base-url", () -> "http://privacy-stub.test");
        registry.add("app.rag.llm-api-key", () -> "privacy-test-key");
        registry.add("app.rag.llm-model", () -> "privacy-test-model");
        registry.add("app.rag.llm-max-attempts", () -> "1");
    }

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        ragStub = MockRestServiceServer.bindTo(builder).ignoreExpectOrder(true).build();
        when(restClientFactory.create()).thenAnswer(invocation -> builder.clone());
        cleanDatabase();
    }

    @AfterEach
    void tearDown() {
        cleanDatabase();
    }

    private void cleanDatabase() {
        messageRepository.deleteAll();
        conversationRepository.deleteAll();
        documentRepository.deleteAll();
        botTurnRepository.deleteAll();
        botSessionRepository.deleteAll();
        botReleaseRepository.deleteAll();
        botDialogNodeRepository.deleteAll();
        botEntityValueRepository.deleteAll();
        botEntityDefinitionRepository.deleteAll();
        botIntentRepository.deleteAll();
        botRepository.deleteAll();
        refreshTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void userRoleReceivesEmptySourcesArrayOnAskAndMessagesReloadWhileKeepingContextSourcesAndOrigin() throws Exception {
        String adminToken = registerToken("privacy-admin@example.com", UserRole.ADMIN);
        User admin = userRepository.findByEmail("privacy-admin@example.com").orElseThrow();
        String documentId = createReadyDocument(admin, "internal-esim-guide.pdf");

        String userToken = registerToken("privacy-user@example.com", UserRole.USER);
        String conversationId = createConversation(userToken, "User privacy chat");
        addUserMessage(userToken, conversationId, "Khách tên Minh cần tư vấn eSIM.");

        expectRagTurn(documentId, "eSIM Nhật Bản hỗ trợ 5G và phát Wi-Fi.");

        String askJson = mockMvc.perform(post("/api/v1/conversations/{conversationId}/ask", conversationId)
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Theo Knowledge Base, gói eSIM Nhật Bản có hỗ trợ phát Wi-Fi không?\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode askBody = objectMapper.readTree(askJson);
        assertThat(askBody.has("sources")).isTrue();
        assertThat(askBody.path("sources").isArray()).isTrue();
        assertThat(askBody.path("sources")).isEmpty();
        assertThat(askBody.path("contextSources")).isNotEmpty();
        assertThat(askBody.path("contextSources").get(0).path("type").asText()).isEqualTo("CURRENT_CONVERSATION");

        JsonNode askEvidence = askBody.path("assistantMessage").path("evidence");
        assertThat(askEvidence.has("sources")).isTrue();
        assertThat(askEvidence.path("sources").isArray()).isTrue();
        assertThat(askEvidence.path("sources")).isEmpty();
        assertThat(askEvidence.path("contextSources")).isNotEmpty();
        assertThat(askEvidence.path("origin").asText()).isEqualTo("CORE");
        assertThat(askBody.path("assistantMessage").path("content").asText())
                .isEqualTo("eSIM Nhật Bản hỗ trợ 5G và phát Wi-Fi.");

        String reloadJson = mockMvc.perform(get("/api/v1/conversations/{conversationId}/messages", conversationId)
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode messages = objectMapper.readTree(reloadJson);
        assertThat(messages.size()).isEqualTo(3);
        JsonNode reloadedEvidence = messages.get(2).path("evidence");
        assertThat(reloadedEvidence.has("sources")).isTrue();
        assertThat(reloadedEvidence.path("sources").isArray()).isTrue();
        assertThat(reloadedEvidence.path("sources")).isEmpty();
        assertThat(reloadedEvidence.path("contextSources")).isNotEmpty();
        assertThat(reloadedEvidence.path("origin").asText()).isEqualTo("CORE");

        ragStub.verify();
    }

    @Test
    void adminRoleRetainsFullSourcesOnAskMessagesReloadAndStudioPreview() throws Exception {
        String adminToken = registerToken("privacy-admin-full@example.com", UserRole.ADMIN);
        User admin = userRepository.findByEmail("privacy-admin-full@example.com").orElseThrow();
        String documentId = createReadyDocument(admin, "admin-playbook.pdf");

        String conversationId = createConversation(adminToken, "Admin chat");
        ragStub.verify();
        ragStub.reset();

        expectRagTurn(documentId, "Hoàn tiền áp dụng nếu QR chưa quét.");

        String askJson = mockMvc.perform(post("/api/v1/conversations/{conversationId}/ask", conversationId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Chính sách hoàn tiền thế nào?\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode askBody = objectMapper.readTree(askJson);
        assertThat(askBody.path("sources").size()).isEqualTo(1);
        assertThat(askBody.path("sources").get(0).path("documentId").asText()).isEqualTo(documentId);
        assertThat(askBody.path("sources").get(0).path("filename").asText()).isEqualTo("admin-playbook.pdf");
        assertThat(askBody.path("assistantMessage").path("evidence").path("sources").size()).isEqualTo(1);

        String reloadJson = mockMvc.perform(get("/api/v1/conversations/{conversationId}/messages", conversationId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode messages = objectMapper.readTree(reloadJson);
        assertThat(messages.get(1).path("evidence").path("sources").size()).isEqualTo(1);
        assertThat(messages.get(1).path("evidence").path("sources").get(0).path("documentId").asText())
                .isEqualTo(documentId);

        String botResponse = mockMvc.perform(post("/api/v1/studio/bots")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Admin Preview Bot\",\"includeStarterTemplate\":false}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String botId = objectMapper.readTree(botResponse).path("bot").path("id").asText();

        ragStub.verify();
        ragStub.reset();

        expectRagTurn(documentId, "Hoàn tiền áp dụng nếu QR chưa quét.");
        String previewJson = mockMvc.perform(post("/api/v1/studio/bots/{botId}/preview", botId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"Chính sách hoàn tiền thế nào?\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode previewBody = objectMapper.readTree(previewJson);
        assertThat(previewBody.path("sources").size()).isEqualTo(1);
        assertThat(previewBody.path("sources").get(0).path("documentId").asText()).isEqualTo(documentId);

        ragStub.verify();
    }

    private void expectRagTurn(String documentId, String answer) throws Exception {
        String retrievalPayload = objectMapper.writeValueAsString(java.util.Map.of(
                "matches", java.util.List.of(java.util.Map.of(
                        "documentId", documentId,
                        "chunkId", "chunk-1",
                        "content", "Verified internal policy excerpt.",
                        "score", 0.95
                ))
        ));
        String completionPayload = objectMapper.writeValueAsString(java.util.Map.of(
                "choices", java.util.List.of(java.util.Map.of(
                        "message", java.util.Map.of("role", "assistant", "content", answer)
                ))
        ));
        ragStub.expect(once(), requestTo("http://privacy-stub.test/v1/retrieval/search"))
                .andExpect(method(POST))
                .andRespond(withSuccess(retrievalPayload, MediaType.APPLICATION_JSON));
        ragStub.expect(once(), requestTo("http://privacy-stub.test/v1/chat/completions"))
                .andExpect(method(POST))
                .andRespond(withSuccess(completionPayload, MediaType.APPLICATION_JSON));
    }

    private String createReadyDocument(User owner, String filename) {
        RagDocument document = new RagDocument(
                owner,
                filename,
                "test/" + filename,
                "application/pdf",
                256,
                1000,
                150
        );
        document.markReady(1);
        return documentRepository.saveAndFlush(document).getId();
    }

    private String createConversation(String token, String title) throws Exception {
        String response = mockMvc.perform(post("/api/v1/conversations")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of("title", title))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).path("id").asText();
    }

    private void addUserMessage(String token, String conversationId, String content) throws Exception {
        mockMvc.perform(post("/api/v1/conversations/{conversationId}/messages", conversationId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of("content", content))))
                .andExpect(status().isCreated());
    }

    private String registerToken(String email, UserRole role) throws Exception {
        String registered = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of(
                                "email", email,
                                "password", "StrongPassword123!",
                                "fullName", "Privacy Test User"
                        ))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        if (role != UserRole.ADMIN) {
            return objectMapper.readTree(registered).path("accessToken").asText();
        }
        User user = userRepository.findByEmail(email).orElseThrow();
        user.changeRole(UserRole.ADMIN);
        userRepository.saveAndFlush(user);
        String loggedIn = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of(
                                "email", email,
                                "password", "StrongPassword123!"
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(loggedIn).path("accessToken").asText();
    }
}
