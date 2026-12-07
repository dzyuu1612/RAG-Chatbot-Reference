package com.blueai.rag.chat.service;

import com.blueai.auth.exception.ApiException;
import com.blueai.auth.model.UserRole;
import com.blueai.quota.AiTokenQuotaService;
import com.blueai.rag.chat.RagChatProperties;
import com.blueai.rag.chat.dto.RagSourceResponse;
import com.blueai.rag.document.model.DocumentStatus;
import com.blueai.rag.document.model.RagDocument;
import com.blueai.rag.document.repository.RagDocumentRepository;
import com.blueai.studio.service.BotSnapshot;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Retrieves knowledge chunks from the Python RAG service and verifies ownership/approval
 * against {@link RagDocumentRepository} before turning chunks into grounded citations.
 */
final class RagKnowledgeRetriever {

    private static final int RETRIEVAL_LIMIT = 6;
    private static final int MAX_SOURCE_CHARACTERS = 3_000;

    record RetrievalRequest(String userId, String query, int limit, List<String> allowedDocumentIds) {}

    record RetrievalResponse(List<RetrievedChunk> matches, Long embeddingTokens, String embeddingCountMethod) {}

    record RetrievedChunk(
            String documentId,
            String chunkId,
            String content,
            Double score,
            String filename,
            String sourceType,
            String approvalStatus) {}

    private final RagDocumentRepository documentRepository;
    private final RagChatProperties properties;
    private final RagRestClientFactory restClientFactory;
    private final String workerApiKey;
    private final Supplier<AiTokenQuotaService> tokenQuotaSupplier;

    RagKnowledgeRetriever(
            RagDocumentRepository documentRepository,
            RagChatProperties properties,
            RagRestClientFactory restClientFactory,
            String workerApiKey,
            Supplier<AiTokenQuotaService> tokenQuotaSupplier) {
        this.documentRepository = documentRepository;
        this.properties = properties;
        this.restClientFactory = restClientFactory;
        this.workerApiKey = workerApiKey;
        this.tokenQuotaSupplier = tokenQuotaSupplier;
    }

    List<RetrievedChunk> retrieve(String ownerId, String question) {
        return retrieve(ownerId, question, null);
    }

    List<RetrievedChunk> retrieve(String ownerId, String question, List<String> allowedDocumentIds) {
        if (!properties.isRetrieverConfigured()) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "RAG_RETRIEVER_NOT_CONFIGURED",
                    "RAG retrieval service is not configured. Set APP_RAG_RETRIEVAL_BASE_URL first.");
        }
        AiTokenQuotaService tokenQuota = tokenQuotaSupplier.get();
        var embeddingReservation = tokenQuota == null
                ? null
                : tokenQuota.reserve("EMBEDDING", AiTokenQuotaService.inputBound(question), 0);
        try {
            RetrievalResponse response = restClientFactory.create()
                    .baseUrl(properties.getRetrievalBaseUrl())
                    .build()
                    .post()
                    .uri(properties.getRetrievalSearchPath())
                    .header("X-Worker-Api-Key", workerApiKey)
                    .body(new RetrievalRequest(ownerId, question, RETRIEVAL_LIMIT, allowedDocumentIds))
                    .retrieve()
                    .body(RetrievalResponse.class);
            if (embeddingReservation != null && response != null && response.embeddingTokens() != null) {
                if ("COUNT_TOKENS".equals(response.embeddingCountMethod())) {
                    tokenQuota.confirmCountedInput(embeddingReservation, response.embeddingTokens());
                } else {
                    tokenQuota.confirm(embeddingReservation, response.embeddingTokens(), 0, response.embeddingTokens());
                }
            }
            return response == null || response.matches() == null ? List.of() : response.matches();
        } catch (RestClientException | UncheckedIOException exception) {
            if (exception instanceof RestClientResponseException limited
                    && limited.getStatusCode().value() == 429) {
                if (embeddingReservation != null) {
                    tokenQuota.release(embeddingReservation);
                }
                throw new ApiException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "AI_PROVIDER_RATE_LIMITED",
                        "Nhà cung cấp AI đang giới hạn lượt dùng chung. Vui lòng thử lại sau.",
                        60L);
            }
            throw new ApiException(
                    HttpStatus.BAD_GATEWAY,
                    "RAG_RETRIEVAL_FAILED",
                    "RAG retrieval service could not be reached.");
        }
    }

    List<RetrievedChunk> safeRetrieveChunks(String ownerId, String query, List<String> allowedDocumentIds) {
        try {
            return retrieve(ownerId, query, allowedDocumentIds);
        } catch (ApiException exception) {
            if (isAiOrQuotaException(exception)) {
                throw exception;
            }
            return List.of();
        }
    }

    List<String> readyPublicDocumentIds(BotSnapshot snapshot) {
        return snapshot.publicDocumentIds().stream()
                .filter(id -> findReadyKnowledgeDocument(snapshot.ownerId(), id).isPresent())
                .toList();
    }

    List<RagSourceResponse> retrieveWidgetSources(
            String ownerId, String question, List<String> allowed, boolean failOpenToEmpty) {
        List<RetrievedChunk> chunks = failOpenToEmpty
                ? safeRetrieveChunks(ownerId, question, allowed)
                : retrieve(ownerId, question, allowed);
        List<RagSourceResponse> sources = new ArrayList<>();
        for (RetrievedChunk chunk : chunks) {
            if (!allowed.contains(chunk.documentId()) || chunk.chunkId() == null || chunk.content() == null) {
                continue;
            }
            findReadyKnowledgeDocument(ownerId, chunk.documentId())
                    .ifPresent(document -> sources.add(toSource(document, chunk)));
        }
        return sources;
    }

    List<RagSourceResponse> toVerifiedSources(String ownerId, List<RetrievedChunk> chunks) {
        List<RagSourceResponse> sources = new ArrayList<>();
        for (RetrievedChunk chunk : chunks) {
            if (chunk.documentId() == null || chunk.chunkId() == null || chunk.content() == null) {
                continue;
            }
            RagDocument ownedDocument = findReadyKnowledgeDocument(ownerId, chunk.documentId()).orElse(null);
            if (ownedDocument != null) {
                sources.add(toSource(ownedDocument, chunk));
            } else if (isAllowedSharedDemoChunk(chunk)) {
                sources.add(new RagSourceResponse(
                        chunk.documentId(),
                        chunk.filename() == null || chunk.filename().isBlank()
                                ? chunk.documentId()
                                : chunk.filename(),
                        chunk.chunkId(),
                        chunk.score(),
                        shorten(chunk.content(), MAX_SOURCE_CHARACTERS),
                        chunk.sourceType(),
                        chunk.approvalStatus()));
            }
        }
        return sources;
    }

    Optional<RagDocument> findReadyKnowledgeDocument(String ownerId, String documentId) {
        return documentRepository.findByIdAndOwner_Id(documentId, ownerId)
                .filter(document -> document.getStatus() == DocumentStatus.READY)
                .or(() -> documentRepository.findByIdAndOwner_RoleAndStatus(
                        documentId, UserRole.ADMIN, DocumentStatus.READY));
    }

    RagSourceResponse toSource(RagDocument document, RetrievedChunk chunk) {
        return new RagSourceResponse(
                document.getId(),
                document.getOriginalFilename(),
                chunk.chunkId(),
                chunk.score(),
                shorten(chunk.content(), MAX_SOURCE_CHARACTERS),
                document.getOwner().getRole() == UserRole.ADMIN ? "ENTERPRISE_DOCUMENT" : "USER_DOCUMENT",
                "READY");
    }

    private boolean isAllowedSharedDemoChunk(RetrievedChunk chunk) {
        return properties.isAllowSharedDemoKnowledge()
                && "SYNTHETIC_DEMO".equals(chunk.sourceType())
                && "PENDING_OWNER_REVIEW".equals(chunk.approvalStatus());
    }

    static boolean isAiOrQuotaException(ApiException exception) {
        return exception.getStatus() == HttpStatus.TOO_MANY_REQUESTS
                || (exception.getCode() != null && exception.getCode().startsWith("AI_"));
    }

    static String shorten(String value, int maxLength) {
        String trimmed = value.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength) + "...";
    }
}
