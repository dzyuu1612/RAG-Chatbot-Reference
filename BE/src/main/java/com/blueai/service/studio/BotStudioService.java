package com.blueai.service.studio;

import com.blueai.service.hubcore.HubCoreRuntimeContextService;
import com.blueai.service.hubcore.HubCoreStudioService;
import com.blueai.model.quota.AiUsageActor;
import com.blueai.service.task.PublishedBotApiService;
import com.blueai.config.auth.ApiException;
import com.blueai.model.auth.User;
import com.blueai.model.auth.UserRole;
import com.blueai.model.auth.UserStatus;
import com.blueai.repository.auth.UserRepository;
import com.blueai.service.rag.chat.BilingualReplyService;
import com.blueai.model.rag.chat.LlmChatMessage;
import com.blueai.service.rag.chat.RagChatService;
import com.blueai.service.rag.chat.ReplyLanguagePolicy;
import com.blueai.model.rag.document.DocumentStatus;
import com.blueai.repository.rag.document.RagDocumentRepository;
import com.blueai.view.studio.BotStudioDtos.BotConfigurationResponse;
import com.blueai.view.studio.BotStudioDtos.BotSummaryResponse;
import com.blueai.view.studio.BotStudioDtos.CreateBotRequest;
import com.blueai.view.studio.BotStudioDtos.CustomizationInput;
import com.blueai.view.studio.BotStudioDtos.PreviewContext;
import com.blueai.view.studio.BotStudioDtos.PreviewRequest;
import com.blueai.view.studio.BotStudioDtos.PublishResponse;
import com.blueai.view.studio.BotStudioDtos.RuntimeResponse;
import com.blueai.view.studio.BotStudioDtos.SaveConfigurationRequest;
import com.blueai.model.studio.Bot;
import com.blueai.model.studio.BotCreationTemplate;
import com.blueai.model.studio.BotRelease;
import com.blueai.model.studio.BotStatus;
import com.blueai.repository.studio.BotDialogNodeRepository;
import com.blueai.repository.studio.BotEntityDefinitionRepository;
import com.blueai.repository.studio.BotEntityValueRepository;
import com.blueai.repository.studio.BotIntentRepository;
import com.blueai.repository.studio.BotReleaseRepository;
import com.blueai.repository.studio.BotRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import com.blueai.model.studio.BotSnapshot;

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
    private HubCoreStudioService hubCoreStudioService;
    private HubCoreRuntimeContextService hubCoreRuntimeContextService;
    private WidgetOriginValidator widgetOriginValidator;
    private TransactionTemplate readTransactionTemplate;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setTransactionManager(PlatformTransactionManager transactionManager) {
        if (transactionManager == null) {
            this.readTransactionTemplate = null;
        } else {
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            template.setReadOnly(true);
            this.readTransactionTemplate = template;
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setHubCoreStudioService(HubCoreStudioService hubCoreStudioService) {
        this.hubCoreStudioService = hubCoreStudioService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setHubCoreRuntimeContextService(HubCoreRuntimeContextService hubCoreRuntimeContextService) {
        this.hubCoreRuntimeContextService = hubCoreRuntimeContextService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setWidgetOriginValidator(WidgetOriginValidator widgetOriginValidator) {
        this.widgetOriginValidator = widgetOriginValidator;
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
        this.userRepository = userRepository;
        this.botRepository = botRepository;
        this.releaseRepository = releaseRepository;
        this.ragChatService = ragChatService;
        this.objectMapper = objectMapper;
        this.documentRepository = documentRepository;
        this.publishedApi = publishedApi;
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
        if (request.allowedOrigins() != null || request.widgetRpm() != null || request.widgetRpd() != null) {
            String normalizedOrigins = request.allowedOrigins() == null
                    ? bot.getAllowedOrigins()
                    : (widgetOriginValidator != null
                            ? widgetOriginValidator.normalizeAndValidateConfiguredOrigins(request.allowedOrigins())
                            : WidgetOriginValidator.normalizeAndValidateConfiguredOrigins(request.allowedOrigins(), false));
            Integer resolvedRpm = request.allowedOrigins() != null
                    ? request.widgetRpm()
                    : (request.widgetRpm() != null ? request.widgetRpm() : bot.getWidgetRpm());
            Integer resolvedRpd = request.allowedOrigins() != null
                    ? request.widgetRpd()
                    : (request.widgetRpd() != null ? request.widgetRpd() : bot.getWidgetRpd());
            validateWidgetRateLimits(resolvedRpm, resolvedRpd);
            bot.updateWidgetSecurityOptions(normalizedOrigins, resolvedRpm, resolvedRpd);
        }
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
            HubCoreRuntimeContextService.HubCoreGrounding hubCoreGrounding =
                    (hubCoreRuntimeContextService != null
                            && snapshot.isHubCoreEnabled()
                            && !Boolean.FALSE.equals(snapshot.blueAiCoreEnabled()))
                            ? hubCoreRuntimeContextService.resolveRuntimeContext(snapshot, effectiveRequest.message())
                            : HubCoreRuntimeContextService.HubCoreGrounding.disabled();
            BotSnapshot effectiveSnapshot = hubCoreRuntimeContextService == null
                    ? snapshot
                    : hubCoreRuntimeContextService.enrichSnapshot(snapshot, hubCoreGrounding);
            // The first turn must use the same language, evidence and Core-off policy as later turns.
            RuntimeResponse response = ragChatService.previewWithSnapshot(ownerId, effectiveSnapshot, effectiveRequest);
            if (hubCoreRuntimeContextService != null
                    && hubCoreGrounding.hasRecords()
                    && !response.dialogHandled()
                    && (response.context() == null || response.context().pendingEntity() == null)
                    && response.fallback()) {
                var history = effectiveRequest.history().stream()
                        .map(item -> new LlmChatMessage(item.role(), item.content()))
                        .toList();
                var hubCoreReply = hubCoreRuntimeContextService.composeGroundedHubCoreReply(
                        snapshot, effectiveRequest.message(), history, language, hubCoreGrounding);
                if (hubCoreReply != null) {
                    var hubCoreSource = new com.blueai.view.rag.chat.RagSourceResponse(
                            "hubcore-" + snapshot.botId(),
                            "HubCore Governed Context",
                            "hubcore-live-1",
                            1.0,
                            hubCoreGrounding.promptContextJson(),
                            "HUBCORE_CONTEXT",
                            "READY"
                    );
                    return new RuntimeResponse(
                            hubCoreReply.text(),
                            response.matchedIntent(),
                            response.recognizedEntities(),
                            "BlueAI Core",
                            response.context(),
                            hubCoreReply.fallback()
                    )
                            .withTrace(new com.blueai.view.studio.BotStudioDtos.DialogTrace(
                                    "HUBCORE",
                                    "Đã trả lời từ dữ liệu HubCore sau khi lọc theo chính sách Data Governance.",
                                    response.trace() == null ? List.of() : response.trace().visitedNodes(),
                                    Map.of(),
                                    null
                            ))
                            .withEvidence(List.of(hubCoreSource), response.contextSources())
                            .withAnswerStatus(hubCoreReply.status());
                }
            }
            return response;
        }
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

    private void validateWidgetRateLimits(Integer widgetRpm, Integer widgetRpd) {
        if (widgetRpm != null && (widgetRpm < 1 || widgetRpm > 10_000)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_WIDGET_RATE_LIMIT",
                    "Giới hạn tin nhắn widget theo phút (widgetRpm) phải từ 1 đến 10.000."
            );
        }
        if (widgetRpd != null && (widgetRpd < 1 || widgetRpd > 1_000_000)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_WIDGET_RATE_LIMIT",
                    "Giới hạn tin nhắn widget theo ngày (widgetRpd) phải từ 1 đến 1.000.000."
            );
        }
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
