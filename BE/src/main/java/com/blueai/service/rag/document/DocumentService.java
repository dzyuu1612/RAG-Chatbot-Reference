package com.blueai.service.rag.document;

import com.blueai.config.auth.ApiException;
import com.blueai.model.auth.User;
import com.blueai.model.auth.UserRole;
import com.blueai.model.auth.UserStatus;
import com.blueai.model.rag.document.DocumentStatus;
import com.blueai.model.rag.document.RagDocument;
import com.blueai.repository.auth.UserRepository;
import com.blueai.repository.rag.document.RagDocumentRepository;
import com.blueai.view.rag.document.DocumentPageResponse;
import com.blueai.view.rag.document.DocumentProcessingResultRequest;
import com.blueai.view.rag.document.DocumentResponse;
import com.blueai.view.rag.document.DocumentUploadResponse;
import com.blueai.view.rag.document.WorkerDocumentResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class DocumentService {

    private static final Logger LOG = LoggerFactory.getLogger(DocumentService.class);
    private static final int DEFAULT_CHUNK_SIZE = 1_000;
    private static final int DEFAULT_CHUNK_OVERLAP = 150;
    private static final int MIN_CHUNK_SIZE = 200;
    private static final int MAX_CHUNK_SIZE = 4_000;
    private static final int DEFAULT_MAX_DOCUMENTS_PER_USER = 100;
    private static final long DEFAULT_MAX_STORAGE_BYTES_PER_USER = 200L * 1024 * 1024;
    private static final Map<String, String> SUPPORTED_CONTENT_TYPES = Map.of(
            ".pdf", "application/pdf",
            ".docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            ".csv", "text/csv",
            ".txt", "text/plain",
            ".md", "text/markdown"
    );

    private final UserRepository userRepository;
    private final RagDocumentRepository documentRepository;
    private final DocumentStoragePort storagePort;
    private final Path storageRoot;
    private final long maxSizeBytes;
    private final Duration processingTimeout;
    private final int maxProcessingAttempts;
    private final Duration retryBaseDelay;
    private final int maxDocumentsPerUser;
    private final long maxStorageBytesPerUser;

    public DocumentService(
            UserRepository userRepository,
            RagDocumentRepository documentRepository,
            String storageDirectory,
            long maxSizeBytes,
            Duration processingTimeout,
            int maxProcessingAttempts,
            Duration retryBaseDelay
    ) {
        this(
                userRepository,
                documentRepository,
                storageDirectory,
                maxSizeBytes,
                processingTimeout,
                maxProcessingAttempts,
                retryBaseDelay,
                DEFAULT_MAX_DOCUMENTS_PER_USER,
                DEFAULT_MAX_STORAGE_BYTES_PER_USER
        );
    }

    public DocumentService(
            UserRepository userRepository,
            RagDocumentRepository documentRepository,
            String storageDirectory,
            long maxSizeBytes,
            Duration processingTimeout,
            int maxProcessingAttempts,
            Duration retryBaseDelay,
            int maxDocumentsPerUser,
            long maxStorageBytesPerUser
    ) {
        this(
                userRepository,
                documentRepository,
                new LocalFileDocumentStorageAdapter(storageDirectory),
                storageDirectory,
                maxSizeBytes,
                processingTimeout,
                maxProcessingAttempts,
                retryBaseDelay,
                maxDocumentsPerUser,
                maxStorageBytesPerUser
        );
    }

    @Autowired
    public DocumentService(
            UserRepository userRepository,
            RagDocumentRepository documentRepository,
            DocumentStoragePort storagePort,
            @Value("${app.documents.storage-dir}") String storageDirectory,
            @Value("${app.documents.max-size-bytes}") long maxSizeBytes,
            @Value("${app.documents.processing-timeout:10m}") Duration processingTimeout,
            @Value("${app.documents.processing-max-attempts:3}") int maxProcessingAttempts,
            @Value("${app.documents.processing-retry-base-delay:30s}") Duration retryBaseDelay,
            @Value("${app.documents.max-documents-per-user:100}") int maxDocumentsPerUser,
            @Value("${app.documents.max-storage-bytes-per-user:209715200}") long maxStorageBytesPerUser
    ) {
        this.userRepository = userRepository;
        this.documentRepository = documentRepository;
        this.storagePort = storagePort;
        this.storageRoot = Path.of(storageDirectory).toAbsolutePath().normalize();
        this.maxSizeBytes = maxSizeBytes;
        this.processingTimeout = processingTimeout;
        this.maxProcessingAttempts = Math.max(1, maxProcessingAttempts);
        this.retryBaseDelay = retryBaseDelay.isNegative() ? Duration.ZERO : retryBaseDelay;
        this.maxDocumentsPerUser = Math.max(1, maxDocumentsPerUser);
        this.maxStorageBytesPerUser = Math.max(1L, maxStorageBytesPerUser);
    }

    @Transactional
    public DocumentUploadResponse upload(String ownerId, MultipartFile file, Integer chunkSize, Integer chunkOverlap) {
        User owner = userRepository.findById(ownerId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "USER_NOT_FOUND", "User no longer exists."));
        if (owner.getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "USER_DISABLED", "User account is disabled.");
        }

        UploadDetails details = validateFile(file, chunkSize, chunkOverlap);
        enforceOwnerQuota(owner.getId(), file.getSize());
        String documentId = UUID.randomUUID().toString();
        String storageKey = owner.getId() + "/" + documentId + details.extension();

        byte[] contentBytes = readAndValidateUploadedBytes(file, details.extension());
        storagePort.store(storageKey, contentBytes, details.contentType());
        try {
            RagDocument document = new RagDocument(
                    owner,
                    details.filename(),
                    storageKey,
                    details.contentType(),
                    file.getSize(),
                    details.chunkSize(),
                    details.chunkOverlap()
            );
            documentRepository.saveAndFlush(document);
            return DocumentUploadResponse.from(document);
        } catch (RuntimeException exception) {
            storagePort.delete(storageKey);
            throw exception;
        }
    }

    @Transactional(readOnly = true)
    public List<DocumentResponse> listDocuments(String ownerId, DocumentStatus status) {
        User actor = requireActiveUser(ownerId);
        List<RagDocument> documents = actor.getRole() == UserRole.ADMIN
                ? documentRepository.findAdminWorkspaceDocuments(ownerId, status)
                : status == null
                ? documentRepository.findByOwner_IdOrderByCreatedAtDesc(ownerId)
                : documentRepository.findByOwner_IdAndStatusOrderByCreatedAtDesc(ownerId, status);
        return documents.stream().map(DocumentResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public DocumentPageResponse searchDocuments(
            String ownerId,
            String search,
            DocumentStatus status,
            int page,
            int size
    ) {
        validatePage(page, size);
        String normalizedSearch = search == null ? "" : search.trim();
        User actor = requireActiveUser(ownerId);
        var pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by("id")));
        Page<RagDocument> result = actor.getRole() == UserRole.ADMIN
                ? documentRepository.searchAdminWorkspace(ownerId, status, escapeLike(normalizedSearch), pageable)
                : documentRepository.searchActive(
                ownerId,
                status,
                escapeLike(normalizedSearch),
                pageable
        );
        return new DocumentPageResponse(
                result.getContent().stream().map(DocumentResponse::from).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages(),
                result.hasNext(),
                result.hasPrevious()
        );
    }

    @Transactional(readOnly = true)
    public DocumentResponse getDocument(String ownerId, String documentId) {
        RagDocument document = requireAccessibleDocument(ownerId, documentId, false);
        return DocumentResponse.from(document);
    }

    @Transactional
    public List<WorkerDocumentResponse> claimPendingDocuments(int limit) {
        if (limit < 1 || limit > 50) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CLAIM_LIMIT", "limit must be between 1 and 50.");
        }

        requeueStaleProcessingDocuments();
        List<RagDocument> documents = documentRepository.findForClaim(
                DocumentStatus.PENDING_CHUNKING,
                Instant.now(),
                PageRequest.of(0, limit)
        );
        documents.forEach(RagDocument::markProcessing);
        return documents.stream().map(WorkerDocumentResponse::from).toList();
    }

    private void requeueStaleProcessingDocuments() {
        List<RagDocument> stale = documentRepository.findByStatusAndProcessingStartedAtBefore(
                DocumentStatus.PROCESSING,
                Instant.now().minus(processingTimeout)
        );
        for (RagDocument document : stale) {
            LOG.warn("Document {} has been PROCESSING since {}; requeueing it for chunking.",
                    document.getId(), document.getProcessingStartedAt());
            document.markPendingAgain(
                    "Quá thời gian xử lý, đã đưa lại vào hàng đợi.",
                    maxProcessingAttempts,
                    retryDelayFor(document.getAttemptCount())
            );
        }
    }

    @Transactional(readOnly = true)
    public StoredDocumentFile getClaimedDocumentFile(String documentId, String attemptId) {
        RagDocument document = documentRepository.findClaimedByIdAndAttempt(
                        documentId, DocumentStatus.PROCESSING, attemptId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.CONFLICT,
                        "STALE_PROCESSING_ATTEMPT",
                        "The worker claim is no longer current."
                ));
        if (document.isDeleted()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DOCUMENT_NOT_PROCESSING",
                    "Only a claimed document can be downloaded by a worker."
            );
        }

        Optional<Path> directLocalPath = storagePort.resolveLocalPath(document.getStorageKey());
        if (directLocalPath.isPresent()) {
            Path storedFile = directLocalPath.get();
            if (!Files.isRegularFile(storedFile)) {
                throw new ApiException(HttpStatus.NOT_FOUND, "DOCUMENT_FILE_NOT_FOUND", "Document file was not found in storage.");
            }
            try {
                return new StoredDocumentFile(
                        storedFile,
                        document.getOriginalFilename(),
                        document.getContentType(),
                        Files.size(storedFile)
                );
            } catch (IOException exception) {
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "DOCUMENT_STORAGE_READ_FAILED", "Unable to read document.");
            }
        }

        byte[] remoteBytes = storagePort.readBytes(document.getStorageKey());
        Path cacheRoot = storageRoot.resolve(".remote-cache").normalize();
        String normalizedKey = LocalFileDocumentStorageAdapter.validateAndNormalizeStorageKey(document.getStorageKey());
        Path stagedPath = cacheRoot.resolve(normalizedKey).normalize();
        if (!stagedPath.startsWith(cacheRoot)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_STORAGE_PATH", "Document storage path is invalid.");
        }
        try {
            Files.createDirectories(stagedPath.getParent());
            Files.write(
                    stagedPath,
                    remoteBytes,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE
            );
            return new StoredDocumentFile(
                    stagedPath,
                    document.getOriginalFilename(),
                    document.getContentType(),
                    remoteBytes.length
            );
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "DOCUMENT_STORAGE_READ_FAILED", "Unable to stage document.");
        }
    }

    @Transactional
    public void recordProcessingResult(String documentId, DocumentProcessingResultRequest request) {
        RagDocument document = documentRepository.findClaimedByIdAndAttempt(
                        documentId, DocumentStatus.PROCESSING, request.attemptId())
                .orElseThrow(() -> new ApiException(
                        HttpStatus.CONFLICT,
                        "STALE_PROCESSING_ATTEMPT",
                        "The worker claim is no longer current."
                ));

        if (request.status() == DocumentStatus.READY) {
            if (request.producedChunkCount() == null) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "MISSING_CHUNK_COUNT",
                        "producedChunkCount is required when status is READY."
                );
            }
            document.markReady(request.producedChunkCount());
            return;
        }

        if (request.status() == DocumentStatus.FAILED) {
            if (!StringUtils.hasText(request.failureReason())) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "MISSING_FAILURE_REASON",
                        "failureReason is required when status is FAILED."
                );
            }
            document.markFailed(
                    request.failureReason().trim(),
                    maxProcessingAttempts,
                    retryDelayFor(document.getAttemptCount())
            );
            return;
        }

        throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "INVALID_PROCESSING_STATUS",
                "Worker may report only READY or FAILED."
        );
    }

    @Transactional
    public void softDelete(String ownerId, String documentId) {
        RagDocument document = requireAccessibleDocument(ownerId, documentId, true);
        document.softDelete();
    }

    private User requireActiveUser(String actorId) {
        User actor = userRepository.findById(actorId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "USER_NOT_FOUND", "User no longer exists."));
        if (actor.getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "USER_DISABLED", "User account is disabled.");
        }
        return actor;
    }

    private RagDocument requireAccessibleDocument(String actorId, String documentId, boolean includeDeleted) {
        User actor = requireActiveUser(actorId);
        var document = actor.getRole() == UserRole.ADMIN
                ? documentRepository.findAdminWorkspaceDocument(documentId, actorId, includeDeleted)
                : includeDeleted ? documentRepository.findByIdAndOwnerIncludingDeleted(documentId, actorId)
                : documentRepository.findByIdAndOwner_Id(documentId, actorId);
        return document.orElseThrow(() -> new ApiException(
                HttpStatus.NOT_FOUND, "DOCUMENT_NOT_FOUND", "Document was not found."));
    }

    @Transactional
    public List<String> findExpiredDeletedDocumentIds(Instant cutoff, int limit) {
        if (limit < 1 || limit > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PURGE_LIMIT", "limit must be between 1 and 100.");
        }
        List<RagDocument> expired = documentRepository.findDeletedBefore(cutoff, PageRequest.of(0, limit));
        Instant attemptedAt = Instant.now();
        expired.forEach(document -> document.markPurgeAttempted(attemptedAt));
        return expired.stream().map(RagDocument::getId).toList();
    }

    @Transactional
    public void purgeDeletedDocument(String documentId, Instant cutoff) {
        RagDocument document = documentRepository.findByIdIncludingDeleted(documentId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DOCUMENT_NOT_FOUND", "Document was not found."));
        if (document.getDeletedAt() == null || document.getDeletedAt().isAfter(cutoff)) {
            return;
        }
        if (!storagePort.delete(document.getStorageKey())) {
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "DOCUMENT_STORAGE_PURGE_FAILED",
                    "Document storage could not be purged; the tombstone will be retried."
            );
        }
        deleteRemoteCacheIfPresent(document.getStorageKey());
        documentRepository.delete(document);
    }

    private void deleteRemoteCacheIfPresent(String storageKey) {
        try {
            Path cacheRoot = storageRoot.resolve(".remote-cache").normalize();
            String normalizedKey = LocalFileDocumentStorageAdapter.validateAndNormalizeStorageKey(storageKey);
            Path stagedPath = cacheRoot.resolve(normalizedKey).normalize();
            if (stagedPath.startsWith(cacheRoot)) {
                Files.deleteIfExists(stagedPath);
            }
        } catch (Exception ignored) {
        }
    }

    private Duration retryDelayFor(int attemptCount) {
        long multiplier = 1L << Math.min(Math.max(0, attemptCount - 1), 10);
        try {
            return retryBaseDelay.multipliedBy(multiplier);
        } catch (ArithmeticException exception) {
            return retryBaseDelay;
        }
    }

    private void validatePage(int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGE", "page must be >= 0 and size must be between 1 and 100.");
        }
    }

    private String escapeLike(String value) {
        return value.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    private UploadDetails validateFile(MultipartFile file, Integer requestedChunkSize, Integer requestedChunkOverlap) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_FILE", "A non-empty document file is required.");
        }
        if (file.getSize() > maxSizeBytes) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "Document exceeds the 20 MB upload limit.");
        }

        String filename = extractFilename(file.getOriginalFilename());
        String extension = extensionOf(filename);
        String contentType = SUPPORTED_CONTENT_TYPES.get(extension);
        if (contentType == null) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "UNSUPPORTED_FILE_TYPE",
                    "Supported file types are PDF, DOCX, CSV, TXT, and Markdown."
            );
        }

        int chunkSize = requestedChunkSize == null ? DEFAULT_CHUNK_SIZE : requestedChunkSize;
        if (chunkSize < MIN_CHUNK_SIZE || chunkSize > MAX_CHUNK_SIZE) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_CHUNK_SIZE",
                    "chunkSize must be between 200 and 4000 characters."
            );
        }
        int maxChunkOverlap = chunkSize / 4;
        int chunkOverlap = requestedChunkOverlap == null
                ? Math.min(DEFAULT_CHUNK_OVERLAP, maxChunkOverlap)
                : requestedChunkOverlap;
        if (chunkOverlap < 0 || chunkOverlap > maxChunkOverlap) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_CHUNK_OVERLAP",
                    "chunkOverlap must be between 0 and chunkSize / 4 (at most " + maxChunkOverlap + ")."
            );
        }
        return new UploadDetails(filename, extension, contentType, chunkSize, chunkOverlap);
    }

    private void enforceOwnerQuota(String ownerId, long incomingBytes) {
        long currentCount = documentRepository.countUnpurgedByOwnerId(ownerId);
        if (currentCount >= maxDocumentsPerUser) {
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "DOCUMENT_QUOTA_EXCEEDED",
                    "Per-user document count limit (" + maxDocumentsPerUser + ") exceeded."
            );
        }
        long currentBytes = documentRepository.sumUnpurgedSizeBytesByOwnerId(ownerId);
        boolean exceedsBytes;
        try {
            exceedsBytes = Math.addExact(currentBytes, incomingBytes) > maxStorageBytesPerUser;
        } catch (ArithmeticException overflow) {
            exceedsBytes = true;
        }
        if (exceedsBytes) {
            throw new ApiException(
                    HttpStatus.PAYLOAD_TOO_LARGE,
                    "DOCUMENT_STORAGE_QUOTA_EXCEEDED",
                    "Per-user document storage quota exceeded."
            );
        }
    }

    private String extractFilename(String rawFilename) {
        String raw = rawFilename == null ? "" : rawFilename.replace('\\', '/');
        if (raw.chars().anyMatch(Character::isISOControl)
                || java.util.Arrays.stream(raw.split("/")).anyMatch(segment -> segment.equals(".."))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILENAME", "Document filename is invalid.");
        }
        String cleaned = StringUtils.cleanPath(rawFilename == null ? "" : rawFilename).replace('\\', '/');
        String filename = cleaned.substring(cleaned.lastIndexOf('/') + 1);
        if (!StringUtils.hasText(filename) || cleaned.contains("..") || filename.length() > 255) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILENAME", "Document filename is invalid.");
        }
        return filename;
    }

    private String extensionOf(String filename) {
        int extensionStart = filename.lastIndexOf('.');
        return extensionStart < 1 ? "" : filename.substring(extensionStart).toLowerCase(Locale.ROOT);
    }

    private byte[] readAndValidateUploadedBytes(MultipartFile file, String extension) {
        Path tempValidationFile = null;
        try {
            ByteArrayOutputStream bufferOut = new ByteArrayOutputStream((int) Math.min(file.getSize(), 65_536));
            long written = 0;
            try (InputStream input = file.getInputStream()) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    written += read;
                    if (written > maxSizeBytes) {
                        throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "Document exceeds the upload limit.");
                    }
                    bufferOut.write(buffer, 0, read);
                }
            }
            if (written == 0 || written != file.getSize()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILE_CONTENT", "Document length is invalid.");
            }
            byte[] contentBytes = bufferOut.toByteArray();
            Files.createDirectories(storageRoot);
            tempValidationFile = Files.createTempFile(storageRoot, ".upload-validate-", extension);
            Files.write(tempValidationFile, contentBytes, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            DocumentContentValidator.validate(tempValidationFile, extension);
            return contentBytes;
        } catch (ApiException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "DOCUMENT_STORAGE_FAILED", "Unable to store document.");
        } finally {
            if (tempValidationFile != null) {
                try {
                    Files.deleteIfExists(tempValidationFile);
                } catch (IOException ignored) {
                }
            }
        }
    }

    private record UploadDetails(String filename, String extension, String contentType, int chunkSize, int chunkOverlap) {
    }

    public record StoredDocumentFile(Path path, String originalFilename, String contentType, long sizeBytes) {
    }
}
