package com.blueai.controller.customer;

import com.blueai.model.auth.User;
import com.blueai.model.auth.UserRole;
import com.blueai.repository.auth.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.transaction.AfterTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class CustomerControllerIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String tokenOwnerA;
    private String tokenOwnerB;

    @BeforeEach
    void setUp() throws Exception {
        tokenOwnerA = createAndLoginUser("cust-owner-a-" + UUID.randomUUID() + "@example.test", UserRole.ADMIN);
        tokenOwnerB = createAndLoginUser("cust-owner-b-" + UUID.randomUUID() + "@example.test", UserRole.USER);
    }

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

    @Test
    void rejectsUnauthenticatedAccessToCustomerHub() throws Exception {
        mvc.perform(get("/api/v1/customers"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/customers/stats"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void supportsFullCustomerCrudSearchStatsAndTenantIsolation() throws Exception {
        // 1. Create customer with email/phone -> auto-promotes NEW -> QUALIFIED
        String createPayload = mapper.writeValueAsString(Map.ofEntries(
                Map.entry("externalId", "crm-1001"),
                Map.entry("fullName", "Phạm Thu Hà"),
                Map.entry("email", "thu.ha@pacific.vn"),
                Map.entry("phone", "0912 333 444"),
                Map.entry("company", "Pacific Travel"),
                Map.entry("country", "Japan"),
                Map.entry("sourceChannel", "MANUAL"),
                Map.entry("interestsSummary", "Mua 20 eSIM doanh nghiệp đi Nhật"),
                Map.entry("tags", List.of("b2b", "travel")),
                Map.entry("customAttributes", Map.of("budgetVnd", 15000000, "department", "Operations")),
                Map.entry("notes", "Gọi lại trong giờ hành chính")
        ));

        String createdBody = mvc.perform(post("/api/v1/customers")
                        .header("Authorization", "Bearer " + tokenOwnerA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fullName").value("Phạm Thu Hà"))
                .andExpect(jsonPath("$.email").value("thu.ha@pacific.vn"))
                .andExpect(jsonPath("$.phone").value("0912333444"))
                .andExpect(jsonPath("$.leadStatus").value("QUALIFIED"))
                .andExpect(jsonPath("$.sourceChannel").value("MANUAL"))
                .andExpect(jsonPath("$.tags[0]").value("b2b"))
                .andExpect(jsonPath("$.customAttributes.department").value("Operations"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        String customerId = mapper.readTree(createdBody).path("id").asText();
        assertThat(customerId).isNotBlank();

        // 2. Create second customer without contact -> stays NEW
        mvc.perform(post("/api/v1/customers")
                        .header("Authorization", "Bearer " + tokenOwnerA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "fullName", "Khách vãng lai",
                                "company", "Startup X",
                                "sourceChannel", "WIDGET_CHAT"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.leadStatus").value("NEW"));

        // 3. Stats reflect accurate counts
        mvc.perform(get("/api/v1/customers/stats")
                        .header("Authorization", "Bearer " + tokenOwnerA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCustomers").value(2))
                .andExpect(jsonPath("$.fromWidgetChat").value(1))
                .andExpect(jsonPath("$.qualifiedLeads").value(1))
                .andExpect(jsonPath("$.withVerifiedContact").value(1));

        // 4. Search & filters
        mvc.perform(get("/api/v1/customers")
                        .header("Authorization", "Bearer " + tokenOwnerA)
                        .param("q", "pacific")
                        .param("leadStatus", "QUALIFIED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].id").value(customerId));

        // 5. Detail 360 endpoint
        mvc.perform(get("/api/v1/customers/" + customerId)
                        .header("Authorization", "Bearer " + tokenOwnerA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customer.id").value(customerId))
                .andExpect(jsonPath("$.customer.externalId").value("crm-1001"))
                .andExpect(jsonPath("$.interactions").isArray());

        // 6. Update customer status to CONVERTED
        mvc.perform(put("/api/v1/customers/" + customerId)
                        .header("Authorization", "Bearer " + tokenOwnerA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "leadStatus", "CONVERTED",
                                "notes", "Đã ký hợp đồng 20 eSIM"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.leadStatus").value("CONVERTED"))
                .andExpect(jsonPath("$.notes").value("Đã ký hợp đồng 20 eSIM"));

        // 7. Tenant isolation: Owner B cannot read, update, or delete Owner A's customer
        mvc.perform(get("/api/v1/customers/" + customerId)
                        .header("Authorization", "Bearer " + tokenOwnerB))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/customers/" + customerId)
                        .header("Authorization", "Bearer " + tokenOwnerB))
                .andExpect(status().isNotFound());

        // 8. Delete customer as Owner A
        mvc.perform(delete("/api/v1/customers/" + customerId)
                        .header("Authorization", "Bearer " + tokenOwnerA))
                .andExpect(status().isNoContent());

        mvc.perform(get("/api/v1/customers/" + customerId)
                        .header("Authorization", "Bearer " + tokenOwnerA))
                .andExpect(status().isNotFound());
    }

    @Test
    void managesCustomerIngestionKeysLifecycleWithoutLeakingRawKeyOnList() throws Exception {
        String keyRespText = mvc.perform(post("/api/v1/customers/keys")
                        .header("Authorization", "Bearer " + tokenOwnerA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "name", "CRM Production Sync",
                                "allowedOrigins", "https://crm.example.com",
                                "allowEmbedRead", true
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.key.name").value("CRM Production Sync"))
                .andExpect(jsonPath("$.key.allowEmbedRead").value(true))
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode created = mapper.readTree(keyRespText);
        String keyId = created.path("key").path("id").asText();
        String rawApiKey = created.path("rawApiKey").asText();
        String embedPublicKey = created.path("key").path("embedPublicKey").asText();

        assertThat(rawApiKey).startsWith("bai_cust_");
        assertThat(embedPublicKey).startsWith("cemb_");

        String listBody = mvc.perform(get("/api/v1/customers/keys")
                        .header("Authorization", "Bearer " + tokenOwnerA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(keyId))
                .andExpect(jsonPath("$[0].embedPublicKey").value(embedPublicKey))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(listBody).doesNotContain(rawApiKey);

        mvc.perform(delete("/api/v1/customers/keys/" + keyId)
                        .header("Authorization", "Bearer " + tokenOwnerA))
                .andExpect(status().isNoContent());

        mvc.perform(get("/api/v1/customers/keys")
                        .header("Authorization", "Bearer " + tokenOwnerA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void enforcesPdpaConsentRetentionPiiAuditAndRightToErasurePurge() throws Exception {
        String createdBody = mvc.perform(post("/api/v1/customers")
                        .header("Authorization", "Bearer " + tokenOwnerA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "fullName", "Lê Thu Trang",
                                "email", "trang.le@pdpa.vn",
                                "phone", "0919888777",
                                "sourceChannel", "CUSTOMER_EMBED",
                                "consentGiven", true,
                                "consentSource", "EMBED_FORM"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.consentGiven").value(true))
                .andExpect(jsonPath("$.consentSource").value("EMBED_FORM"))
                .andExpect(jsonPath("$.consentAt").isNotEmpty())
                .andExpect(jsonPath("$.retentionExpiresAt").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();

        String customerId = mapper.readTree(createdBody).path("id").asText();

        mvc.perform(get("/api/v1/customers/" + customerId)
                        .header("Authorization", "Bearer " + tokenOwnerA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customer.consentGiven").value(true));

        mvc.perform(get("/api/v1/customers/" + customerId + "/pii-audit")
                        .header("Authorization", "Bearer " + tokenOwnerB))
                .andExpect(status().isNotFound());

        mvc.perform(get("/api/v1/customers/" + customerId + "/pii-audit")
                        .header("Authorization", "Bearer " + tokenOwnerA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].action").value("VIEW_PROFILE"));

        mvc.perform(delete("/api/v1/customers/" + customerId + "/purge")
                        .header("Authorization", "Bearer " + tokenOwnerA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(customerId))
                .andExpect(jsonPath("$.purged").value(true))
                .andExpect(jsonPath("$.auditLogId").isNotEmpty());

        mvc.perform(get("/api/v1/customers/" + customerId)
                        .header("Authorization", "Bearer " + tokenOwnerA))
                .andExpect(status().isNotFound());

        String postPurgeAudit = mvc.perform(get("/api/v1/customers/" + customerId + "/pii-audit")
                        .header("Authorization", "Bearer " + tokenOwnerA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].action").value("ERASURE_PURGE"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(postPurgeAudit)
                .doesNotContain("trang.le@pdpa.vn")
                .doesNotContain("0919888777");
    }

    private String createAndLoginUser(String email, UserRole role) throws Exception {
        users.saveAndFlush(new User(email, passwordEncoder.encode("TestPass123!"), "Test User", role));
        String resp = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("email", email, "password", "TestPass123!"))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return mapper.readTree(resp).path("accessToken").asText();
    }
}
