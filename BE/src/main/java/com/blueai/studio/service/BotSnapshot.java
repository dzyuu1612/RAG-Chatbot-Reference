package com.blueai.studio.service;

import com.blueai.hubcore.model.HubCoreReleasePolicy;
import com.blueai.studio.dto.BotStudioDtos.DialogNodeInput;
import com.blueai.studio.dto.BotStudioDtos.EntityInput;
import com.blueai.studio.dto.BotStudioDtos.IntentInput;
import com.blueai.studio.dto.BotStudioDtos.CustomizationInput;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record BotSnapshot(
        int schemaVersion,
        String botId,
        String ownerId,
        String name,
        String description,
        long revision,
        String locale,
        String timezone,
        Boolean blueAiCoreEnabled,
        String customInstructions,
        CustomizationInput customization,
        List<IntentInput> intents,
        List<EntityInput> entities,
        List<DialogNodeInput> dialogNodes,
        Boolean dialogEnabled,
        List<String> widgetDocumentIds,
        HubCoreReleasePolicy hubCorePolicy,
        String allowedOrigins,
        Integer widgetRpm,
        Integer widgetRpd
) {
    public BotSnapshot(
            int schemaVersion,
            String botId,
            String ownerId,
            String name,
            String description,
            long revision,
            String locale,
            String timezone,
            Boolean blueAiCoreEnabled,
            String customInstructions,
            CustomizationInput customization,
            List<IntentInput> intents,
            List<EntityInput> entities,
            List<DialogNodeInput> dialogNodes,
            Boolean dialogEnabled,
            List<String> widgetDocumentIds,
            HubCoreReleasePolicy hubCorePolicy
    ) {
        this(schemaVersion, botId, ownerId, name, description, revision, locale, timezone, blueAiCoreEnabled,
                customInstructions, customization, intents, entities, dialogNodes, dialogEnabled, widgetDocumentIds,
                hubCorePolicy, null, null, null);
    }

    public BotSnapshot(
            int schemaVersion,
            String botId,
            String ownerId,
            String name,
            String description,
            long revision,
            String locale,
            String timezone,
            Boolean blueAiCoreEnabled,
            String customInstructions,
            CustomizationInput customization,
            List<IntentInput> intents,
            List<EntityInput> entities,
            List<DialogNodeInput> dialogNodes,
            Boolean dialogEnabled,
            List<String> widgetDocumentIds
    ) {
        this(schemaVersion, botId, ownerId, name, description, revision, locale, timezone, blueAiCoreEnabled,
                customInstructions, customization, intents, entities, dialogNodes, dialogEnabled, widgetDocumentIds,
                null, null, null, null);
    }

    public BotSnapshot(int schemaVersion, String botId, String ownerId, String name, String description,
                       long revision, String locale, String timezone, Boolean blueAiCoreEnabled,
                       String customInstructions, CustomizationInput customization, List<IntentInput> intents,
                       List<EntityInput> entities, List<DialogNodeInput> dialogNodes) {
        this(schemaVersion, botId, ownerId, name, description, revision, locale, timezone, blueAiCoreEnabled,
                customInstructions, customization, intents, entities, dialogNodes, true, List.of(),
                null, null, null, null);
    }
    public boolean isDialogEnabled() { return !Boolean.FALSE.equals(dialogEnabled); }
    public List<String> publicDocumentIds() { return widgetDocumentIds == null ? List.of() : List.copyOf(widgetDocumentIds); }
    @JsonIgnore
    public boolean isHubCoreEnabled() { return hubCorePolicy != null && hubCorePolicy.enabled(); }

    public BotSnapshot withCustomInstructions(String updatedCustomInstructions) {
        return new BotSnapshot(
                schemaVersion, botId, ownerId, name, description, revision, locale, timezone,
                blueAiCoreEnabled, updatedCustomInstructions, customization, intents, entities,
                dialogNodes, dialogEnabled, widgetDocumentIds, hubCorePolicy,
                allowedOrigins, widgetRpm, widgetRpd
        );
    }
}
