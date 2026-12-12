package com.blueai.customer.controller;

import com.blueai.ai.task.model.PublishedApiPrincipal;
import com.blueai.auth.exception.ApiException;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.customer.service.CustomerChatCaptureService;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.blueai.rag.conversation.model.Conversation;
import com.blueai.rag.conversation.model.ConversationMessage;
import com.blueai.rag.conversation.model.MessageRole;
import com.blueai.studio.model.BotCreationTemplate;
import com.blueai.studio.model.BotSession;
import com.blueai.auth.repository.UserRepository;
import com.blueai.rag.conversation.repository.ConversationMessageRepository;
import com.blueai.rag.conversation.repository.ConversationRepository;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.rag.chat.service.RagRestClientFactory;
import com.blueai.rag.conversation.event.ConversationTurnCompletedEvent;
import com.blueai.studio.repository.BotSessionRepository;
import com.blueai.studio.service.BotRuntimeService;
import com.blueai.studio.service.BotStudioService;
import com.blueai.studio.dto.BotStudioDtos.BotConfigurationResponse;
import com.blueai.studio.dto.BotStudioDtos.CreateBotRequest;
import com.blueai.studio.dto.BotStudioDtos.CreateWidgetSessionResponse;
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.dto.BotStudioDtos.PublishResponse;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
    private CustomerChatCaptureService customerChatCaptureService;

    @Autowired
    private BotRuntimeService botRuntimeService;

    @Autowired
    private BotSessionRepository botSessionRepository;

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

        // Turn 1: Visitor asks about Japan eSIM before providing contact info -> NEW lead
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
        assertThat(listAfterTurn1.path("totalElements").asInt()).isEqualTo(1);
        JsonNode captured1 = listAfterTurn1.path("items").get(0);
        String customerId = captured1.path("id").asText();
        assertThat(captured1.path("leadStatus").asText()).isEqualTo("NEW");
        assertThat(captured1.path("sourceChannel").asText()).isEqualTo("WIDGET_CHAT");
        assertThat(captured1.path("sourceBotId").asText()).isEqualTo(botConfig.bot().id());
        assertThat(captured1.path("sourceSessionId").asText()).isEqualTo(sessionId1);
        assertThat(captured1.path("sourceUrl").asText()).isEqualTo("https://travelshop.example/japan-esim");
        assertThat(captured1.path("country").asText()).isEqualTo("Japan");
        assertThat(captured1.path("messageCount").asInt()).isEqualTo(1);

        // Turn 2: Same widget session provides full name, company, email, phone + customerContext -> QUALIFIED
        mvc.perform(post("/api/v1/runtime/sessions/" + sessionId1 + "/messages")
                        .header("X-Widget-Token", accessToken1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "requestId", "req-turn-2",
                                "message", "Tên tôi là Nguyễn Văn Khoa, bên công ty TNHH BlueWave, email khoa.nguyen@bluewave.vn, sđt 0909 888 777",
                                "customerContext", Map.of("utmCampaign", "summer_japan_2026")
                        ))))
                .andExpect(status().isOk());

        JsonNode listAfterTurn2 = getCustomers();
        assertThat(listAfterTurn2.path("totalElements").asInt()).isEqualTo(1);
        JsonNode captured2 = listAfterTurn2.path("items").get(0);
        assertThat(captured2.path("id").asText()).isEqualTo(customerId);
        assertThat(captured2.path("fullName").asText()).isEqualTo("Nguyễn Văn Khoa");
        assertThat(captured2.path("company").asText()).isEqualTo("TNHH BlueWave");
        assertThat(captured2.path("email").asText()).isEqualTo("khoa.nguyen@bluewave.vn");
        assertThat(captured2.path("phone").asText()).isEqualTo("0909888777");
        assertThat(captured2.path("leadStatus").asText()).isEqualTo("QUALIFIED");
        assertThat(captured2.path("messageCount").asInt()).isEqualTo(2);
        assertThat(captured2.path("customAttributes").path("utmCampaign").asText()).isEqualTo("summer_japan_2026");

        // Turn 3: Brand new widget session 2 with the same email merges into the same Customer 360 profile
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
    void capturesCepContextCustomerProfileAndChannelTypeFromTasksChatPath() throws Exception {
        byte[] reqBytes = mapper.writeValueAsBytes(Map.of(
                "userId", "fallback-zalo-user",
                "message", "Mình cần tư vấn gói eSIM đi Nhật Bản",
                "context", Map.of(
                        "channel_type", "WHATSAPP",
                        "customer_profile", Map.of(
                                "customer_id", "cep-cust-901",
                                "name", "Nguyễn Thảo Vy",
                                "phone", "+84 912 345 678",
                                "email", "vy.nguyen@cep.example"
                        )
                )
        ));
        byte[] respBytes = mapper.writeValueAsBytes(Map.of(
                "answer", "Dạ bên mình có gói Nhật Bản 7 ngày ạ.",
                "sessionId", "cep-session-1"
        ));

        customerChatCaptureService.captureFromRuntimeHttp(
                "/api/v1/ai/tasks/chat",
                reqBytes,
                respBytes,
                new PublishedApiPrincipal("key-cep-1", botConfig.bot().id(), owner.getId()),
                null,
                null
        );

        JsonNode customers = getCustomers();
        assertThat(customers.path("totalElements").asInt()).isEqualTo(1);
        JsonNode captured = customers.path("items").get(0);
        assertThat(captured.path("externalId").asText()).isEqualTo("cep-cust-901");
        assertThat(captured.path("fullName").asText()).isEqualTo("Nguyễn Thảo Vy");
        assertThat(captured.path("phone").asText()).isEqualTo("+84912345678");
        assertThat(captured.path("email").asText()).isEqualTo("vy.nguyen@cep.example");
        assertThat(captured.path("sourceChannel").asText()).isEqualTo("EXTERNAL_API");
        assertThat(captured.path("customAttributes").path("cepChannelType").asText()).isEqualTo("WHATSAPP");
    }

    @Test
    void preservesExistingCustomerContextOverCepContextAndStripsWidgetExternalId() throws Exception {
        // 1. Existing non-blank customerContext keys must not be overwritten by context.customer_profile / channel_type,
        // while blank customerContext fields fall back to context.customer_profile.
        Map<String, Object> existingCustomAttrs = new LinkedHashMap<>();
        existingCustomAttrs.put("cepChannelType", "ZALO_OA");
        Map<String, Object> customerContext = new LinkedHashMap<>();
        customerContext.put("externalId", "ctx-ext-100");
        customerContext.put("fullName", "   ");
        customerContext.put("phone", "0901234567");
        customerContext.put("email", "existing@ctx.example");
        customerContext.put("customAttributes", existingCustomAttrs);

        byte[] reqBytes = mapper.writeValueAsBytes(Map.of(
                "userId", "published-user-1",
                "message", "Cho mình hỏi gia hạn eSIM",
                "customerContext", customerContext,
                "context", Map.of(
                        "channel_type", "WHATSAPP",
                        "customer_profile", Map.of(
                                "customer_id", "cep-should-not-overwrite",
                                "name", "Tên Từ CEP Profile",
                                "phone", "+84 988 777 666",
                                "email", "cep@example.com"
                        )
                )
        ));
        byte[] respBytes = "{\"answer\":\"Dạ hỗ trợ gia hạn ạ.\",\"sessionId\":\"cep-session-2\"}"
                .getBytes(StandardCharsets.UTF_8);

        customerChatCaptureService.captureFromRuntimeHttp(
                "/api/v1/ai/tasks/chat",
                reqBytes,
                respBytes,
                new PublishedApiPrincipal("key-cep-2", botConfig.bot().id(), owner.getId()),
                null,
                null
        );

        JsonNode customers = getCustomers();
        assertThat(customers.path("totalElements").asInt()).isEqualTo(1);
        JsonNode captured = customers.path("items").get(0);
        assertThat(captured.path("externalId").asText()).isEqualTo("ctx-ext-100");
        assertThat(captured.path("fullName").asText()).isEqualTo("Tên Từ CEP Profile");
        assertThat(captured.path("phone").asText()).isEqualTo("0901234567");
        assertThat(captured.path("email").asText()).isEqualTo("existing@ctx.example");
        assertThat(captured.path("customAttributes").path("cepChannelType").asText()).isEqualTo("ZALO_OA");

        // 2. Unauthenticated widget path must still strip externalId even if supplied via context.customer_profile
        JsonNode widgetSession = mapper.readTree(mvc.perform(post("/api/v1/widget/" + published.publicKey() + "/sessions"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString());

        byte[] widgetReqBytes = mapper.writeValueAsBytes(Map.of(
                "requestId", "widget-cep-sec-1",
                "message", "Mình muốn hỏi eSIM Thái Lan",
                "context", Map.of(
                        "channel_type", "WEB_WIDGET",
                        "customer_profile", Map.of(
                                "customer_id", "ctx-ext-100",
                                "email", "widget.guest@cep.example"
                        )
                )
        ));
        customerChatCaptureService.captureFromRuntimeHttp(
                "/api/v1/runtime/sessions/" + widgetSession.path("sessionId").asText() + "/messages",
                widgetReqBytes,
                "{\"result\":{\"message\":\"Dạ có gói Thái Lan ạ.\"}}".getBytes(StandardCharsets.UTF_8),
                null,
                null,
                null
        );

        JsonNode guestSearch = mapper.readTree(mvc.perform(get("/api/v1/customers")
                        .header("Authorization", "Bearer " + ownerToken)
                        .param("q", "widget.guest@cep.example"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        assertThat(guestSearch.path("totalElements").asInt()).isEqualTo(1);
        JsonNode guest = guestSearch.path("items").get(0);
        assertThat(guest.path("externalId").asText("")).isEmpty();
        assertThat(guest.path("sourceChannel").asText()).isEqualTo("WIDGET_CHAT");
        assertThat(guest.path("customAttributes").path("cepChannelType").asText()).isEqualTo("WEB_WIDGET");
    }

    @Test
    void integrationTurnAndRecordIntegrationDirectTurnPreserveContextHistoryAndIdempotency() throws Exception {
        CreateWidgetSessionResponse session = botRuntimeService.createIntegrationSession(published.publicKey());

        BotRuntimeService.IntegrationTurnResult firstTurn = botRuntimeService.integrationTurn(
                session.sessionId(),
                session.accessToken(),
                new RuntimeMessageRequest("int-req-1", "Xin chào shop")
        );
        assertThat(firstTurn.response().requestId()).isEqualTo("int-req-1");
        assertThat(firstTurn.response().result().message()).isNotBlank();
        assertThat(firstTurn.dialogContext()).isNotNull();

        BotRuntimeService.IntegrationTurnResult replayedTurn = botRuntimeService.integrationTurn(
                session.sessionId(),
                session.accessToken(),
                new RuntimeMessageRequest("int-req-1", "Xin chào shop")
        );
        assertThat(replayedTurn.response()).isEqualTo(firstTurn.response());
        assertThat(replayedTurn.dialogContext()).isEqualTo(firstTurn.dialogContext());

        BotRuntimeService.IntegrationTurnResult directTurn = botRuntimeService.recordIntegrationDirectTurn(
                session.sessionId(),
                session.accessToken(),
                "direct-req-1",
                "  Chọn gói JP-7D  ",
                "Đã ghi nhận gói JP-7D cho bạn.",
                false,
                ctx -> {
                    PreviewContext base = ctx != null ? ctx : new PreviewContext(null, null, null, Map.of());
                    Map<String, String> vars = new LinkedHashMap<>(base.variables());
                    vars.put("cepSelectedSku", "JP-7D");
                    return new PreviewContext(
                            base.pendingIntent(), base.pendingEntity(), base.lastIntent(), vars,
                            base.waitingNode(), base.suggestedVariables(), base.suggestionSource(),
                            base.replyLanguage(), base.languageExplicit(), base.productState()
                    );
                }
        );
        assertThat(directTurn.response().result().message()).isEqualTo("Đã ghi nhận gói JP-7D cho bạn.");
        assertThat(directTurn.response().result().fallback()).isFalse();
        assertThat(directTurn.response().result().answerStatus()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(directTurn.dialogContext().variables()).containsEntry("cepSelectedSku", "JP-7D");

        BotRuntimeService.IntegrationTurnResult directReplay = botRuntimeService.recordIntegrationDirectTurn(
                session.sessionId(),
                session.accessToken(),
                "direct-req-1",
                "Chọn gói JP-7D",
                "IGNORED_ON_REPLAY",
                true,
                ctx -> null
        );
        assertThat(directReplay.response()).isEqualTo(directTurn.response());
        assertThat(directReplay.dialogContext().variables()).containsEntry("cepSelectedSku", "JP-7D");

        assertThatThrownBy(() -> botRuntimeService.recordIntegrationDirectTurn(
                session.sessionId(),
                session.accessToken(),
                "direct-req-1",
                "Nội dung khác",
                "Reply",
                false,
                ctx -> ctx
        )).isInstanceOf(ApiException.class)
                .hasMessageContaining("requestId");

        for (int i = 2; i <= 8; i++) {
            botRuntimeService.recordIntegrationDirectTurn(
                    session.sessionId(),
                    session.accessToken(),
                    "direct-req-" + i,
                    "Turn " + i,
                    "Reply " + i,
                    true,
                    ctx -> ctx
            );
        }
        BotSession savedSession = botSessionRepository.findById(session.sessionId()).orElseThrow();
        JsonNode stateJson = mapper.readTree(savedSession.getStateJson());
        assertThat(stateJson.path("history").size()).isEqualTo(12);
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
