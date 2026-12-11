package com.blueai.studio.service;

import com.blueai.ai.task.service.PublishedBotApiService;
import com.blueai.auth.exception.ApiException;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.auth.model.UserStatus;
import com.blueai.auth.repository.UserRepository;
import com.blueai.hubcore.service.HubCoreRuntimeContextService;
import com.blueai.hubcore.service.HubCoreStudioService;
import com.blueai.quota.AiUsageActor;
import com.blueai.rag.chat.dto.RagSourceResponse;
import com.blueai.rag.chat.locale.BilingualReplyService;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.RagChatService;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.rag.chat.locale.ReplyLanguages;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.blueai.rag.document.model.DocumentStatus;
import com.blueai.rag.document.repository.RagDocumentRepository;
import com.blueai.studio.dto.BotStudioDtos.BotConfigurationResponse;
import com.blueai.studio.dto.BotStudioDtos.BotSessionDetailResponse;
import com.blueai.studio.dto.BotStudioDtos.BotSessionSummaryResponse;
import com.blueai.studio.dto.BotStudioDtos.BotSessionTurnResponse;
import com.blueai.studio.dto.BotStudioDtos.BotSummaryResponse;
import com.blueai.studio.dto.BotStudioDtos.CreateBotRequest;
import com.blueai.studio.dto.BotStudioDtos.CustomizationInput;
import com.blueai.studio.dto.BotStudioDtos.DialogTrace;
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.dto.BotStudioDtos.PreviewRequest;
import com.blueai.studio.dto.BotStudioDtos.PublishResponse;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageResponse;
import com.blueai.studio.dto.BotStudioDtos.RuntimeResponse;
import com.blueai.studio.dto.BotStudioDtos.SaveConfigurationRequest;
import com.blueai.studio.model.Bot;
import com.blueai.studio.model.BotCreationTemplate;
import com.blueai.studio.model.BotRelease;
import com.blueai.studio.model.BotSession;
import com.blueai.studio.model.BotStatus;
import com.blueai.studio.model.BotTurn;
import com.blueai.studio.repository.BotDialogNodeRepository;
import com.blueai.studio.repository.BotEntityDefinitionRepository;
import com.blueai.studio.repository.BotEntityValueRepository;
import com.blueai.studio.repository.BotIntentRepository;
import com.blueai.studio.repository.BotReleaseRepository;
import com.blueai.studio.repository.BotRepository;
import com.blueai.studio.repository.BotSessionRepository;
import com.blueai.studio.repository.BotTurnRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class BotStudioService {

    private final UserRepository userRepository;
    private final BotRepository botRepository;
    private final BotReleaseRepository releaseRepository;
    private final RagChatService ragChatService;
    private final ObjectMapper objectMapper;
    private final RagDocumentRepository documentRepository;
    private final PublishedBotApiService publishedApi;
    private final BotStudioSnapshotMapper snapshotMapper;
    private final BotStudioConfigurationManager configurationManager;
    private final BotSessionRepository sessionRepository;
    private final BotTurnRepository turnRepository;
    private HubCoreStudioService hubCoreStudioService;
    private HubCoreRuntimeContextService hubCoreRuntimeContextService;
    private TransactionTemplate readTransactionTemplate;

    @Autowired(required = false)
    public void setTransactionManager(PlatformTransactionManager transactionManager) {
        if (transactionManager == null) {
            this.readTransactionTemplate = null;
        } else {
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            template.setReadOnly(true);
            this.readTransactionTemplate = template;
        }
    }

    @Autowired(required = false)
    public void setHubCoreStudioService(HubCoreStudioService hubCoreStudioService) {
        this.hubCoreStudioService = hubCoreStudioService;
    }

    @Autowired(required = false)
    public void setHubCoreRuntimeContextService(HubCoreRuntimeContextService hubCoreRuntimeContextService) {
        this.hubCoreRuntimeContextService = hubCoreRuntimeContextService;
    }

    public BotStudioService(
            UserRepository userRepository,
            BotRepository botRepository,
            BotIntentRepository intentRepository,
            BotEntityDefinitionRepository entityRepository,
            BotEntityValueRepository entityValueRepository,
            BotDialogNodeRepository dialogNodeRepository,
            BotReleaseRepository releaseRepository,
            DialogRuntimeService runtimeService,
            RagChatService ragChatService,
            ObjectMapper objectMapper,
            RagDocumentRepository documentRepository,
            PublishedBotApiService publishedApi
    ) {
        this(userRepository, botRepository, intentRepository, entityRepository, entityValueRepository,
                dialogNodeRepository, releaseRepository, runtimeService, ragChatService, objectMapper,
                documentRepository, publishedApi, null, null);
    }

    @Autowired
    public BotStudioService(
            UserRepository userRepository,
            BotRepository botRepository,
            BotIntentRepository intentRepository,
            BotEntityDefinitionRepository entityRepository,
            BotEntityValueRepository entityValueRepository,
            BotDialogNodeRepository dialogNodeRepository,
            BotReleaseRepository releaseRepository,
            DialogRuntimeService runtimeService,
            RagChatService ragChatService,
            ObjectMapper objectMapper,
            RagDocumentRepository documentRepository,
            PublishedBotApiService publishedApi,
            BotSessionRepository sessionRepository,
            BotTurnRepository turnRepository
    ) {
        this.userRepository = userRepository;
        this.botRepository = botRepository;
        this.releaseRepository = releaseRepository;
        this.ragChatService = ragChatService;
        this.objectMapper = objectMapper;
        this.documentRepository = documentRepository;
        this.publishedApi = publishedApi;
        this.sessionRepository = sessionRepository;
        this.turnRepository = turnRepository;
        this.snapshotMapper = new BotStudioSnapshotMapper(
                intentRepository, entityRepository, entityValueRepository, dialogNodeRepository, objectMapper);
        this.configurationManager = new BotStudioConfigurationManager(
                intentRepository, entityRepository, entityValueRepository, dialogNodeRepository, snapshotMapper);
    }

    @Transactional(readOnly = true)
    public List<BotSummaryResponse> list(String ownerId) {
        User actor = requireActiveUser(ownerId);
        var bots = actor.getRole() == UserRole.ADMIN
                ? botRepository.findAdminWorkspaceBots(ownerId)
                : botRepository.findByOwner_IdOrderByUpdatedAtDesc(ownerId);
        return bots.stream().map(snapshotMapper::summary).toList();
    }

    @Transactional
    public BotConfigurationResponse create(String ownerId, CreateBotRequest request) {
        User owner = requireActiveUser(ownerId);
        String locale = BotStudioStarterTemplates.blankToDefault(request.locale(), "vi-VN");
        String timezone = BotStudioStarterTemplates.blankToDefault(request.timezone(), "Asia/Ho_Chi_Minh");
        Bot bot = botRepository.saveAndFlush(new Bot(
                owner,
                request.name().trim(),
                BotStudioStarterTemplates.trimToNull(request.description()),
                locale,
                timezone));
        if (request.template() == BotCreationTemplate.SALES_DEMO
                || request.template() == BotCreationTemplate.RAG_DIALOG_DEMO) {
            var template = SalesDialogDemoTemplate.load(objectMapper);
            configurationManager.validate(template.intents(), template.entities(), template.dialogNodes());
            bot.updateCustomization(request.template() == BotCreationTemplate.RAG_DIALOG_DEMO, null);
            configurationManager.persistConfiguration(
                    bot, template.intents(), template.entities(), template.dialogNodes());
        } else if (request.template() == BotCreationTemplate.STARTER
                || !Boolean.FALSE.equals(request.includeStarterTemplate())) {
            configurationManager.persistConfiguration(
                    bot,
                    BotStudioStarterTemplates.starterIntents(),
                    BotStudioStarterTemplates.starterEntities(),
                    BotStudioStarterTemplates.starterNodes());
        }
        return configuration(bot);
    }

    @Transactional(readOnly = true)
    public BotConfigurationResponse get(String ownerId, String botId) {
        return configuration(requireOwnedBot(ownerId, botId));
    }

    @Transactional(readOnly = true)
    public List<BotSessionSummaryResponse> listSessions(String ownerId, String botId, int limit) {
        if (limit < 1 || limit > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SESSION_LIMIT", "limit must be between 1 and 100.");
        }
        Bot bot = requireOwnedBot(ownerId, botId);
        List<BotSession> sessions = sessionRepository.findByBot_IdOrderByUpdatedAtDescIdDesc(
                bot.getId(), PageRequest.of(0, limit));
        if (sessions.isEmpty()) {
            return List.of();
        }
        List<String> sessionIds = sessions.stream().map(BotSession::getId).toList();
        Map<String, List<BotTurn>> turnsBySession = new HashMap<>();
        for (BotTurn turn : turnRepository.findBySession_IdInOrderByCreatedAtAscIdAsc(sessionIds)) {
            turnsBySession.computeIfAbsent(turn.getSession().getId(), ignored -> new ArrayList<>()).add(turn);
        }
        return sessions.stream()
                .map(session -> toSessionSummary(session, turnsBySession.getOrDefault(session.getId(), List.of())))
                .toList();
    }

    @Transactional(readOnly = true)
    public BotSessionDetailResponse getSession(String ownerId, String botId, String sessionId) {
        Bot bot = requireOwnedBot(ownerId, botId);
        BotSession session = sessionRepository.findByIdAndBot_Id(sessionId, bot.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "Không tìm thấy phiên chatbot."));
        List<BotTurn> turns = turnRepository.findBySession_IdOrderByCreatedAtAscIdAsc(session.getId());
        BotRuntimeService.WidgetState state = parseSessionState(session);
        List<BotSessionTurnResponse> turnResponses = toTurnResponses(state, turns);
        int fallbackCount = (int) turnResponses.stream().filter(BotSessionTurnResponse::fallback).count();
        int positiveCount = (int) turnResponses.stream().filter(turn -> "up".equals(turn.feedback())).count();
        int negativeCount = (int) turnResponses.stream().filter(turn -> "down".equals(turn.feedback())).count();
        return new BotSessionDetailResponse(
                session.getId(),
                session.getReleaseId(),
                resolveSessionLanguage(state),
                session.getTurnCount(),
                fallbackCount,
                positiveCount,
                negativeCount,
                session.getCreatedAt(),
                session.getUpdatedAt(),
                session.getExpiresAt(),
                turnResponses
        );
    }

    private BotSessionSummaryResponse toSessionSummary(BotSession session, List<BotTurn> turns) {
        BotRuntimeService.WidgetState state = parseSessionState(session);
        List<BotSessionTurnResponse> turnResponses = toTurnResponses(state, turns);
        int fallbackCount = (int) turnResponses.stream().filter(BotSessionTurnResponse::fallback).count();
        int positiveCount = (int) turnResponses.stream().filter(turn -> "up".equals(turn.feedback())).count();
        int negativeCount = (int) turnResponses.stream().filter(turn -> "down".equals(turn.feedback())).count();
        String lastUserMessage = null;
        for (int i = turnResponses.size() - 1; i >= 0; i--) {
            String candidate = turnResponses.get(i).userMessage();
            if (candidate != null && !candidate.isBlank()) {
                lastUserMessage = candidate;
                break;
            }
        }
        return new BotSessionSummaryResponse(
                session.getId(),
                session.getReleaseId(),
                resolveSessionLanguage(state),
                session.getTurnCount(),
                fallbackCount,
                positiveCount,
                negativeCount,
                lastUserMessage,
                session.getCreatedAt(),
                session.getUpdatedAt(),
                session.getExpiresAt()
        );
    }

    private BotRuntimeService.WidgetState parseSessionState(BotSession session) {
        try {
            return BotRuntimeService.readWidgetState(objectMapper, session.getStateJson());
        } catch (ApiException exception) {
            return new BotRuntimeService.WidgetState(null, List.of(), Map.of(), Map.of());
        }
    }

    private List<BotSessionTurnResponse> toTurnResponses(BotRuntimeService.WidgetState state, List<BotTurn> turns) {
        List<LlmChatMessage> historyUsers = state.history().stream()
                .filter(item -> "user".equals(item.role()))
                .toList();
        int historyCursor = 0;
        List<BotSessionTurnResponse> result = new ArrayList<>(turns.size());
        for (BotTurn turn : turns) {
            RuntimeMessageResponse parsed = readTurnResponse(turn);
            var output = parsed == null ? null : parsed.result();
            String userMessage = state.userMessages().get(turn.getRequestId());
            if (userMessage == null && turn.getRequestDigest() != null) {
                for (int i = historyCursor; i < historyUsers.size(); i++) {
                    String candidate = historyUsers.get(i).content();
                    if (candidate != null && BotRuntimeService.sha256Hex(candidate).equals(turn.getRequestDigest())) {
                        userMessage = candidate;
                        historyCursor = i + 1;
                        break;
                    }
                }
            }
            AnswerStatus status = output == null ? AnswerStatus.ANSWERED : output.answerStatus();
            boolean fallback = output != null && (output.fallback()
                    || status == AnswerStatus.SAFE_FALLBACK
                    || status == AnswerStatus.INSUFFICIENT_EVIDENCE);
            result.add(new BotSessionTurnResponse(
                    turn.getRequestId(),
                    userMessage,
                    output == null ? null : output.message(),
                    fallback,
                    status,
                    state.feedback().get(turn.getRequestId()),
                    turn.getCreatedAt()
            ));
        }
        return List.copyOf(result);
    }

    private RuntimeMessageResponse readTurnResponse(BotTurn turn) {
        try {
            return objectMapper.readValue(turn.getResponseJson(), RuntimeMessageResponse.class);
        } catch (JsonProcessingException exception) {
            return null;
        }
    }

    private static String resolveSessionLanguage(BotRuntimeService.WidgetState state) {
        String code = state.dialogContext() == null ? null : state.dialogContext().replyLanguage();
        return code == null || code.isBlank() ? "vi" : ReplyLanguages.canonical(code);
    }

    @Transactional
    public BotConfigurationResponse save(String ownerId, String botId, SaveConfigurationRequest request) {
        Bot bot = requireEditableBot(ownerId, botId);
        if (bot.getDraftRevision() != request.expectedRevision()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "REVISION_CONFLICT",
                    "Bản nháp đã được thay đổi ở nơi khác. Hãy tải lại trước khi lưu.");
        }
        boolean dialogEnabled = request.dialogEnabled() == null ? bot.isDialogEnabled() : request.dialogEnabled();
        configurationManager.validateRuntimeOptions(dialogEnabled, !Boolean.FALSE.equals(request.blueAiCoreEnabled()));
        List<String> publicDocuments = request.widgetDocumentIds() == null
                ? snapshotMapper.publicDocumentIds(bot)
                : request.widgetDocumentIds().stream().distinct().toList();
        validatePublicDocuments(ownerId, publicDocuments);
        bot.updateRuntimeOptions(dialogEnabled, snapshotMapper.writeJson(publicDocuments));
        configurationManager.validate(request.intents(), request.entities(), request.dialogNodes());
        bot.updateMetadata(
                request.name().trim(),
                BotStudioStarterTemplates.trimToNull(request.description()),
                request.locale().trim(),
                request.timezone().trim());
        CustomizationInput customization = BotStudioStarterTemplates.customization(request.customization());
        bot.updateCustomization(
                !Boolean.FALSE.equals(request.blueAiCoreEnabled()),
                BotStudioStarterTemplates.trimToNull(request.customInstructions()),
                customization.identityRole(),
                customization.tonePreset(),
                customization.answerLength(),
                customization.responseStructure(),
                customization.proactivity(),
                customization.citationPolicy(),
                customization.noSourcePolicy(),
                customization.preferredTerms(),
                customization.forbiddenTerms(),
                customization.fallbackMessage(),
                customization.escalationMessage(),
                customization.responseProfile());
        configurationManager.replaceConfiguration(bot, request.intents(), request.entities(), request.dialogNodes());
        bot.advanceDraftRevision();
        botRepository.saveAndFlush(bot);
        return configuration(bot);
    }

    public RuntimeResponse preview(String ownerId, String botId, PreviewRequest request) {
        BotSnapshot snapshot = readTransactionTemplate == null
                ? snapshot(requireOwnedBot(ownerId, botId))
                : readTransactionTemplate.execute(status -> snapshot(requireOwnedBot(ownerId, botId)));
        var language = ReplyLanguagePolicy.resolve(
                request.message(),
                request.context() == null ? null : request.context().languageState(),
                request.history().stream()
                        .map(item -> new LlmChatMessage(item.role(), item.content()))
                        .toList());
        BilingualReplyService.bindLanguage(language);
        ragChatService.checkUserQuota(ownerId);
        if (request.context() == null
                && (request.conversationId() == null || request.conversationId().isBlank())
                && !request.history().isEmpty()) {
            request = new PreviewRequest(
                    request.message(),
                    new PreviewContext(null, null, null, Map.of()).withLanguage(language),
                    request.conversationId(),
                    request.history());
        }
        PreviewRequest effectiveRequest = request;
        AiUsageActor.Scope scope = AiUsageActor.current() == null
                ? AiUsageActor.forOwner(ownerId, "COMPLETION")
                : () -> { };
        try (scope) {
            var grounding = (hubCoreRuntimeContextService != null && snapshot.isHubCoreEnabled()
                    && !Boolean.FALSE.equals(snapshot.blueAiCoreEnabled()))
                    ? hubCoreRuntimeContextService.resolveRuntimeContext(snapshot, effectiveRequest.message())
                    : HubCoreRuntimeContextService.HubCoreGrounding.disabled();
            BotSnapshot effectiveSnapshot = hubCoreRuntimeContextService == null
                    ? snapshot
                    : hubCoreRuntimeContextService.enrichSnapshot(snapshot, grounding);
            // The first turn must use the same language, evidence and Core-off policy as later turns.
            RuntimeResponse response = ragChatService.previewWithSnapshot(ownerId, effectiveSnapshot, effectiveRequest);
            if (hubCoreRuntimeContextService != null && grounding.hasRecords() && !response.dialogHandled()
                    && (response.context() == null || response.context().pendingEntity() == null) && response.fallback()) {
                RuntimeResponse hubCoreFallback = composeHubCorePreviewFallback(
                        snapshot, effectiveRequest, language, grounding, response);
                if (hubCoreFallback != null) {
                    return hubCoreFallback;
                }
            }
            return response;
        }
    }

    private RuntimeResponse composeHubCorePreviewFallback(BotSnapshot snapshot, PreviewRequest request,
            ReplyLanguagePolicy.State language, HubCoreRuntimeContextService.HubCoreGrounding grounding,
            RuntimeResponse baseResponse) {
        var history = request.history().stream().map(item -> new LlmChatMessage(item.role(), item.content())).toList();
        var hubCoreReply = hubCoreRuntimeContextService.composeGroundedHubCoreReply(
                snapshot, request.message(), history, language, grounding);
        if (hubCoreReply == null) {
            return null;
        }
        var hubCoreSource = new RagSourceResponse("hubcore-" + snapshot.botId(), "HubCore Governed Context",
                "hubcore-live-1", 1.0, grounding.promptContextJson(), "HUBCORE_CONTEXT", "READY");
        var visited = baseResponse.trace() == null ? List.<String>of() : baseResponse.trace().visitedNodes();
        return new RuntimeResponse(hubCoreReply.text(), baseResponse.matchedIntent(), baseResponse.recognizedEntities(),
                "BlueAI Core", baseResponse.context(), hubCoreReply.fallback())
                .withTrace(new DialogTrace("HUBCORE",
                        "Đã trả lời từ dữ liệu HubCore sau khi lọc theo chính sách Data Governance.", visited, Map.of(), null))
                .withEvidence(List.of(hubCoreSource), baseResponse.contextSources())
                .withAnswerStatus(hubCoreReply.status());
    }

    @Transactional
    public PublishResponse publish(String ownerId, String botId) {
        Bot bot = requireEditableBot(ownerId, botId);
        BotSnapshot snapshot = snapshot(bot);
        configurationManager.validateRuntimeOptions(
                snapshot.isDialogEnabled(), !Boolean.FALSE.equals(snapshot.blueAiCoreEnabled()));
        validatePublicDocuments(ownerId, snapshot.publicDocumentIds());
        configurationManager.validate(snapshot.intents(), snapshot.entities(), snapshot.dialogNodes());
        BotRelease release = releaseRepository.findByBot_IdAndRevision(botId, bot.getDraftRevision())
                .orElseGet(() -> releaseRepository.saveAndFlush(new BotRelease(
                        bot,
                        bot.getDraftRevision(),
                        snapshotMapper.writeJson(snapshot))));
        bot.publish(release.getId());
        botRepository.saveAndFlush(bot);
        publishedApi.publish(bot, release);
        return new PublishResponse(release.getId(), release.getRevision(), bot.getPublicKey(), release.getCreatedAt());
    }

    @Transactional
    public BotConfigurationResponse activate(String ownerId, String botId) {
        User owner = requireActiveUser(ownerId);
        if (owner.getRole() != UserRole.ADMIN) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "STUDIO_ADMIN_REQUIRED",
                    "Chỉ Admin mới có thể áp dụng cấu hình cho Hỏi BlueAI.");
        }
        Bot bot = activateBot(ownerId, botId);
        return configuration(bot);
    }

    @Transactional(readOnly = true)
    public BotConfigurationResponse active() {
        return botRepository.findByActiveTrueOrderByUpdatedAtDesc().stream()
                .filter(bot -> bot.getStatus() == BotStatus.PUBLISHED && bot.getPublishedReleaseId() != null)
                .findFirst()
                .flatMap(bot -> {
                    String releaseId = bot.getActiveReleaseId() == null
                            ? bot.getPublishedReleaseId()
                            : bot.getActiveReleaseId();
                    return releaseRepository.findByIdAndBot_Id(releaseId, bot.getId());
                })
                .map(snapshotMapper::activeConfiguration)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        "ACTIVE_BLUEAI_NOT_CONFIGURED",
                        "Chưa có cấu hình BlueAI chính được kích hoạt."));
    }

    BotSnapshot snapshot(Bot bot) {
        var hubCorePolicy = hubCoreStudioService == null
                ? null
                : hubCoreStudioService.resolveDraftPolicy(bot.getId());
        return snapshotMapper.snapshot(bot, hubCorePolicy);
    }

    BotConfigurationResponse configuration(Bot bot) {
        return snapshotMapper.configuration(bot);
    }

    Bot requireOwnedBot(String ownerId, String botId) {
        User actor = requireActiveUser(ownerId);
        var bot = actor.getRole() == UserRole.ADMIN
                ? botRepository.findAdminWorkspaceBot(botId, ownerId)
                : botRepository.findByIdAndOwner_Id(botId, ownerId);
        return bot.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "BOT_NOT_FOUND", "Không tìm thấy chatbot."));
    }

    private Bot requireEditableBot(String ownerId, String botId) {
        User actor = requireActiveUser(ownerId);
        var bot = actor.getRole() == UserRole.ADMIN
                ? botRepository.findAdminWorkspaceBotForUpdate(botId, ownerId)
                : botRepository.findByIdAndOwner_Id(botId, ownerId);
        return bot.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "BOT_NOT_FOUND", "Không tìm thấy chatbot."));
    }

    private User requireActiveUser(String ownerId) {
        User owner = userRepository.findById(ownerId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "USER_NOT_FOUND", "User no longer exists."));
        if (owner.getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "USER_DISABLED", "User account is disabled.");
        }
        return owner;
    }

    private void validatePublicDocuments(String ownerId, List<String> ids) {
        User actor = requireActiveUser(ownerId);
        for (String id : ids) {
            var document = actor.getRole() == UserRole.ADMIN
                    ? documentRepository.findAdminWorkspaceDocument(id, ownerId, false)
                    : documentRepository.findByIdAndOwner_Id(id, ownerId);
            if (document.filter(item -> item.getStatus() == DocumentStatus.READY).isEmpty()) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "WIDGET_DOCUMENT_UNAVAILABLE",
                        "Chỉ được công khai tài liệu READY trong kho quản trị dùng chung hoặc thuộc tài khoản quản trị bot.");
            }
        }
    }

    private Bot activateBot(String actorId, String botId) {
        // Lock before loading the selected row: loading it first can retain a
        // stale row version when another admin changes the active bot.
        List<Bot> locked = botRepository.findAllForActivation();
        Bot selected = locked.stream()
                .filter(bot -> bot.getId().equals(botId))
                .filter(bot -> bot.getOwner().getRole() == UserRole.ADMIN || bot.getOwner().getId().equals(actorId))
                .findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "BOT_NOT_FOUND", "Không tìm thấy chatbot."));
        if (selected.getStatus() != BotStatus.PUBLISHED || selected.getPublishedReleaseId() == null) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "BOT_NOT_PUBLISHED",
                    "Chỉ cấu hình đã phát hành mới có thể dùng cho Hỏi BlueAI.");
        }
        locked.forEach(bot -> {
            if (!bot.getId().equals(selected.getId())) {
                bot.deactivate();
            }
        });
        selected.activate();
        return selected;
    }
}
