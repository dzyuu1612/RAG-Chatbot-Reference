package com.blueai.quota;

import com.blueai.auth.exception.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Private worker-only admission for KB indexing. No user id is accepted from the worker. */
@RestController
@RequestMapping("/api/v1/internal/documents/ai-quota")
public class WorkerQuotaController {
    private static final String DEVELOPMENT_WORKER_KEY = "local-worker-api-key-change-before-production";

    private final AiTokenQuotaService quota;
    private final boolean keyConfigured;
    private final byte[] expectedKeyDigest;

    public WorkerQuotaController(AiTokenQuotaService quota, @Value("${app.worker.api-key}") String key) {
        this.quota = quota;
        String normalized = key == null ? "" : key;
        this.keyConfigured = !normalized.isBlank() && !DEVELOPMENT_WORKER_KEY.equals(normalized);
        this.expectedKeyDigest = sha256(normalized);
    }

    public record Input(@Min(1) @Max(30000) long inputBound) { }
    public record Usage(@NotNull AiTokenQuotaService.Reservation reservation,
                        @Min(0) long promptTokens, String measurement) { }
    public record Release(@NotNull AiTokenQuotaService.Reservation reservation) { }

    @PostMapping("/reserve")
    AiTokenQuotaService.Reservation reserve(@RequestHeader(value = "X-Worker-Api-Key", required = false) String provided,
                                            @Valid @RequestBody Input input) {
        requireKey(provided);
        return quota.reserveWorkerEmbedding(input.inputBound());
    }

    @PostMapping("/confirm")
    void confirm(@RequestHeader(value = "X-Worker-Api-Key", required = false) String provided,
                 @Valid @RequestBody Usage usage) {
        requireKey(provided);
        quota.confirmWorkerEmbedding(usage.reservation(), usage.promptTokens(), usage.measurement());
    }

    @PostMapping("/release")
    void release(@RequestHeader(value = "X-Worker-Api-Key", required = false) String provided,
                 @Valid @RequestBody Release release) {
        requireKey(provided);
        quota.release(release.reservation());
    }

    private void requireKey(String provided) {
        if (!keyConfigured) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "WORKER_API_KEY_NOT_CONFIGURED", "Worker authentication is not configured.");
        }
        byte[] providedDigest = sha256(provided == null ? "" : provided);
        if (provided == null || provided.isBlank() || !MessageDigest.isEqual(expectedKeyDigest, providedDigest)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_WORKER_API_KEY", "Worker API key is invalid.");
        }
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }
}
