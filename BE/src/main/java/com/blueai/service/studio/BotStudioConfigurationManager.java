package com.blueai.service.studio;

import com.blueai.config.auth.ApiException;
import com.blueai.view.studio.BotStudioDtos.DialogNodeInput;
import com.blueai.view.studio.BotStudioDtos.DialogReplyInput;
import com.blueai.view.studio.BotStudioDtos.EntityInput;
import com.blueai.view.studio.BotStudioDtos.EntityValueInput;
import com.blueai.view.studio.BotStudioDtos.IntentInput;
import com.blueai.model.studio.Bot;
import com.blueai.model.studio.BotDialogNode;
import com.blueai.model.studio.BotEntityDefinition;
import com.blueai.model.studio.BotEntityValue;
import com.blueai.model.studio.BotIntent;
import com.blueai.model.studio.DialogNextStep;
import com.blueai.model.studio.DialogNodeType;
import com.blueai.repository.studio.BotDialogNodeRepository;
import com.blueai.repository.studio.BotEntityDefinitionRepository;
import com.blueai.repository.studio.BotEntityValueRepository;
import com.blueai.repository.studio.BotIntentRepository;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Validates and persists Bot Studio intents, entities, and dialog node configurations.
 */
public final class BotStudioConfigurationManager {

    private final BotIntentRepository intentRepository;
    private final BotEntityDefinitionRepository entityRepository;
    private final BotEntityValueRepository entityValueRepository;
    private final BotDialogNodeRepository dialogNodeRepository;
    private final BotStudioSnapshotMapper snapshotMapper;

    BotStudioConfigurationManager(
            BotIntentRepository intentRepository,
            BotEntityDefinitionRepository entityRepository,
            BotEntityValueRepository entityValueRepository,
            BotDialogNodeRepository dialogNodeRepository,
            BotStudioSnapshotMapper snapshotMapper) {
        this.intentRepository = intentRepository;
        this.entityRepository = entityRepository;
        this.entityValueRepository = entityValueRepository;
        this.dialogNodeRepository = dialogNodeRepository;
        this.snapshotMapper = snapshotMapper;
    }

    void replaceConfiguration(
            Bot bot, List<IntentInput> intents, List<EntityInput> entities, List<DialogNodeInput> nodes) {
        Map<String, BotDialogNode> previous = dialogNodeRepository.findByBot_IdOrderByPriorityAsc(bot.getId()).stream()
                .collect(Collectors.toMap(node -> BotStudioStarterTemplates.key(node.getNodeName()), node -> node));
        List<DialogNodeInput> merged = nodes.stream().map(node -> {
            BotDialogNode old = previous.get(BotStudioStarterTemplates.key(node.name()));
            Map<String, DialogReplyInput> translations = snapshotMapper.mergeTranslations(node, old);
            var english = translations.getOrDefault("en", new DialogReplyInput(null, null, null));
            return new DialogNodeInput(
                    node.name(), node.type(), node.parentNode(), node.matchIntent(), node.matchEntityName(),
                    node.matchEntityValue(), node.requiredEntityName(), node.responseText(), node.missingEntityPrompt(),
                    node.nextStep(), node.jumpToNode(), node.irrelevantResponseText(), node.priority(),
                    node.contextReusePolicy(), english.responseText(), english.missingEntityPrompt(),
                    english.irrelevantResponseText(), translations);
        }).toList();
        validate(intents, entities, merged);
        entityValueRepository.deleteByEntity_Bot_Id(bot.getId());
        dialogNodeRepository.deleteByBot_Id(bot.getId());
        intentRepository.deleteByBot_Id(bot.getId());
        entityRepository.deleteByBot_Id(bot.getId());
        entityValueRepository.flush();
        dialogNodeRepository.flush();
        intentRepository.flush();
        entityRepository.flush();
        persistConfiguration(bot, intents, entities, merged);
    }

    void persistConfiguration(
            Bot bot, List<IntentInput> intents, List<EntityInput> entities, List<DialogNodeInput> nodes) {
        for (IntentInput input : intents) {
            intentRepository.save(new BotIntent(
                    bot,
                    input.name().trim(),
                    BotStudioStarterTemplates.trimToNull(input.description()),
                    input.examples().stream().map(String::trim).toList()));
        }
        for (EntityInput input : entities) {
            BotEntityDefinition entity = entityRepository.saveAndFlush(new BotEntityDefinition(
                    bot,
                    input.name().trim(),
                    BotStudioStarterTemplates.trimToNull(input.description())));
            for (EntityValueInput value : input.values()) {
                entityValueRepository.save(new BotEntityValue(
                        entity,
                        value.value().trim(),
                        value.synonyms() == null ? List.of() : value.synonyms().stream().map(String::trim).toList()));
            }
        }
        List<String> intentNames = intents.stream().map(IntentInput::name).toList();
        List<String> entityNames = entities.stream().map(EntityInput::name).toList();
        List<String> nodeNames = nodes.stream().map(DialogNodeInput::name).toList();
        for (DialogNodeInput input : nodes) {
            String matchEntity = canonicalReference(entityNames, input.matchEntityName());
            List<String> matchValues = entities.stream()
                    .filter(entity -> entity.name().trim().equals(matchEntity))
                    .flatMap(entity -> entity.values().stream())
                    .map(EntityValueInput::value)
                    .toList();
            BotDialogNode node = new BotDialogNode(
                    bot,
                    input.name().trim(),
                    input.type(),
                    canonicalReference(nodeNames, input.parentNode()),
                    canonicalReference(intentNames, input.matchIntent()),
                    matchEntity,
                    canonicalReference(matchValues, input.matchEntityValue()),
                    canonicalReference(entityNames, input.requiredEntityName()),
                    BotStudioStarterTemplates.blankToDefault(input.responseText(), ""),
                    BotStudioStarterTemplates.trimToNull(input.missingEntityPrompt()),
                    input.nextStep() == null ? DialogNextStep.WAIT_FOR_REPLY : input.nextStep(),
                    canonicalReference(nodeNames, input.jumpToNode()),
                    BotStudioStarterTemplates.trimToNull(input.irrelevantResponseText()),
                    input.priority());
            node.setContextReusePolicy(input.contextReusePolicy());
            node.setEnglishReplies(
                    BotStudioStarterTemplates.trimToNull(input.englishResponseText()),
                    BotStudioStarterTemplates.trimToNull(input.englishMissingEntityPrompt()),
                    BotStudioStarterTemplates.trimToNull(input.englishIrrelevantResponseText()));
            node.setReplyTranslationsJson(snapshotMapper.writeJson(input.replyTranslations()));
            dialogNodeRepository.save(node);
        }
    }

    void validate(List<IntentInput> intents, List<EntityInput> entities, List<DialogNodeInput> nodes) {
        Set<String> intentNames = uniqueNames(intents.stream().map(IntentInput::name).toList(), "intent");
        Set<String> entityNames = uniqueNames(entities.stream().map(EntityInput::name).toList(), "entity");
        validateIntentExamples(intents);
        validateEntityAliases(entities);
        validateDialogNodes(nodes, intentNames, entityNames);
        validateParentCycles(nodes);
        new DialogConfigurationValidator().validate(nodes, entities);
    }

    void validateRuntimeOptions(boolean dialog, boolean rag) {
        if (!dialog && !rag) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "BOT_MODE_REQUIRED",
                    "Bật ít nhất một chế độ RAG hoặc Dialog.");
        }
    }

    private void validateIntentExamples(List<IntentInput> intents) {
        Map<String, String> trainingExamples = new HashMap<>();
        for (IntentInput intent : intents) {
            if (intent.examples() == null || intent.examples().size() < 2) {
                invalid("Intent #" + intent.name() + " cần ít nhất 2 câu mẫu.");
            }
            for (String example : intent.examples()) {
                String normalized = DialogRuntimeService.normalize(example);
                String existing = trainingExamples.putIfAbsent(normalized, intent.name());
                if (existing != null && !existing.equalsIgnoreCase(intent.name())) {
                    invalid("Câu mẫu ‘" + example + "’ đang thuộc cả #" + existing + " và #" + intent.name() + ".");
                }
            }
        }
    }

    private void validateEntityAliases(List<EntityInput> entities) {
        for (EntityInput entity : entities) {
            Map<String, String> aliases = new HashMap<>();
            for (EntityValueInput value : entity.values()) {
                List<String> allAliases = new ArrayList<>();
                allAliases.add(value.value());
                if (value.synonyms() != null) {
                    allAliases.addAll(value.synonyms());
                }
                for (String alias : allAliases) {
                    String normalized = DialogRuntimeService.normalize(alias);
                    String previous = aliases.putIfAbsent(normalized, value.value());
                    if (previous != null && !previous.equalsIgnoreCase(value.value())) {
                        invalid("Entity @" + entity.name() + " có alias ‘" + alias
                                + "’ trùng giữa " + previous + " và " + value.value() + ".");
                    }
                }
            }
        }
    }

    private void validateDialogNodes(
            List<DialogNodeInput> nodes, Set<String> intentNames, Set<String> entityNames) {
        long welcomeCount = nodes.stream().filter(node -> node.type() == DialogNodeType.WELCOME).count();
        long fallbackCount = nodes.stream().filter(node -> node.type() == DialogNodeType.FALLBACK).count();
        Set<String> nodeNames = uniqueNames(nodes.stream().map(DialogNodeInput::name).toList(), "dialog node");
        if (welcomeCount != 1) {
            invalid("Cấu hình phải có đúng một Welcome node.");
        }
        if (fallbackCount != 1) {
            invalid("Cấu hình phải có đúng một Fallback node.");
        }
        if (nodes.stream().map(DialogNodeInput::priority).distinct().count() != nodes.size()) {
            invalid("Priority của các dialog node phải khác nhau để thứ tự chạy là xác định.");
        }
        for (DialogNodeInput node : nodes) {
            DialogNextStep nextStep = node.nextStep() == null ? DialogNextStep.WAIT_FOR_REPLY : node.nextStep();
            if (node.type() != DialogNodeType.FOLDER
                    && nextStep != DialogNextStep.SKIP_USER_INPUT
                    && nextStep != DialogNextStep.JUMP_TO
                    && BotStudioStarterTemplates.isBlank(node.responseText())) {
                invalid("Node ‘" + node.name() + "’ chưa có nội dung phản hồi.");
            }
            if (node.type() == DialogNodeType.ROUTE && BotStudioStarterTemplates.isBlank(node.matchIntent())) {
                invalid("Route node ‘" + node.name() + "’ chưa chọn intent.");
            }
            if (!BotStudioStarterTemplates.isBlank(node.matchIntent())
                    && !intentNames.contains(BotStudioStarterTemplates.key(node.matchIntent()))) {
                invalid("Node ‘" + node.name() + "’ tham chiếu intent không tồn tại: " + node.matchIntent());
            }
            for (String entityReference : List.of(
                    BotStudioStarterTemplates.blankToDefault(node.matchEntityName(), ""),
                    BotStudioStarterTemplates.blankToDefault(node.requiredEntityName(), ""))) {
                if (!entityReference.isBlank() && !entityNames.contains(BotStudioStarterTemplates.key(entityReference))) {
                    invalid("Node ‘" + node.name() + "’ tham chiếu entity không tồn tại: " + entityReference);
                }
            }
            if (nextStep == DialogNextStep.JUMP_TO && BotStudioStarterTemplates.isBlank(node.jumpToNode())) {
                invalid("Node ‘" + node.name() + "’ dùng Jump to nhưng chưa chọn node đích.");
            }
            if (!BotStudioStarterTemplates.isBlank(node.jumpToNode())
                    && !nodeNames.contains(BotStudioStarterTemplates.key(node.jumpToNode()))) {
                invalid("Node ‘" + node.name() + "’ tham chiếu node đích không tồn tại: " + node.jumpToNode());
            }
            if (nextStep == DialogNextStep.JUMP_TO
                    && BotStudioStarterTemplates.key(node.name()).equals(BotStudioStarterTemplates.key(node.jumpToNode()))) {
                invalid("Node ‘" + node.name() + "’ không thể Jump to chính nó.");
            }
            if (!BotStudioStarterTemplates.isBlank(node.parentNode())
                    && !nodeNames.contains(BotStudioStarterTemplates.key(node.parentNode()))) {
                invalid("Node ‘" + node.name() + "’ có node cha không tồn tại: " + node.parentNode());
            }
            if (!BotStudioStarterTemplates.isBlank(node.parentNode())
                    && BotStudioStarterTemplates.key(node.name()).equals(BotStudioStarterTemplates.key(node.parentNode()))) {
                invalid("Node ‘" + node.name() + "’ không thể là node cha của chính nó.");
            }
            if ((node.type() == DialogNodeType.WELCOME || node.type() == DialogNodeType.FALLBACK)
                    && !BotStudioStarterTemplates.isBlank(node.parentNode())) {
                invalid("Welcome và Fallback phải nằm ở cấp gốc.");
            }
        }
    }

    private void validateParentCycles(List<DialogNodeInput> nodes) {
        Map<String, String> parentByNode = new HashMap<>();
        for (DialogNodeInput node : nodes) {
            if (!BotStudioStarterTemplates.isBlank(node.parentNode())) {
                parentByNode.put(
                        BotStudioStarterTemplates.key(node.name()),
                        BotStudioStarterTemplates.key(node.parentNode()));
            }
        }
        for (String nodeName : parentByNode.keySet()) {
            Set<String> path = new HashSet<>();
            String current = nodeName;
            while (current != null) {
                if (!path.add(current)) {
                    invalid("Cây Dialog có vòng lặp node cha tại ‘" + current + "’.");
                }
                current = parentByNode.get(current);
            }
        }
    }

    private Set<String> uniqueNames(List<String> names, String label) {
        Set<String> result = new HashSet<>();
        for (String name : names) {
            String key = BotStudioStarterTemplates.key(name);
            if (!result.add(key)) {
                invalid("Tên " + label + " bị trùng: " + name);
            }
        }
        return result;
    }

    private String canonicalReference(List<String> names, String supplied) {
        if (BotStudioStarterTemplates.isBlank(supplied)) {
            return null;
        }
        return names.stream()
                .filter(name -> BotStudioStarterTemplates.key(name).equals(BotStudioStarterTemplates.key(supplied)))
                .map(String::trim)
                .findFirst()
                .orElse(supplied.trim());
    }

    private void invalid(String message) {
        throw new ApiException(HttpStatus.BAD_REQUEST, "BOT_CONFIGURATION_INVALID", message);
    }
}
