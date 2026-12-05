package com.blueai.service.hubcore;

import com.blueai.config.auth.ApiException;
import com.blueai.model.auth.User;
import com.blueai.model.auth.UserRole;
import com.blueai.model.auth.UserStatus;
import com.blueai.model.hubcore.BotHubCoreConfig;
import com.blueai.model.hubcore.HubCoreReleasePolicy;
import com.blueai.model.studio.Bot;
import com.blueai.repository.auth.UserRepository;
import com.blueai.repository.hubcore.BotHubCoreConfigRepository;
import com.blueai.repository.studio.BotReleaseRepository;
import com.blueai.repository.studio.BotRepository;
import com.blueai.view.hubcore.HubCoreConfigView;
import com.blueai.view.hubcore.HubCoreTestPreviewRequest;
import com.blueai.view.hubcore.HubCoreTestPreviewResponse;
import com.blueai.view.hubcore.UpdateHubCoreConfigRequest;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.util.List;
import java.util.Locale;

@Service
public class HubCoreStudioService {

    public static final List<String> DEFAULT_BLOCKED_FIELDS = List.of(
            "costPrice", "internalMargin", "apiKey", "secret", "password"
    );

    private final UserRepository userRepository;
    private final BotRepository botRepository;
    private final BotReleaseRepository releaseRepository;
    private final BotHubCoreConfigRepository configRepository;
    private final HubCoreCipherService cipherService;
    private final HubCoreClientService clientService;
    private final HubCoreDataFilterService filterService;
    private final ObjectMapper objectMapper;
    private HubCoreRuntimeContextService runtimeContextService;

    @Autowired(required = false)
    public void setRuntimeContextService(HubCoreRuntimeContextService runtimeContextService) {
        this.runtimeContextService = runtimeContextService;
    }

    public HubCoreStudioService(
            UserRepository userRepository,
            BotRepository botRepository,
            BotReleaseRepository releaseRepository,
            BotHubCoreConfigRepository configRepository,
            HubCoreCipherService cipherService,
            HubCoreClientService clientService,
            HubCoreDataFilterService filterService,
            ObjectMapper objectMapper
    ) {
        this.userRepository = userRepository;
        this.botRepository = botRepository;
        this.releaseRepository = releaseRepository;
        this.configRepository = configRepository;
        this.cipherService = cipherService;
        this.clientService = clientService;
        this.filterService = filterService;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public HubCoreConfigView getConfig(String actorId, String botId) {
        Bot bot = requireOwnedBot(actorId, botId);
        return configRepository.findByBotId(bot.getId())
                .map(this::toView)
                .orElseGet(() -> defaultView(bot.getId()));
    }

    @Transactional
    public HubCoreConfigView updateConfig(String actorId, String botId, UpdateHubCoreConfigRequest request) {
        Bot bot = requireEditableBot(actorId, botId);
        boolean enabled = Boolean.TRUE.equals(request.enabled());
        String rawUrl = request.hubCoreUrl() == null ? "" : request.hubCoreUrl().trim();
        if (enabled && rawUrl.isEmpty()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "HUBCORE_URL_REQUIRED",
                    "Vui lòng nhập HubCore Base URL hợp lệ khi bật kết nối HubCore."
            );
        }
        SplitUrlAndEndpoint split = splitFullUrlIfDefaultEndpoint(rawUrl, request.endpointPath());
        String normalizedUrl = null;
        if (!split.baseUrl().isEmpty()) {
            clientService.validateConfigUrl(split.baseUrl());
            normalizedUrl = split.baseUrl().replaceAll("/+$", "");
        }

        String authHeaderName = clientService.normalizeAuthHeaderName(request.authHeaderName());
        String endpointPath = clientService.normalizeEndpointPath(split.endpointPath());
        int maxRecords = validateMaxRecords(request.maxRecords());
        int timeoutMs = validateTimeoutMs(request.timeoutMs());

        List<String> allowedScopes = filterService.normalizeTokenList(request.allowedScopes());
        List<String> allowedFields = filterService.normalizeTokenList(request.allowedFields());
        List<String> blockedFields = request.blockedFields() == null
                ? DEFAULT_BLOCKED_FIELDS
                : filterService.normalizeTokenList(request.blockedFields());

        BotHubCoreConfig config = configRepository.findByBotId(bot.getId())
                .orElseGet(() -> new BotHubCoreConfig(bot.getId()));

        String encryptedApiKey = config.getEncryptedApiKey();
        String apiKeyHint = config.getApiKeyHint();

        if (request.apiKey() != null && !request.apiKey().isBlank()) {
            String trimmedKey = request.apiKey().trim();
            encryptedApiKey = cipherService.encrypt(bot.getId(), trimmedKey);
            apiKeyHint = cipherService.maskApiKeyHint(trimmedKey);
        } else if (Boolean.TRUE.equals(request.clearApiKey())) {
            encryptedApiKey = null;
            apiKeyHint = null;
        }

        config.updateConfiguration(
                enabled,
                normalizedUrl,
                encryptedApiKey,
                apiKeyHint,
                authHeaderName,
                endpointPath,
                writeStringList(allowedScopes),
                writeStringList(allowedFields),
                writeStringList(blockedFields),
                maxRecords,
                timeoutMs
        );
        BotHubCoreConfig saved = configRepository.saveAndFlush(config);
        if (runtimeContextService != null) {
            runtimeContextService.invalidateBotState(bot.getId());
        }

        // If the current draftRevision was already published into an immutable BotRelease,
        // advance draftRevision so the next publish creates a fresh release with the updated HubCore policy.
        if (releaseRepository.findByBot_IdAndRevision(bot.getId(), bot.getDraftRevision()).isPresent()) {
            bot.advanceDraftRevision();
            botRepository.saveAndFlush(bot);
        }

        return toView(saved);
    }

    @Transactional(readOnly = true)
    public HubCoreTestPreviewResponse testPreview(
            String actorId,
            String botId,
            HubCoreTestPreviewRequest request
    ) {
        Bot bot = requireOwnedBot(actorId, botId);
        BotHubCoreConfig saved = configRepository.findByBotId(bot.getId()).orElse(null);

        String candidateUrl = resolveStringOverride(
                request == null ? null : request.hubCoreUrl(),
                saved == null ? null : saved.getHubCoreUrl()
        );
        String candidateEndpointPath = resolveStringOverride(
                request == null ? null : request.endpointPath(),
                saved == null ? BotHubCoreConfig.DEFAULT_ENDPOINT_PATH : saved.getEndpointPath()
        );
        SplitUrlAndEndpoint split = splitFullUrlIfDefaultEndpoint(candidateUrl, candidateEndpointPath);
        String effectiveUrl = split.baseUrl();
        if (effectiveUrl == null || effectiveUrl.isBlank()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "HUBCORE_URL_REQUIRED",
                    "Vui lòng nhập HubCore Base URL trước khi kiểm tra kết nối."
            );
        }
        clientService.validateConfigUrl(effectiveUrl);

        String effectiveAuthHeader = clientService.normalizeAuthHeaderName(
                resolveStringOverride(
                        request == null ? null : request.authHeaderName(),
                        saved == null ? BotHubCoreConfig.DEFAULT_AUTH_HEADER : saved.getAuthHeaderName()
                )
        );
        String effectiveEndpointPath = clientService.normalizeEndpointPath(split.endpointPath());
        int effectiveMaxRecords = request != null && request.maxRecords() != null
                ? validateMaxRecords(request.maxRecords())
                : (saved == null ? BotHubCoreConfig.DEFAULT_MAX_RECORDS : filterService.clampMaxRecords(saved.getMaxRecords()));
        int effectiveTimeoutMs = request != null && request.timeoutMs() != null
                ? validateTimeoutMs(request.timeoutMs())
                : (saved == null ? BotHubCoreConfig.DEFAULT_TIMEOUT_MS : clientService.clampTimeoutMs(saved.getTimeoutMs()));

        List<String> effectiveScopes = request != null && request.allowedScopes() != null
                ? filterService.normalizeTokenList(request.allowedScopes())
                : (saved == null ? List.of() : readStringList(saved.getAllowedScopesJson(), List.of()));
        List<String> effectiveAllowedFields = request != null && request.allowedFields() != null
                ? filterService.normalizeTokenList(request.allowedFields())
                : (saved == null ? List.of() : readStringList(saved.getAllowedFieldsJson(), List.of()));
        List<String> effectiveBlockedFields = request != null && request.blockedFields() != null
                ? filterService.normalizeTokenList(request.blockedFields())
                : (saved == null ? DEFAULT_BLOCKED_FIELDS : readStringList(saved.getBlockedFieldsJson(), DEFAULT_BLOCKED_FIELDS));

        String effectiveApiKey = null;
        if (request != null && request.apiKey() != null && !request.apiKey().isBlank()) {
            effectiveApiKey = request.apiKey().trim();
        } else if (request == null || !Boolean.TRUE.equals(request.clearApiKey())) {
            boolean savedHasOrigin = saved != null && saved.getHubCoreUrl() != null && !saved.getHubCoreUrl().isBlank();
            boolean savedHasStoredKey = saved != null && saved.getEncryptedApiKey() != null && !saved.getEncryptedApiKey().isBlank();
            if (savedHasOrigin && !hasSameOrigin(effectiveUrl, saved.getHubCoreUrl())) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "HUBCORE_API_KEY_ORIGIN_MISMATCH",
                        "Không thể dùng cấu hình/API key đã lưu cho một máy chủ HubCore khác. Vui lòng nhập API key mới hoặc bật clearApiKey."
                );
            }
            if (savedHasStoredKey) {
                if (!savedHasOrigin || !hasSameOrigin(effectiveUrl, saved.getHubCoreUrl())) {
                    throw new ApiException(
                            HttpStatus.BAD_REQUEST,
                            "HUBCORE_API_KEY_ORIGIN_MISMATCH",
                            "Không thể giải mã và gửi API key đã lưu tới máy chủ HubCore khác."
                    );
                }
                effectiveApiKey = cipherService.decrypt(bot.getId(), saved.getEncryptedApiKey());
            }
        }

        String sampleQuery = request == null || request.sampleQuery() == null || request.sampleQuery().isBlank()
                ? null
                : request.sampleQuery().trim();

        HubCoreClientService.HubCoreFetchResult fetchResult = clientService.fetch(
                effectiveUrl,
                effectiveEndpointPath,
                effectiveAuthHeader,
                effectiveApiKey,
                sampleQuery,
                effectiveScopes,
                effectiveTimeoutMs
        );

        if (!fetchResult.reachable() || fetchResult.jsonBody() == null) {
            return new HubCoreTestPreviewResponse(
                    false,
                    fetchResult.statusCode(),
                    fetchResult.latencyMs(),
                    0,
                    0,
                    List.of(),
                    List.of(),
                    fetchResult.diagnosticMessage()
            );
        }

        HubCoreDataFilterService.FilterResult filtered = filterService.filter(
                fetchResult.jsonBody(),
                effectiveScopes,
                effectiveAllowedFields,
                effectiveBlockedFields,
                effectiveMaxRecords,
                sampleQuery
        );

        String summaryMessage = "Kết nối HubCore thành công (HTTP " + fetchResult.statusCode()
                + ", trả về " + filtered.returnedRecords() + "/" + filtered.totalRawRecords() + " bản ghi sau lọc bảo mật).";

        return new HubCoreTestPreviewResponse(
                true,
                fetchResult.statusCode(),
                fetchResult.latencyMs(),
                filtered.totalRawRecords(),
                filtered.returnedRecords(),
                filtered.strippedFields(),
                filtered.filteredRecords(),
                summaryMessage
        );
    }

    @Transactional(readOnly = true)
    public HubCoreReleasePolicy resolveDraftPolicy(String botId) {
        if (botId == null || botId.isBlank()) {
            return HubCoreReleasePolicy.disabled();
        }
        return configRepository.findByBotId(botId)
                .map(config -> new HubCoreReleasePolicy(
                        config.isEnabled() && config.getHubCoreUrl() != null && !config.getHubCoreUrl().isBlank(),
                        config.getHubCoreUrl(),
                        config.getEncryptedApiKey(),
                        config.getAuthHeaderName(),
                        config.getEndpointPath(),
                        readStringList(config.getAllowedScopesJson(), List.of()),
                        readStringList(config.getAllowedFieldsJson(), List.of()),
                        readStringList(config.getBlockedFieldsJson(), DEFAULT_BLOCKED_FIELDS),
                        config.getMaxRecords(),
                        config.getTimeoutMs()
                ))
                .orElseGet(HubCoreReleasePolicy::disabled);
    }

    private HubCoreConfigView toView(BotHubCoreConfig config) {
        boolean keyConfigured = config.getEncryptedApiKey() != null && !config.getEncryptedApiKey().isBlank();
        return new HubCoreConfigView(
                config.getBotId(),
                config.isEnabled(),
                config.getHubCoreUrl() == null ? "" : config.getHubCoreUrl(),
                keyConfigured,
                keyConfigured ? config.getApiKeyHint() : null,
                config.getAuthHeaderName(),
                config.getEndpointPath(),
                readStringList(config.getAllowedScopesJson(), List.of()),
                readStringList(config.getAllowedFieldsJson(), List.of()),
                readStringList(config.getBlockedFieldsJson(), DEFAULT_BLOCKED_FIELDS),
                config.getMaxRecords(),
                config.getTimeoutMs(),
                config.getUpdatedAt()
        );
    }

    private HubCoreConfigView defaultView(String botId) {
        return new HubCoreConfigView(
                botId,
                false,
                "",
                false,
                null,
                BotHubCoreConfig.DEFAULT_AUTH_HEADER,
                BotHubCoreConfig.DEFAULT_ENDPOINT_PATH,
                List.of(),
                List.of(),
                DEFAULT_BLOCKED_FIELDS,
                BotHubCoreConfig.DEFAULT_MAX_RECORDS,
                BotHubCoreConfig.DEFAULT_TIMEOUT_MS,
                null
        );
    }

    private static int validateMaxRecords(Integer maxRecords) {
        if (maxRecords == null) {
            return BotHubCoreConfig.DEFAULT_MAX_RECORDS;
        }
        if (maxRecords < HubCoreDataFilterService.MIN_MAX_RECORDS
                || maxRecords > HubCoreDataFilterService.MAX_MAX_RECORDS) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "HUBCORE_MAX_RECORDS_INVALID",
                    "Số bản ghi tối đa (maxRecords) phải nằm trong khoảng từ 1 đến 100."
            );
        }
        return maxRecords;
    }

    private static int validateTimeoutMs(Integer timeoutMs) {
        if (timeoutMs == null) {
            return BotHubCoreConfig.DEFAULT_TIMEOUT_MS;
        }
        if (timeoutMs < HubCoreClientService.MIN_TIMEOUT_MS
                || timeoutMs > HubCoreClientService.MAX_TIMEOUT_MS) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "HUBCORE_TIMEOUT_INVALID",
                    "Thời gian chờ (timeoutMs) phải nằm trong khoảng từ 500 đến 15000 ms."
            );
        }
        return timeoutMs;
    }

    private static String resolveStringOverride(String overrideValue, String fallbackValue) {
        if (overrideValue != null && !overrideValue.isBlank()) {
            return overrideValue.trim();
        }
        return fallbackValue;
    }

    record SplitUrlAndEndpoint(String baseUrl, String endpointPath) {
    }

    static SplitUrlAndEndpoint splitFullUrlIfDefaultEndpoint(String rawHubCoreUrl, String rawEndpointPath) {
        String trimmedUrl = rawHubCoreUrl == null ? "" : rawHubCoreUrl.trim();
        if (trimmedUrl.isEmpty() || !isDefaultOrBlankEndpoint(rawEndpointPath)) {
            return new SplitUrlAndEndpoint(trimmedUrl, rawEndpointPath);
        }
        try {
            URI parsed = URI.create(trimmedUrl);
            String scheme = parsed.getScheme();
            String authority = parsed.getRawAuthority();
            if (scheme == null || authority == null || authority.isBlank()
                    || parsed.getRawUserInfo() != null
                    || parsed.getRawFragment() != null) {
                return new SplitUrlAndEndpoint(trimmedUrl, rawEndpointPath);
            }
            String rawPath = parsed.getRawPath();
            if (rawPath == null || rawPath.isEmpty() || "/".equals(rawPath)) {
                return new SplitUrlAndEndpoint(trimmedUrl, rawEndpointPath);
            }
            String cleanPath = rawPath.length() > 1 ? rawPath.replaceAll("/+$", "") : rawPath;
            if (cleanPath.isEmpty() || "/".equals(cleanPath)) {
                return new SplitUrlAndEndpoint(trimmedUrl, rawEndpointPath);
            }
            String rawQuery = parsed.getRawQuery();
            String splitEndpoint = (rawQuery != null && !rawQuery.isBlank())
                    ? cleanPath + "?" + rawQuery
                    : cleanPath;
            String baseOrigin = scheme + "://" + authority;
            return new SplitUrlAndEndpoint(baseOrigin, splitEndpoint);
        } catch (IllegalArgumentException ignored) {
            return new SplitUrlAndEndpoint(trimmedUrl, rawEndpointPath);
        }
    }

    private static boolean isDefaultOrBlankEndpoint(String rawEndpointPath) {
        if (rawEndpointPath == null || rawEndpointPath.isBlank()) {
            return true;
        }
        String trimmed = rawEndpointPath.trim();
        return "/".equals(trimmed) || BotHubCoreConfig.DEFAULT_ENDPOINT_PATH.equals(trimmed);
    }

    static boolean hasSameOrigin(String candidateUrl, String savedUrl) {
        if (candidateUrl == null || candidateUrl.isBlank() || savedUrl == null || savedUrl.isBlank()) {
            return false;
        }
        try {
            URI candidate = URI.create(candidateUrl.trim());
            URI saved = URI.create(savedUrl.trim());
            String candidateScheme = candidate.getScheme();
            String savedScheme = saved.getScheme();
            String candidateHost = stripBrackets(candidate.getHost());
            String savedHost = stripBrackets(saved.getHost());
            if (candidateScheme == null || savedScheme == null || candidateHost == null || savedHost == null) {
                return false;
            }
            if (candidate.getRawUserInfo() != null || saved.getRawUserInfo() != null) {
                return false;
            }
            return candidateScheme.equalsIgnoreCase(savedScheme)
                    && candidateHost.toLowerCase(Locale.ROOT).equals(savedHost.toLowerCase(Locale.ROOT))
                    && effectivePort(candidate) == effectivePort(saved);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private static String stripBrackets(String host) {
        if (host != null && host.startsWith("[") && host.endsWith("]") && host.length() > 2) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }

    private Bot requireOwnedBot(String actorId, String botId) {
        User actor = requireActiveUser(actorId);
        var bot = actor.getRole() == UserRole.ADMIN
                ? botRepository.findAdminWorkspaceBot(botId, actorId)
                : botRepository.findByIdAndOwner_Id(botId, actorId);
        return bot.orElseThrow(() -> new ApiException(
                HttpStatus.NOT_FOUND, "BOT_NOT_FOUND", "Không tìm thấy chatbot."));
    }

    private Bot requireEditableBot(String actorId, String botId) {
        User actor = requireActiveUser(actorId);
        var bot = actor.getRole() == UserRole.ADMIN
                ? botRepository.findAdminWorkspaceBotForUpdate(botId, actorId)
                : botRepository.findByIdAndOwner_Id(botId, actorId);
        return bot.orElseThrow(() -> new ApiException(
                HttpStatus.NOT_FOUND, "BOT_NOT_FOUND", "Không tìm thấy chatbot."));
    }

    private User requireActiveUser(String actorId) {
        User actor = userRepository.findById(actorId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.UNAUTHORIZED, "USER_NOT_FOUND", "User no longer exists."));
        if (actor.getStatus() != UserStatus.ACTIVE || actor.isDeleted()) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN, "USER_DISABLED", "User account is disabled.");
        }
        return actor;
    }

    private String writeStringList(List<String> values) {
        try {
            return objectMapper.writeValueAsString(values == null ? List.of() : values);
        } catch (JsonProcessingException exception) {
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "HUBCORE_SERIALIZATION_FAILED",
                    "Không thể lưu danh sách cấu hình HubCore."
            );
        }
    }

    private List<String> readStringList(String json, List<String> fallback) {
        if (json == null || json.isBlank()) {
            return fallback;
        }
        try {
            List<String> parsed = objectMapper.readValue(json, new TypeReference<List<String>>() {});
            return parsed == null ? fallback : List.copyOf(parsed);
        } catch (JsonProcessingException exception) {
            return fallback;
        }
    }
}
