package com.blueai.ai.task.service;

import static com.blueai.ai.task.dto.AiTaskRequestValidator.*;

import com.blueai.ai.task.dto.CepRequestContext;
import com.blueai.ai.task.dto.CepRequestContextParser;
import com.blueai.ai.task.model.PublishedApiPrincipal;
import com.blueai.ai.task.security.CredentialHasher;
import com.blueai.ai.task.security.IntegrationSessionCipher;
import com.blueai.ai.task.service.CepPostbackHandler.HandledPostback;
import com.blueai.ai.task.service.CepRichMessageMapper.CepRichPayload;
import com.blueai.auth.exception.ApiException;
import com.blueai.auth.model.UserRole;
import com.blueai.auth.model.UserStatus;
import com.blueai.auth.repository.UserRepository;
import com.blueai.quota.AiUsageActor;
import com.blueai.studio.config.WidgetProtectionProperties;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageRequest;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageResponse;
import com.blueai.studio.model.Bot;
import com.blueai.studio.model.BotRelease;
import com.blueai.studio.model.BotTurn;
import com.blueai.studio.repository.BotRepository;
import com.blueai.studio.repository.BotSessionRepository;
import com.blueai.studio.repository.BotTurnRepository;
import com.blueai.studio.service.BotRuntimeService;
import com.blueai.studio.service.BotRuntimeService.IntegrationTurnResult;
import com.blueai.studio.service.WidgetRateLimiter;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;

@Service
public class PublishedBotApiService {
    private static final int MAX_CUSTOMER_CONTEXT_KEYS = 50;
    private static final Set<String> CHAT_ALLOWED_KEYS = Set.of(
            "userId", "message", "conversationId", "messageId", "channel", "sourceUrl", "customerContext", "context");

    private final JdbcTemplate jdbc;
    private final BotRepository bots;
    private final UserRepository users;
    private final BotSessionRepository sessions;
    private final BotTurnRepository turns;
    private final BotRuntimeService runtime;
    private final IntegrationSessionCipher cipher;
    private final ObjectMapper mapper;
    private final TransactionTemplate tx;
    private final CepPostbackHandler cepPostbackHandler;
    private final CepRichMessageMapper cepRichMessageMapper;
    private final WidgetRateLimiter rateLimiter;
    private final WidgetProtectionProperties protectionProperties;
    private final int defaultLimit;
    private final SecureRandom random = new SecureRandom();

    public PublishedBotApiService(JdbcTemplate jdbc, BotRepository bots, UserRepository users,
            BotSessionRepository sessions, BotTurnRepository turns, BotRuntimeService runtime,
            IntegrationSessionCipher cipher, ObjectMapper mapper, TransactionTemplate tx,
            CepPostbackHandler cepPostbackHandler, CepRichMessageMapper cepRichMessageMapper,
            WidgetRateLimiter rateLimiter, WidgetProtectionProperties protectionProperties,
            @Value("${APP_API_KEY_REQUESTS_PER_MINUTE:30}") int defaultLimit) {
        if (defaultLimit < 1 || defaultLimit > 1000) throw new IllegalArgumentException("API key default must be 1..1000 requests per minute.");
        this.jdbc = jdbc; this.bots = bots; this.users = users; this.sessions = sessions; this.turns = turns;
        this.runtime = runtime; this.cipher = cipher; this.mapper = mapper; this.tx = tx;
        this.cepPostbackHandler = cepPostbackHandler; this.cepRichMessageMapper = cepRichMessageMapper;
        this.rateLimiter = rateLimiter; this.protectionProperties = protectionProperties;
        this.defaultLimit = defaultLimit;
    }

    /** Called inside Studio's publication transaction. A bot keeps its key on republish. */
    public void publish(Bot bot, BotRelease release) {
        int limit = draftLimit(bot.getId());
        var rows = jdbc.queryForList("select id from studio_bot_api_keys where bot_id=? for update", bot.getId());
        if (rows.isEmpty()) {
            String id = UUID.randomUUID().toString(); byte[] bytes = new byte[32]; random.nextBytes(bytes);
            String key = "blueai_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            jdbc.update("""
                    insert into studio_bot_api_keys(id,bot_id,credential_hash,credential_cipher,requests_per_minute,published_release_id)
                    values(?,?,?,?,?,?)
                    """, id, bot.getId(), hash(key), cipher.encrypt("api-key:"+id, key), limit, release.getId());
        } else {
            jdbc.update("update studio_bot_api_keys set requests_per_minute=?,published_release_id=? where bot_id=?",
                    limit, release.getId(), bot.getId());
        }
    }

    @Transactional(readOnly = true)
    public Map<String, Object> settings(String actorId, String botId) {
        requireAdminWorkspaceBot(actorId, botId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("requestsPerMinute", draftLimit(botId)); result.put("defaultRequestsPerMinute", defaultLimit);
        var rows = jdbc.queryForList("select id,credential_cipher,requests_per_minute,published_release_id from studio_bot_api_keys where bot_id=?", botId);
        result.put("published", !rows.isEmpty());
        if (!rows.isEmpty()) {
            var row = rows.getFirst();
            result.put("apiKey", cipher.decrypt("api-key:"+row.get("id"), (String) row.get("credential_cipher")));
            result.put("publishedRequestsPerMinute", row.get("requests_per_minute"));
            result.put("releaseId", row.get("published_release_id"));
        }
        return result;
    }

    @Transactional
    public Map<String, Object> saveSettings(String actorId, String botId, JsonNode body) {
        requireKeys(body, Set.of("requestsPerMinute"));
        JsonNode limit = body.path("requestsPerMinute");
        if (!limit.isIntegralNumber() || !limit.canConvertToInt() || limit.intValue()<1 || limit.intValue()>1000)
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_API_RATE_LIMIT", "Giới hạn API phải là số nguyên từ 1 đến 1.000 request/phút.");
        requireAdminWorkspaceBot(actorId, botId);
        // Use the bot lock for draft updates and publication, so competing requests cannot lose settings.
        bots.findAdminWorkspaceBotForUpdate(botId, actorId).orElseThrow(() -> unavailable());
        var rows = jdbc.queryForList("select bot_id from studio_bot_api_settings where bot_id=?", botId);
        if (rows.isEmpty()) jdbc.update("insert into studio_bot_api_settings(bot_id,requests_per_minute) values(?,?)", botId, limit.intValue());
        else jdbc.update("update studio_bot_api_settings set requests_per_minute=? where bot_id=?", limit.intValue(), botId);
        return settings(actorId, botId);
    }

    public Map<String, Object> chat(PublishedApiPrincipal principal, JsonNode body) {
        requireKeys(body, CHAT_ALLOWED_KEYS);
        CepRequestContext cepContext = CepRequestContextParser.parse(body.get("context"));
        String userId = identifier(body, "userId", null, 128);
        rateLimiter.check(
                "published-user:" + principal.keyId() + ":" + rateLimiter.clientKey(userId),
                protectionProperties.getMaxMessagesPerWindowPerIntegrationUser(),
                protectionProperties.getRateLimitWindow(),
                "Người dùng đang gửi tin nhắn quá nhanh. Vui lòng thử lại sau."
        );
        String text = requiredText(body, "message", 2000);
        String conversationId = identifier(body, "conversationId", userId, 128);
        String messageId = identifier(body, "messageId", UUID.randomUUID().toString(), 128);
        String channel = resolveChannel(body, cepContext);
        String sourceUrl = optionalText(body, "sourceUrl", 512);
        Map<String, Object> customerContext = mergeCustomerContext(optionalObject(body, "customerContext"), cepContext);
        String contextHash = hash(json(List.of(principal.keyId(), userId, conversationId, channel)));
        Map<String, String> binding = tx.execute(status -> {
            requireLiveKey(principal);
            Bot bot = bots.findById(principal.botId()).orElseThrow(() -> unavailable());
            var rows = jdbc.queryForList("select session_id,token_cipher from studio_bot_api_sessions where context_hash=? for update", contextHash);
            if (!rows.isEmpty()) {
                var row = rows.getFirst();
                var session = sessions.findById((String) row.get("session_id"));
                if (session.isPresent()
                        && session.get().getExpiresAt().isAfter(Instant.now())
                        && session.get().getReleaseId().equals(bot.getPublishedReleaseId())
                        && session.get().getTurnCount() < protectionProperties.getMaxMessagesPerSession()) {
                    return Map.of("id", (String) row.get("session_id"), "token", (String) row.get("token_cipher"));
                }
                jdbc.update("delete from studio_bot_api_sessions where context_hash=?", contextHash);
            }
            rateLimiter.check(
                    "published-session:" + principal.keyId() + ":" + rateLimiter.clientKey(userId),
                    protectionProperties.getMaxSessionCreationsPerWindowPerIntegrationUser(),
                    protectionProperties.getRateLimitWindow(),
                    "Quá nhiều phiên hội thoại mới được tạo cho người dùng này. Vui lòng thử lại sau."
            );
            var created = runtime.createIntegrationSession(bot.getPublicKey());
            String encrypted = cipher.encrypt(created.sessionId(), created.accessToken());
            jdbc.update("insert into studio_bot_api_sessions(context_hash,api_key_id,session_id,token_cipher) values(?,?,?,?)",
                    contextHash, principal.keyId(), created.sessionId(), encrypted);
            return Map.of("id", created.sessionId(), "token", encrypted);
        });
        String id = binding.get("id");
        String token = cipher.decrypt(id, binding.get("token"));
        String turnRequestId = hash(messageId);

        if (cepContext == null) {
            final IntegrationTurnResult turnResult;
            try (var ignored = AiUsageActor.forPublishedBotKey(principal.ownerId(), principal.keyId(), "COMPLETION")) {
                turnResult = runtime.integrationTurn(id, token,
                        new RuntimeMessageRequest(turnRequestId, text, sourceUrl, customerContext));
            }
            tx.executeWithoutResult(status -> requireLiveKey(principal));
            RuntimeMessageResponse reply = turnResult.response();
            return Map.of("answer", reply.result().message(), "fallback", reply.result().fallback(),
                    "userId", userId, "conversationId", conversationId, "messageId", messageId,
                    "botId", principal.botId(), "sessionId", id, "releaseId", reply.releaseId());
        }

        final IntegrationTurnResult turnResult;
        final CepRichPayload cepPayload;
        try (var ignored = AiUsageActor.forPublishedBotKey(principal.ownerId(), principal.keyId(), "COMPLETION")) {
            Optional<HandledPostback> postback = cepPostbackHandler.tryHandle(
                    id, token, turnRequestId, text, cepContext);
            if (postback.isPresent()) {
                turnResult = postback.get().turnResult();
                cepPayload = postback.get().payload();
            } else {
                turnResult = runtime.integrationTurn(id, token,
                        new RuntimeMessageRequest(turnRequestId, text, sourceUrl, customerContext));
                int consecutiveFallbacks = turnResult.response().result().fallback()
                        ? countConsecutiveFallbacks(id, turnRequestId)
                        : 0;
                cepPayload = cepRichMessageMapper.map(text, turnResult, cepContext, consecutiveFallbacks);
            }
        }
        tx.executeWithoutResult(status -> requireLiveKey(principal));
        return buildCepResponse(principal, userId, conversationId, messageId, id, turnResult.response(), cepPayload);
    }

    private Map<String, Object> buildCepResponse(
            PublishedApiPrincipal principal, String userId, String conversationId, String messageId,
            String sessionId, RuntimeMessageResponse reply, CepRichPayload cepPayload) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("answer", reply.result().message());
        result.put("fallback", reply.result().fallback());
        result.put("userId", userId);
        result.put("conversationId", conversationId);
        result.put("messageId", messageId);
        result.put("botId", principal.botId());
        result.put("sessionId", sessionId);
        result.put("releaseId", reply.releaseId());
        result.put("session_id", sessionId);
        result.put("confidence", cepPayload.confidence());
        result.put("handover", cepPayload.handover());
        result.put("handover_reason", cepPayload.handoverReason());
        result.put("waiting_user_action", cepPayload.waitingUserAction());
        result.put("session_variables_patch", cepPayload.sessionVariablesPatch());
        result.put("messages", cepPayload.messages());
        return result;
    }

    private String resolveChannel(JsonNode body, CepRequestContext cepContext) {
        if (cepContext == null) {
            return identifier(body, "channel", "api", 40);
        }
        JsonNode node = body.get("channel");
        if (node != null && !node.isNull() && !node.isMissingNode()) {
            if (!node.isTextual() || node.asText().length() > 40) {
                throw bad("INVALID_REQUEST", "Field channel must be text of at most 40 characters.");
            }
            if (!node.asText().isBlank()) {
                return identifier(body, "channel", null, 40);
            }
        }
        String cepChannel = cepContext.channelType();
        if ((cepChannel == null || cepChannel.isBlank()) && cepContext.inboundEvent() != null) {
            cepChannel = cepContext.inboundEvent().channelType();
        }
        if (cepChannel != null && !cepChannel.isBlank()) {
            String normalized = cepChannel.strip().toLowerCase(Locale.ROOT);
            if (normalized.codePoints().anyMatch(Character::isISOControl)) {
                throw bad("INVALID_EXTERNAL_IDENTIFIER", "Channel identifier must not contain control characters.");
            }
            return normalized.length() > 40 ? normalized.substring(0, 40) : normalized;
        }
        return "api";
    }

    private Map<String, Object> mergeCustomerContext(Map<String, Object> explicit, CepRequestContext cepContext) {
        if (cepContext == null || cepContext.customerProfile() == null) {
            return explicit;
        }
        CepRequestContext.CustomerProfile profile = cepContext.customerProfile();
        Map<String, Object> merged = explicit == null ? new LinkedHashMap<>() : new LinkedHashMap<>(explicit);
        putIfMissingOrBlank(merged, "externalId", profile.customerId());
        putIfMissingOrBlank(merged, "fullName", profile.name());
        putIfMissingOrBlank(merged, "phone", profile.phone());
        putIfMissingOrBlank(merged, "email", profile.email());
        return merged.isEmpty() ? explicit : merged;
    }

    private static void putIfMissingOrBlank(Map<String, Object> target, String key, String value) {
        if (value == null || value.isBlank() || target.size() >= MAX_CUSTOMER_CONTEXT_KEYS) {
            return;
        }
        Object existing = target.get(key);
        if (existing == null || (existing instanceof String s && s.isBlank())) {
            target.put(key, value.strip());
        }
    }

    private int countConsecutiveFallbacks(String sessionId, String turnRequestId) {
        List<BotTurn> sessionTurns = turns.findBySession_IdOrderByCreatedAtAscIdAsc(sessionId);
        if (sessionTurns.isEmpty()) return 1;
        int endIdx = sessionTurns.size() - 1;
        for (int i = sessionTurns.size() - 1; i >= 0; i--) {
            if (turnRequestId.equals(sessionTurns.get(i).getRequestId())) {
                endIdx = i;
                break;
            }
        }
        int consecutive = 0;
        for (int i = endIdx; i >= 0; i--) {
            if (!isTurnFallback(sessionTurns.get(i))) break;
            consecutive++;
        }
        return Math.max(1, consecutive);
    }

    private boolean isTurnFallback(BotTurn turn) {
        try {
            JsonNode root = mapper.readTree(turn.getResponseJson());
            return root.path("result").path("fallback").asBoolean(false);
        } catch (Exception ignored) {
            return false;
        }
    }

    private void requireLiveKey(PublishedApiPrincipal principal) {
        requireOwner(principal.ownerId(), principal.botId());
        // Match Studio publication's bot -> key lock order, including when creating a runtime session.
        bots.findAdminWorkspaceBotForUpdate(principal.botId(), principal.ownerId()).orElseThrow(() -> unavailable());
        var rows = jdbc.queryForList("select bot_id from studio_bot_api_keys where id=? for update", principal.keyId());
        if (rows.isEmpty() || !principal.botId().equals(rows.getFirst().get("bot_id"))) throw unavailable();
    }

    /** Admin management shares Studio's workspace; runtime key ownership remains separate below. */
    private Bot requireAdminWorkspaceBot(String actorId, String botId) {
        var actor = users.findById(actorId)
                .filter(user -> user.getRole() == UserRole.ADMIN && user.getStatus() == UserStatus.ACTIVE && !user.isDeleted())
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "API_KEY_ADMIN_REQUIRED",
                        "Tài khoản quản trị đang hoạt động là bắt buộc."));
        return bots.findAdminWorkspaceBot(botId, actor.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "API_KEY_ADMIN_REQUIRED",
                        "Chỉ được xem và cấu hình API key của bot trong kho quản trị dùng chung."));
    }

    private Bot requireOwner(String actorId, String botId) {
        var user = users.findById(actorId).filter(u -> u.getRole()==UserRole.ADMIN && u.getStatus()==UserStatus.ACTIVE && !u.isDeleted())
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN,"API_KEY_OWNER_REQUIRED","Tài khoản quản trị đang hoạt động là bắt buộc."));
        return bots.findByIdAndOwner_Id(botId, user.getId()).orElseThrow(() -> new ApiException(
                HttpStatus.FORBIDDEN,"API_KEY_OWNER_REQUIRED","Chỉ chủ sở hữu bot được xem và cấu hình API key."));
    }
    private int draftLimit(String botId) {
        List<Integer> rows = jdbc.queryForList("select requests_per_minute from studio_bot_api_settings where bot_id=?", Integer.class, botId);
        return rows.isEmpty() ? defaultLimit : rows.getFirst();
    }
    private String identifier(JsonNode body, String field, String fallback, int max) {
        if (!body.has(field) && fallback != null) return fallback;
        String value = requiredText(body, field, max);
        if (!value.equals(value.strip()) || value.codePoints().anyMatch(Character::isISOControl))
            throw bad("INVALID_EXTERNAL_IDENTIFIER", "Identifiers must not contain surrounding whitespace or control characters.");
        return value;
    }
    private String optionalText(JsonNode body, String field, int max) {
        JsonNode node = body == null ? null : body.get(field);
        if (node == null || node.isNull() || node.isMissingNode()) return null;
        if (!node.isTextual() || node.asText().length() > max)
            throw bad("INVALID_REQUEST", "Field " + field + " must be text of at most " + max + " characters.");
        String trimmed = node.asText().trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
    private Map<String, Object> optionalObject(JsonNode body, String field) {
        JsonNode node = body == null ? null : body.get(field);
        if (node == null || node.isNull() || node.isMissingNode()) return null;
        if (!node.isObject() || node.size() > MAX_CUSTOMER_CONTEXT_KEYS)
            throw bad("INVALID_REQUEST", "Field " + field + " must be a bounded JSON object.");
        return mapper.convertValue(node, new TypeReference<Map<String, Object>>() {});
    }
    private ApiException unavailable() { return new ApiException(HttpStatus.UNAUTHORIZED,"INVALID_API_KEY","API key không còn khả dụng."); }
    private String hash(String value) { return HexFormat.of().formatHex(CredentialHasher.sha256(value)); }
    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (Exception exception) { throw new IllegalStateException("API context cannot be serialized.", exception); }
    }
}
