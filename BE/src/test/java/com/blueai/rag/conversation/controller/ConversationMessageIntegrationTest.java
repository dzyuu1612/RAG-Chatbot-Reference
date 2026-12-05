package com.blueai.rag.conversation.controller;

import com.blueai.BlueAiAuthApplication;
import com.blueai.auth.repository.RefreshTokenRepository;
import com.blueai.auth.repository.UserRepository;
import com.blueai.rag.conversation.model.AnswerOrigin;
import com.blueai.rag.conversation.model.Conversation;
import com.blueai.rag.conversation.model.ConversationMessage;
import com.blueai.rag.conversation.model.MessageEvidence;
import com.blueai.rag.conversation.model.MessageRole;
import com.blueai.rag.conversation.repository.ConversationMessageRepository;
import com.blueai.rag.conversation.repository.ConversationRepository;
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
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BlueAiAuthApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ConversationMessageIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ConversationMessageRepository messageRepository;

    @Autowired
    private ConversationRepository conversationRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private UserRepository userRepository;

    @BeforeEach
    @AfterEach
    void cleanDatabase() {
        messageRepository.deleteAll();
        conversationRepository.deleteAll();
        refreshTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void ownerCanStoreAndReadRecentMessagesInChronologicalOrder() throws Exception {
        String ownerToken = registerAndGetAccessToken("owner@example.com");
        String otherUserToken = registerAndGetAccessToken("other@example.com");
        String conversationId = createConversation(ownerToken);

        mockMvc.perform(post("/api/v1/conversations/{conversationId}/messages", conversationId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"First question\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("USER"));

        mockMvc.perform(post("/api/v1/conversations/{conversationId}/messages", conversationId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Second question\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/conversations/{conversationId}/messages", conversationId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].content").value("First question"))
                .andExpect(jsonPath("$[1].content").value("Second question"));

        mockMvc.perform(get("/api/v1/conversations/{conversationId}/messages", conversationId)
                        .header("Authorization", "Bearer " + otherUserToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CONVERSATION_NOT_FOUND"));
    }

    @Test
    void ownerCanPersistAndClearFeedbackOnAssistantMessagesViaJpql() throws Exception {
        String ownerToken = registerAndGetAccessToken("csat.owner@example.com");
        String otherUserToken = registerAndGetAccessToken("csat.other@example.com");
        String conversationId = createConversation(ownerToken);

        Conversation conversation = conversationRepository.findById(conversationId).orElseThrow();
        ConversationMessage userMsg = messageRepository.saveAndFlush(
                new ConversationMessage(conversation, MessageRole.USER, "eSIM Nhật có hotspot không?"));
        ConversationMessage assistantMsg = messageRepository.saveAndFlush(new ConversationMessage(
                conversation,
                MessageRole.ASSISTANT,
                "Có hỗ trợ phát hotspot trên thiết bị mở khóa.",
                new MessageEvidence(java.util.List.of(), java.util.List.of(), AnswerOrigin.CORE)));

        mockMvc.perform(post("/api/v1/conversations/{conversationId}/messages/{messageId}/feedback",
                        conversationId, assistantMsg.getId())
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":\"up\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feedback").value("up"))
                .andExpect(jsonPath("$.evidence.feedback").value("up"))
                .andExpect(jsonPath("$.evidence.origin").value("CORE"));

        mockMvc.perform(get("/api/v1/conversations/{conversationId}/messages", conversationId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[1].feedback").value("up"))
                .andExpect(jsonPath("$[1].evidence.feedback").value("up"));

        mockMvc.perform(post("/api/v1/conversations/{conversationId}/messages/{messageId}/feedback",
                        conversationId, assistantMsg.getId())
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feedback").doesNotExist())
                .andExpect(jsonPath("$.evidence.feedback").doesNotExist());

        mockMvc.perform(post("/api/v1/conversations/{conversationId}/messages/{messageId}/feedback",
                        conversationId, userMsg.getId())
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":\"down\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FEEDBACK_NOT_SUPPORTED"));

        mockMvc.perform(post("/api/v1/conversations/{conversationId}/messages/{messageId}/feedback",
                        conversationId, assistantMsg.getId())
                        .header("Authorization", "Bearer " + otherUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":\"down\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CONVERSATION_NOT_FOUND"));
    }

    private String createConversation(String accessToken) throws Exception {
        String response = mockMvc.perform(post("/api/v1/conversations")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Context test\"}"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(response).get("id").asText();
    }

    private String registerAndGetAccessToken(String email) throws Exception {
        String response = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "password": "StrongPassword123!",
                                  "fullName": "Context User"
                                }
                                """.formatted(email)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode body = objectMapper.readTree(response);
        return body.get("accessToken").asText();
    }
}
