package com.blueai.studio.service;

import com.blueai.BlueAiAuthApplication;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.auth.repository.RefreshTokenRepository;
import com.blueai.auth.repository.UserRepository;
import com.blueai.product.model.Product;
import com.blueai.product.repository.ProductRepository;
import com.blueai.rag.chat.service.RagRestClientFactory;
import com.blueai.rag.document.model.DocumentStatus;
import com.blueai.rag.document.model.RagDocument;
import com.blueai.rag.document.repository.RagDocumentRepository;
import com.blueai.studio.dto.BotStudioDtos.BotConfigurationResponse;
import com.blueai.studio.dto.BotStudioDtos.CreateBotRequest;
import com.blueai.studio.dto.BotStudioDtos.CreateWidgetSessionResponse;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageRequest;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageResponse;
import com.blueai.studio.dto.BotStudioDtos.SaveConfigurationRequest;
import com.blueai.studio.repository.BotDialogNodeRepository;
import com.blueai.studio.repository.BotEntityDefinitionRepository;
import com.blueai.studio.repository.BotEntityValueRepository;
import com.blueai.studio.repository.BotIntentRepository;
import com.blueai.studio.repository.BotReleaseRepository;
import com.blueai.studio.repository.BotRepository;
import com.blueai.studio.repository.BotSessionRepository;
import com.blueai.studio.repository.BotTurnRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Verifies widget turns with both attached KB documents and live catalog products do not collide
 * with ProductCatalogService REPEATABLE_READ isolation or trigger LazyInitializationException.
 */
@SpringBootTest(
        classes = BlueAiAuthApplication.class,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:bot-runtime-kb-product-test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
                "app.products.public-advice-enabled=true",
                "app.products.api-key=test-catalog-key",
                "app.products.selling-price-currency-confirmed=true",
                "app.products.source-environment=SANDBOX",
                "app.products.require-verified-catalog=true"
        }
)
@ActiveProfiles("test")
class BotRuntimeKbAndProductIsolationTest {

    @Autowired private UserRepository userRepository;
    @Autowired private RefreshTokenRepository refreshTokenRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ProductRepository productRepository;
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
    @Autowired private ObjectMapper objectMapper;
    @MockitoBean private RagRestClientFactory ragRestClientFactory;

    private MockRestServiceServer ragServer;

    @DynamicPropertySource
    static void ragProperties(DynamicPropertyRegistry registry) {
        registry.add("app.rag.retrieval-base-url", () -> "http://kb-product-stub.test");
        registry.add("app.rag.llm-base-url", () -> "http://kb-product-stub.test");
        registry.add("app.rag.llm-api-key", () -> "kb-product-stub-key");
        registry.add("app.rag.llm-model", () -> "kb-product-stub-model");
    }

    @BeforeEach
    void initRagStub() {
        RestClient.Builder builder = RestClient.builder();
        ragServer = MockRestServiceServer.bindTo(builder).ignoreExpectOrder(true).build();
        when(ragRestClientFactory.create()).thenAnswer(invocation -> builder.clone());
    }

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
        productRepository.deleteAllInBatch();
        botRepository.deleteAllInBatch();
        userRepository.deleteAllInBatch();
    }

    @Test
    void botWithWidgetDocumentsAndLiveCatalogHandlesProductAndKbTurnsCleanly() throws Exception {
        User docAuthor = userRepository.saveAndFlush(new User(
                "doc-author-" + UUID.randomUUID() + "@example.test",
                "unused-password-hash",
                "Doc Author",
                UserRole.ADMIN
        ));
        User botOwner = userRepository.saveAndFlush(new User(
                "bot-owner-" + UUID.randomUUID() + "@example.test",
                "unused-password-hash",
                "Bot Owner",
                UserRole.ADMIN
        ));
        RagDocument doc = new RagDocument(
                docAuthor,
                "SupportPolicy.txt",
                docAuthor.getId() + "/SupportPolicy.txt",
                "text/plain",
                128,
                1000,
                150
        );
        doc.markReady(1);
        doc = ragDocumentRepository.saveAndFlush(doc);
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.READY);

        Product thailandPlan = new Product("TH-7D-5GB");
        String payload = objectMapper.writeValueAsString(Map.of(
                "sku", "TH-7D-5GB",
                "name", "Thailand 7 Days 5GB eSIM",
                "sellingPrice", 190000,
                "currencyCode", "VND",
                "extraData", Map.of(
                        "location", "TH",
                        "volume", "5120",
                        "dataType", 1,
                        "duration", 7,
                        "durationUnit", "DAY",
                        "speed", "4G/5G",
                        "supportTopUpType", 2
                )
        ));
        thailandPlan.update(
                "Thailand 7 Days 5GB eSIM",
                "Southeast Asia",
                BigDecimal.valueOf(120000),
                BigDecimal.valueOf(190000),
                "VND",
                7,
                "5120",
                payload,
                "thailand 7 days 5gb esim",
                "|TH|",
                Instant.now()
        );
        thailandPlan.setProvenance("https://api.sandbox.bluesim.com.vn/api/open/v1", "SANDBOX", "snap-1");
        productRepository.saveAndFlush(thailandPlan);

        BotConfigurationResponse created = studioService.create(
                botOwner.getId(),
                new CreateBotRequest("Hybrid KB + Catalog Bot " + UUID.randomUUID(), "Demo", "en",
                        "UTC", true, null)
        );
        studioService.save(botOwner.getId(), created.bot().id(), new SaveConfigurationRequest(
                created.bot().draftRevision(),
                created.bot().name(),
                "Demo",
                "en",
                "UTC",
                true,
                null,
                created.intents(),
                created.entities(),
                created.dialogNodes(),
                null,
                false,
                List.of(doc.getId())
        ));
        studioService.publish(botOwner.getId(), created.bot().id());

        CreateWidgetSessionResponse session = runtimeService.createSession(created.bot().publicKey(), "127.0.0.44", "en");
        RuntimeMessageResponse productReply = runtimeService.message(
                session.sessionId(),
                session.accessToken(),
                new RuntimeMessageRequest("req-prod-1", "What eSIM plans do you have for Thailand for 7 days?"),
                "127.0.0.44"
        );
        assertThat(productReply.result().fallback()).isFalse();
        assertThat(productReply.result().message()).contains("TH-7D-5GB");

        String retrievalPayload = objectMapper.writeValueAsString(Map.of(
                "matches", List.of(Map.of(
                        "documentId", doc.getId(),
                        "chunkId", "chunk-1",
                        "content", "24/7 refund policy applies before activation.",
                        "score", 0.92
                ))
        ));
        String completionPayload = """
                {"choices":[{"message":{"role":"assistant","content":"You can request a full refund before activation. [S1]"}}]}
                """;
        ragServer.expect(once(), requestTo("http://kb-product-stub.test/v1/retrieval/search"))
                .andRespond(withSuccess(retrievalPayload, MediaType.APPLICATION_JSON));
        ragServer.expect(once(), requestTo("http://kb-product-stub.test/v1/chat/completions"))
                .andRespond(withSuccess(completionPayload, MediaType.APPLICATION_JSON));

        RuntimeMessageResponse kbReply = runtimeService.message(
                session.sessionId(),
                session.accessToken(),
                new RuntimeMessageRequest("req-kb-2", "What is your refund policy before activation?"),
                "127.0.0.44"
        );
        ragServer.verify();
        assertThat(kbReply.result().fallback()).isFalse();
        assertThat(kbReply.result().message()).contains("refund");
    }
}
