package com.blueai.controller.customer;

import com.blueai.model.auth.User;
import com.blueai.model.auth.UserRole;
import com.blueai.repository.auth.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class CustomerExternalAndEmbedIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private String jwtToken;

    @BeforeEach
    void setUp() throws Exception {
        String email = "ext-owner-" + UUID.randomUUID() + "@example.test";
        users.saveAndFlush(new User(email, passwordEncoder.encode("TestPass123!"), "External Owner", UserRole.ADMIN));
        String loginResp = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("email", email, "password", "TestPass123!"))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        jwtToken = mapper.readTree(loginResp).path("accessToken").asText();
    }

    @Test
    void ingestsSingleAndBatchExternalCustomersWithApiKeyAndOriginChecks() throws Exception {
        JsonNode createdKey = createKey("ERP Sync", "https://erp.partner.test", true);
        String rawApiKey = createdKey.path("rawApiKey").asText();

        // 1. Missing or wrong API key -> 401
        mvc.perform(post("/api/v1/external/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalId\":\"erp-1\",\"email\":\"a@b.com\"}"))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/api/v1/external/customers")
                        .header("X-Customer-Api-Key", "bai_cust_invalid_secret")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalId\":\"erp-1\",\"email\":\"a@b.com\"}"))
                .andExpect(status().isUnauthorized());

        // 2. Disallowed Origin -> 403
        mvc.perform(post("/api/v1/external/customers")
                        .header("X-Customer-Api-Key", rawApiKey)
                        .header("Origin", "https://malicious.example")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalId\":\"erp-1\",\"email\":\"a@b.com\"}"))
                .andExpect(status().isForbidden());

        // 3. Single ingestion with X-Customer-Api-Key
        mvc.perform(post("/api/v1/external/customers")
                        .header("X-Customer-Api-Key", rawApiKey)
                        .header("Origin", "https://erp.partner.test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "externalId", "erp-cust-01",
                                "fullName", "Đỗ Quang Huy",
                                "email", "huy.do@enterprise.vn",
                                "phone", "0988111222",
                                "company", "Enterprise VN",
                                "country", "Vietnam",
                                "tags", List.of("erp", "priority"),
                                "customAttributes", Map.of("crmTier", "PLATINUM")
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.externalId").value("erp-cust-01"))
                .andExpect(jsonPath("$.leadStatus").value("QUALIFIED"))
                .andExpect(jsonPath("$.sourceChannel").value("EXTERNAL_API"))
                .andExpect(jsonPath("$.customAttributes.crmTier").value("PLATINUM"));

        // 4. Batch ingestion (1 update + 1 create) using Authorization: Bearer bai_cust_...
        mvc.perform(post("/api/v1/external/customers/batch")
                        .header("Authorization", "Bearer " + rawApiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "items", List.of(
                                        Map.of(
                                                "externalId", "erp-cust-01",
                                                "company", "Enterprise VN Group",
                                                "notes", "Updated from nightly batch"
                                        ),
                                        Map.of(
                                                "externalId", "erp-cust-02",
                                                "fullName", "Kenji Sato",
                                                "email", "kenji@tokyo-corp.jp",
                                                "country", "Japan",
                                                "sourceChannel", "HUBCORE"
                                        )
                                )
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processed").value(2))
                .andExpect(jsonPath("$.created").value(1))
                .andExpect(jsonPath("$.updated").value(1));

        // 5. Fetch by externalId
        mvc.perform(get("/api/v1/external/customers/erp-cust-01")
                        .header("X-Customer-Api-Key", rawApiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.company").value("Enterprise VN Group"))
                .andExpect(jsonPath("$.notes").value("Updated from nightly batch"));
    }

    @Test
    void enforcesCorsCollectAndTokenProtectedProfileOnWebsiteEmbedEndpoints() throws Exception {
        JsonNode captureOnlyKey = createKey("Landing Capture Only", "https://landing.partner.test", false);
        String capturePubKey = captureOnlyKey.path("key").path("embedPublicKey").asText();
        String captureRawKey = captureOnlyKey.path("rawApiKey").asText();

        JsonNode fullEmbedKey = createKey("Partner Portal Profile", "https://portal.partner.test", true);
        String profilePubKey = fullEmbedKey.path("key").path("embedPublicKey").asText();
        String profileRawKey = fullEmbedKey.path("rawApiKey").asText();

        // 1. CORS preflight on embed endpoint succeeds
        mvc.perform(options("/api/v1/embed/customers/" + capturePubKey + "/collect")
                        .header("Origin", "https://landing.partner.test")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "Content-Type"))
                .andExpect(status().isOk())
                .andExpect(header().exists("Access-Control-Allow-Origin"));

        // 2. Public /customer-embed.js script endpoint works
        String jsContent = mvc.perform(get("/customer-embed.js"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(jsContent).contains("attachShadow").doesNotContain("innerHTML");

        // 3. Embed config endpoint returns safe config
        mvc.perform(get("/api/v1/embed/customers/" + capturePubKey + "/config")
                        .header("Origin", "https://landing.partner.test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.embedPublicKey").value(capturePubKey))
                .andExpect(jsonPath("$.allowEmbedRead").value(false));

        // 4. Embed collect captures visitor + extracts inquiry details
        mvc.perform(post("/api/v1/embed/customers/" + profilePubKey + "/collect")
                        .header("Origin", "https://portal.partner.test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "externalId", "portal-member-77",
                                "fullName", "Vũ Minh Châu",
                                "email", "chau.vu@portal.vn",
                                "phone", "0933 222 111",
                                "message", "Cần tư vấn gói eSIM đi Hàn Quốc 5 ngày",
                                "sourceUrl", "https://portal.partner.test/esim-korea"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(true))
                .andExpect(jsonPath("$.leadStatus").value("QUALIFIED"))
                .andExpect(jsonPath("$.sourceChannel").value("CUSTOMER_EMBED"));

        // 5. Profile endpoint blocks when allowEmbedRead=false even with valid key
        mvc.perform(get("/api/v1/embed/customers/" + capturePubKey + "/profile")
                        .param("externalId", "portal-member-77")
                        .header("Origin", "https://landing.partner.test")
                        .header("X-Customer-Api-Key", captureRawKey))
                .andExpect(status().isForbidden());

        // 6. Profile endpoint blocks anonymous scraping (missing or wrong token) when allowEmbedRead=true
        mvc.perform(get("/api/v1/embed/customers/" + profilePubKey + "/profile")
                        .param("externalId", "portal-member-77")
                        .header("Origin", "https://portal.partner.test"))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/v1/embed/customers/" + profilePubKey + "/profile")
                        .param("externalId", "portal-member-77")
                        .param("apiToken", "bai_cust_wrong_token")
                        .header("Origin", "https://portal.partner.test"))
                .andExpect(status().isUnauthorized());

        // 7. Profile endpoint succeeds with allowEmbedRead=true + valid apiToken or X-Customer-Api-Key
        mvc.perform(get("/api/v1/embed/customers/" + profilePubKey + "/profile")
                        .param("externalId", "portal-member-77")
                        .param("apiToken", profileRawKey)
                        .header("Origin", "https://portal.partner.test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.externalId").value("portal-member-77"))
                .andExpect(jsonPath("$.fullName").value("Vũ Minh Châu"))
                .andExpect(jsonPath("$.email").value("chau.vu@portal.vn"))
                .andExpect(jsonPath("$.country").value("South Korea"));
    }

    private JsonNode createKey(String name, String allowedOrigins, boolean allowEmbedRead) throws Exception {
        String body = mvc.perform(post("/api/v1/customers/keys")
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "name", name,
                                "allowedOrigins", allowedOrigins,
                                "allowEmbedRead", allowEmbedRead
                        ))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return mapper.readTree(body);
    }
}
