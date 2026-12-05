package com.blueai.service.studio;

import com.blueai.config.auth.ApiException;
import com.blueai.view.studio.BotStudioDtos.BotConfigurationResponse;
import com.blueai.view.studio.BotStudioDtos.BotSummaryResponse;
import com.blueai.view.studio.BotStudioDtos.CustomizationInput;
import com.blueai.view.studio.BotStudioDtos.DialogNodeInput;
import com.blueai.view.studio.BotStudioDtos.DialogReplyInput;
import com.blueai.view.studio.BotStudioDtos.EntityInput;
import com.blueai.view.studio.BotStudioDtos.EntityValueInput;
import com.blueai.view.studio.BotStudioDtos.IntentInput;
import com.blueai.model.studio.Bot;
import com.blueai.model.studio.BotDialogNode;
import com.blueai.model.studio.BotEntityValue;
import com.blueai.model.studio.BotRelease;
import com.blueai.model.studio.BotStatus;
import com.blueai.model.studio.DialogNextStep;
import com.blueai.repository.studio.BotDialogNodeRepository;
import com.blueai.repository.studio.BotEntityDefinitionRepository;
import com.blueai.repository.studio.BotEntityValueRepository;
import com.blueai.repository.studio.BotIntentRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.blueai.model.studio.BotSnapshot;

/**
 * Assembles Bot Studio snapshots, configuration responses, summaries, and JSON serialization.
 */
public final class BotStudioSnapshotMapper {

    private final BotIntentRepository intentRepository;
    private final BotEntityDefinitionRepository entityRepository;
    private final BotEntityValueRepository entityValueRepository;
    private final BotDialogNodeRepository dialogNodeRepository;
    private final ObjectMapper objectMapper;

    BotStudioSnapshotMapper(
            BotIntentRepository intentRepository,
            BotEntityDefinitionRepository entityRepository,
            BotEntityValueRepository entityValueRepository,
            BotDialogNodeRepository dialogNodeRepository,
            ObjectMapper objectMapper) {
        this.intentRepository = intentRepository;
        this.entityRepository = entityRepository;
        this.entityValueRepository = entityValueRepository;
        this.dialogNodeRepository = dialogNodeRepository;
        this.objectMapper = objectMapper;
    }

    BotSnapshot snapshot(Bot bot) {
        return snapshot(bot, null);
    }

    BotSnapshot snapshot(Bot bot, com.blueai.model.hubcore.HubCoreReleasePolicy hubCorePolicy) {
        BotConfigurationResponse configuration = configuration(bot);
        return new BotSnapshot(
                4,
                bot.getId(),
                bot.getOwner().getId(),
                bot.getName(),
                bot.getDescription(),
                bot.getDraftRevision(),
                bot.getLocale(),
                bot.getTimezone(),
                bot.isBlueAiCoreEnabled(),
                bot.getCustomInstructions(),
                BotStudioStarterTemplates.customization(bot),
                configuration.intents(),
                configuration.entities(),
                configuration.dialogNodes(),
                bot.isDialogEnabled(),
                publicDocumentIds(bot),
                hubCorePolicy,
                bot.getAllowedOrigins(),
                bot.getWidgetRpm(),
                bot.getWidgetRpd());
    }

    BotConfigurationResponse configuration(Bot bot) {
        List<IntentInput> intents = intentRepository.findByBot_IdOrderByNameAsc(bot.getId()).stream()
                .map(intent -> new IntentInput(intent.getName(), intent.getDescription(), intent.getExamples()))
                .toList();

        Map<String, List<EntityValueInput>> valuesByEntityId = new LinkedHashMap<>();
        for (BotEntityValue value : entityValueRepository.findByEntity_Bot_IdOrderByEntity_NameAscCanonicalValueAsc(bot.getId())) {
            valuesByEntityId.computeIfAbsent(value.getEntity().getId(), ignored -> new ArrayList<>())
                    .add(new EntityValueInput(value.getCanonicalValue(), value.getSynonyms()));
        }
        List<EntityInput> entities = entityRepository.findByBot_IdOrderByNameAsc(bot.getId()).stream()
                .map(entity -> new EntityInput(
                        entity.getName(),
                        entity.getDescription(),
                        valuesByEntityId.getOrDefault(entity.getId(), List.of())))
                .toList();

        List<DialogNodeInput> nodes = dialogNodeRepository.findByBot_IdOrderByPriorityAsc(bot.getId()).stream()
                .map(node -> new DialogNodeInput(
                        node.getNodeName(),
                        node.getNodeType(),
                        node.getParentNode(),
                        node.getMatchIntent(),
                        node.getMatchEntityName(),
                        node.getMatchEntityValue(),
                        node.getRequiredEntityName(),
                        node.getResponseText(),
                        node.getMissingEntityPrompt(),
                        node.getNextStep() == null ? DialogNextStep.WAIT_FOR_REPLY : node.getNextStep(),
                        node.getJumpToNode(),
                        node.getIrrelevantResponseText(),
                        node.getPriority(),
                        node.getContextReusePolicy(),
                        node.getEnglishResponseText(),
                        node.getEnglishMissingEntityPrompt(),
                        node.getEnglishIrrelevantResponseText(),
                        readTranslations(node)))
                .toList();
        return new BotConfigurationResponse(
                summary(bot), intents, entities, nodes, BotStudioStarterTemplates.customization(bot));
    }

    BotConfigurationResponse activeConfiguration(BotRelease release) {
        Bot bot = release.getBot();
        BotSnapshot snapshot = readJson(release.getConfigurationSnapshot());
        CustomizationInput activeCustomization = BotStudioStarterTemplates.customization(snapshot.customization());
        BotSummaryResponse activeSummary = new BotSummaryResponse(
                bot.getId(),
                BotStudioStarterTemplates.valueOrDefault(snapshot.name(), bot.getName()),
                snapshot.description(),
                BotStudioStarterTemplates.valueOrDefault(snapshot.locale(), bot.getLocale()),
                BotStudioStarterTemplates.valueOrDefault(snapshot.timezone(), bot.getTimezone()),
                snapshot.blueAiCoreEnabled() == null ? bot.isBlueAiCoreEnabled() : snapshot.blueAiCoreEnabled(),
                snapshot.customInstructions(),
                BotStatus.PUBLISHED,
                bot.getPublicKey(),
                snapshot.revision(),
                release.getId(),
                release.getCreatedAt(),
                true,
                activeCustomization,
                snapshot.isDialogEnabled(),
                snapshot.publicDocumentIds(),
                snapshot.allowedOrigins(),
                snapshot.widgetRpm(),
                snapshot.widgetRpd());
        return new BotConfigurationResponse(
                activeSummary,
                snapshot.intents() == null ? List.of() : snapshot.intents(),
                snapshot.entities() == null ? List.of() : snapshot.entities(),
                snapshot.dialogNodes() == null ? List.of() : snapshot.dialogNodes(),
                activeCustomization);
    }

    BotSummaryResponse summary(Bot bot) {
        return new BotSummaryResponse(
                bot.getId(), bot.getName(), bot.getDescription(), bot.getLocale(), bot.getTimezone(),
                bot.isBlueAiCoreEnabled(), bot.getCustomInstructions(),
                bot.getStatus(), bot.getPublicKey(), bot.getDraftRevision(), bot.getPublishedReleaseId(), bot.getUpdatedAt(),
                bot.isActiveForRelease(bot.getPublishedReleaseId()), BotStudioStarterTemplates.customization(bot),
                bot.isDialogEnabled(), publicDocumentIds(bot),
                bot.getAllowedOrigins(), bot.getWidgetRpm(), bot.getWidgetRpd());
    }

    List<String> publicDocumentIds(Bot bot) {
        if (bot.getWidgetDocumentIds() == null) {
            return List.of();
        }
        try {
            return objectMapper.readValue(bot.getWidgetDocumentIds(), new TypeReference<List<String>>() {});
        } catch (JsonProcessingException exception) {
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "WIDGET_KNOWLEDGE_INVALID",
                    "Cấu hình tài liệu widget không hợp lệ.");
        }
    }

    Map<String, DialogReplyInput> readTranslations(BotDialogNode node) {
        if (node.getReplyTranslationsJson() == null) {
            if (node.getEnglishResponseText() == null
                    && node.getEnglishMissingEntityPrompt() == null
                    && node.getEnglishIrrelevantResponseText() == null) {
                return Map.of();
            }
            return Map.of("en", new DialogReplyInput(
                    node.getEnglishResponseText(),
                    node.getEnglishMissingEntityPrompt(),
                    node.getEnglishIrrelevantResponseText()));
        }
        try {
            return objectMapper.readValue(node.getReplyTranslationsJson(), new TypeReference<>() {});
        } catch (JsonProcessingException exception) {
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "DIALOG_TRANSLATIONS_INVALID",
                    "Không thể đọc bản dịch hội thoại đã lưu.");
        }
    }

    Map<String, DialogReplyInput> mergeTranslations(DialogNodeInput input, BotDialogNode old) {
        if (input.translations() != null) {
            return input.translations();
        }
        var translations = new LinkedHashMap<String, DialogReplyInput>(old == null ? Map.of() : readTranslations(old));
        if (input.englishResponseText() != null
                || input.englishMissingEntityPrompt() != null
                || input.englishIrrelevantResponseText() != null) {
            var previous = translations.getOrDefault("en", new DialogReplyInput(null, null, null));
            translations.put("en", new DialogReplyInput(
                    input.englishResponseText() == null ? previous.responseText() : input.englishResponseText(),
                    input.englishMissingEntityPrompt() == null ? previous.missingEntityPrompt() : input.englishMissingEntityPrompt(),
                    input.englishIrrelevantResponseText() == null ? previous.irrelevantResponseText() : input.englishIrrelevantResponseText()));
        }
        return translations;
    }

    String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "SNAPSHOT_FAILED",
                    "Không thể tạo bản phát hành chatbot.");
        }
    }

    BotSnapshot readJson(String value) {
        try {
            return objectMapper.readValue(value, BotSnapshot.class);
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "SNAPSHOT_INVALID",
                    "Bản phát hành BlueAI không hợp lệ.");
        }
    }
}
