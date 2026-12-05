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

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String jwtToken;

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

        // 2. Disallowed Origin or "null" Origin -> 403
        mvc.perform(post("/api/v1/external/customers")
                        .header("X-Customer-Api-Key", rawApiKey)
                        .header("Origin", "https://malicious.example")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalId\":\"erp-1\",\"email\":\"a@b.com\"}"))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/external/customers")
                        .header("X-Customer-Api-Key", rawApiKey)
                        .header("Origin", "null")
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
    void enforcesScopedViewerTokenRejectsMasterKeyAndEnforcesStrictOriginOnEmbedEndpoints() throws Exception {
        JsonNode captureOnlyKey = createKey("Landing Capture Only", "https://landing.partner.test", false);
        String captureKeyId = captureOnlyKey.path("key").path("id").asText();
        String capturePubKey = captureOnlyKey.path("key").path("embedPublicKey").asText();
        String captureRawKey = captureOnlyKey.path("rawApiKey").asText();

        JsonNode fullEmbedKey = createKey("Partner Portal Profile", "https://portal.partner.test", true);
        String profileKeyId = fullEmbedKey.path("key").path("id").asText();
        String profilePubKey = fullEmbedKey.path("key").path("embedPublicKey").asText();
        String profileRawKey = fullEmbedKey.path("rawApiKey").asText();

        // 1. CORS preflight on embed profile allows X-Embed-Viewer-Token
        mvc.perform(options("/api/v1/embed/customers/" + profilePubKey + "/profile")
                        .header("Origin", "https://portal.partner.test")
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "X-Embed-Viewer-Token"))
                .andExpect(status().isOk())
                .andExpect(header().exists("Access-Control-Allow-Origin"))
                .andExpect(header().string("Access-Control-Allow-Headers", org.hamcrest.Matchers.containsString("X-Embed-Viewer-Token")));

        // 2. Public /customer-embed.js serves authoritative script with X-Embed-Viewer-Token and zero master API key headers
        String jsContent = mvc.perform(get("/customer-embed.js"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cross-Origin-Resource-Policy", "cross-origin"))
                .andExpect(header().string("Cache-Control", "public, max-age=300, stale-while-revalidate=60"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(jsContent)
                .contains("attachShadow", "X-Embed-Viewer-Token", "viewerToken")
                .doesNotContain("innerHTML", "X-Customer-Api-Key", "apiToken");

        // 3. Strict Origin enforcement on /api/v1/embed/customers/** when allowedOrigins is configured:
        //    missing Origin, blank Origin, and "null" Origin are ALL rejected with 403!
        mvc.perform(get("/api/v1/embed/customers/" + capturePubKey + "/config"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/embed/customers/" + capturePubKey + "/config")
                        .header("Origin", "   "))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/embed/customers/" + capturePubKey + "/config")
                        .header("Origin", "null"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/embed/customers/" + profilePubKey + "/collect")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"no-origin@portal.vn\"}"))
                .andExpect(status().isForbidden());

        // Valid Origin succeeds on /config
        mvc.perform(get("/api/v1/embed/customers/" + capturePubKey + "/config")
                        .header("Origin", "https://landing.partner.test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.embedPublicKey").value(capturePubKey))
                .andExpect(jsonPath("$.allowEmbedRead").value(false));

        // 4. Embed collect captures visitor + second customer for cross-scope check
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

        mvc.perform(post("/api/v1/external/customers")
                        .header("X-Customer-Api-Key", profileRawKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "externalId", "portal-member-88",
                                "fullName", "Lê Thanh Tùng",
                                "email", "tung.le@portal.vn"
                        ))))
                .andExpect(status().isOk());

        // 5. Minting viewer token fails with 403 when allowEmbedRead=false
        mvc.perform(post("/api/v1/customers/keys/" + captureKeyId + "/viewer-token")
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("externalId", "portal-member-77", "ttlSeconds", 300))))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/external/customers/portal-member-77/viewer-token")
                        .header("X-Customer-Api-Key", captureRawKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ttlSeconds\":300}"))
                .andExpect(status().isForbidden());

        // 6. CRIT-01: Master bai_cust_* API keys are REJECTED everywhere on /profile (headers & query params)!
        mvc.perform(get("/api/v1/embed/customers/" + profilePubKey + "/profile")
                        .param("externalId", "portal-member-77")
                        .header("Origin", "https://portal.partner.test"))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/v1/embed/customers/" + profilePubKey + "/profile")
                        .param("externalId", "portal-member-77")
                        .param("apiToken", profileRawKey)
                        .header("Origin", "https://portal.partner.test"))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/v1/embed/customers/" + profilePubKey + "/profile")
                        .param("externalId", "portal-member-77")
                        .param("token", profileRawKey)
                        .header("Origin", "https://portal.partner.test"))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/v1/embed/customers/" + profilePubKey + "/profile")
                        .param("externalId", "portal-member-77")
                        .header("Origin", "https://portal.partner.test")
                        .header("X-Customer-Api-Key", profileRawKey))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/v1/embed/customers/" + profilePubKey + "/profile")
                        .param("externalId", "portal-member-77")
                        .header("Origin", "https://portal.partner.test")
                        .header("Authorization", "Bearer " + profileRawKey))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/v1/embed/customers/" + profilePubKey + "/profile")
                        .param("externalId", "portal-member-77")
                        .header("Origin", "https://portal.partner.test")
                        .header("X-Embed-Viewer-Token", profileRawKey))
                .andExpect(status().isUnauthorized());

        // 7. Mint short-lived viewer token via Owner JWT endpoint -> succeeds ONLY for bound externalId
        JsonNode ownerViewerResp = mapper.readTree(mvc.perform(post("/api/v1/customers/keys/" + profileKeyId + "/viewer-token")
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("externalId", "portal-member-77", "ttlSeconds", 300))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.embedPublicKey").value(profilePubKey))
                .andExpect(jsonPath("$.externalId").value("portal-member-77"))
                .andReturn()
                .getResponse()
                .getContentAsString());
        String ownerMintedToken = ownerViewerResp.path("viewerToken").asText();
        assertThat(ownerMintedToken).startsWith("vtok1.");

        mvc.perform(get("/api/v1/embed/customers/" + profilePubKey + "/profile")
                        .param("externalId", "portal-member-77")
                        .header("Origin", "https://portal.partner.test")
                        .header("X-Embed-Viewer-Token", ownerMintedToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.externalId").value("portal-member-77"))
                .andExpect(jsonPath("$.fullName").value("Vũ Minh Châu"))
                .andExpect(jsonPath("$.email").value("chau.vu@portal.vn"))
                .andExpect(jsonPath("$.country").value("South Korea"));

        // Mismatched externalId with valid viewer token -> 403 Forbidden (cannot enumerate other customers!)
        mvc.perform(get("/api/v1/embed/customers/" + profilePubKey + "/profile")
                        .param("externalId", "portal-member-88")
                        .header("Origin", "https://portal.partner.test")
                        .header("X-Embed-Viewer-Token", ownerMintedToken))
                .andExpect(status().isForbidden());

        // Passing vtok1.* in query string instead of X-Embed-Viewer-Token header -> 401 Unauthorized
        mvc.perform(get("/api/v1/embed/customers/" + profilePubKey + "/profile")
                        .param("externalId", "portal-member-77")
                        .param("token", ownerMintedToken)
                        .header("Origin", "https://portal.partner.test"))
                .andExpect(status().isUnauthorized());

        // 8. Mint short-lived viewer token via Partner Backend X-Customer-Api-Key endpoint -> succeeds for portal-member-88
        JsonNode partnerViewerResp = mapper.readTree(mvc.perform(post("/api/v1/external/customers/portal-member-88/viewer-token")
                        .header("X-Customer-Api-Key", profileRawKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ttlSeconds\":180}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.embedPublicKey").value(profilePubKey))
                .andExpect(jsonPath("$.externalId").value("portal-member-88"))
                .andReturn()
                .getResponse()
                .getContentAsString());
        String partnerMintedToken = partnerViewerResp.path("viewerToken").asText();
        assertThat(partnerMintedToken).startsWith("vtok1.");

        mvc.perform(get("/api/v1/embed/customers/" + profilePubKey + "/profile")
                        .param("externalId", "portal-member-88")
                        .header("Origin", "https://portal.partner.test")
                        .header("X-Embed-Viewer-Token", partnerMintedToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value("Lê Thanh Tùng"));
    }

    @Test
    void preventsUnauthenticatedCollectFromOverwritingVerifiedFieldsAndBoundsCustomAttributes() throws Exception {
        JsonNode keyNode = createKey("Trust Tiering Key", "https://shop.partner.test", true);
        String pubKey = keyNode.path("key").path("embedPublicKey").asText();
        String rawApiKey = keyNode.path("rawApiKey").asText();

        // 1. Authenticated ERP ingestion establishes verified customer record (with country left blank)
        mvc.perform(post("/api/v1/external/customers")
                        .header("X-Customer-Api-Key", rawApiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "externalId", "VIP-ERP-01",
                                "fullName", "Nguyễn Hoàng Minh",
                                "email", "minh.verified@corp.vn",
                                "phone", "0901234567",
                                "company", "Verified Corp",
                                "notes", "Khách hàng hợp đồng năm - không ghi đè",
                                "customAttributes", Map.of("crmTier", "ENTERPRISE")
                        ))))
                .andExpect(status().isOk());

        // 2. Unauthenticated /collect matches by email and tries to overwrite fullName, phone, externalId, notes, crmTier
        mvc.perform(post("/api/v1/embed/customers/" + pubKey + "/collect")
                        .header("Origin", "https://shop.partner.test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "externalId", "SPOOFED-EXT-999",
                                "fullName", "Attacker Overwrite Name",
                                "email", "minh.verified@corp.vn",
                                "phone", "0999888777",
                                "country", "Japan",
                                "notes", "Spoofed notes from public form",
                                "message", "Tư vấn thêm gói đi Nhật",
                                "customAttributes", Map.of("crmTier", "FREE", "landingPage", "promo-jp")
                        ))))
                .andExpect(status().isOk());

        // 3. Verified fields remain intact; blank field (country), new attribute (landingPage), and interaction count update
        mvc.perform(get("/api/v1/external/customers/VIP-ERP-01")
                        .header("X-Customer-Api-Key", rawApiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.externalId").value("VIP-ERP-01"))
                .andExpect(jsonPath("$.fullName").value("Nguyễn Hoàng Minh"))
                .andExpect(jsonPath("$.email").value("minh.verified@corp.vn"))
                .andExpect(jsonPath("$.phone").value("0901234567"))
                .andExpect(jsonPath("$.notes").value("Khách hàng hợp đồng năm - không ghi đè"))
                .andExpect(jsonPath("$.country").value("Japan"))
                .andExpect(jsonPath("$.customAttributes.crmTier").value("ENTERPRISE"))
                .andExpect(jsonPath("$.customAttributes.landingPage").value("promo-jp"))
                .andExpect(jsonPath("$.messageCount").value(1));

        // 4. Oversized customAttributes (> 16 KB) is rejected with 400 Bad Request
        String oversizedBlob = "x".repeat(17_000);
        mvc.perform(post("/api/v1/embed/customers/" + pubKey + "/collect")
                        .header("Origin", "https://shop.partner.test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "email", "large@corp.vn",
                                "customAttributes", Map.of("huge", oversizedBlob)
                        ))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void enforcesRateLimitsWithRetryAfterOnEmbedCollectAndExternalBatchEndpoints() throws Exception {
        JsonNode keyNode = createKey("Rate Limit Test Key", "https://ratelimit.partner.test", false);
        String pubKey = keyNode.path("key").path("embedPublicKey").asText();
        String rawApiKey = keyNode.path("rawApiKey").asText();

        // 1. /api/v1/embed/customers/{key}/collect enforces 15/min per IP -> 16th request returns 429 + Retry-After
        String collectIp = "203.0.113.77";
        for (int i = 1; i <= 15; i++) {
            final int idx = i;
            mvc.perform(post("/api/v1/embed/customers/" + pubKey + "/collect")
                            .with(req -> {
                                req.setRemoteAddr(collectIp);
                                return req;
                            })
                            .header("Origin", "https://ratelimit.partner.test")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"lead" + idx + "@ratelimit.test\",\"message\":\"Ping\"}"))
                    .andExpect(status().isOk());
        }

        mvc.perform(post("/api/v1/embed/customers/" + pubKey + "/collect")
                        .with(req -> {
                            req.setRemoteAddr(collectIp);
                            return req;
                        })
                        .header("Origin", "https://ratelimit.partner.test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"lead16@ratelimit.test\",\"message\":\"Blocked\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));

        // 2. /api/v1/external/customers/batch enforces 20/min per key/IP -> 21st request returns 429 + Retry-After
        String batchIp = "203.0.113.88";
        String batchBody = mapper.writeValueAsString(Map.of(
                "items", List.of(Map.of("externalId", "batch-rl-1", "email", "batch@ratelimit.test"))
        ));
        for (int i = 1; i <= 20; i++) {
            mvc.perform(post("/api/v1/external/customers/batch")
                            .with(req -> {
                                req.setRemoteAddr(batchIp);
                                return req;
                            })
                            .header("X-Customer-Api-Key", rawApiKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(batchBody))
                    .andExpect(status().isOk());
        }

        mvc.perform(post("/api/v1/external/customers/batch")
                        .with(req -> {
                            req.setRemoteAddr(batchIp);
                            return req;
                        })
                        .header("X-Customer-Api-Key", rawApiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(batchBody))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
    }

    @Test
    void debouncesKeyLastUsedAtUpdatesWithinSixtySecondsOnAuthenticateAndViewerToken() throws Exception {
        JsonNode created = createKey("Debounced Key", "https://debounce.partner.test", true);
        String keyId = created.path("key").path("id").asText();
        String pubKey = created.path("key").path("embedPublicKey").asText();
        String rawApiKey = created.path("rawApiKey").asText();
        assertThat(created.path("key").path("lastUsedAt").asText(null)).isNull();

        // First S2S call sets lastUsedAt -> T0
        mvc.perform(post("/api/v1/external/customers")
                        .header("X-Customer-Api-Key", rawApiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "externalId", "deb-cust-1",
                                "fullName", "Nguyễn Thảo",
                                "email", "thao@debounce.test"
                        ))))
                .andExpect(status().isOk());

        String firstTouchedAt = findKeyLastUsedAt(keyId);
        assertThat(firstTouchedAt).isNotBlank();

        // Subsequent S2S reads and embed /profile reads within 60s do NOT update lastUsedAt
        Thread.sleep(25);
        mvc.perform(get("/api/v1/external/customers/deb-cust-1")
                        .header("X-Customer-Api-Key", rawApiKey))
                .andExpect(status().isOk());

        JsonNode minted = mapper.readTree(mvc.perform(post("/api/v1/customers/keys/" + keyId + "/viewer-token")
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalId\":\"deb-cust-1\",\"ttlSeconds\":300}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());

        mvc.perform(get("/api/v1/embed/customers/" + pubKey + "/profile")
                        .param("externalId", "deb-cust-1")
                        .header("Origin", "https://debounce.partner.test")
                        .header("X-Embed-Viewer-Token", minted.path("viewerToken").asText()))
                .andExpect(status().isOk());

        assertThat(findKeyLastUsedAt(keyId)).isEqualTo(firstTouchedAt);
    }

    private String findKeyLastUsedAt(String keyId) throws Exception {
        JsonNode keys = mapper.readTree(mvc.perform(get("/api/v1/customers/keys")
                        .header("Authorization", "Bearer " + jwtToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        for (JsonNode k : keys) {
            if (keyId.equals(k.path("id").asText())) {
                return k.path("lastUsedAt").asText(null);
            }
        }
        return null;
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
