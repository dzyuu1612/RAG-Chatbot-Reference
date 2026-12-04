package com.blueai.service.rag.chat;

import com.blueai.config.auth.ApiException;
import com.blueai.config.rag.chat.RagChatProperties;
import com.blueai.service.system.GeminiUsageService;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.beans.factory.annotation.Value;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.UncheckedIOException;
import java.net.URI;
import java.util.List;
import com.blueai.model.rag.chat.LlmChatMessage;

/** Shared LLM transport for answers and background conversation summarization. */
@Service
public class RagCompletionClient {

    private static final Logger LOG = LoggerFactory.getLogger(RagCompletionClient.class);
    private static final int MIN_JSON_OUTPUT_TOKENS = 1;
    private static final int MAX_JSON_OUTPUT_TOKENS = 8192;

    private final RagChatProperties properties;
    private final RagRestClientFactory restClientFactory;
    private final GeminiUsageService usageService;
    private final String workerApiKey;
    private final URI trustedWorkerOrigin;
    private com.blueai.service.quota.AiTokenQuotaService tokenQuota;

    @org.springframework.beans.factory.annotation.Autowired
    public void setTokenQuota(com.blueai.service.quota.AiTokenQuotaService tokenQuota) {
        this.tokenQuota = tokenQuota;
    }

    public RagCompletionClient(RagChatProperties properties, RagRestClientFactory restClientFactory,
                               GeminiUsageService usageService,
                               @Value("${app.worker.api-key}") String workerApiKey,
                               @Value("${app.rag.worker-origin:http://127.0.0.1:8000}") URI trustedWorkerOrigin) {
        this.properties = properties;
        this.restClientFactory = restClientFactory;
        this.usageService = usageService;
        this.workerApiKey = workerApiKey;
        this.trustedWorkerOrigin = trustedWorkerOrigin;
    }

    public String complete(List<LlmChatMessage> messages) {
        return executeCompletion(messages, 0.2, null, null);
    }

    public String completeJson(List<LlmChatMessage> messages, int maxOutputTokens) {
        int bounded = Math.max(MIN_JSON_OUTPUT_TOKENS, Math.min(MAX_JSON_OUTPUT_TOKENS, maxOutputTokens));
        if (tokenQuota != null) {
            bounded = Math.max(MIN_JSON_OUTPUT_TOKENS, Math.min(bounded, tokenQuota.maxOutputTokens()));
        }
        return executeCompletion(messages, 0.0, bounded, new ResponseFormat("json_object"));
    }

    private String executeCompletion(List<LlmChatMessage> messages, double temperature,
                                     Integer explicitMaxTokens, ResponseFormat responseFormat) {
        if (!properties.isLlmConfigured()) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "LLM_NOT_CONFIGURED",
                    "LLM is not configured. Set APP_LLM_BASE_URL, APP_LLM_API_KEY, and APP_LLM_MODEL first."
            );
        }

        int quotaOutputBound = tokenQuota == null ? 0
                : (explicitMaxTokens != null ? explicitMaxTokens : tokenQuota.maxOutputTokens());
        var reservation = tokenQuota == null ? null : tokenQuota.reserve(com.blueai.model.quota.AiUsageActor.operationKind(),
                com.blueai.service.quota.AiTokenQuotaService.inputBound(messages.stream()
                        .map(message -> message.role() + ":" + message.content()).collect(java.util.stream.Collectors.joining("\n"))),
                quotaOutputBound);
        // An ambiguous provider timeout must not silently replay potentially paid work.
        int maxAttempts = reservation == null ? properties.getLlmMaxAttempts() : 1;
        Integer requestMaxTokens = explicitMaxTokens != null
                ? explicitMaxTokens
                : (reservation == null ? null : tokenQuota.maxOutputTokens());

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                RestClient client = restClientFactory.create()
                        .baseUrl(properties.getLlmBaseUrl())
                        .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + properties.getLlmApiKey())
                        .requestInterceptor((request, body, execution) -> {
                            if (isWorkerOrigin(request.getURI())) {
                                request.getHeaders().set("X-Worker-Api-Key", workerApiKey);
                            }
                            return execution.execute(request, body);
                        })
                        .build();
                LlmResponse response = client
                    .post()
                    .uri(properties.getLlmChatPath())
                    .body(new LlmRequest(properties.getLlmModel(), messages, temperature,
                            requestMaxTokens,
                            reservation == null ? null : reservation.id(),
                            responseFormat))
                    .retrieve()
                    .body(LlmResponse.class);

                if (reservation != null && response != null && response.usage() != null && response.usage().isComplete()) {
                    tokenQuota.confirm(reservation, response.usage().promptTokens(), response.usage().completionTokens(), response.usage().totalTokens());
                }
                if (response == null || response.choices() == null || response.choices().isEmpty()
                        || response.choices().getFirst().message() == null
                        || response.choices().getFirst().message().content() == null
                        || response.choices().getFirst().message().content().isBlank()) {
                    throw new ApiException(
                            HttpStatus.BAD_GATEWAY,
                            "LLM_INVALID_RESPONSE",
                            "LLM returned an empty response."
                    );
                }
                if (response.usage() != null && response.usage().isComplete()) {
                    try {
                        usageService.record(response.model() == null ? properties.getLlmModel() : response.model(),
                                response.usage().promptTokens(), response.usage().completionTokens(),
                                response.usage().totalTokens());
                    } catch (DataAccessException exception) {
                        LOG.warn("Could not persist Gemini token usage for a successful completion.", exception);
                    }
                }
                return response.choices().getFirst().message().content().trim();
            } catch (RestClientException | UncheckedIOException exception) {
                if (reservation != null && exception instanceof RestClientResponseException rejected
                        && (rejected.getStatusCode().value() == 429
                        || (rejected.getStatusCode().is4xxClientError() && rejected.getStatusCode().value() != 408))) {
                    tokenQuota.release(reservation);
                }
                if (exception instanceof RestClientResponseException limited
                        && limited.getStatusCode().value() == 429) {
                    throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_PROVIDER_RATE_LIMITED",
                            "Nhà cung cấp AI đang giới hạn lượt dùng chung. Vui lòng thử lại sau.", 60L);
                }
                if (attempt >= maxAttempts || !isTransient(exception)) {
                    throw requestFailed();
                }

                long delayMillis = retryDelayMillis(attempt);
                LOG.warn(
                        "Transient LLM request failure ({}) on attempt {}/{}; retrying in {} ms.",
                        failureKind(exception), attempt, maxAttempts, delayMillis
                );
                sleepBeforeRetry(delayMillis);
            }
        }

        throw requestFailed();
    }

    private boolean isWorkerOrigin(URI target) {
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

    private boolean isTransient(RuntimeException exception) {
        if (exception instanceof RestClientResponseException responseException) {
            int status = responseException.getStatusCode().value();
            // Rate limits and ambiguous request timeouts are terminal even without quota.
            return status != HttpStatus.REQUEST_TIMEOUT.value()
                    && status != HttpStatus.GATEWAY_TIMEOUT.value()
                    && responseException.getStatusCode().is5xxServerError();
        }
        // Transport failures can occur after the provider accepted paid work. Never replay it.
        return false;
    }

    private long retryDelayMillis(int failedAttempt) {
        long initial = Math.max(1, properties.getLlmRetryInitialDelay().toMillis());
        long maximum = Math.max(initial, properties.getLlmRetryMaxDelay().toMillis());
        long multiplier = 1L << Math.min(Math.max(0, failedAttempt - 1), 4);
        return Math.min(maximum, initial * multiplier);
    }

    private void sleepBeforeRetry(long delayMillis) {
        try {
            Thread.sleep(delayMillis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw requestFailed();
        }
    }

    private String failureKind(RuntimeException exception) {
        if (exception instanceof RestClientResponseException responseException) {
            return "HTTP " + responseException.getStatusCode().value();
        }
        return exception.getClass().getSimpleName();
    }

    private ApiException requestFailed() {
        return new ApiException(
                HttpStatus.BAD_GATEWAY,
                "LLM_REQUEST_FAILED",
                "LLM could not be reached after retrying transient failures."
        );
    }

    private record LlmRequest(String model, List<LlmChatMessage> messages, double temperature,
                              @JsonProperty("max_tokens") Integer maxTokens,
                              @JsonProperty("operation_id") String operationId,
                              @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("response_format") ResponseFormat responseFormat) {
    }

    private record ResponseFormat(String type) {
    }

    private record LlmResponse(String model, List<LlmChoice> choices, LlmUsage usage) {
    }

    private record LlmChoice(LlmChatMessage message) {
    }

    private record LlmUsage(@JsonProperty("prompt_tokens") Long promptTokens,
                            @JsonProperty("completion_tokens") Long completionTokens,
                            @JsonProperty("total_tokens") Long totalTokens) {
        boolean isComplete() {
            return promptTokens != null && completionTokens != null && totalTokens != null;
        }
    }
}
