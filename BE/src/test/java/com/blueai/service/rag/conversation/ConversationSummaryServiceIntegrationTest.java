package com.blueai.service.rag.conversation;

import com.blueai.BlueAiAuthApplication;
import com.blueai.model.auth.User;
import com.blueai.repository.auth.UserRepository;
import com.blueai.service.rag.chat.RagRestClientFactory;
import com.blueai.model.rag.conversation.Conversation;
import com.blueai.model.rag.conversation.ConversationMessage;
import com.blueai.model.rag.conversation.ConversationSummary;
import com.blueai.model.rag.conversation.MessageRole;
import com.blueai.repository.rag.conversation.ConversationLinkRepository;
import com.blueai.repository.rag.conversation.ConversationMessageRepository;
import com.blueai.repository.rag.conversation.ConversationRepository;
import com.blueai.repository.rag.conversation.ConversationSummaryRepository;
import com.blueai.repository.rag.memory.UserMemoryRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.mockito.Mockito.when;

@SpringBootTest(
        classes = BlueAiAuthApplication.class,
        properties = "spring.datasource.url=jdbc:h2:mem:conversation-summary-it;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE"
)
@ActiveProfiles("test")
class ConversationSummaryServiceIntegrationTest {

    private static final List<String> CHILD_TABLES_BEFORE_USERS = List.of(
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
            "ai_task_external_context",
            "ai_task_evidence",
            "ai_task_ledger",
            "ai_integration_document_grants",
            "ai_integration_capabilities",
            "ai_integration_clients",
            "rag_conversation_links",
            "rag_user_memories",
            "rag_conversation_summaries",
            "rag_conversation_messages",
            "rag_conversations",
            "rag_documents",
            "customer_interactions",
            "customers",
            "customer_ingestion_keys",
            "password_reset_tokens",
            "refresh_tokens"
    );

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ConversationLinkRepository linkRepository;

    @Autowired
    private UserMemoryRepository memoryRepository;

    @Autowired
    private ConversationSummaryRepository summaryRepository;

    @Autowired
    private ConversationMessageRepository messageRepository;

    @Autowired
    private ConversationRepository conversationRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private RagRestClientFactory restClientFactory;

    private MockRestServiceServer ragStub;

    @DynamicPropertySource
    static void summaryProperties(DynamicPropertyRegistry registry) {
        registry.add("app.rag.llm-base-url", () -> "http://summary-stub.test");
        registry.add("app.rag.llm-api-key", () -> "summary-test-key");
        registry.add("app.rag.llm-model", () -> "summary-test-model");
        registry.add("app.rag.context.max-recent-messages", () -> "2");
        registry.add("app.rag.context.summary-batch-size", () -> "2");
    }

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        ragStub = MockRestServiceServer.bindTo(builder).build();
        when(restClientFactory.create()).thenAnswer(invocation -> builder.clone());
        cleanDatabase();
    }

    @AfterEach
    void tearDown() {
        cleanDatabase();
    }

    @Test
    void summarizesOlderTurnsAsynchronouslyWithoutBlockingTheConversationTransaction() throws Exception {
        User owner = userRepository.saveAndFlush(new User("summary-owner@example.com", "hash", "Summary Owner"));
        Conversation conversation = conversationRepository.saveAndFlush(new Conversation(owner, "Tư vấn khách hàng"));
        messageRepository.saveAndFlush(new ConversationMessage(conversation, MessageRole.USER, "Khách hàng cần tư vấn eSIM Hàn Quốc."));
        messageRepository.saveAndFlush(new ConversationMessage(conversation, MessageRole.ASSISTANT, "Đã ghi nhận nhu cầu eSIM Hàn Quốc."));
        messageRepository.saveAndFlush(new ConversationMessage(conversation, MessageRole.USER, "Khách đi năm ngày và ưu tiên dữ liệu."));
        messageRepository.saveAndFlush(new ConversationMessage(conversation, MessageRole.ASSISTANT, "Đang kiểm tra gói phù hợp."));

        ragStub.expect(once(), requestTo("http://summary-stub.test/v1/chat/completions"))
                .andExpect(method(POST))
                .andExpect(jsonPath("$.messages[1].content", org.hamcrest.Matchers.containsString("New conversation messages")))
                .andRespond(withSuccess("""
                        {"choices":[{"message":{"role":"assistant","content":"Khách hàng cần eSIM Hàn Quốc, đi năm ngày và ưu tiên dữ liệu."}}]}
                        """, MediaType.APPLICATION_JSON));

        new TransactionTemplate(transactionManager).executeWithoutResult(
                status -> eventPublisher.publishEvent(new ConversationTurnCompletedEvent(conversation.getId()))
        );

        ConversationSummary summary = awaitSummary(conversation.getId());
        assertThat(summary.getContent()).isEqualTo("Khách hàng cần eSIM Hàn Quốc, đi năm ngày và ưu tiên dữ liệu.");
        assertThat(summary.getCoveredMessageCount()).isEqualTo(2);
        ragStub.verify();
    }

    private ConversationSummary awaitSummary(String conversationId) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(5));
        Optional<ConversationSummary> summary;
        do {
            summary = summaryRepository.findByConversation_Id(conversationId);
            if (summary.isPresent()) return summary.get();
            Thread.sleep(25);
        } while (Instant.now().isBefore(deadline));
        throw new AssertionError("Timed out waiting for the background conversation summary.");
    }

    private void cleanDatabase() {
        linkRepository.deleteAllInBatch();
        memoryRepository.deleteAllInBatch();
        summaryRepository.deleteAllInBatch();
        messageRepository.deleteAllInBatch();
        conversationRepository.deleteAllInBatch();
        for (String table : CHILD_TABLES_BEFORE_USERS) {
            jdbcTemplate.update("DELETE FROM " + table);
        }
        userRepository.deleteAllInBatch();
    }
}
