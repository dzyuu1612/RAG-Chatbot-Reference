package com.blueai.service.task;

import com.blueai.config.auth.ApiException;
import com.blueai.config.task.AiTaskProperties;
import com.blueai.config.task.AiTaskException;
import com.blueai.config.rag.chat.RagChatProperties;
import com.blueai.model.quota.AiUsageActor;
import com.blueai.service.quota.AiTokenQuotaService;
import com.blueai.service.system.GeminiUsageService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.annotation.PreDestroy;

import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.util.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/** Configured provider adapters with bounded bodies and abortable deadline enforcement. */
@Component
@EnableConfigurationProperties(AiTaskProperties.class)
public class ConfiguredAiProviders implements AiCompletionProvider, AiRetrievalProvider {
    private static final Logger LOG = LoggerFactory.getLogger(ConfiguredAiProviders.class);
    private static final int MAX_PROVIDER_RESPONSE = 32 * 1024;
    private static final Semaphore UPSTREAM_SLOTS = new Semaphore(32);
    private static final ScheduledThreadPoolExecutor DEADLINES = newDeadlineScheduler();

    private final RagChatProperties config;
    private final ObjectMapper mapper;
    private final CloseableHttpClient httpClient;
    private final GeminiUsageService usageService;
    private final String workerApiKey;
    private final URI trustedWorkerOrigin;
    private AiTokenQuotaService tokenQuota;

    @Autowired(required = false)
    public void setTokenQuota(AiTokenQuotaService tokenQuota) {
        this.tokenQuota = tokenQuota;
    }

    public ConfiguredAiProviders(
            RagChatProperties config, ObjectMapper mapper, AiTaskProperties ignored) {
        this(config, mapper, ignored, null);
    }

    public ConfiguredAiProviders(
            RagChatProperties config,
            ObjectMapper mapper,
            AiTaskProperties ignored,
            GeminiUsageService usageService) {
        this(config, mapper, ignored, usageService, "", URI.create("http://127.0.0.1:8000"));
    }

    @Autowired
    public ConfiguredAiProviders(
            RagChatProperties config,
            ObjectMapper mapper,
            AiTaskProperties ignored,
            GeminiUsageService usageService,
            @Value("${app.worker.api-key:}") String workerApiKey,
            @Value("${app.rag.worker-origin:http://127.0.0.1:8000}") URI trustedWorkerOrigin) {
        this.config = config;
        this.mapper = mapper;
        this.usageService = usageService;
        this.workerApiKey = workerApiKey == null ? "" : workerApiKey;
        this.trustedWorkerOrigin = trustedWorkerOrigin;
        PoolingHttpClientConnectionManager manager =
                PoolingHttpClientConnectionManagerBuilder.create()
                        .setMaxConnTotal(32)
                        .setMaxConnPerRoute(16)
                        .build();
        this.httpClient =
                HttpClients.custom()
                        .setConnectionManager(manager)
                        .disableRedirectHandling()
                        .disableAutomaticRetries()
                        .build();
    }

    @PreDestroy
    public void closeHttpClient() throws java.io.IOException {
        httpClient.close();
        DEADLINES.shutdownNow();
    }

    @Override
    public String complete(
            String system, String input, List<Map<String, String>> history, Instant deadline) {
        if (!config.isLlmConfigured()) {
            throw new AiTaskException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "AI_PROVIDER_NOT_CONFIGURED",
                    "Configured AI provider is unavailable.");
        }
        if (!deadline.isAfter(Instant.now())) {
            throw deadlineExceeded();
        }
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", system));
        messages.addAll(history);
        messages.add(Map.of("role", "user", "content", input));
        String promptText = messages.stream()
                .map(m -> m.getOrDefault("role", "") + ":" + m.getOrDefault("content", ""))
                .collect(Collectors.joining("\n"));
        AiTokenQuotaService.Reservation reservation = reserveQuota(
                AiUsageActor.operationKind(),
                AiTokenQuotaService.inputBound(promptText),
                tokenQuota == null ? 0 : tokenQuota.maxOutputTokens()
        );
        Map<String, Object> payload;
        if (reservation != null) {
            payload = new LinkedHashMap<>();
            payload.put("model", config.getLlmModel());
            payload.put("messages", messages);
            payload.put("temperature", 0.0);
            payload.put("max_tokens", tokenQuota.maxOutputTokens());
            payload.put("operation_id", reservation.id());
        } else {
            payload = Map.of(
                    "model", config.getLlmModel(),
                    "messages", messages,
                    "temperature", 0.0
            );
        }
        JsonNode response =
                post(
                        config.getLlmBaseUrl(),
                        config.getLlmChatPath(),
                        payload,
                        config.getLlmApiKey(),
                        deadline,
                        false,
                        reservation);
        JsonNode usage = response.path("usage");
        boolean hasValidUsage = usage.path("prompt_tokens").isIntegralNumber()
                && usage.path("completion_tokens").isIntegralNumber()
                && usage.path("total_tokens").isIntegralNumber()
                && usage.path("prompt_tokens").asLong() >= 0
                && usage.path("completion_tokens").asLong() >= 0
                && usage.path("total_tokens").asLong() >= usage.path("prompt_tokens").asLong()
                && usage.path("total_tokens").asLong() >= usage.path("completion_tokens").asLong();
        if (reservation != null && hasValidUsage) {
            try {
                tokenQuota.confirm(
                        reservation,
                        usage.path("prompt_tokens").asLong(),
                        usage.path("completion_tokens").asLong(),
                        usage.path("total_tokens").asLong()
                );
            } catch (DataAccessException | TransactionException exception) {
                LOG.warn("Could not confirm AI token quota reservation for completed AI task.", exception);
            }
        }
        if (!response.isObject()
                || !response.path("choices").isArray()
                || response.path("choices").isEmpty()) {
            throw invalid();
        }
        JsonNode content = response.path("choices").get(0).path("message").path("content");
        if (!content.isTextual()) throw invalid();
        if (usageService != null && hasValidUsage) {
            try {
                usageService.record(
                        response.path("model").asText(config.getLlmModel()),
                        usage.path("prompt_tokens").asLong(),
                        usage.path("completion_tokens").asLong(),
                        usage.path("total_tokens").asLong());
            } catch (DataAccessException | TransactionException exception) {
                LOG.warn(
                        "Could not persist Gemini token usage for a successful AI task completion.",
                        exception);
            }
        }
        return content.asText();
    }

    @Override
    public JsonNode search(String owner, String query, List<String> allowlist, Instant deadline) {
        if (!config.isRetrieverConfigured()) {
            throw new AiTaskException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "AI_RETRIEVAL_NOT_CONFIGURED",
                    "RAG retrieval is unavailable.");
        }
        if (!deadline.isAfter(Instant.now())) {
            throw deadlineExceeded();
        }
        AiUsageActor.Scope scope = AiUsageActor.current() == null
                ? AiUsageActor.forOwner(owner, "COMPLETION")
                : () -> { };
        try (scope) {
            AiTokenQuotaService.Reservation reservation = reserveQuota(
                    "EMBEDDING",
                    AiTokenQuotaService.inputBound(query == null ? "" : query),
                    0
            );
            JsonNode response =
                    post(
                            config.getRetrievalBaseUrl(),
                            config.getRetrievalSearchPath(),
                            Map.of(
                                    "userId",
                                    owner,
                                    "query",
                                    query,
                                    "limit",
                                    20,
                                    "allowedDocumentIds",
                                    allowlist),
                            null,
                            deadline,
                            true,
                            reservation);
            if (reservation != null && response.isObject()
                    && response.path("embeddingTokens").isIntegralNumber()
                    && response.path("embeddingTokens").asLong() >= 0) {
                long embTokens = response.path("embeddingTokens").asLong();
                try {
                    if ("COUNT_TOKENS".equals(response.path("embeddingCountMethod").asText())) {
                        tokenQuota.confirmCountedInput(reservation, embTokens);
                    } else {
                        tokenQuota.confirm(reservation, embTokens, 0L, embTokens);
                    }
                } catch (DataAccessException | TransactionException exception) {
                    LOG.warn("Could not confirm retrieval embedding quota reservation.", exception);
                }
            }
            if (!response.isObject()
                    || !response.path("matches").isArray()
                    || response.path("matches").size() > 20) throw invalid();
            Set<String> chunkIds = new HashSet<>();
            for (JsonNode match : response.path("matches")) {
                if (!match.isObject()
                        || !nonBlank(match.path("documentId"), 64)
                        || !nonBlank(match.path("chunkId"), 128)
                        || !nonBlank(match.path("content"), 6000)
                        || !nonBlank(match.path("filename"), 255)
                        || !chunkIds.add(match.path("chunkId").asText())) {
                    throw invalid();
                }
            }
            return response.path("matches");
        }
    }

    private AiTokenQuotaService.Reservation reserveQuota(String kind, long inputBound, int outputBound) {
        if (tokenQuota == null) {
            return null;
        }
        try {
            return tokenQuota.reserve(kind, inputBound, outputBound);
        } catch (ApiException exception) {
            throw new AiTaskException(exception.getStatus(), exception.getCode(), exception.getMessage());
        }
    }

    private void releaseQuota(AiTokenQuotaService.Reservation reservation) {
        if (tokenQuota == null || reservation == null) {
            return;
        }
        try {
            tokenQuota.release(reservation);
        } catch (RuntimeException exception) {
            LOG.warn("Could not release rejected AI token quota reservation.", exception);
        }
    }

    private JsonNode post(
            String base,
            String path,
            Object payload,
            String apiKey,
            Instant deadline,
            boolean retrieval,
            AiTokenQuotaService.Reservation reservation) {
        if (!UPSTREAM_SLOTS.tryAcquire()) {
            releaseQuota(reservation);
            throw new AiTaskException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "AI_PROVIDER_CAPACITY",
                    "AI provider capacity is temporarily full.");
        }
        HttpPost request = null;
        ScheduledFuture<?> cancellation = null;
        AtomicBoolean expired = new AtomicBoolean(false);
        try {
            long remainingMillis = Duration.between(Instant.now(), deadline).toMillis();
            if (remainingMillis <= 0) {
                releaseQuota(reservation);
                throw deadlineExceeded();
            }
            URI target = URI.create(base + path);
            request = new HttpPost(target);
            request.setHeader("Content-Type", ContentType.APPLICATION_JSON.getMimeType());
            if (apiKey != null) request.setHeader("Authorization", "Bearer " + apiKey);
            if (!workerApiKey.isBlank() && isWorkerOrigin(target)) {
                request.setHeader("X-Worker-Api-Key", workerApiKey);
            }
            request.setEntity(
                    new ByteArrayEntity(
                            mapper.writeValueAsBytes(payload), ContentType.APPLICATION_JSON));
            request.setConfig(
                    RequestConfig.custom()
                            .setConnectionRequestTimeout(Timeout.ofMilliseconds(remainingMillis))
                            .setConnectTimeout(
                                    Timeout.ofMilliseconds(Math.min(2000, remainingMillis)))
                            .setResponseTimeout(Timeout.ofMilliseconds(remainingMillis))
                            .build());

            HttpPost activeRequest = request;
            cancellation =
                    DEADLINES.schedule(
                            () -> {
                                expired.set(true);
                                activeRequest.cancel();
                            },
                            remainingMillis,
                            TimeUnit.MILLISECONDS);

            return httpClient.execute(
                    request,
                    response -> {
                        int status = response.getCode();
                        if (status < 200 || status >= 300) {
                            if (status == 429 || (status >= 400 && status < 500 && status != 408)) {
                                releaseQuota(reservation);
                            }
                            if (status == 429)
                                throw new AiTaskException(
                                        HttpStatus.TOO_MANY_REQUESTS,
                                        "AI_PROVIDER_RATE_LIMITED",
                                        "Configured AI upstream rate limit was reached.");
                            throw new AiTaskException(
                                    HttpStatus.BAD_GATEWAY,
                                    retrieval ? "AI_RETRIEVAL_FAILED" : "AI_PROVIDER_FAILED",
                                    "Configured AI upstream returned an unsuccessful status.");
                        }
                        HttpEntity entity = response.getEntity();
                        if (entity == null) throw invalid();
                        try (InputStream body = entity.getContent()) {
                            byte[] bytes = body.readNBytes(MAX_PROVIDER_RESPONSE + 1);
                            if (bytes.length > MAX_PROVIDER_RESPONSE) throw invalid();
                            if (expired.get() || Instant.now().isAfter(deadline))
                                throw deadlineExceeded();
                            return mapper.readTree(bytes);
                        }
                    });
        } catch (AiTaskException exception) {
            throw exception;
        } catch (Exception exception) {
            if (expired.get() || Instant.now().isAfter(deadline)) throw deadlineExceeded();
            throw new AiTaskException(
                    HttpStatus.BAD_GATEWAY,
                    retrieval ? "AI_RETRIEVAL_FAILED" : "AI_PROVIDER_FAILED",
                    "Configured AI upstream request failed.");
        } finally {
            if (cancellation != null) cancellation.cancel(false);
            if (request != null) request.cancel();
            UPSTREAM_SLOTS.release();
        }
    }

    private boolean isWorkerOrigin(URI target) {
        if (target == null || trustedWorkerOrigin == null) return false;
        String scheme = target.getScheme();
        return ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                && scheme.equalsIgnoreCase(trustedWorkerOrigin.getScheme())
                && target.getUserInfo() == null && trustedWorkerOrigin.getUserInfo() == null
                && target.getHost() != null && target.getHost().equalsIgnoreCase(trustedWorkerOrigin.getHost())
                && effectivePort(target) == effectivePort(trustedWorkerOrigin);
    }

    private int effectivePort(URI uri) {
        if (uri.getPort() != -1) return uri.getPort();
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private boolean nonBlank(JsonNode value, int max) {
        return value.isTextual() && !value.asText().isBlank() && value.asText().length() <= max;
    }

    private static ScheduledThreadPoolExecutor newDeadlineScheduler() {
        ScheduledThreadPoolExecutor scheduler =
                new ScheduledThreadPoolExecutor(
                        1,
                        runnable -> {
                            Thread thread = new Thread(runnable, "ai-task-deadline");
                            thread.setDaemon(true);
                            return thread;
                        });
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }

    private AiTaskException deadlineExceeded() {
        return new AiTaskException(
                HttpStatus.GATEWAY_TIMEOUT,
                "AI_TASK_DEADLINE_EXCEEDED",
                "AI task deadline was exceeded.");
    }

    private AiTaskException invalid() {
        return new AiTaskException(
                HttpStatus.BAD_GATEWAY,
                "AI_INVALID_OUTPUT",
                "AI provider returned output that failed validation.");
    }
}
