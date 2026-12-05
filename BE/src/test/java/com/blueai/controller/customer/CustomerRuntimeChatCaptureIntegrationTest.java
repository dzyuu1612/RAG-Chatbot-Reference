package com.blueai.controller.customer;

import com.blueai.model.auth.User;
import com.blueai.model.auth.UserRole;
import com.blueai.model.rag.conversation.Conversation;
import com.blueai.model.rag.conversation.ConversationMessage;
import com.blueai.model.rag.conversation.MessageRole;
import com.blueai.model.studio.BotCreationTemplate;
import com.blueai.repository.auth.UserRepository;
import com.blueai.repository.customer.CustomerInteractionRepository;
import com.blueai.repository.rag.conversation.ConversationMessageRepository;
import com.blueai.repository.rag.conversation.ConversationRepository;
import com.blueai.service.rag.chat.RagCompletionClient;
import com.blueai.service.rag.chat.RagRestClientFactory;
import com.blueai.service.rag.conversation.ConversationTurnCompletedEvent;
import com.blueai.service.studio.BotStudioService;
import com.blueai.view.studio.BotStudioDtos.BotConfigurationResponse;
import com.blueai.view.studio.BotStudioDtos.CreateBotRequest;
import com.blueai.view.studio.BotStudioDtos.PublishResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.transaction.AfterTransaction;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.rag.retrieval-base-url=http://customer-widget-rag.test"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class CustomerRuntimeChatCaptureIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private BotStudioService studioService;

    @Autowired
    private ConversationRepository conversationRepository;

    @Autowired
    private ConversationMessageRepository conversationMessageRepository;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private CustomerInteractionRepository customerInteractionRepository;

    @AfterEach
    void cleanCustomerAndAuthChildTables() {
        jdbcTemplate.update("DELETE FROM customer_pii_audit_logs");
        jdbcTemplate.update("DELETE FROM customer_interactions");
        jdbcTemplate.update("DELETE FROM customers");
        jdbcTemplate.update("DELETE FROM customer_ingestion_keys");
        jdbcTemplate.update("DELETE FROM refresh_tokens");
    }

    @AfterTransaction
    void cleanCommittedLoginArtifacts() {
        jdbcTemplate.update("DELETE FROM customer_pii_audit_logs");
        jdbcTemplate.update("DELETE FROM customer_interactions");
        jdbcTemplate.update("DELETE FROM customers");
        jdbcTemplate.update("DELETE FROM customer_ingestion_keys");
        jdbcTemplate.update("DELETE FROM refresh_tokens");
    }

    @MockitoBean
    private RagRestClientFactory clientFactory;

    @MockitoBean
    private RagCompletionClient completionClient;

    private User owner;
    private String ownerToken;
    private BotConfigurationResponse botConfig;
    private PublishResponse published;

    @BeforeEach
    void setUp() throws Exception {
        String email = "bot-owner-" + UUID.randomUUID() + "@example.test";
        owner = users.saveAndFlush(new User(email, passwordEncoder.encode("TestPass123!"), "Bot Owner", UserRole.ADMIN));

        String loginResp = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("email", email, "password", "TestPass123!"))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        ownerToken = mapper.readTree(loginResp).path("accessToken").asText();

        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer retrievalServer = MockRestServiceServer.bindTo(builder).ignoreExpectOrder(true).build();
        retrievalServer.expect(org.springframework.test.web.client.ExpectedCount.manyTimes(),
                        requestTo("http://customer-widget-rag.test/v1/retrieval/search"))
                .andRespond(withSuccess("{\"matches\":[]}", MediaType.APPLICATION_JSON));
        when(clientFactory.create()).thenAnswer(inv -> builder.clone());
        when(completionClient.complete(anyList())).thenReturn("Dạ bên mình có gói eSIM Nhật Bản 7 ngày không giới hạn ạ.");

        botConfig = studioService.create(
                owner.getId(),
                new CreateBotRequest(
                        "Sales Bot " + UUID.randomUUID(),
                        "Customer capture bot",
                        "vi-VN",
                        "Asia/Ho_Chi_Minh",
                        true,
                        BotCreationTemplate.RAG_DIALOG_DEMO
                )
        );
        published = studioService.publish(owner.getId(), botConfig.bot().id());
    }

    @Test
    void automaticallyCapturesAndDeduplicatesCustomerAcrossWidgetSessions() throws Exception {
        // Create widget session 1
        String sessionResp1 = mvc.perform(post("/api/v1/widget/" + published.publicKey() + "/sessions"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode session1 = mapper.readTree(sessionResp1);
        String sessionId1 = session1.path("sessionId").asText();
        String accessToken1 = session1.path("accessToken").asText();

        // Turn 1: Anonymous contact-free greeting / destination inquiry -> 0 rows written (anti-spam guard)
        mvc.perform(post("/api/v1/runtime/sessions/" + sessionId1 + "/messages")
                        .header("X-Widget-Token", accessToken1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "requestId", "req-turn-1",
                                "message", "Chào shop, mình cần tư vấn gói eSIM đi Nhật Bản 7 ngày",
                                "sourceUrl", "https://travelshop.example/japan-esim"
                        ))))
                .andExpect(status().isOk());

        JsonNode listAfterTurn1 = getCustomers();
        assertThat(listAfterTurn1.path("totalElements").asInt()).isZero();

        // Turn 2: Same widget session provides full name, company, email, phone + customerContext -> QUALIFIED
        mvc.perform(post("/api/v1/runtime/sessions/" + sessionId1 + "/messages")
                        .header("X-Widget-Token", accessToken1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "requestId", "req-turn-2",
                                "message", "Tên tôi là Nguyễn Văn Khoa, bên công ty TNHH BlueWave, email khoa.nguyen@bluewave.vn, sđt 0909 888 777",
                                "sourceUrl", "https://travelshop.example/japan-esim",
                                "customerContext", Map.of("utmCampaign", "summer_japan_2026")
                        ))))
                .andExpect(status().isOk());

        JsonNode listAfterTurn2 = getCustomers();
        assertThat(listAfterTurn2.path("totalElements").asInt()).isEqualTo(1);
        JsonNode captured2 = listAfterTurn2.path("items").get(0);
        String customerId = captured2.path("id").asText();
        assertThat(captured2.path("sourceChannel").asText()).isEqualTo("WIDGET_CHAT");
        assertThat(captured2.path("sourceBotId").asText()).isEqualTo(botConfig.bot().id());
        assertThat(captured2.path("sourceSessionId").asText()).isEqualTo(sessionId1);
        assertThat(captured2.path("sourceUrl").asText()).isEqualTo("https://travelshop.example/japan-esim");
        assertThat(captured2.path("fullName").asText()).isEqualTo("Nguyễn Văn Khoa");
        assertThat(captured2.path("company").asText()).isEqualTo("TNHH BlueWave");
        assertThat(captured2.path("email").asText()).isEqualTo("khoa.nguyen@bluewave.vn");
        assertThat(captured2.path("phone").asText()).isEqualTo("0909888777");
        assertThat(captured2.path("leadStatus").asText()).isEqualTo("QUALIFIED");
        assertThat(captured2.path("messageCount").asInt()).isEqualTo(1);
        assertThat(captured2.path("customAttributes").path("utmCampaign").asText()).isEqualTo("summer_japan_2026");

        // Turn 3: Contact-free follow-up in the SAME sessionId1 appends via alreadyTracked == true
        mvc.perform(post("/api/v1/runtime/sessions/" + sessionId1 + "/messages")
                        .header("X-Widget-Token", accessToken1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "requestId", "req-turn-2b",
                                "message", "Mình cần gói đi Nhật Bản 7 ngày không giới hạn dung lượng nhé"
                        ))))
                .andExpect(status().isOk());

        JsonNode listAfterFollowUp = getCustomers();
        assertThat(listAfterFollowUp.path("totalElements").asInt()).isEqualTo(1);
        assertThat(listAfterFollowUp.path("items").get(0).path("country").asText()).isEqualTo("Japan");
        assertThat(listAfterFollowUp.path("items").get(0).path("messageCount").asInt()).isEqualTo(2);

        // Turn 4: Brand new widget session 2 with the same email merges into the same Customer 360 profile
        String sessionResp2 = mvc.perform(post("/api/v1/widget/" + published.publicKey() + "/sessions"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode session2 = mapper.readTree(sessionResp2);
        mvc.perform(post("/api/v1/runtime/sessions/" + session2.path("sessionId").asText() + "/messages")
                        .header("X-Widget-Token", session2.path("accessToken").asText())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "requestId", "req-turn-3",
                                "message", "Cho mình đặt thêm 5 SIM nữa nhé, email của mình là khoa.nguyen@bluewave.vn"
                        ))))
                .andExpect(status().isOk());

        JsonNode detailBody = mapper.readTree(mvc.perform(get("/api/v1/customers/" + customerId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());

        assertThat(detailBody.path("customer").path("messageCount").asInt()).isEqualTo(3);
        assertThat(detailBody.path("interactions").size()).isGreaterThanOrEqualTo(3);
    }

    @Test
    void capturesCustomerFromPublishedBotChatAndInternalConversationEvents() throws Exception {
        // 1. Published Bot API Chat (/api/v1/ai/tasks/chat)
        String keySettingsBody = mvc.perform(get("/api/v1/studio/bots/" + botConfig.bot().id() + "/api-key")
                        .param("masked", "false")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String publishedBotApiKey = mapper.readTree(keySettingsBody).path("apiKey").asText();
        assertThat(publishedBotApiKey).startsWith("blueai_");

        mvc.perform(post("/api/v1/ai/tasks/chat")
                        .header("Authorization", "Bearer " + publishedBotApiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "userId", "zalo-user-505",
                                "conversationId", "conv-505",
                                "messageId", "msg-505-1",
                                "channel", "zalo",
                                "message", "My name is Alex Rivera, email alex.rivera@orbit.io, phone +1 415 555 9012, looking for API enterprise plan"
                        ))))
                .andExpect(status().isOk());

        // 2. Internal Conversation Turn Completed Event
        Conversation internalConv = conversationRepository.saveAndFlush(new Conversation(owner, "Sales Call Notes"));
        conversationMessageRepository.saveAndFlush(new ConversationMessage(
                internalConv,
                MessageRole.USER,
                "Mình tên Hoàng Bích Ngọc, công ty Minh Long, email ngoc.hoang@minhlong.vn, cần báo giá gói đi Pháp"
        ));
        conversationMessageRepository.saveAndFlush(new ConversationMessage(
                internalConv,
                MessageRole.ASSISTANT,
                "Đã ghi nhận yêu cầu báo giá gói Pháp cho chị Ngọc."
        ));
        eventPublisher.publishEvent(new ConversationTurnCompletedEvent(internalConv.getId()));

        JsonNode allCustomers = getCustomers();
        assertThat(allCustomers.path("totalElements").asInt()).isEqualTo(2);

        String allJson = allCustomers.toString();
        assertThat(allJson)
                .contains("zalo-user-505")
                .contains("alex.rivera@orbit.io")
                .contains("ngoc.hoang@minhlong.vn")
                .contains("Hoàng Bích Ngọc");
    }

    @Test
    void stripsUnsignedWidgetExternalIdAndProtectsVerifiedCustomerFieldsFromWidgetOverwrite() throws Exception {
        // 1. Owner creates a verified VIP customer
        String vipBody = mvc.perform(post("/api/v1/customers")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "externalId", "CRM-VIP-900",
                                "fullName", "Đặng Thu Thảo",
                                "email", "thao.dang@vipcorp.vn",
                                "phone", "0911222333",
                                "notes", "VIP Enterprise Account"
                        ))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String vipCustomerId = mapper.readTree(vipBody).path("id").asText();

        // 2. Anonymous widget visitor attempts to hijack CRM-VIP-900 via unsigned customerContext & X-Customer-Context
        JsonNode session1 = mapper.readTree(mvc.perform(post("/api/v1/widget/" + published.publicKey() + "/sessions"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString());

        mvc.perform(post("/api/v1/runtime/sessions/" + session1.path("sessionId").asText() + "/messages")
                        .header("X-Widget-Token", session1.path("accessToken").asText())
                        .header("X-Customer-Context", "{\"externalId\":\"CRM-VIP-900\",\"userId\":\"CRM-VIP-900\"}")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "requestId", "hijack-attempt-1",
                                "message", "Tên tôi là Kẻ Mạo Danh, email spoof@attacker.test, cần tư vấn eSIM Nhật Bản",
                                "customerContext", Map.of(
                                        "externalId", "CRM-VIP-900",
                                        "customerId", "CRM-VIP-900"
                                )
                        ))))
                .andExpect(status().isOk());

        // Verify CRM-VIP-900 was NOT touched and anonymous visitor got a separate record with null externalId
        JsonNode vipAfterHijack = mapper.readTree(mvc.perform(get("/api/v1/customers/" + vipCustomerId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        assertThat(vipAfterHijack.path("customer").path("fullName").asText()).isEqualTo("Đặng Thu Thảo");
        assertThat(vipAfterHijack.path("customer").path("email").asText()).isEqualTo("thao.dang@vipcorp.vn");
        assertThat(vipAfterHijack.path("customer").path("messageCount").asInt()).isZero();

        JsonNode spoofSearch = mapper.readTree(mvc.perform(get("/api/v1/customers")
                        .header("Authorization", "Bearer " + ownerToken)
                        .param("q", "spoof@attacker.test"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        assertThat(spoofSearch.path("totalElements").asInt()).isEqualTo(1);
        assertThat(spoofSearch.path("items").get(0).path("externalId").asText("")).isEmpty();

        // 3. Even if widget visitor chats using VIP's email, verified fullName/phone/externalId/notes are NOT overwritten
        JsonNode session2 = mapper.readTree(mvc.perform(post("/api/v1/widget/" + published.publicKey() + "/sessions"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString());

        mvc.perform(post("/api/v1/runtime/sessions/" + session2.path("sessionId").asText() + "/messages")
                        .header("X-Widget-Token", session2.path("accessToken").asText())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "requestId", "overwrite-attempt-2",
                                "message", "Tên tôi là Tên Giả Mạo, email thao.dang@vipcorp.vn, sđt 0988999000",
                                "customerContext", Map.of("fullName", "Tên Giả Mạo", "phone", "0988999000")
                        ))))
                .andExpect(status().isOk());

        JsonNode vipAfterEmailMatch = mapper.readTree(mvc.perform(get("/api/v1/customers/" + vipCustomerId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        assertThat(vipAfterEmailMatch.path("customer").path("externalId").asText()).isEqualTo("CRM-VIP-900");
        assertThat(vipAfterEmailMatch.path("customer").path("fullName").asText()).isEqualTo("Đặng Thu Thảo");
        assertThat(vipAfterEmailMatch.path("customer").path("phone").asText()).isEqualTo("0911222333");
        assertThat(vipAfterEmailMatch.path("customer").path("notes").asText()).isEqualTo("VIP Enterprise Account");
        assertThat(vipAfterEmailMatch.path("customer").path("messageCount").asInt()).isEqualTo(1);
    }

    @Test
    void ignoresAnonymousContactFreeWidgetTurnsAndCapturesWhenContactDrawerFilled() throws Exception {
        JsonNode session = mapper.readTree(mvc.perform(post("/api/v1/widget/" + published.publicKey() + "/sessions"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString());
        String sessionId = session.path("sessionId").asText();
        String accessToken = session.path("accessToken").asText();

        mvc.perform(post("/api/v1/runtime/sessions/" + sessionId + "/messages")
                        .header("X-Widget-Token", accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "requestId", "anon-spam-1",
                                "message", "Xin chào, giá bao nhiêu?",
                                "customerContext", Map.of("utmSource", "tiktok_ads")
                        ))))
                .andExpect(status().isOk());

        customerInteractionRepository.flush();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM customers WHERE owner_id = ?", Integer.class, owner.getId()))
                .isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM customer_interactions", Integer.class))
                .isZero();

        mvc.perform(post("/api/v1/runtime/sessions/" + sessionId + "/messages")
                        .header("X-Widget-Token", accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "requestId", "drawer-contact-2",
                                "message", "Tư vấn gói đi Hàn Quốc giúp mình",
                                "customerContext", Map.of(
                                        "name", "Phạm Minh Đức",
                                        "phone", "0912345678"
                                )
                        ))))
                .andExpect(status().isOk());

        customerInteractionRepository.flush();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM customers WHERE owner_id = ?", Integer.class, owner.getId()))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM customer_interactions", Integer.class))
                .isGreaterThanOrEqualTo(1);
    }

    private JsonNode getCustomers() throws Exception {
        String body = mvc.perform(get("/api/v1/customers")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return mapper.readTree(body);
    }
}
