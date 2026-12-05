package com.blueai.model.studio;

import com.blueai.model.hubcore.HubCoreReleasePolicy;
import com.blueai.view.studio.BotStudioDtos.DialogNodeInput;
import com.blueai.view.studio.BotStudioDtos.EntityInput;
import com.blueai.view.studio.BotStudioDtos.IntentInput;
import com.blueai.view.studio.BotStudioDtos.CustomizationInput;

import java.util.List;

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
    public boolean isHubCoreEnabled() { return hubCorePolicy != null && hubCorePolicy.enabled(); }

    public BotSnapshot withCustomInstructions(String updatedCustomInstructions) {
        return new BotSnapshot(
                schemaVersion, botId, ownerId, name, description, revision, locale, timezone,
                blueAiCoreEnabled, updatedCustomInstructions, customization, intents, entities,
                dialogNodes, dialogEnabled, widgetDocumentIds, hubCorePolicy,
                allowedOrigins, widgetRpm, widgetRpd
        );
    }

    public BotSnapshot withDialogNodes(List<DialogNodeInput> updatedNodes) {
        return new BotSnapshot(
                schemaVersion, botId, ownerId, name, description, revision, locale, timezone,
                blueAiCoreEnabled, customInstructions, customization, intents, entities,
                updatedNodes, dialogEnabled, widgetDocumentIds, hubCorePolicy,
                allowedOrigins, widgetRpm, widgetRpd
        );
    }
}
