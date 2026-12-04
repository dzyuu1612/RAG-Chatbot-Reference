package com.blueai.controller.quota;

import com.blueai.model.auth.User;
import com.blueai.model.auth.UserRole;
import com.blueai.repository.auth.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import java.util.Map;
import java.util.UUID;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.blueai.service.quota.AiTokenQuotaService;

@SpringBootTest(properties={"app.ai-quota.enabled=true", "spring.datasource.url=jdbc:h2:mem:token-api;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AiQuotaApiIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired ObjectMapper mapper;
    @Autowired AiTokenQuotaService quota;

    @Test void quotaIsPrivatePerCallerAndReadDoesNotStartAWindow() throws Exception {
        mvc.perform(get("/api/v1/auth/ai-quota")).andExpect(status().isUnauthorized());
        for (UserRole role : UserRole.values()) {
            String email = UUID.randomUUID()+"@example.test";
            users.saveAndFlush(new User(email, encoder.encode("QA-Token-Password123!"), "Token QA", role));
            var response = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("email",email,"password","QA-Token-Password123!"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            String bearer = "Bearer "+mapper.readTree(response).get("accessToken").asText();
            mvc.perform(get("/api/v1/auth/ai-quota?userId=another-account").header("Authorization",bearer))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.enabled").value(true)).andExpect(jsonPath("$.fiveHour.used").value(0))
                .andExpect(jsonPath("$.fiveHour.resetsAt").isEmpty()).andExpect(jsonPath("$.weekly.limit").value(1000000));
        }
    }

    @Test void workerAccountingRequiresThePrivateWorkerCredential() throws Exception {
        mvc.perform(post("/api/v1/internal/documents/ai-quota/reserve").contentType(MediaType.APPLICATION_JSON)
            .content("{\"inputBound\":10}" )).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/internal/documents/ai-quota/reserve").header("X-Worker-Api-Key","wrong")
            .contentType(MediaType.APPLICATION_JSON).content("{\"inputBound\":10}" )).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/internal/documents/ai-quota/reserve").header("X-Worker-Api-Key","test-worker-api-key-for-integration-tests")
            .contentType(MediaType.APPLICATION_JSON).content("{\"inputBound\":10}" ))
            .andExpect(status().isOk()).andExpect(jsonPath("$.id").isNotEmpty());
    }

    @Test void workerConfirmAcceptsSystemEmbeddingOnlyAndRejectsUserCompletionReservations() throws Exception {
        User user = users.saveAndFlush(new User(
                UUID.randomUUID() + "@worker-guard.test",
                encoder.encode("QA-Token-Password123!"),
                "Worker Guard QA",
                UserRole.ADMIN
        ));
        AiTokenQuotaService.Reservation userReservation;
        try (var ignored = com.blueai.model.quota.AiUsageActor.forOwner(user.getId(), "COMPLETION")) {
            userReservation = quota.reserve("COMPLETION", 150, 50);
        }

        // Worker endpoint cannot settle a user's COMPLETION reservation
        mvc.perform(post("/api/v1/internal/documents/ai-quota/confirm")
                        .header("X-Worker-Api-Key", "test-worker-api-key-for-integration-tests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "reservation", userReservation,
                                "promptTokens", 5,
                                "measurement", "COUNT_TOKENS"
                        ))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WORKER_EMBEDDING_RESERVATION_REQUIRED"));

        // Worker endpoint settles its own unattributed EMBEDDING reservation cleanly
        String reservedJson = mvc.perform(post("/api/v1/internal/documents/ai-quota/reserve")
                        .header("X-Worker-Api-Key", "test-worker-api-key-for-integration-tests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"inputBound\":40}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        var workerReservation = mapper.readValue(reservedJson, AiTokenQuotaService.Reservation.class);

        mvc.perform(post("/api/v1/internal/documents/ai-quota/confirm")
                        .header("X-Worker-Api-Key", "test-worker-api-key-for-integration-tests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "reservation", workerReservation,
                                "promptTokens", 12,
                                "measurement", "COUNT_TOKENS"
                        ))))
                .andExpect(status().isOk());
    }
}
