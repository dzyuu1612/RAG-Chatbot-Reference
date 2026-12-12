package com.blueai.ai.task.service;

import static com.blueai.ai.task.service.CepRichMessageMapper.bi;

import com.blueai.ai.task.config.CepProperties;
import com.blueai.ai.task.dto.CepMessageModels.*;
import com.blueai.ai.task.dto.CepRequestContext;
import com.blueai.ai.task.dto.CepRequestContext.PastEsimOrder;
import com.blueai.ai.task.service.CepRichMessageMapper.CepRichPayload;
import com.blueai.product.catalog.ProductCepCatalogViewService;
import com.blueai.product.catalog.ProductCepCatalogViewService.CepPackageSummary;
import com.blueai.product.locale.ProductLabels;
import com.blueai.product.model.ProductConversationState;
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.model.BotSession;
import com.blueai.studio.repository.BotSessionRepository;
import com.blueai.studio.service.BotRuntimeService;
import com.blueai.studio.service.BotRuntimeService.IntegrationTurnResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * Deterministic handler for CEP interactive postbacks and explicit handover action codes.
 * Persists every handled turn via {@link BotRuntimeService#recordIntegrationDirectTurn}.
 */
@Service
public class CepPostbackHandler {

    private static final Set<String> HANDOVER_CODES = Set.of(
            "REQUEST_HUMAN_AGENT", "HUMAN_HANDOVER", "TALK_TO_AGENT",
            "ACTION_HUMAN_HANDOVER", "ACTION_TALK_TO_AGENT", "REQUEST_AGENT", "CSKH");

    private final ProductCepCatalogViewService catalogView;
    private final BotRuntimeService runtime;
    private final BotSessionRepository sessions;
    private final CepProperties cepProperties;
    private final CepRichMessageMapper richMapper;
    private final ObjectMapper mapper;

    public CepPostbackHandler(
            ProductCepCatalogViewService catalogView, BotRuntimeService runtime, BotSessionRepository sessions,
            CepProperties cepProperties, CepRichMessageMapper richMapper, ObjectMapper mapper) {
        this.catalogView = catalogView; this.runtime = runtime; this.sessions = sessions;
        this.cepProperties = cepProperties; this.richMapper = richMapper; this.mapper = mapper;
    }

    public record HandledPostback(IntegrationTurnResult turnResult, CepRichPayload payload) { }

    private enum CommandType {
        HANDOVER, SELECT_COUNTRY, SELECT_ESIM_SKU, VIEW_ESIM_DETAIL, BUY_ESIM_SKU,
        GUIDE_ESIM_INSTALL, CHECK_ORDER_STATUS, TOPUP_ESIM, BACK_TO_MAIN_MENU
    }

    private record ParsedCommand(CommandType type, String arg, String rawPayload) { }

    private record ActionPlan(
            String assistantText, boolean handover, String handoverReason, boolean waitingUserAction,
            double confidence, Map<String, Object> patch, List<CepMessage> messages, UnaryOperator<PreviewContext> contextUpdater) { }

    public Optional<HandledPostback> tryHandle(
            String sessionId, String accessToken, String requestId, String topLevelMessage, CepRequestContext cepContext) {
        if (cepContext == null) return Optional.empty();
        ParsedCommand cmd = detectCommand(cepContext, topLevelMessage).orElse(null);
        if (cmd == null) return Optional.empty();

        String lang = resolveReplyLanguage(sessionId, cepContext);
        boolean isEn = CepRichMessageMapper.isEnglish(lang);

        ActionPlan plan = switch (cmd.type()) {
            case HANDOVER -> handleHandover(lang, isEn);
            case SELECT_COUNTRY -> handleSelectCountry(cmd.arg(), cepContext, lang, isEn);
            case SELECT_ESIM_SKU -> handleSelectSku(cmd.arg(), lang, isEn);
            case VIEW_ESIM_DETAIL -> handleViewDetail(cmd.arg(), lang, isEn);
            case BUY_ESIM_SKU -> handleBuySku(cmd.arg(), lang, isEn);
            case GUIDE_ESIM_INSTALL -> handleInstallGuide(cmd.arg(), lang, isEn);
            case CHECK_ORDER_STATUS -> handleOrderStatus(cmd.arg(), cepContext, lang, isEn);
            case TOPUP_ESIM -> handleTopup(cmd.arg(), lang, isEn);
            case BACK_TO_MAIN_MENU -> handleMainMenu(lang, isEn);
        };

        String userInput = (cmd.rawPayload() != null && !cmd.rawPayload().equals(topLevelMessage))
                ? topLevelMessage + " [" + cmd.rawPayload() + "]" : topLevelMessage;
        IntegrationTurnResult turn = runtime.recordIntegrationDirectTurn(
                sessionId, accessToken, requestId, userInput, plan.assistantText(), false, plan.contextUpdater());
        List<CepMessage> sanitized = richMapper.sanitizeMessages(plan.messages(), cepContext, isEn);
        return Optional.of(new HandledPostback(turn, new CepRichPayload(
                plan.confidence(), plan.handover(), plan.handoverReason(), plan.waitingUserAction(), plan.patch(), sanitized)));
    }

    private Optional<ParsedCommand> detectCommand(CepRequestContext cepContext, String topLevelMessage) {
        Optional<String> interactive = cepContext.interactivePayload();
        if (interactive.isPresent()) {
            Optional<ParsedCommand> parsed = parseCommand(interactive.get());
            if (parsed.isPresent()) return parsed;
        }
        return parseCommand(topLevelMessage);
    }

    private Optional<ParsedCommand> parseCommand(String raw) {
        if (raw == null || raw.isBlank()) return Optional.empty();
        String trimmed = raw.strip();
        String upper = trimmed.toUpperCase(Locale.ROOT);
        if (HANDOVER_CODES.contains(upper)) return Optional.of(new ParsedCommand(CommandType.HANDOVER, null, trimmed));
        if ("BACK_TO_MAIN_MENU".equals(upper)) return Optional.of(new ParsedCommand(CommandType.BACK_TO_MAIN_MENU, null, trimmed));
        if (upper.startsWith("SELECT_COUNTRY:")) return cmd(CommandType.SELECT_COUNTRY, trimmed, "SELECT_COUNTRY:");
        if (upper.startsWith("SELECT_ESIM_SKU:")) return cmd(CommandType.SELECT_ESIM_SKU, trimmed, "SELECT_ESIM_SKU:");
        if (upper.startsWith("VIEW_ESIM_DETAIL:")) return cmd(CommandType.VIEW_ESIM_DETAIL, trimmed, "VIEW_ESIM_DETAIL:");
        if (upper.startsWith("BUY_ESIM_SKU:")) return cmd(CommandType.BUY_ESIM_SKU, trimmed, "BUY_ESIM_SKU:");
        if ("GUIDE_ESIM_INSTALL".equals(upper) || upper.startsWith("GUIDE_ESIM_INSTALL:")) return optCmd(CommandType.GUIDE_ESIM_INSTALL, trimmed);
        if ("CHECK_ORDER_STATUS".equals(upper) || upper.startsWith("CHECK_ORDER_STATUS:")) return optCmd(CommandType.CHECK_ORDER_STATUS, trimmed);
        if ("TOPUP_ESIM".equals(upper) || upper.startsWith("TOPUP_ESIM:")) return optCmd(CommandType.TOPUP_ESIM, trimmed);
        return Optional.empty();
    }

    private static Optional<ParsedCommand> cmd(CommandType type, String trimmed, String prefix) {
        return Optional.of(new ParsedCommand(type, trimmed.substring(prefix.length()).strip(), trimmed));
    }

    private static Optional<ParsedCommand> optCmd(CommandType type, String trimmed) {
        int colon = trimmed.indexOf(':');
        return Optional.of(new ParsedCommand(type, colon >= 0 ? trimmed.substring(colon + 1).strip() : "", trimmed));
    }

    private ActionPlan handleHandover(String lang, boolean isEn) {
        String text = bi(isEn,
                "I am connecting you to a human support agent right away. Please wait a moment.",
                "Mình đang kết nối bạn với nhân viên tư vấn ngay bây giờ. Bạn vui lòng chờ trong giây lát nhé.");
        Map<String, Object> patch = CepRichMessageMapper.buildSessionVariablesPatch(
                null, lang, "USER_REQUESTED_AGENT", Map.of("handover_requested", true));
        return new ActionPlan(text, true, "USER_REQUESTED_AGENT", false, 0.98, patch, List.of(new TextMessage(text)), ctx -> ctx);
    }

    private ActionPlan handleSelectCountry(String rawCc, CepRequestContext cepCtx, String lang, boolean isEn) {
        String cc = rawCc == null ? "" : rawCc.strip().toUpperCase(Locale.ROOT);
        boolean validIso2 = cc.matches("[A-Z]{2}");
        List<CepPackageSummary> packages = validIso2 ? catalogView.findTopByCountry(cc, 5) : List.of();
        String countryName = validIso2 ? ProductLabels.country(cc, bi(isEn, "en", "vi")) : cc;
        List<String> skus = packages.stream().map(CepPackageSummary::sku).limit(6).toList();

        UnaryOperator<PreviewContext> updater = ctx -> ensureCtx(ctx).withProductState(new ProductConversationState(
                1, validIso2 ? Set.of(cc) : Set.of(), List.of(), false, false, false, false,
                null, null, null, null, false, null, false, null, false, skus, null, null, null, null, Map.of()));

        List<CepMessage> msgs = new ArrayList<>();
        if (validIso2) {
            resolveBanner(cc, packages).ifPresent(url -> msgs.add(new ImageMessage(url,
                    bi(isEn, "eSIM plans for " + countryName, "Gói eSIM " + countryName),
                    bi(isEn, "eSIM plans available for " + countryName + ".", "Các gói eSIM dành cho " + countryName + "."))));
        }
        String assistantText = packages.isEmpty()
                ? bi(isEn, "I could not verify active eSIM plans for " + countryName + " right now. Would you like to talk to an agent or return to the main menu?",
                        "Hiện mình chưa tìm thấy gói eSIM khả dụng cho " + countryName + " trong danh mục đã xác minh. Bạn có muốn gặp tư vấn viên hoặc quay lại menu chính không?")
                : bi(isEn, "Here are the top verified eSIM plans for " + countryName + ":",
                        "Dưới đây là các gói eSIM nổi bật cho " + countryName + ":");
        if (packages.isEmpty()) msgs.add(new TextMessage(assistantText));
        else msgs.add(richMapper.buildPackageCardList(assistantText, packages, cepCtx, isEn));
        msgs.add(standardNavQuickReply(bi(isEn, "Need anything else?", "Bạn cần hỗ trợ thêm gì không?"), isEn));

        Map<String, Object> extra = new LinkedHashMap<>();
        if (validIso2) extra.put("selected_country", cc);
        if (!skus.isEmpty()) extra.put("displayed_skus", skus);
        return new ActionPlan(assistantText, false, null, true, packages.isEmpty() ? 0.72 : 0.96,
                CepRichMessageMapper.buildSessionVariablesPatch(null, lang, null, extra), msgs, updater);
    }

    private ActionPlan handleSelectSku(String sku, String lang, boolean isEn) {
        Optional<CepPackageSummary> found = catalogView.findBySku(sku);
        if (found.isEmpty()) return skuNotFoundPlan(sku, lang, isEn);
        CepPackageSummary pkg = found.get();
        String summary = CepRichMessageMapper.formatSkuSummary(pkg, isEn);
        List<CepMessage> msgs = new ArrayList<>();
        resolveSkuImage(pkg).ifPresent(url -> msgs.add(new ImageMessage(url, pkg.name(),
                bi(isEn, "Plan preview: " + pkg.name(), "Hình ảnh gói: " + pkg.name()))));
        msgs.add(new TextMessage(summary));
        msgs.add(new QuickReplyMessage(bi(isEn, "Choose your next step:", "Bạn muốn thực hiện bước nào tiếp theo?"), null, List.of(
                btn("buy", bi(isEn, "Buy this plan", "Mua gói này"), "BUY_ESIM_SKU:" + pkg.sku()),
                btn("detail", bi(isEn, "View details", "Xem chi tiết"), "VIEW_ESIM_DETAIL:" + pkg.sku()),
                btn("agent", bi(isEn, "Talk to agent", "Gặp tư vấn viên"), "REQUEST_HUMAN_AGENT"))));

        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("selected_sku", pkg.sku());
        if (pkg.sellingPrice() != null) extra.put("selected_price", pkg.sellingPrice());
        if (pkg.currencyCode() != null) extra.put("currency", pkg.currencyCode());
        return new ActionPlan(summary, false, null, true, 0.97,
                CepRichMessageMapper.buildSessionVariablesPatch(null, lang, null, extra), msgs, updateSelectedSku(pkg));
    }

    private ActionPlan handleViewDetail(String sku, String lang, boolean isEn) {
        Optional<CepPackageSummary> found = catalogView.findBySku(sku);
        if (found.isEmpty()) return skuNotFoundPlan(sku, lang, isEn);
        CepPackageSummary pkg = found.get();
        String detailText = CepRichMessageMapper.formatFullSpecs(pkg, isEn);
        List<CepMessage> msgs = List.of(new TextMessage(detailText), new QuickReplyMessage(
                bi(isEn, "Ready to continue?", "Bạn muốn tiếp tục không?"), null, List.of(
                btn("buy", bi(isEn, "Buy this plan", "Mua gói này"), "BUY_ESIM_SKU:" + pkg.sku()),
                btn("guide", bi(isEn, "Install guide", "Hướng dẫn cài đặt"), "GUIDE_ESIM_INSTALL"),
                btn("agent", bi(isEn, "Talk to agent", "Gặp tư vấn viên"), "REQUEST_HUMAN_AGENT"))));
        return new ActionPlan(detailText, false, null, true, 0.97,
                CepRichMessageMapper.buildSessionVariablesPatch(null, lang, null, Map.of("selected_sku", pkg.sku())),
                msgs, updateSelectedSku(pkg));
    }

    private ActionPlan handleBuySku(String sku, String lang, boolean isEn) {
        Optional<CepPackageSummary> found = catalogView.findBySku(sku);
        if (found.isEmpty()) return skuNotFoundPlan(sku, lang, isEn);
        CepPackageSummary pkg = found.get();
        String price = CepRichMessageMapper.formatSellingPrice(pkg, isEn);
        String text = bi(isEn,
                "Order summary confirmed from catalog:\n- Plan: " + pkg.name() + "\n- SKU: " + pkg.sku()
                        + "\n- Data & validity: " + CepRichMessageMapper.dataAndDays(pkg, true) + "\n- Verified price: " + price
                        + "\n\nPlease tap Proceed to order so a support agent can finalize payment and issue your QR code.",
                "Xác nhận thông tin gói đã chọn từ danh mục:\n- Gói: " + pkg.name() + "\n- Mã gói (SKU): " + pkg.sku()
                        + "\n- Dung lượng & thời hạn: " + CepRichMessageMapper.dataAndDays(pkg, false) + "\n- Giá bán xác minh: " + price
                        + "\n\nBạn vui lòng nhấn Kết nối đặt mua để tư vấn viên hỗ trợ thanh toán và gửi mã QR eSIM nhé.");
        List<CepMessage> msgs = List.of(new TextMessage(text), new QuickReplyMessage(
                bi(isEn, "Confirm your action:", "Xác nhận thao tác:"), null, List.of(
                btn("order", bi(isEn, "Proceed to order", "Kết nối đặt mua"), "REQUEST_HUMAN_AGENT"),
                btn("detail", bi(isEn, "View details", "Xem chi tiết"), "VIEW_ESIM_DETAIL:" + pkg.sku()),
                btn("menu", bi(isEn, "Main menu", "Menu chính"), "BACK_TO_MAIN_MENU"))));
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("selected_sku", pkg.sku());
        extra.put("checkout_intent", true);
        if (pkg.sellingPrice() != null) extra.put("selected_price", pkg.sellingPrice());
        return new ActionPlan(text, false, null, true, 0.98,
                CepRichMessageMapper.buildSessionVariablesPatch(null, lang, null, extra), msgs, updateSelectedSku(pkg));
    }

    private ActionPlan handleInstallGuide(String rawOs, String lang, boolean isEn) {
        String os = rawOs == null ? "" : rawOs.strip().toUpperCase(Locale.ROOT);
        if ("IOS".equals(os) || "ANDROID".equals(os)) {
            boolean ios = "IOS".equals(os);
            String guide = ios
                    ? bi(isEn, "iPhone (iOS) eSIM Installation Guide:\n1. Open Settings > Cellular > Add eSIM.\n2. Scan your eSIM QR code (or enter SM-DP+ & Activation Code).\n3. Label the line and keep your primary SIM for calls.\n4. Upon arrival, switch Cellular Data to the travel eSIM and enable Data Roaming.",
                            "Hướng dẫn cài đặt eSIM trên iPhone (iOS):\n1. Vào Cài đặt > Di động > Thêm eSIM.\n2. Chọn Sử dụng mã QR và quét mã QR eSIM (hoặc nhập SM-DP+ & mã kích hoạt).\n3. Đặt nhãn cho eSIM mới và giữ SIM chính cho nghe gọi.\n4. Khi đến điểm đến, chuyển Dữ liệu di động sang eSIM mới và BẬT Chuyển vùng dữ liệu.")
                    : bi(isEn, "Android eSIM Installation Guide:\n1. Open Settings > Connections > SIM Manager.\n2. Tap Add eSIM and scan your QR code over stable Wi-Fi.\n3. Confirm installation.\n4. Upon arrival, enable Mobile Data on the travel eSIM and turn ON Data Roaming.",
                            "Hướng dẫn cài đặt eSIM trên Android:\n1. Vào Cài đặt > Kết nối > Quản lý SIM.\n2. Chọn Thêm eSIM và quét mã QR khi có Wi-Fi ổn định.\n3. Xác nhận cài đặt.\n4. Khi đến nơi, bật Dữ liệu di động cho eSIM mới và BẬT Chuyển vùng dữ liệu.");
            QuickReplyButton altBtn = ios
                    ? btn("android", bi(isEn, "Android guide", "Hướng dẫn Android"), "GUIDE_ESIM_INSTALL:ANDROID")
                    : btn("ios", bi(isEn, "iPhone guide", "Hướng dẫn iPhone"), "GUIDE_ESIM_INSTALL:IOS");
            List<CepMessage> msgs = List.of(new TextMessage(guide), new QuickReplyMessage(
                    bi(isEn, "Other options:", "Tùy chọn khác:"), null, List.of(altBtn,
                    btn("agent", bi(isEn, "Talk to agent", "Gặp tư vấn viên"), "REQUEST_HUMAN_AGENT"),
                    btn("menu", bi(isEn, "Main menu", "Menu chính"), "BACK_TO_MAIN_MENU"))));
            return new ActionPlan(guide, false, null, true, 0.97,
                    CepRichMessageMapper.buildSessionVariablesPatch(null, lang, null, Map.of("guide_os", os)), msgs, ctx -> ctx);
        }
        String askOs = bi(isEn, "Which phone operating system are you using for eSIM installation?",
                "Bạn đang sử dụng điện thoại hệ điều hành nào để mình gửi hướng dẫn cài eSIM chi tiết?");
        List<CepMessage> msgs = List.of(new QuickReplyMessage(askOs, null, List.of(
                btn("ios", "iPhone (iOS)", "GUIDE_ESIM_INSTALL:IOS"),
                btn("android", "Android", "GUIDE_ESIM_INSTALL:ANDROID"),
                btn("agent", bi(isEn, "Talk to agent", "Gặp tư vấn viên"), "REQUEST_HUMAN_AGENT"))));
        return new ActionPlan(askOs, false, null, true, 0.95,
                CepRichMessageMapper.buildSessionVariablesPatch(null, lang, null, Map.of("guide_topic", "ESIM_INSTALL")), msgs, ctx -> ctx);
    }

    private ActionPlan handleOrderStatus(String orderIdArg, CepRequestContext cepCtx, String lang, boolean isEn) {
        List<PastEsimOrder> orders = cepCtx.customerProfile() == null ? List.of() : cepCtx.customerProfile().pastEsimOrders();
        String targetId = orderIdArg == null ? "" : orderIdArg.strip();
        String text;
        if (!targetId.isBlank()) {
            text = orders.stream().filter(o -> o.orderId() != null && o.orderId().equalsIgnoreCase(targetId))
                    .findFirst().map(o -> CepRichMessageMapper.formatOrder(o, isEn)).orElseGet(() -> bi(isEn,
                            "I could not find order " + targetId + " in your recent eSIM order history. Please verify the order ID or connect with support.",
                            "Mình chưa tìm thấy đơn hàng " + targetId + " trong lịch sử đơn eSIM gần đây của bạn. Vui lòng kiểm tra lại mã đơn hoặc gặp tư vấn viên."));
        } else if (orders.isEmpty()) {
            text = bi(isEn, "I do not see any past eSIM orders linked to your profile yet. Please reply with your order ID or tap Talk to agent.",
                    "Hiện chưa có đơn hàng eSIM nào gắn với hồ sơ của bạn. Bạn vui lòng gửi mã đơn hàng hoặc chọn Gặp tư vấn viên nhé.");
        } else {
            StringBuilder sb = new StringBuilder(bi(isEn, "Your recent eSIM orders:\n", "Các đơn hàng eSIM gần đây của bạn:\n"));
            orders.stream().limit(5).forEach(o -> sb.append('\n').append(CepRichMessageMapper.formatOrder(o, isEn)));
            text = sb.toString().strip();
        }
        List<CepMessage> msgs = List.of(new TextMessage(text), standardNavQuickReply(bi(isEn, "Next step:", "Bước tiếp theo:"), isEn));
        Map<String, Object> extra = targetId.isBlank() ? Map.of() : Map.of("checked_order_id", targetId);
        return new ActionPlan(text, false, null, true, 0.94,
                CepRichMessageMapper.buildSessionVariablesPatch(null, lang, null, extra), msgs, ctx -> ctx);
    }

    private ActionPlan handleTopup(String arg, String lang, boolean isEn) {
        String key = arg == null ? "" : arg.strip();
        String text;
        if (!key.isBlank()) {
            Optional<CepPackageSummary> skuMatch = catalogView.findBySku(key);
            if (skuMatch.isPresent()) {
                CepPackageSummary pkg = skuMatch.get();
                if (Boolean.TRUE.equals(pkg.topUpSupported())) {
                    text = bi(isEn, "Plan " + pkg.name() + " (SKU: " + pkg.sku() + ") supports data top-up. Please connect with an agent with your ICCID.",
                            "Gói " + pkg.name() + " (SKU: " + pkg.sku() + ") có hỗ trợ nạp thêm dung lượng. Bạn vui lòng kết nối tư vấn viên kèm ICCID nhé.");
                } else if (Boolean.FALSE.equals(pkg.topUpSupported())) {
                    text = bi(isEn, "Plan " + pkg.name() + " (SKU: " + pkg.sku() + ") does not support top-up. You can purchase a new eSIM plan instead.",
                            "Gói " + pkg.name() + " (SKU: " + pkg.sku() + ") không hỗ trợ nạp thêm dung lượng. Bạn có thể mua gói eSIM mới nhé.");
                } else {
                    text = bi(isEn, "Top-up availability for SKU " + pkg.sku() + " is unconfirmed. Please contact an agent to verify.",
                            "Chưa xác nhận được gói " + pkg.sku() + " có hỗ trợ nạp thêm hay không. Bạn vui lòng liên hệ tư vấn viên nhé.");
                }
            } else {
                text = bi(isEn, "Top-up eligibility for ICCID/code " + key + " depends on the original package policy. Please connect with an agent to verify your ICCID.",
                        "Khả năng nạp thêm cho ICCID/mã " + key + " phụ thuộc chính sách từng gói gốc. Bạn vui lòng gặp tư vấn viên để kiểm tra ICCID nhé.");
            }
        } else {
            text = bi(isEn, "Only selected eSIM plans support top-up using your ICCID. Please send your ICCID or SKU, or talk to an agent.",
                    "Chỉ một số gói eSIM hỗ trợ nạp thêm theo ICCID. Bạn vui lòng gửi ICCID hoặc mã gói (SKU), hoặc chọn Gặp tư vấn viên nhé.");
        }
        List<CepMessage> msgs = List.of(new TextMessage(text), standardNavQuickReply(
                bi(isEn, "How would you like to proceed?", "Bạn muốn thực hiện tiếp thế nào?"), isEn));
        Map<String, Object> extra = key.isBlank() ? Map.of() : Map.of("topup_reference", key);
        return new ActionPlan(text, false, null, true, 0.92,
                CepRichMessageMapper.buildSessionVariablesPatch(null, lang, null, extra), msgs, ctx -> ctx);
    }

    private ActionPlan handleMainMenu(String lang, boolean isEn) {
        String text = bi(isEn, "Welcome back! How can I assist you with travel eSIM today?",
                "Chào bạn! Mình có thể hỗ trợ gì cho nhu cầu eSIM du lịch của bạn hôm nay?");
        List<CepMessage> msgs = List.of(new QuickReplyMessage(text, null, List.of(
                btn("guide", bi(isEn, "Install eSIM guide", "Hướng dẫn cài đặt"), "GUIDE_ESIM_INSTALL"),
                btn("order", bi(isEn, "Check order status", "Kiểm tra đơn hàng"), "CHECK_ORDER_STATUS"),
                btn("agent", bi(isEn, "Talk to agent", "Gặp tư vấn viên"), "REQUEST_HUMAN_AGENT"))));
        return new ActionPlan(text, false, null, true, 0.96,
                CepRichMessageMapper.buildSessionVariablesPatch(null, lang, null, Map.of("menu_reset", true)),
                msgs, ctx -> ensureCtx(ctx).languageOnly());
    }

    private ActionPlan skuNotFoundPlan(String sku, String lang, boolean isEn) {
        String text = bi(isEn, "I could not find an active verified plan for SKU \"" + sku + "\". Please return to the main menu or contact an agent.",
                "Mình chưa tìm thấy gói eSIM hợp lệ cho mã \"" + sku + "\" trong danh mục hiện tại. Bạn có thể quay lại menu chính hoặc gặp tư vấn viên nhé.");
        List<CepMessage> msgs = List.of(new TextMessage(text), new QuickReplyMessage(
                bi(isEn, "Select an option:", "Chọn thao tác:"), null, List.of(
                btn("menu", bi(isEn, "Main menu", "Menu chính"), "BACK_TO_MAIN_MENU"),
                btn("agent", bi(isEn, "Talk to agent", "Gặp tư vấn viên"), "REQUEST_HUMAN_AGENT"))));
        return new ActionPlan(text, false, null, true, 0.70,
                CepRichMessageMapper.buildSessionVariablesPatch(null, lang, null, Map.of()), msgs, ctx -> ctx);
    }

    private QuickReplyMessage standardNavQuickReply(String prompt, boolean isEn) {
        return new QuickReplyMessage(prompt, null, List.of(
                btn("guide", bi(isEn, "Install guide", "Hướng dẫn cài đặt"), "GUIDE_ESIM_INSTALL"),
                btn("agent", bi(isEn, "Talk to agent", "Gặp tư vấn viên"), "REQUEST_HUMAN_AGENT"),
                btn("menu", bi(isEn, "Main menu", "Menu chính"), "BACK_TO_MAIN_MENU")));
    }

    private Optional<String> resolveBanner(String cc, List<CepPackageSummary> packages) {
        Optional<String> configured = cepProperties.resolveBannerUrl(cc);
        return configured.isPresent() ? configured : packages.stream()
                .map(CepPackageSummary::imageUrl).filter(ProductCepCatalogViewService::isValidRasterImageUrl).findFirst();
    }

    private Optional<String> resolveSkuImage(CepPackageSummary pkg) {
        if (ProductCepCatalogViewService.isValidRasterImageUrl(pkg.imageUrl())) return Optional.of(pkg.imageUrl());
        return pkg.countryCodes().size() == 1 ? cepProperties.resolveBannerUrl(pkg.countryCodes().iterator().next()) : Optional.empty();
    }

    private UnaryOperator<PreviewContext> updateSelectedSku(CepPackageSummary pkg) {
        return ctx -> {
            PreviewContext base = ensureCtx(ctx);
            ProductConversationState prev = base.productState();
            if (prev != null) return base.withProductState(prev.withSelectedSku(pkg.sku()));
            Set<String> validCountries = pkg.countryCodes().stream().filter(c -> c != null && c.matches("[A-Z]{2}")).collect(Collectors.toSet());
            return base.withProductState(new ProductConversationState(1, validCountries, List.of(), false, false, false, false,
                    null, null, null, null, false, null, false, pkg.sku(), false, List.of(pkg.sku()), null, null, null, null, Map.of()));
        };
    }

    private String resolveReplyLanguage(String sessionId, CepRequestContext cepContext) {
        Optional<BotSession> sessionOpt = sessions.findById(sessionId);
        if (sessionOpt.isPresent() && sessionOpt.get().getStateJson() != null) {
            try {
                String lang = mapper.readTree(sessionOpt.get().getStateJson()).path("dialogContext").path("replyLanguage").asText(null);
                if (lang != null && !lang.isBlank()) return lang;
            } catch (Exception ignored) { /* Fall back to CEP session_variables or default vi. */ }
        }
        for (String key : List.of("reply_language", "replyLanguage", "language")) {
            if (cepContext.sessionVariables().get(key) instanceof String s && !s.isBlank()) return s.strip();
        }
        return "vi";
    }

    private static QuickReplyButton btn(String id, String title, String payload) { return new QuickReplyButton(id, title, payload); }
    private static PreviewContext ensureCtx(PreviewContext ctx) { return ctx != null ? ctx : new PreviewContext(null, null, null, Map.of()); }
    private static String firstNonBlank(String... values) {
        for (String v : values) if (v != null && !v.isBlank()) return v.strip();
        return "";
    }
}
