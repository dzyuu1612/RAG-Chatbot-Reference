package com.blueai.service.rag.memory;

import com.blueai.config.auth.ApiException;
import com.blueai.model.auth.User;
import com.blueai.model.auth.UserStatus;
import com.blueai.model.rag.conversation.Conversation;
import com.blueai.model.rag.conversation.ConversationMessage;
import com.blueai.model.rag.memory.MemoryScope;
import com.blueai.model.rag.memory.MemoryStatus;
import com.blueai.model.rag.memory.UserMemory;
import com.blueai.repository.auth.UserRepository;
import com.blueai.repository.rag.conversation.ConversationMessageRepository;
import com.blueai.repository.rag.conversation.ConversationRepository;
import com.blueai.repository.rag.memory.UserMemoryRepository;
import com.blueai.service.rag.context.ContextRelevanceRanker;
import com.blueai.view.rag.memory.UpsertUserMemoryRequest;
import com.blueai.view.rag.memory.UserMemoryResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Service
public class UserMemoryService {

    public static final int DEFAULT_MAX_MEMORIES_PER_USER = 100;
    public static final int DEFAULT_MAX_MEMORY_VALUE_CHARS = ContextRelevanceRanker.MAX_MEMORY_VALUE_CHARACTERS;

    private final UserRepository userRepository;
    private final UserMemoryRepository memoryRepository;
    private final ConversationRepository conversationRepository;
    private final ConversationMessageRepository messageRepository;
    private final ContextRelevanceRanker relevanceRanker;
    private final int maxMemoriesPerUser;
    private final int maxMemoryValueChars;

    public UserMemoryService(
            UserRepository userRepository,
            UserMemoryRepository memoryRepository,
            ConversationRepository conversationRepository,
            ConversationMessageRepository messageRepository
    ) {
        this(
                userRepository,
                memoryRepository,
                conversationRepository,
                messageRepository,
                new ContextRelevanceRanker(),
                DEFAULT_MAX_MEMORIES_PER_USER,
                DEFAULT_MAX_MEMORY_VALUE_CHARS
        );
    }

    @Autowired
    public UserMemoryService(
            UserRepository userRepository,
            UserMemoryRepository memoryRepository,
            ConversationRepository conversationRepository,
            ConversationMessageRepository messageRepository,
            ContextRelevanceRanker relevanceRanker,
            @Value("${app.rag.memory.max-per-user:100}") int maxMemoriesPerUser,
            @Value("${app.rag.memory.max-value-chars:500}") int maxMemoryValueChars
    ) {
        this.userRepository = userRepository;
        this.memoryRepository = memoryRepository;
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.relevanceRanker = relevanceRanker != null ? relevanceRanker : new ContextRelevanceRanker();
        this.maxMemoriesPerUser = Math.min(DEFAULT_MAX_MEMORIES_PER_USER, Math.max(1, maxMemoriesPerUser));
        this.maxMemoryValueChars = Math.max(32, maxMemoryValueChars);
    }

    @Transactional
    public UserMemoryResponse upsert(String ownerId, String rawKey, UpsertUserMemoryRequest request) {
        User owner = requireActiveUser(ownerId);
        String key = normalizeKey(rawKey);
        String content = ContextRelevanceRanker.sanitizeMemoryValue(request.content(), maxMemoryValueChars);
        if (content.isBlank()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_MEMORY_CONTENT",
                    "Memory content is empty or contains only disallowed control delimiters."
            );
        }
        MemoryScope scope = request.scope() == null ? MemoryScope.USER : request.scope();
        MemoryStatus status = request.status() == null ? MemoryStatus.CONFIRMED : request.status();
        if (status == MemoryStatus.REPLACED) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_MEMORY_STATUS", "A memory cannot be created in REPLACED status.");
        }
        if (request.expiresAt() != null && !request.expiresAt().isAfter(Instant.now())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_MEMORY_EXPIRY", "expiresAt must be in the future.");
        }

        Conversation conversation = resolveConversation(ownerId, scope, request.conversationId());
        ConversationMessage sourceMessage = resolveSourceMessage(ownerId, request.sourceMessageId());
        if (scope == MemoryScope.CONVERSATION && sourceMessage != null
                && !sourceMessage.getConversation().getId().equals(conversation.getId())) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "MEMORY_SOURCE_SCOPE_MISMATCH",
                    "The source message must belong to the scoped conversation."
            );
        }

        String replacesMemoryKey = normalizeOptionalKey(request.replacesMemoryKey());
        if (key.equals(replacesMemoryKey)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_MEMORY_REPLACEMENT", "A memory cannot replace itself.");
        }

        Optional<UserMemory> existingOpt = memoryRepository.findByOwner_IdAndMemoryKey(ownerId, key);
        UserMemory memory = existingOpt
                .map(existing -> {
                    existing.update(content, scope, conversation, sourceMessage, status, request.expiresAt());
                    return existing;
                })
                .orElseGet(() -> new UserMemory(
                        owner,
                        key,
                        content,
                        scope,
                        conversation,
                        sourceMessage,
                        status,
                        request.expiresAt()
                ));

        if (replacesMemoryKey != null) {
            UserMemory replaced = memoryRepository.findByOwner_IdAndMemoryKey(ownerId, replacesMemoryKey)
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "MEMORY_NOT_FOUND", "Memory to replace was not found."));
            replaced.markReplacedBy(key);
            memoryRepository.save(replaced);
        }

        evictOverflowMemoriesIfNeeded(ownerId, key, existingOpt.isEmpty());
        return UserMemoryResponse.from(memoryRepository.saveAndFlush(memory));
    }

    private void evictOverflowMemoriesIfNeeded(String ownerId, String currentKey, boolean creatingNewEntry) {
        List<UserMemory> existing = memoryRepository.findByOwner_IdOrderByUpdatedAtDesc(ownerId);
        if (existing == null || existing.isEmpty()) {
            return;
        }
        List<UserMemory> others = new ArrayList<>();
        for (UserMemory candidate : existing) {
            if (!currentKey.equals(candidate.getMemoryKey())) {
                others.add(candidate);
            }
        }
        int allowedOthers = creatingNewEntry ? maxMemoriesPerUser - 1 : maxMemoriesPerUser;
        if (others.size() <= allowedOthers) {
            return;
        }

        int toEvictCount = others.size() - allowedOthers;
        Instant now = Instant.now();
        others.sort(Comparator
                .comparingInt((UserMemory m) -> evictionTier(m, now))
                .thenComparing(UserMemory::getUpdatedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(UserMemory::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder())));

        List<UserMemory> evicted = others.subList(0, toEvictCount);
        memoryRepository.deleteAll(evicted);
    }

    private int evictionTier(UserMemory memory, Instant now) {
        if (memory.getStatus() == MemoryStatus.REPLACED
                || (memory.getExpiresAt() != null && !memory.getExpiresAt().isAfter(now))) {
            return 0; // Evict replaced or expired entries first
        }
        boolean isPinned = memory.getStatus() == MemoryStatus.CONFIRMED
                && (relevanceRanker.isPreferenceKey(memory.getMemoryKey())
                || memory.getMemoryKey().contains("pinned")
                || memory.getMemoryKey().startsWith("pin.")
                || memory.getMemoryKey().startsWith("pin_"));
        return isPinned ? 2 : 1; // Evict oldest non-pinned entries before pinned entries
    }

    @Transactional(readOnly = true)
    public List<UserMemoryResponse> list(String ownerId) {
        requireActiveUser(ownerId);
        return memoryRepository.findByOwner_IdOrderByUpdatedAtDesc(ownerId)
                .stream()
                .map(UserMemoryResponse::from)
                .toList();
    }

    @Transactional
    public void delete(String ownerId, String rawKey) {
        requireActiveUser(ownerId);
        String key = normalizeKey(rawKey);
        UserMemory memory = memoryRepository.findByOwner_IdAndMemoryKey(ownerId, key)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "MEMORY_NOT_FOUND", "Memory was not found."));
        memoryRepository.delete(memory);
    }

    private User requireActiveUser(String ownerId) {
        User user = userRepository.findById(ownerId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "USER_NOT_FOUND", "User no longer exists."));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "USER_DISABLED", "User account is disabled.");
        }
        return user;
    }

    private String normalizeKey(String rawKey) {
        String key = rawKey == null ? "" : rawKey.trim().toLowerCase(Locale.ROOT);
        if (!key.matches("[a-z0-9][a-z0-9._-]{0,99}")) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_MEMORY_KEY",
                    "Memory key must use lowercase letters, digits, dots, underscores, or hyphens."
            );
        }
        return key;
    }

    private String normalizeOptionalKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) return null;
        return normalizeKey(rawKey);
    }

    private Conversation resolveConversation(String ownerId, MemoryScope scope, String conversationId) {
        if (scope == MemoryScope.USER) {
            if (conversationId != null && !conversationId.isBlank()) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "MEMORY_SCOPE_CONVERSATION_UNEXPECTED",
                        "conversationId is only valid for CONVERSATION-scoped memory."
                );
            }
            return null;
        }
        if (conversationId == null || conversationId.isBlank()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "MEMORY_SCOPE_CONVERSATION_REQUIRED",
                    "conversationId is required for CONVERSATION-scoped memory."
            );
        }
        return conversationRepository.findByIdAndOwner_Id(conversationId, ownerId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        "CONVERSATION_NOT_FOUND",
                        "Conversation was not found."
                ));
    }

    private ConversationMessage resolveSourceMessage(String ownerId, String sourceMessageId) {
        if (sourceMessageId == null || sourceMessageId.isBlank()) return null;
        return messageRepository.findByIdAndConversation_Owner_Id(sourceMessageId, ownerId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        "MEMORY_SOURCE_MESSAGE_NOT_FOUND",
                        "Source message was not found."
                ));
    }
}
