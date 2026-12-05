package com.blueai.studio.service;

import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import com.blueai.rag.chat.service.ReplyLanguages;
import com.blueai.studio.dto.BotStudioDtos.DialogNodeInput;
import com.blueai.studio.dto.BotStudioDtos.CustomizationInput;
import com.blueai.studio.dto.BotStudioDtos.EntityInput;
import com.blueai.studio.dto.BotStudioDtos.EntityValueInput;
import com.blueai.studio.dto.BotStudioDtos.IntentInput;
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.dto.BotStudioDtos.RuntimeResponse;
import com.blueai.studio.dto.BotStudioDtos.DialogTrace;
import com.blueai.studio.model.DialogContextReusePolicy;
import com.blueai.studio.model.DialogNextStep;
import com.blueai.studio.model.DialogNodeType;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.ResourceBundle;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class DialogRuntimeService {

    private static final Pattern COMBINING_MARKS = Pattern.compile("(?<=\\p{IsLatin})\\p{M}+");
    private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{N}\\p{M}]+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final double INTENT_THRESHOLD = 0.42;
    private static final int MAX_AUTOMATIC_STEPS = 20;
    private static final Pattern ORDER_CHECKOUT_INTENT = Pattern.compile(
            "(?i).*(?:order|checkout|purchase|buy_confirm|chot_don|dat_mua|dat_hang|mua_hang|xac_nhan_don).*"
    );
    private static final Pattern NATURAL_CANCEL_PHRASE = Pattern.compile(
            "(?:^| )(?:thoi huy|huy khong mua(?: nua)?|thoi khong mua(?: nua)?|ket thuc cuoc tro chuyen|cancel order|stop buying)(?: |$)"
    );
    private static final Pattern CANCEL_QUESTION_CUE = Pattern.compile(
            "(?:^| )(?:lam sao|the nao|co duoc khong|duoc khong|chinh sach|phi|bao lau|how to|how do|can i|policy|when)(?: |$)"
    );
    private static final Pattern DESTINATION_CUE = Pattern.compile(
            "(?:^| )(?:viet nam|vietnam|nhat ban|japan|han quoc|korea|thai lan|thailand|trung quoc|china|dai loan|taiwan|singapore|malaysia|indonesia|chau au|europe|usa|australia|france|germany|italy|spain)(?: |$)"
    );
    private static final Set<String> DESTINATION_ENTITY_NAMES = Set.of(
            "destination", "country", "location", "chi_nhanh", "diem_den", "quoc_gia"
    );

    public DialogRuntimeService() {
    }

    public RuntimeResponse welcome(BotSnapshot snapshot) {
        if (!snapshot.isDialogEnabled()) return new RuntimeResponse("Xin chào! Bạn muốn tra cứu thông tin gì?", null, Map.of(), null, emptyContext(), false);
        DialogNodeInput welcome = snapshot.dialogNodes().stream()
                .filter(node -> node.type() == DialogNodeType.WELCOME)
                .min(Comparator.comparingInt(DialogNodeInput::priority))
                .orElse(null);
        if (welcome == null) {
            return new RuntimeResponse("Xin chào! Mình có thể giúp gì cho bạn?", null, Map.of(), null, emptyContext(), false);
        }
        return respondFromNode(snapshot, welcome, null, Map.of(), Map.of(), null, false);
    }

    public RuntimeResponse welcome(BotSnapshot snapshot, ReplyLanguagePolicy.State language) {
        if (language == null) {
            return welcome(snapshot);
        }
        String code = ReplyLanguages.canonical(language.code());
        ReplyLanguagePolicy.State canonicalLanguage = new ReplyLanguagePolicy.State(code, language.explicit());
        if ("vi".equals(code)) {
            RuntimeResponse base = welcome(snapshot);
            PreviewContext context = base.context() == null ? emptyContext() : base.context();
            return new RuntimeResponse(
                    base.message(), base.matchedIntent(), base.recognizedEntities(), base.matchedNode(),
                    context.withLanguage(canonicalLanguage), base.fallback(), base.dialogHandled(),
                    base.trace(), base.sources(), base.contextSources(), base.answerStatus());
        }
        if (!snapshot.isDialogEnabled()) {
            return new RuntimeResponse(localizedGreeting(code, true), null, Map.of(), null,
                    emptyContext().withLanguage(canonicalLanguage), false);
        }
        DialogNodeInput welcome = snapshot.dialogNodes().stream()
                .filter(node -> node.type() == DialogNodeType.WELCOME)
                .min(Comparator.comparingInt(DialogNodeInput::priority))
                .orElse(null);
        if (welcome == null) {
            return new RuntimeResponse(localizedGreeting(code, false), null, Map.of(), null,
                    emptyContext().withLanguage(canonicalLanguage), false);
        }
        String translatedText = resolveWelcomeTranslation(welcome, code);
        if (translatedText != null) {
            DialogNodeInput translatedNode = new DialogNodeInput(
                    welcome.name(), welcome.type(), welcome.parentNode(), welcome.matchIntent(),
                    welcome.matchEntityName(), welcome.matchEntityValue(), welcome.requiredEntityName(),
                    translatedText, welcome.missingEntityPrompt(), welcome.nextStep(), welcome.jumpToNode(),
                    welcome.irrelevantResponseText(), welcome.priority(), welcome.contextReusePolicy());
            RuntimeResponse rendered = respondFromNode(snapshot, translatedNode, null, Map.of(), Map.of(), null, false);
            PreviewContext context = rendered.context() == null ? emptyContext() : rendered.context();
            return new RuntimeResponse(
                    rendered.message(), rendered.matchedIntent(), rendered.recognizedEntities(), rendered.matchedNode(),
                    context.withLanguage(canonicalLanguage), rendered.fallback(), rendered.dialogHandled(),
                    rendered.trace(), rendered.sources(), rendered.contextSources(), rendered.answerStatus());
        }
        return new RuntimeResponse(localizedGreeting(code, false), null, Map.of(), welcome.name(),
                emptyContext().withLanguage(canonicalLanguage), false);
    }

    public RuntimeResponse evaluate(BotSnapshot snapshot, PreviewContext suppliedContext, String message) {
        return evaluate(snapshot, suppliedContext, message, Map.of());
    }

    public RuntimeResponse evaluate(BotSnapshot snapshot, PreviewContext suppliedContext, String message,
                                    Map<String, DialogContextBridge.Suggestion> suggestions) {
        return evaluate(snapshot, suppliedContext, message, suggestions, Map.of());
    }

    public RuntimeResponse evaluate(
            BotSnapshot snapshot,
            PreviewContext suppliedContext,
            String message,
            Map<String, DialogContextBridge.Suggestion> suggestions,
            Map<String, String> systemVariables
    ) {
        Map<String, DialogContextBridge.Suggestion> safeSuggestions = suggestions == null ? Map.of() : suggestions;
        Map<String, String> safeSystemVariables = systemVariables == null ? Map.of() : systemVariables;
        if (!snapshot.isDialogEnabled()) {
            return new RuntimeResponse((snapshot.customization() == null
                    ? CustomizationInput.defaults() : snapshot.customization().withDefaults()).fallbackMessage(),
                    null, Map.of(), null, emptyContext(), true)
                    .withTrace(new DialogTrace("CORE", "Dialog đã tắt; chuyển trực tiếp sang RAG.", List.of(), Map.of(), null));
        }
        PreviewContext current = suppliedContext == null ? emptyContext() : suppliedContext;
        String normalizedMessage = normalize(message);
        if (isCancelRequest(snapshot, message, normalizedMessage)) {
            return new RuntimeResponse(
                    "Đã hủy yêu cầu hiện tại. Bạn muốn mình hỗ trợ việc gì tiếp theo?",
                    null,
                    Map.of(),
                    null,
                    emptyContext(),
                    false
            ).withTrace(new DialogTrace("DIALOG", "Người dùng đã hủy; dữ kiện và đề xuất của luồng được xóa.", List.of(), Map.of(), null));
        }

        String suggested = current.pendingEntity() == null ? null : current.suggestedVariables().get(current.pendingEntity());
        DialogNodeInput suggestionNode = findNodeByName(snapshot.dialogNodes(), current.waitingNode());
        DialogContextBridge.Suggestion liveSuggestion = current.pendingEntity() == null ? null : safeSuggestions.get(current.pendingEntity());
        if (suggested != null && (suggestionNode == null
                || suggestionNode.contextReusePolicy() != DialogContextReusePolicy.CONFIRMED_ONLY
                || !isCanonicalValue(snapshot, current.pendingEntity(), suggested)
                || liveSuggestion == null || !suggested.equals(liveSuggestion.value()))) {
            suggested = null;
            current = new PreviewContext(current.pendingIntent(), current.pendingEntity(), current.lastIntent(), current.variables(), current.waitingNode());
        }
        if (suggested != null) {
            // The client cannot invent the provenance of an otherwise valid suggestion.
            current = new PreviewContext(current.pendingIntent(), current.pendingEntity(), current.lastIntent(),
                    current.variables(), current.waitingNode(), current.suggestedVariables(), liveSuggestion.source());
        }
        boolean confirmed = suggested != null && Set.of("dung", "dung roi", "xac nhan", "dong y", "yes", "ok", "chinh xac", "oui", "d accord",
                "si", "correcto", "confirmar", "de acuerdo", "vale", "exacto",
                "sim", "correto", "certo", "concordo", "de acordo", "exato", "combinado",
                "ja", "richtig", "stimmt", "genau", "einverstanden", "bestatigen", "bestaetigen", "alles klar",
                "corretto", "confermo", "conferma", "confermare", "d accordo", "va bene", "esatto", "perfetto", "giusto",
                "是", "对", "對", "确认", "正确", "正確", "同意", "네", "예", "맞아요", "확인", "동의합니다",
                "はい", "確認", "同意します", "そうです", "okです", "了解", "了解です",
                "да", "подтверждаю", "подтвердить", "верно", "правильно", "согласен", "согласна", "ок",
                "ใช่", "ใช่ครับ", "ใช่ค่ะ", "ยืนยัน", "ยืนยันครับ", "ยืนยันค่ะ", "ตกลง", "ตกลงครับ", "ตกลงค่ะ", "ถูกต้อง", "ถูกต้องครับ", "ถูกต้องค่ะ",
                "हाँ", "हां", "जी", "जी हाँ", "सही", "सही है", "ठीक", "ठीक है", "पुष्टि", "पुष्टि करें", "कन्फर्म", "कन्फ\u093Cर्म", "सहमत",
                "ເຈົ້າ", "ໂດຍ", "ແມ່ນ", "ແມ່ນແລ້ວ", "ຖືກຕ້ອງ", "ຢືນຢັນ", "ຕົກລົງ", "ໂອເຄ",
                "បាទ", "ចាស", "ចា៎", "ត្រូវ", "ត្រូវហើយ", "បញ្ជាក់", "យល់ព្រម", "ព្រម", "អូខេ",
                "نعم", "اجل", "ايوه", "موافق", "تاكيد", "اوكد", "صحيح", "تم", "حسنا", "مضبوط").contains(normalizedMessage);
        if (confirmed && !isCanonicalValue(snapshot, current.pendingEntity(), suggested)) confirmed = false;
        if (suggested != null && Set.of("khong", "khong dung", "no", "khong phai", "non",
                "no es correcto", "incorrecto", "no estoy de acuerdo",
                "nao", "incorreto", "nao esta correto", "nao concordo", "errado",
                "nein", "falsch", "nicht richtig", "stimmt nicht", "nicht einverstanden",
                "sbagliato", "errato", "non corretto", "non e corretto", "non sono d accordo", "non confermo",
                "不是", "不对", "不對", "不同意", "아니요", "아니오", "아닙니다", "동의하지 않습니다",
                "いいえ", "違います", "同意しません",
                "нет", "неверно", "неправильно", "не так", "не согласен", "не согласна",
                "ไม่", "ไม่ครับ", "ไม่ค่ะ", "ไม่ใช่", "ไม่ใช่ครับ", "ไม่ใช่ค่ะ", "ไม่ถูกต้อง", "ไม่ยืนยัน",
                "नहीं", "नही", "जी नहीं", "गलत", "सही नहीं", "असहमत",
                "ບໍ່", "ບໍ", "ບໍ່ແມ່ນ", "ບໍ່ຖືກ", "ບໍ່ຖືກຕ້ອງ", "ບໍ່ຢືນຢັນ", "ບໍ່ຕົກລົງ",
                "ទេ", "មិន", "មិនមែន", "មិនត្រឹមត្រូវ", "មិនយល់ព្រម", "អត់ទេ", "ខុស",
                "لا", "كلا", "غير صحيح", "خطا", "غلط", "غير موافق", "لا اوافق", "ارفض").contains(normalizedMessage)) {
            DialogNodeInput waiting = findNodeByName(snapshot.dialogNodes(), current.waitingNode());
            return new RuntimeResponse(
                    render(missingEntityPrompt(waiting, current.pendingEntity()), mergeRenderVariables(safeSystemVariables, current.variables())),
                    current.pendingIntent(),
                    Map.of(), current.waitingNode(), new PreviewContext(current.pendingIntent(), current.pendingEntity(),
                    current.lastIntent(), current.variables(), current.waitingNode()), false, true)
                    .withTrace(new DialogTrace("DIALOG", "Đã bỏ dữ kiện đề xuất; cần người dùng cung cấp giá trị mới.", List.of(), Map.of(), null));
        }
        Map<String, String> recognizedEntities = confirmed
                ? Map.of(current.pendingEntity(), suggested)
                : extractEntities(snapshot.entities(), normalizedMessage);
        String classifiedIntent = confirmed ? current.pendingIntent() : classifyIntent(snapshot.intents(), normalizedMessage);
        if (!Boolean.FALSE.equals(snapshot.blueAiCoreEnabled()) && classifiedIntent == null
                && DialogMessagePolicy.isIndependentRequest(message, normalizedMessage, !recognizedEntities.isEmpty())) {
            // A new knowledge question leaves the operational Dialog, including
            // pending confirmations. History remains in the conversation; stale
            // slot values must not authorize a later action or contaminate RAG.
            return new RuntimeResponse("", null, Map.of(), null, emptyContext(), true)
                    .withTrace(new DialogTrace("CORE", "Câu hỏi mới không khớp kịch bản; chuyển sang RAG, không giữ dữ kiện tác vụ cũ.",
                            List.of(), Map.of(), null));
        }
        boolean continuingPendingSlot = current.pendingEntity() != null
                && (classifiedIntent == null || classifiedIntent.equalsIgnoreCase(current.pendingIntent()));
        // A completed turn must not donate its entities to a fresh request.
        // Keep other slots only while the assistant is actively collecting one.
        Map<String, String> variables = new HashMap<>(continuingPendingSlot ? current.variables() : Map.of());
        if (continuingPendingSlot) variables.remove(current.pendingEntity());
        variables.putAll(recognizedEntities);

        if (current.pendingEntity() != null && !recognizedEntities.containsKey(current.pendingEntity())) {
            boolean changedTopic = classifiedIntent != null
                    && !classifiedIntent.equalsIgnoreCase(current.pendingIntent());
            if (!changedTopic) {
                if (suggested != null) {
                    return confirmationResponse(current.pendingIntent(), current.pendingEntity(), suggested,
                            current.suggestionSource(), current.waitingNode(), variables, recognizedEntities);
                }
                DialogNodeInput pendingNode = findNodeByName(snapshot.dialogNodes(), current.waitingNode());
                if (pendingNode == null) {
                    pendingNode = findPromptNode(snapshot.dialogNodes(), current.pendingIntent(), current.pendingEntity());
                }
                String prompt = classifiedIntent == null && pendingNode != null && !isBlank(pendingNode.irrelevantResponseText())
                        ? pendingNode.irrelevantResponseText()
                        : missingEntityPrompt(pendingNode, current.pendingEntity());
                return new RuntimeResponse(
                        render(prompt, mergeRenderVariables(safeSystemVariables, variables)),
                        current.pendingIntent(),
                        recognizedEntities,
                        pendingNode == null ? null : pendingNode.name(),
                        new PreviewContext(
                                current.pendingIntent(),
                                current.pendingEntity(),
                                current.lastIntent(),
                                variables,
                                pendingNode == null ? current.waitingNode() : pendingNode.name()
                        ),
                        classifiedIntent == null
                ).withTrace(new DialogTrace("DIALOG", "Đang chờ dữ kiện bắt buộc; chưa gọi knowledge base hoặc AI.",
                        pendingNode == null ? List.of() : List.of(pendingNode.name()), Map.of(), null));
            }
        }

        DialogNodeInput waitingNode = findNodeByName(snapshot.dialogNodes(), current.waitingNode());
        if (current.pendingEntity() == null
                && classifiedIntent == null
                && recognizedEntities.isEmpty()
                && waitingNode != null
                && !isBlank(waitingNode.irrelevantResponseText())) {
            return new RuntimeResponse(
                    render(waitingNode.irrelevantResponseText(), mergeRenderVariables(safeSystemVariables, current.variables())),
                    current.lastIntent(),
                    Map.of(),
                    waitingNode.name(),
                    new PreviewContext(null, null, current.lastIntent(), current.variables(), waitingNode.name()),
                    true,
                    true
            ).withTrace(new DialogTrace("DIALOG", "Lời đáp chưa phù hợp; giữ bước đang chờ, không gọi AI.", List.of(waitingNode.name()), Map.of(), null));
        }

        String matchedIntent = classifiedIntent;
        if (matchedIntent == null && current.pendingIntent() != null) matchedIntent = current.pendingIntent();
        if (matchedIntent == null && !recognizedEntities.isEmpty()) matchedIntent = current.lastIntent();

        DialogNodeInput matched = findMatchingNode(
                snapshot.dialogNodes(),
                matchedIntent,
                variables,
                current.waitingNode()
        );
        if (matched != null) {
            RuntimeResponse response = respondFromNode(
                    snapshot,
                    matched,
                    matchedIntent,
                    recognizedEntities,
                    variables,
                    matchedIntent,
                    false,
                    safeSuggestions,
                    safeSystemVariables
            );
            if (confirmed) {
                return response.withTrace(new DialogTrace("DIALOG", "Người dùng đã xác nhận dữ kiện từ context.",
                        response.trace() == null ? List.of(matched.name()) : response.trace().visitedNodes(),
                        Map.of(current.pendingEntity(), suggested), current.suggestionSource()));
            }
            return response;
        }

        DialogNodeInput fallback = snapshot.dialogNodes().stream()
                .filter(node -> node.type() == DialogNodeType.FALLBACK)
                .min(Comparator.comparingInt(DialogNodeInput::priority))
                .orElse(null);
        if (fallback == null) {
            return new RuntimeResponse(
                    "Mình chưa hiểu yêu cầu này. Bạn thử diễn đạt theo cách khác nhé.",
                    matchedIntent,
                    recognizedEntities,
                    null,
                    new PreviewContext(null, null, current.lastIntent(), variables),
                    true
            ).withTrace(new DialogTrace("FALLBACK", "Không có nhánh phù hợp trong cấu hình.", List.of(), Map.of(), null));
        }
        return respondFromNode(
                snapshot,
                fallback,
                matchedIntent,
                recognizedEntities,
                variables,
                current.lastIntent(),
                true,
                safeSuggestions,
                safeSystemVariables
        );
    }

    public boolean isOrderCheckoutResponse(BotSnapshot snapshot, RuntimeResponse response) {
        if (response == null || response.fallback() && (response.context() == null
                || response.context().pendingEntity() == null
                || !Objects.equals(response.matchedNode(), response.context().waitingNode()))) {
            return false;
        }
        return isCheckoutRoute(snapshot, response.matchedNode(), response.matchedIntent());
    }

    public boolean hasPendingOrderCheckout(BotSnapshot snapshot, PreviewContext context) {
        return context != null && context.pendingEntity() != null
                && isCheckoutRoute(snapshot, context.waitingNode(), context.pendingIntent());
    }

    private boolean isCheckoutRoute(BotSnapshot snapshot, String nodeName, String intent) {
        if (snapshot == null || snapshot.dialogNodes() == null || isBlank(nodeName)) return false;
        DialogNodeInput node = findNodeByName(snapshot.dialogNodes(), nodeName);
        if (node == null || node.type() != DialogNodeType.ROUTE) {
            return false;
        }
        if ((node.responseText() != null && node.responseText().contains("{{selected_"))
                || (node.missingEntityPrompt() != null && node.missingEntityPrompt().contains("{{selected_"))) {
            return true;
        }
        return intent != null && ORDER_CHECKOUT_INTENT.matcher(intent).matches();
    }

    private PreviewContext emptyContext() {
        return new PreviewContext(null, null, null, Map.of());
    }

    private RuntimeResponse respondFromNode(
            BotSnapshot snapshot,
            DialogNodeInput startingNode,
            String matchedIntent,
            Map<String, String> recognizedEntities,
            Map<String, String> variables,
            String lastIntent,
            boolean fallback
    ) {
        return respondFromNode(snapshot, startingNode, matchedIntent, recognizedEntities, variables, lastIntent, fallback, Map.of(), Map.of());
    }

    private RuntimeResponse respondFromNode(BotSnapshot snapshot, DialogNodeInput startingNode, String matchedIntent,
                                           Map<String, String> recognizedEntities, Map<String, String> variables,
                                           String lastIntent, boolean fallback,
                                           Map<String, DialogContextBridge.Suggestion> suggestions,
                                           Map<String, String> systemVariables) {
        List<String> messages = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        List<String> visitedNodes = new ArrayList<>();
        DialogNodeInput node = startingNode;
        String finalNode = startingNode.name();
        String effectiveLastIntent = lastIntent;
        boolean effectiveFallback = fallback;

        for (int step = 0; node != null && step < MAX_AUTOMATIC_STEPS; step++) {
            String nodeKey = identifierKey(node.name());
            if (!visited.add(nodeKey)) break;
            visitedNodes.add(node.name());

            finalNode = node.name();
            effectiveFallback = effectiveFallback || node.type() == DialogNodeType.FALLBACK;
            String nodeIntent = isBlank(node.matchIntent()) ? matchedIntent : node.matchIntent();
            if (!isBlank(nodeIntent)) effectiveLastIntent = nodeIntent;

            if (!isBlank(node.requiredEntityName()) && !variables.containsKey(node.requiredEntityName())) {
                DialogContextBridge.Suggestion suggestion = suggestions.get(node.requiredEntityName());
                if (node.contextReusePolicy() == DialogContextReusePolicy.CONFIRMED_ONLY && suggestion != null
                        && isCanonicalValue(snapshot, node.requiredEntityName(), suggestion.value())) {
                    return confirmationResponse(nodeIntent, node.requiredEntityName(), suggestion.value(), suggestion.source(),
                            node.name(), variables, recognizedEntities);
                }
                messages.add(render(missingEntityPrompt(node, node.requiredEntityName()), mergeRenderVariables(systemVariables, variables)));
                return new RuntimeResponse(
                        String.join("\n\n", messages),
                        matchedIntent,
                        recognizedEntities,
                        finalNode,
                        new PreviewContext(
                                nodeIntent,
                                node.requiredEntityName(),
                                effectiveLastIntent,
                                variables,
                                node.name()
                        ),
                        effectiveFallback
                ).withTrace(new DialogTrace("DIALOG", "Kịch bản cần thêm dữ kiện trước khi tiếp tục.", visitedNodes, Map.of(), null));
            }

            String renderedResponse = render(node.responseText(), mergeRenderVariables(systemVariables, variables));
            if (!isBlank(renderedResponse)) messages.add(renderedResponse);
            DialogNextStep nextStep = node.type() == DialogNodeType.FOLDER
                    ? DialogNextStep.SKIP_USER_INPUT
                    : nextStep(node);
            if (nextStep == DialogNextStep.WAIT_FOR_REPLY) {
                return completedResponse(messages, matchedIntent, recognizedEntities, finalNode, effectiveLastIntent, variables, node.name(), effectiveFallback)
                        .withTrace(new DialogTrace(effectiveFallback ? "FALLBACK" : "DIALOG", "Đã chạy kịch bản và dừng để chờ lượt tiếp theo.", visitedNodes, Map.of(), null));
            }

            node = nextStep == DialogNextStep.JUMP_TO
                    ? findNodeByName(snapshot.dialogNodes(), node.jumpToNode())
                    : findNextEligibleNode(snapshot.dialogNodes(), node, matchedIntent, variables);
            if (node == null) {
                return completedResponse(messages, matchedIntent, recognizedEntities, finalNode, effectiveLastIntent, variables, finalNode, effectiveFallback)
                        .withTrace(new DialogTrace(effectiveFallback ? "FALLBACK" : "DIALOG", "Đã hoàn tất các bước phù hợp.", visitedNodes, Map.of(), null));
            }
        }

        return completedResponse(messages, matchedIntent, recognizedEntities, finalNode, effectiveLastIntent, variables, finalNode, effectiveFallback)
                .withTrace(new DialogTrace("FLOW_GUARD", "Luồng tự động đã bị dừng bởi giới hạn bước hoặc vòng lặp; cần rà cấu hình.", visitedNodes, Map.of(), null));
    }

    private boolean isCanonicalValue(BotSnapshot snapshot, String entityName, String value) {
        return snapshot.entities().stream().filter(entity -> entity.name().equals(entityName))
                .flatMap(entity -> entity.values().stream()).anyMatch(item -> item.value().equals(value));
    }

    private RuntimeResponse confirmationResponse(String intent, String entity, String value, String source,
                                                 String node, Map<String, String> variables, Map<String, String> recognized) {
        return new RuntimeResponse("Context có dữ kiện “" + entity + " = " + value
                + "”. Bạn có muốn dùng cho yêu cầu này không? Trả lời “xác nhận”, hoặc nhập giá trị mới.",
                intent, recognized, node, new PreviewContext(intent, entity, intent, variables, node, Map.of(entity, value), source),
                false, true).withTrace(new DialogTrace("CONTEXT_CONFIRMATION", "Dữ kiện lịch sử chỉ là đề xuất, chưa được áp dụng.",
                node == null ? List.of() : List.of(node), Map.of(), source));
    }

    private RuntimeResponse completedResponse(
            List<String> messages,
            String matchedIntent,
            Map<String, String> recognizedEntities,
            String matchedNode,
            String lastIntent,
            Map<String, String> variables,
            String waitingNode,
            boolean fallback
    ) {
        String message = String.join("\n\n", messages);
        return new RuntimeResponse(
                isBlank(message) ? "Không có nhánh hội thoại phù hợp để tiếp tục." : message,
                matchedIntent,
                recognizedEntities,
                matchedNode,
                new PreviewContext(null, null, lastIntent, variables, waitingNode),
                fallback
        );
    }

    private DialogNodeInput findNextEligibleNode(
            List<DialogNodeInput> nodes,
            DialogNodeInput current,
            String intent,
            Map<String, String> variables
    ) {
        DialogNodeInput child = nodes.stream()
                .filter(node -> sameParent(node.parentNode(), current.name()))
                .filter(node -> node.type() == DialogNodeType.FOLDER
                        ? folderLeadsToMatch(nodes, node, intent, variables, new HashSet<>())
                        : routeMatches(node, intent, variables))
                .min(Comparator.comparingInt(DialogNodeInput::priority))
                .orElse(null);
        if (child != null) return child;

        DialogNodeInput sibling = nodes.stream()
                .filter(node -> sameParent(node.parentNode(), current.parentNode()))
                .filter(node -> node.priority() > current.priority())
                .filter(node -> routeMatches(node, intent, variables))
                .min(Comparator.comparingInt(DialogNodeInput::priority))
                .orElse(null);
        if (sibling != null) return sibling;

        return nodes.stream()
                .filter(node -> node.type() == DialogNodeType.FALLBACK)
                .filter(node -> isBlank(node.parentNode()))
                .min(Comparator.comparingInt(DialogNodeInput::priority))
                .orElse(null);
    }

    private DialogNodeInput findNodeByName(List<DialogNodeInput> nodes, String name) {
        if (isBlank(name)) return null;
        return nodes.stream()
                .filter(node -> node.name().equalsIgnoreCase(name.trim()))
                .findFirst()
                .orElse(null);
    }

    private String missingEntityPrompt(DialogNodeInput node, String entityName) {
        String field=switch(entityName==null?"":entityName.toLowerCase(Locale.ROOT)) {
            case "data_usage","data_requirement"->"nhu cầu sử dụng dữ liệu";
            case "destination","country","location"->"điểm đến";
            case "duration","trip_duration","days"->"số ngày cần sử dụng";
            case "budget"->"ngân sách và loại tiền tệ";
            case "device","device_model"->"mẫu thiết bị đang sử dụng";
            case "quantity"->"số lượng cần mua";
            default->"thông tin còn thiếu để tiếp tục";
        };
        return node == null || isBlank(node.missingEntityPrompt())
                ? "Bạn vui lòng cho biết " + field + "."
                : node.missingEntityPrompt();
    }

    private DialogNextStep nextStep(DialogNodeInput node) {
        return node.nextStep() == null ? DialogNextStep.WAIT_FOR_REPLY : node.nextStep();
    }

    private DialogNodeInput findMatchingNode(
            List<DialogNodeInput> nodes,
            String intent,
            Map<String, String> variables,
            String waitingNode
    ) {
        if (intent == null) return null;
        DialogNodeInput childMatch = nodes.stream()
                .filter(node -> sameParent(node.parentNode(), waitingNode))
                .filter(node -> routeMatches(node, intent, variables)
                        || (node.type() == DialogNodeType.FOLDER
                        && folderLeadsToMatch(nodes, node, intent, variables, new HashSet<>())))
                .sorted(Comparator.comparingInt(DialogNodeInput::priority))
                .findFirst()
                .orElse(null);
        if (childMatch != null) return childMatch;

        return nodes.stream()
                .filter(node -> isBlank(node.parentNode()))
                .filter(node -> routeMatches(node, intent, variables))
                .min(Comparator.comparingInt(DialogNodeInput::priority))
                .orElse(null);
    }

    private boolean folderLeadsToMatch(
            List<DialogNodeInput> nodes,
            DialogNodeInput folder,
            String intent,
            Map<String, String> variables,
            Set<String> visited
    ) {
        if (!visited.add(identifierKey(folder.name()))) return false;
        return nodes.stream()
                .filter(node -> sameParent(node.parentNode(), folder.name()))
                .anyMatch(node -> routeMatches(node, intent, variables)
                        || (node.type() == DialogNodeType.FOLDER
                        && folderLeadsToMatch(nodes, node, intent, variables, visited)));
    }

    private boolean sameParent(String left, String right) {
        return identifierKey(left).equals(identifierKey(right));
    }

    private String identifierKey(String value) {
        // Identifiers preserve accents, unlike natural-language intent/entity matching.
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private boolean routeMatches(DialogNodeInput node, String intent, Map<String, String> variables) {
        if (node.type() != DialogNodeType.ROUTE || intent == null || !intent.equalsIgnoreCase(node.matchIntent())) {
            return false;
        }
        if (isBlank(node.matchEntityName())) return true;
        String value = variables.get(node.matchEntityName());
        return value != null && (isBlank(node.matchEntityValue()) || value.equalsIgnoreCase(node.matchEntityValue()));
    }

    private DialogNodeInput findPromptNode(List<DialogNodeInput> nodes, String intent, String entityName) {
        if (intent == null) return null;
        return nodes.stream()
                .filter(node -> node.type() == DialogNodeType.ROUTE)
                .filter(node -> intent.equalsIgnoreCase(node.matchIntent()))
                .filter(node -> entityName.equalsIgnoreCase(node.requiredEntityName()))
                .min(Comparator.comparingInt(DialogNodeInput::priority))
                .orElse(null);
    }

    private String classifyIntent(List<IntentInput> intents, String normalizedMessage) {
        String bestIntent = null;
        double bestScore = 0;
        for (IntentInput intent : intents) {
            for (String example : intent.examples()) {
                String normalizedExample = normalize(example);
                // 'chào bạn' inside a product question is an introduction, not
                // the question's intent. Do not let its phrase-match score win.
                if (DialogMessagePolicy.isGreetingOnly(normalizedExample)
                        && !DialogMessagePolicy.isGreetingOnly(normalizedMessage)) continue;
                double score = similarity(normalizedMessage, normalizedExample);
                if (score > bestScore) {
                    bestScore = score;
                    bestIntent = intent.name();
                }
            }
        }
        return bestScore >= INTENT_THRESHOLD ? bestIntent : null;
    }

    private Map<String, String> extractEntities(List<EntityInput> entities, String normalizedMessage) {
        Map<String, String> result = new LinkedHashMap<>();
        for (EntityInput entity : entities) {
            List<AliasCandidate> candidates = new ArrayList<>();
            for (EntityValueInput value : entity.values()) {
                List<String> aliases = new ArrayList<>();
                aliases.add(value.value());
                if (value.synonyms() != null) aliases.addAll(value.synonyms());
                for (String alias : aliases) {
                    String normalizedAlias = normalize(alias);
                    if (!normalizedAlias.isBlank() && containsPhrase(normalizedMessage, normalizedAlias)) {
                        candidates.add(new AliasCandidate(value.value(), normalizedAlias.length()));
                    }
                }
            }
            candidates.stream()
                    .max(Comparator.comparingInt(AliasCandidate::length))
                    .ifPresent(candidate -> result.put(entity.name(), candidate.canonicalValue()));
        }
        return result;
    }

    private boolean containsPhrase(String message, String alias) {
        if(alias.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp)==Character.UnicodeScript.HIRAGANA
                ||Character.UnicodeScript.of(cp)==Character.UnicodeScript.KATAKANA)) {
            return Pattern.compile(Pattern.quote(alias)+"(?=(?:に|へ|で|から|まで|を|は|です|、|\\s|$))").matcher(message).find();
        }
        if(alias.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp)==Character.UnicodeScript.HANGUL)) {
            return Pattern.compile("(?<![\\p{L}\\p{N}_])"+Pattern.quote(alias)
                    + "(?=(?:(?:에서|으로|이에요|입니다|예요|은|는|이|가|을|를|에|로|와|과|도|요))?(?:\\s|$))").matcher(message).find();
        }
        // Chinese and Thai words do not require spaces. Keep Latin identifiers on the
        // original token-boundary path so a partial SKU cannot become an entity.
        if (alias.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN)) {
            if (alias.codePoints().allMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN)) return message.contains(alias);
            return Pattern.compile("(?<![a-z0-9_])" + Pattern.quote(alias) + "(?![a-z0-9_])").matcher(message).find();
        }
        if (alias.codePoints().anyMatch(cp -> switch (Character.UnicodeScript.of(cp)) {
            case THAI, LAO, KHMER -> true;
            default -> false;
        })) {
            if (alias.codePoints().noneMatch(cp -> (cp >= 'a' && cp <= 'z') || (cp >= '0' && cp <= '9') || cp == '_')) {
                return message.contains(alias);
            }
            return Pattern.compile("(?<![a-z0-9_])" + Pattern.quote(alias) + "(?![a-z0-9_])").matcher(message).find();
        }
        if (message.codePoints().anyMatch(cp -> switch (Character.UnicodeScript.of(cp)) {
            case THAI, LAO, KHMER -> true;
            default -> false;
        })) {
            return Pattern.compile("(?<![a-z0-9_-])" + Pattern.quote(alias) + "(?![a-z0-9_-])").matcher(message).find();
        }
        if (alias.codePoints().anyMatch(cp -> switch (Character.UnicodeScript.of(cp)) {
            case DEVANAGARI, ARABIC -> true;
            default -> false;
        })) {
            return Pattern.compile("(?<![\\p{L}\\p{M}\\p{N}_])" + Pattern.quote(alias) + "(?![\\p{L}\\p{M}\\p{N}_])").matcher(message).find();
        }
        return (" " + message + " ").contains(" " + alias + " ");
    }

    private double similarity(String left, String right) {
        if (left.equals(right)) return 1;
        int leftWords = wordCount(left);
        int rightWords = wordCount(right);
        boolean shortExampleLongQuery = (leftWords >= 8 && rightWords >= 1 && rightWords <= 3)
                || (rightWords >= 8 && leftWords >= 1 && leftWords <= 3);
        int minPhraseLength = (hasLaoOrKhmer(left) && hasLaoOrKhmer(right)) ? 2 : 4;
        if (!shortExampleLongQuery && left.length() >= minPhraseLength && right.length() >= minPhraseLength
                && (containsPhrase(left, right) || containsPhrase(right, left))) return 0.88;
        Set<String> leftTokens = tokens(left);
        Set<String> rightTokens = tokens(right);
        if (leftTokens.isEmpty() || rightTokens.isEmpty()) return 0;
        int overlap = 0;
        for (String token : leftTokens) if (rightTokens.contains(token)) overlap++;
        return (2.0 * overlap) / (leftTokens.size() + rightTokens.size());
    }

    private static int wordCount(String input) {
        if (input == null || input.isBlank()) return 0;
        return input.trim().split("\\s+").length;
    }

    private boolean isCancelRequest(BotSnapshot snapshot, String rawMessage, String normalizedMessage) {
        if (Set.of("huy", "cancel", "bat dau lai", "restart", "reset", "annuler", "annulez", "recommencer",
                "cancelar", "reiniciar", "empezar de nuevo", "comecar de novo", "recomecar",
                "abbrechen", "abbruch", "neu starten", "neustarten", "von vorne",
                "annulla", "annullare", "ricomincia", "ricominciare", "ripartire", "da capo",
                "取消", "重新开始", "重新開始", "취소", "취소해 주세요", "취소해줘", "다시 시작", "처음부터", "キャンセル", "キャンセルしてください", "最初から",
                "отмена", "отменить", "отмени", "отмените", "начать заново", "сначала", "сброс", "сбросить",
                "ยกเลิก", "ยกเลิกครับ", "ยกเลิกค่ะ", "เริ่มใหม่", "เริ่มใหม่ครับ", "เริ่มใหม่ค่ะ", "เอาใหม่",
                "रद्द", "रद्द करें", "कैंसल", "फिर से शुरू", "फिर से शुरू करें", "रीसेट",
                "ຍົກເລີກ", "ຍົກເລີກເຈົ້າ", "ເລີ່ມໃໝ່", "ເລີ່ມໃໝ່ເຈົ້າ", "ເລີ່ມຕົ້ນໃໝ່",
                "បោះបង់", "បោះបង", "ចាប់ផ្តើមឡើងវិញ", "ចាប់ផ្ដើមឡើងវិញ", "កំណត់ឡើងវិញ",
                "الغاء", "الغي", "الغ", "اعادة البدء", "ابدا من جديد", "اعادة تعيين").contains(normalizedMessage)) {
            return true;
        }
        if (rawMessage != null && (rawMessage.contains("?") || rawMessage.contains("？") || rawMessage.contains("؟"))) {
            return false;
        }
        if (CANCEL_QUESTION_CUE.matcher(normalizedMessage).find()
                || !NATURAL_CANCEL_PHRASE.matcher(normalizedMessage).find()) {
            return false;
        }
        if (DESTINATION_CUE.matcher(normalizedMessage).find()) {
            return false;
        }
        Map<String, String> entities = snapshot == null ? Map.of() : extractEntities(snapshot.entities(), normalizedMessage);
        return entities.keySet().stream().noneMatch(key -> DESTINATION_ENTITY_NAMES.contains(key.toLowerCase(Locale.ROOT)));
    }

    private static String resolveWelcomeTranslation(DialogNodeInput welcome, String canonicalCode) {
        Map<String, com.blueai.studio.dto.BotStudioDtos.DialogReplyInput> translations = welcome.replyTranslations();
        if (translations == null || translations.isEmpty()) {
            return null;
        }
        List<String> candidates = switch (canonicalCode) {
            case "ko-KR" -> List.of("ko-KR", "ko");
            case "ja-JP" -> List.of("ja-JP", "ja");
            case "fr-FR" -> List.of("fr-FR", "fr");
            case "es-ES" -> List.of("es-ES", "es", "es-419", "es-MX");
            case "pt-PT" -> List.of("pt-PT", "pt", "pt-BR");
            case "de-DE" -> List.of("de-DE", "de", "de-AT", "de-CH");
            case "it-IT" -> List.of("it-IT", "it", "it-CH");
            case "ru-RU" -> List.of("ru-RU", "ru");
            case "th-TH" -> List.of("th-TH", "th");
            case "hi-IN" -> List.of("hi-IN", "hi");
            case "lo-LA" -> List.of("lo-LA", "lo");
            case "km-KH" -> List.of("km-KH", "km");
            case "ar-SA" -> List.of("ar-SA", "ar", "ar-AE", "ar-EG", "ar-QA", "ar-KW", "ar-MA",
                    "ar-BH", "ar-OM", "ar-JO", "ar-LB", "ar-IQ", "ar-TN", "ar-DZ", "ar-001");
            case "zh-TW" -> List.of("zh-TW", "zh-HK");
            default -> List.of(canonicalCode);
        };
        for (String key : candidates) {
            var reply = translations.get(key);
            if (reply != null && reply.responseText() != null && !reply.responseText().isBlank()) {
                return reply.responseText();
            }
        }
        return null;
    }

    private static String localizedGreeting(String canonicalCode, boolean lookup) {
        String key = lookup ? "greetingLookup" : "greeting";
        return switch (canonicalCode) {
            case "en" -> lookup ? "Hello! What would you like to know?" : "Hello! How can I help you?";
            case "zh-CN" -> lookup ? "您好！您想查询什么信息？" : "您好！有什么可以帮您？";
            case "ko-KR" -> lookup ? "안녕하세요! 어떤 정보를 찾고 계신가요?" : "안녕하세요! 무엇을 도와드릴까요?";
            case "ja-JP" -> bundleMessage(Locale.JAPANESE, key);
            case "zh-TW" -> bundleMessage(Locale.TRADITIONAL_CHINESE, key);
            case "fr-FR" -> bundleMessage(Locale.FRENCH, key);
            case "es-ES" -> bundleMessage(Locale.forLanguageTag("es-ES"), key);
            case "pt-PT" -> bundleMessage(Locale.forLanguageTag("pt-PT"), key);
            case "de-DE" -> bundleMessage(Locale.GERMAN, key);
            case "it-IT" -> bundleMessage(Locale.ITALIAN, key);
            case "ru-RU" -> bundleMessage(Locale.forLanguageTag("ru-RU"), key);
            case "th-TH" -> bundleMessage(Locale.forLanguageTag("th-TH"), key);
            case "hi-IN" -> bundleMessage(Locale.forLanguageTag("hi-IN"), key);
            case "lo-LA" -> bundleMessage(Locale.forLanguageTag("lo-LA"), key);
            case "km-KH" -> bundleMessage(Locale.forLanguageTag("km-KH"), key);
            case "ar-SA" -> bundleMessage(Locale.forLanguageTag("ar-SA-u-nu-latn"), key);
            default -> lookup ? "Xin chào! Bạn muốn tra cứu thông tin gì?" : "Xin chào! Mình có thể giúp gì cho bạn?";
        };
    }

    private static String bundleMessage(Locale locale, String key) {
        return ResourceBundle.getBundle("com.blueai.rag.chat.messages", locale,
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_DEFAULT)).getString(key);
    }

    private static boolean hasLaoOrKhmer(String text) {
        return text != null && text.codePoints().anyMatch(cp -> {
            Character.UnicodeScript script = Character.UnicodeScript.of(cp);
            return script == Character.UnicodeScript.LAO || script == Character.UnicodeScript.KHMER;
        });
    }

    private Set<String> tokens(String input) {
        Set<String> result = new HashSet<>();
        for (String token : input.split(" ")) if (token.length() > 1) result.add(token);
        return result;
    }

    private Map<String, String> mergeRenderVariables(Map<String, String> systemVariables, Map<String, String> variables) {
        if ((systemVariables == null || systemVariables.isEmpty()) && (variables == null || variables.isEmpty())) {
            return Map.of();
        }
        Map<String, String> merged = new HashMap<>();
        if (systemVariables != null) {
            systemVariables.forEach((key, value) -> {
                if (key != null && value != null) merged.put(key, value);
            });
        }
        if (variables != null) {
            variables.forEach((key, value) -> {
                if (key != null && value != null) merged.put(key, value);
            });
        }
        return merged;
    }

    private String render(String template, Map<String, String> variables) {
        String rendered = template == null ? "" : template;
        for (Map.Entry<String, String> entry : variables.entrySet()) {
            rendered = rendered.replace("{{" + entry.getKey() + "}}", entry.getValue());
        }
        return rendered;
    }

    static String normalize(String input) {
        if (input == null) return "";
        String value = Normalizer.normalize(input, Normalizer.Form.NFKC)
                .replace("\u0e4d\u0e32", "ำ")
                .replace("\u0ecd\u0eb2", "\u0eb3")
                .replaceAll("[\\u200B\\u200C\\u200D\\uFEFF]+", "")
                .replaceAll("\\u0640+", "");
        value = Normalizer.normalize(value, Normalizer.Form.NFC)
                .replaceAll("[\\u0610-\\u061A\\u064B-\\u065F\\u0670\\u06D6-\\u06ED]+", "")
                .replaceAll("[\\u0623\\u0625\\u0622\\u0671]", "\u0627")
                .replace('\u0649', '\u064A')
                .trim()
                .toLowerCase(Locale.ROOT)
                .replace("ß", "ss")
                .replace('đ', 'd');
        value = Normalizer.normalize(COMBINING_MARKS.matcher(Normalizer.normalize(value, Normalizer.Form.NFD)).replaceAll(""), Normalizer.Form.NFC);
        return NON_WORD.matcher(value).replaceAll(" ").trim().replaceAll("\\s+", " ");
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private String blankToDefault(String value, String defaultValue) {
        return isBlank(value) ? defaultValue : value;
    }

    private record AliasCandidate(String canonicalValue, int length) {
    }
}
