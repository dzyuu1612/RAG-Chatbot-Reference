package com.blueai.ai.task.service;

import com.blueai.ai.task.config.CepProperties;
import com.blueai.ai.task.dto.CepMessageModels.*;
import com.blueai.ai.task.dto.CepRequestContext;
import com.blueai.ai.task.dto.CepRequestContext.PastEsimOrder;
import com.blueai.product.catalog.ProductCepCatalogViewService;
import com.blueai.product.catalog.ProductCepCatalogViewService.CepPackageSummary;
import com.blueai.product.locale.ProductLabels;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductFacts;
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageResponse;
import com.blueai.studio.dto.PublicAnswerText;
import com.blueai.studio.service.BotRuntimeService.IntegrationTurnResult;
import org.springframework.stereotype.Service;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Maps runtime chat turns into Ajv-strict CEP rich messages while enforcing channel capabilities,
 * OTT length bounds, HTTPS raster image rules, handover policies, and zero costPrice exposure.
 */
@Service
public class CepRichMessageMapper {

    static final int MAX_QUICK_REPLY_BUTTONS = 3;
    static final int MAX_QUICK_REPLY_TITLE = 20;
    static final int MAX_CARD_ITEMS = 5;
    static final int MAX_CARD_TITLE = 24;
    static final int MAX_CARD_SUBTITLE = 72;

    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern COST_PRICE_LEAK = Pattern.compile("(?i)(?:costPrice|wholesalePrice)");
    private static final Pattern HANDOVER_TEXT_PATTERN = Pattern.compile(
            "(?iu)\\b(?:"
                    + "gap tu van vien|gap nhan vien|gap cskh|noi chuyen voi nhan vien|noi chuyen voi nguoi|"
                    + "chuyen cho cskh|chuyen cskh|ket noi cskh|ket noi nhan vien|nhan vien ho tro|nguoi that|"
                    + "talk to (?:a )?(?:human|agent)|speak (?:to|with) (?:a )?(?:human|agent)|"
                    + "connect (?:me )?to (?:an? )?(?:human|agent)|transfer to (?:an? )?agent|"
                    + "human agent|live agent|real person|customer support agent)\\b");

    private final ProductCepCatalogViewService catalogView;
    private final CepProperties cepProperties;

    public CepRichMessageMapper(ProductCepCatalogViewService catalogView, CepProperties cepProperties) {
        this.catalogView = catalogView;
        this.cepProperties = cepProperties;
    }

    /** Normalized rich CEP output shared by free-text mapping and interactive postback handlers. */
    public record CepRichPayload(
            double confidence,
            boolean handover,
            String handoverReason,
            boolean waitingUserAction,
            Map<String, Object> sessionVariablesPatch,
            List<CepMessage> messages
    ) {
        public CepRichPayload {
            sessionVariablesPatch = sessionVariablesPatch == null
                    ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(sessionVariablesPatch));
            messages = messages == null ? List.of() : List.copyOf(messages);
        }
    }

    public CepRichPayload map(
            String userText, IntegrationTurnResult turnResult, CepRequestContext cepContext, int consecutiveFallbacks) {
        PreviewContext dialogCtx = turnResult == null ? null : turnResult.dialogContext();
        String replyLanguage = dialogCtx == null ? null : dialogCtx.replyLanguage();
        boolean isEn = isEnglish(replyLanguage);

        RuntimeMessageResponse resp = turnResult == null ? null : turnResult.response();
        String rawMessage = resp != null && resp.result() != null ? resp.result().message() : "";
        String cleanText = sanitizeReplyText(rawMessage, isEn);
        boolean fallback = resp != null && resp.result() != null && resp.result().fallback();
        ProductConversationState productState = dialogCtx == null ? null : dialogCtx.productState();

        if (isHumanHandoverRequest(userText)) {
            String msg = bi(isEn,
                    "I am connecting you with a human support agent now. Please wait a moment.",
                    "Mình đang kết nối bạn với tư vấn viên ngay bây giờ. Bạn vui lòng chờ trong giây lát nhé.");
            return new CepRichPayload(0.95, true, "USER_REQUESTED_AGENT", false,
                    buildSessionVariablesPatch(productState, replyLanguage, "USER_REQUESTED_AGENT", Map.of()),
                    sanitizeMessages(List.of(new TextMessage(msg)), cepContext, isEn));
        }
        if (fallback && consecutiveFallbacks >= 2) {
            String notice = bi(isEn,
                    "Let me transfer you to a human specialist so you get accurate assistance right away.",
                    "Để hỗ trợ bạn chính xác hơn, mình xin phép chuyển cuộc hội thoại tới tư vấn viên nhé.");
            String combined = cleanText.isBlank() ? notice : cleanText + "\n\n" + notice;
            return new CepRichPayload(0.25, true, "REPEATED_FALLBACK", false,
                    buildSessionVariablesPatch(productState, replyLanguage, "REPEATED_FALLBACK", Map.of()),
                    sanitizeMessages(List.of(new TextMessage(combined)), cepContext, isEn));
        }

        List<CepMessage> rawMessages = new ArrayList<>();
        boolean waitingUserAction = false;

        if (productState != null && productState.displayedSkus() != null
                && !productState.displayedSkus().isEmpty()
                && (productState.selectedSku() == null || productState.selectedSku().isBlank())) {
            List<CepPackageSummary> packages = catalogView.findBySkus(productState.displayedSkus());
            if (!packages.isEmpty()) {
                resolveBannerForState(productState, packages).ifPresent(bannerUrl -> rawMessages.add(new ImageMessage(
                        bannerUrl, bi(isEn, "Featured eSIM plans", "Gói eSIM gợi ý"),
                        bi(isEn, "Recommended eSIM plans.", "Danh sách gói eSIM gợi ý."))));
                rawMessages.add(new TextMessage(cleanText));
                rawMessages.add(buildPackageCardList(
                        bi(isEn, "Select a plan to view details:", "Chọn gói để xem chi tiết:"), packages, cepContext, isEn));
                waitingUserAction = true;
            } else {
                rawMessages.add(new TextMessage(cleanText));
            }
        } else if (productState != null && productState.selectedSku() != null && !productState.selectedSku().isBlank()) {
            rawMessages.add(new TextMessage(cleanText));
            Optional<CepPackageSummary> selected = catalogView.findBySku(productState.selectedSku());
            if (selected.isPresent()) {
                rawMessages.add(buildSelectedSkuQuickReply(selected.get().sku(), isEn));
                waitingUserAction = true;
            }
        } else {
            rawMessages.add(new TextMessage(cleanText));
            if (dialogCtx != null && dialogCtx.pendingEntity() != null && !dialogCtx.pendingEntity().isBlank()) {
                waitingUserAction = true;
            }
            if (fallback) {
                rawMessages.add(buildFallbackQuickReply(isEn));
                waitingUserAction = true;
            }
        }

        double confidence = computeConfidence(fallback, productState);
        Map<String, Object> patch = buildSessionVariablesPatch(productState, replyLanguage, null, Map.of());
        return new CepRichPayload(confidence, false, null, waitingUserAction, patch,
                sanitizeMessages(rawMessages, cepContext, isEn));
    }

    /** Enforces CEP supported_capabilities, OTT bounds, HTTPS raster images, and non-empty message lists. */
    public List<CepMessage> sanitizeMessages(List<CepMessage> raw, CepRequestContext cepContext, boolean isEn) {
        boolean allowImage = cepContext != null && cepContext.supports("IMAGE");
        boolean allowQuickReply = cepContext != null && cepContext.supports("QUICK_REPLY");
        boolean allowCardList = cepContext != null && cepContext.supports("CARD_LIST");

        List<CepMessage> sanitized = new ArrayList<>();
        List<String> omittedImageFallbacks = new ArrayList<>();
        if (raw != null) {
            for (CepMessage msg : raw) {
                if (msg == null) continue;
                switch (msg) {
                    case TextMessage tm -> {
                        String clean = cleanPlain(tm.text());
                        if (!clean.isBlank()) sanitized.add(new TextMessage(clean));
                    }
                    case ImageMessage im -> {
                        if (allowImage && ProductCepCatalogViewService.isValidRasterImageUrl(im.url())) {
                            String fallbackText = firstNonBlank(cleanPlain(im.fallbackText()),
                                    cleanPlain(im.caption()), bi(isEn, "Plan image", "Hình ảnh gói eSIM"));
                            String caption = cleanPlain(im.caption());
                            sanitized.add(new ImageMessage(im.url().strip(),
                                    caption.isBlank() ? null : truncate(caption, 120), truncate(fallbackText, 200)));
                        } else {
                            String fb = cleanPlain(im.fallbackText());
                            if (!fb.isBlank()) omittedImageFallbacks.add(fb);
                        }
                    }
                    case QuickReplyMessage qrm -> sanitized.add(sanitizeQuickReply(qrm, allowQuickReply, allowImage, isEn));
                    case CardListMessage clm -> sanitized.add(sanitizeCardList(clm, allowCardList, allowImage, isEn));
                }
            }
        }
        if (sanitized.isEmpty()) {
            String fallback = omittedImageFallbacks.isEmpty()
                    ? bi(isEn, "How can I help you with eSIM plans today?", "Mình có thể hỗ trợ gì cho bạn về eSIM hôm nay?")
                    : String.join("\n", omittedImageFallbacks);
            sanitized.add(new TextMessage(fallback));
        }
        return List.copyOf(sanitized);
    }

    CardListMessage buildPackageCardList(
            String introText, List<CepPackageSummary> packages, CepRequestContext cepContext, boolean isEn) {
        boolean allowImage = cepContext != null && cepContext.supports("IMAGE");
        List<CardItem> items = new ArrayList<>();
        int count = 0;
        for (CepPackageSummary pkg : packages) {
            if (count >= MAX_CARD_ITEMS) break;
            if (pkg == null || pkg.sku() == null || pkg.sku().isBlank()) continue;
            count++;
            String title = truncate(firstNonBlank(cleanPlain(pkg.name()), pkg.sku()), MAX_CARD_TITLE);
            String imageUrl = allowImage && ProductCepCatalogViewService.isValidRasterImageUrl(pkg.imageUrl())
                    ? pkg.imageUrl().strip() : null;
            items.add(new CardItem("card-" + count, title, buildCardSubtitle(pkg, isEn), imageUrl,
                    new CardAction("POSTBACK", "SELECT_ESIM_SKU:" + pkg.sku())));
        }
        return new CardListMessage(
                firstNonBlank(cleanPlain(introText), bi(isEn, "Available eSIM plans:", "Các gói eSIM phù hợp:")),
                bi(isEn, "View details", "Xem chi tiết"), items);
    }

    static String formatSellingPrice(CepPackageSummary pkg, boolean isEn) {
        if (pkg == null || pkg.sellingPrice() == null) return bi(isEn, "Price unconfirmed", "Chưa xác minh giá");
        String currency = (pkg.currencyCode() == null || pkg.currencyCode().isBlank()) ? "VND" : pkg.currencyCode().strip();
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.US);
        return new DecimalFormat("#,##0.####", symbols).format(pkg.sellingPrice().stripTrailingZeros()) + " " + currency;
    }

    static String truncate(String value, int maxLen) {
        if (value == null) return "";
        String cleaned = value.replaceAll("\\s+", " ").strip();
        if (cleaned.length() <= maxLen) return cleaned;
        return maxLen <= 1 ? cleaned.substring(0, maxLen) : cleaned.substring(0, maxLen - 1).stripTrailing() + "…";
    }

    static boolean isHumanHandoverRequest(String userText) {
        if (userText == null || userText.isBlank()) return false;
        String normalized = foldAccents(userText).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
        return HANDOVER_TEXT_PATTERN.matcher(normalized).find();
    }

    static Map<String, Object> buildSessionVariablesPatch(
            ProductConversationState state, String replyLanguage, String handoverReason, Map<String, Object> extra) {
        Map<String, Object> patch = new LinkedHashMap<>();
        if (replyLanguage != null && !replyLanguage.isBlank()) patch.put("reply_language", replyLanguage);
        if (state != null) {
            if (state.countries() != null && state.countries().size() == 1) {
                patch.put("selected_country", state.countries().iterator().next());
            }
            if (state.selectedSku() != null && !state.selectedSku().isBlank()) patch.put("selected_sku", state.selectedSku());
            if (state.displayedSkus() != null && !state.displayedSkus().isEmpty()) {
                patch.put("displayed_skus", List.copyOf(state.displayedSkus()));
            }
        }
        if (handoverReason != null && !handoverReason.isBlank()) patch.put("handover_reason", handoverReason);
        if (extra != null) extra.forEach((k, v) -> { if (k != null && !k.isBlank() && v != null) patch.put(k, v); });
        return Collections.unmodifiableMap(patch);
    }

    static boolean isEnglish(String replyLanguage) {
        return replyLanguage != null && replyLanguage.trim().toLowerCase(Locale.ROOT).startsWith("en");
    }

    static String cleanPlain(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String plain = PublicAnswerText.toPlainText(raw);
        return (plain == null || plain.isBlank() || COST_PRICE_LEAK.matcher(plain).find()) ? "" : plain.strip();
    }

    static String bi(boolean isEn, String en, String vi) { return isEn ? en : vi; }

    static String formatSkuSummary(CepPackageSummary pkg, boolean isEn) {
        return bi(isEn, "Plan: ", "Gói: ") + pkg.name() + "\nSKU: " + pkg.sku()
                + bi(isEn, "\nCoverage: ", "\nPhủ sóng: ") + formatCoverage(pkg, isEn)
                + bi(isEn, "\nData & validity: ", "\nDung lượng & thời hạn: ") + dataAndDays(pkg, isEn)
                + bi(isEn, "\nPrice: ", "\nGiá bán: ") + formatSellingPrice(pkg, isEn);
    }

    static String formatFullSpecs(CepPackageSummary pkg, boolean isEn) {
        StringBuilder sb = new StringBuilder(pkg.name()).append(" (SKU: ").append(pkg.sku()).append(")\n");
        sb.append(bi(isEn, "- Coverage: ", "- Phủ sóng: ")).append(formatCoverage(pkg, isEn)).append('\n');
        sb.append(bi(isEn, "- Data: ", "- Dung lượng: ")).append(formatData(pkg, isEn)).append('\n');
        sb.append(bi(isEn, "- Validity: ", "- Thời hạn: ")).append(pkg.durationDays() == null
                ? bi(isEn, "Unconfirmed", "Chưa xác minh") : pkg.durationDays() + bi(isEn, " days", " ngày")).append('\n');
        sb.append(bi(isEn, "- Selling price: ", "- Giá bán: ")).append(formatSellingPrice(pkg, isEn)).append('\n');
        if (pkg.speed() != null) sb.append(bi(isEn, "- Speed: ", "- Tốc độ: ")).append(pkg.speed()).append('\n');
        if (!pkg.operatorNames().isEmpty()) sb.append(bi(isEn, "- Operators: ", "- Nhà mạng: ")).append(String.join(", ", pkg.operatorNames())).append('\n');
        if (pkg.fupPolicy() != null) sb.append("- FUP: ").append(cleanPlain(pkg.fupPolicy())).append('\n');
        if (pkg.refundPolicySummary() != null) sb.append(bi(isEn, "- Refund: ", "- Hoàn tiền: ")).append(pkg.refundPolicySummary()).append('\n');
        if (pkg.unusedValidTimeDays() != null) {
            sb.append(bi(isEn, "- Activation window: ", "- Hạn kích hoạt chưa dùng: "))
                    .append(pkg.unusedValidTimeDays()).append(bi(isEn, " days\n", " ngày\n"));
        }
        String topUp = Boolean.TRUE.equals(pkg.topUpSupported()) ? bi(isEn, "Supported", "Có hỗ trợ")
                : (Boolean.FALSE.equals(pkg.topUpSupported()) ? bi(isEn, "Not supported", "Không hỗ trợ") : bi(isEn, "Unconfirmed", "Chưa xác nhận"));
        sb.append(bi(isEn, "- Top-up: ", "- Nạp thêm: ")).append(topUp);
        String desc = cleanPlain(isEn ? firstNonBlank(pkg.descriptionEn(), pkg.descriptionVi()) : firstNonBlank(pkg.descriptionVi(), pkg.descriptionEn()));
        if (!desc.isBlank()) sb.append('\n').append(bi(isEn, "- Notes: ", "- Ghi chú: ")).append(desc);
        return sb.toString();
    }

    static String formatOrder(PastEsimOrder o, boolean isEn) {
        StringBuilder sb = new StringBuilder(bi(isEn, "- Order ", "- Đơn ")).append(firstNonBlank(o.orderId(), "N/A"));
        if (o.productName() != null) sb.append(" | ").append(o.productName());
        if (o.serial() != null) sb.append(" | ICCID: ").append(o.serial());
        sb.append(" | ").append(mapOrderStatus(o.orderStatus(), isEn));
        String serialLabel = mapSerialStatus(o.serialStatus(), isEn);
        if (serialLabel != null) sb.append(" (eSIM: ").append(serialLabel).append(')');
        if (o.createdAt() != null) sb.append(" | ").append(o.createdAt());
        return sb.toString();
    }

    static String dataAndDays(CepPackageSummary pkg, boolean isEn) {
        return formatData(pkg, isEn) + " · " + (pkg.durationDays() == null ? bi(isEn, "? days", "? ngày")
                : pkg.durationDays() + bi(isEn, " days", " ngày"));
    }

    private static String formatCoverage(CepPackageSummary pkg, boolean isEn) {
        if (!pkg.countryCodes().isEmpty()) {
            return pkg.countryCodes().stream().limit(6)
                    .map(cc -> ProductLabels.country(cc, bi(isEn, "en", "vi"))).collect(Collectors.joining(", "));
        }
        return firstNonBlank(pkg.region(), bi(isEn, "Unconfirmed", "Chưa xác định"));
    }

    private static String formatData(CepPackageSummary pkg, boolean isEn) {
        String vol = pkg.volumeLabel() == null ? bi(isEn, "Unconfirmed", "Chưa xác minh") : pkg.volumeLabel();
        if (pkg.dataPeriod() == ProductFacts.DataAllowance.Period.DAILY) return vol + bi(isEn, "/day", "/ngày");
        if (pkg.dataPeriod() == ProductFacts.DataAllowance.Period.TOTAL) return vol + bi(isEn, " total", " tổng dung lượng");
        return vol;
    }

    private static String mapOrderStatus(Integer status, boolean isEn) {
        if (status == null) return bi(isEn, "Unknown status", "Chưa rõ trạng thái");
        return switch (status) {
            case 0 -> bi(isEn, "Pending", "Chờ xử lý");
            case 1 -> bi(isEn, "Processing", "Đang xử lý");
            case 2, 4 -> bi(isEn, "Completed", "Hoàn thành");
            case 3 -> bi(isEn, "Cancelled", "Đã hủy");
            case 5 -> bi(isEn, "Refunded", "Đã hoàn tiền");
            default -> bi(isEn, "Order status #", "Trạng thái đơn #") + status;
        };
    }

    private static String mapSerialStatus(Integer status, boolean isEn) {
        if (status == null) return null;
        return switch (status) {
            case 0 -> bi(isEn, "Not issued", "Chưa cấp phát");
            case 1 -> bi(isEn, "Issued (inactive)", "Đã cấp phát (chưa kích hoạt)");
            case 2 -> bi(isEn, "Active", "Đang hoạt động");
            case 3 -> bi(isEn, "Expired", "Đã hết hạn");
            case 4 -> bi(isEn, "Cancelled", "Đã hủy");
            default -> bi(isEn, "Status #", "Mã #") + status;
        };
    }

    private CepMessage sanitizeQuickReply(
            QuickReplyMessage qrm, boolean allowQuickReply, boolean allowImage, boolean isEn) {
        String prompt = firstNonBlank(cleanPlain(qrm.text()), bi(isEn, "Please choose:", "Bạn vui lòng chọn:"));
        List<QuickReplyButton> cleanButtons = new ArrayList<>();
        int idx = 0;
        for (QuickReplyButton btn : qrm.buttons()) {
            if (idx >= MAX_QUICK_REPLY_BUTTONS) break;
            if (btn == null || btn.title() == null || btn.title().isBlank() || btn.payload() == null || btn.payload().isBlank()) continue;
            idx++;
            String id = (btn.id() == null || btn.id().isBlank()) ? "qr-" + idx : btn.id().strip();
            cleanButtons.add(new QuickReplyButton(id, truncate(cleanPlain(btn.title()), MAX_QUICK_REPLY_TITLE), btn.payload().strip()));
        }
        if (cleanButtons.isEmpty()) return new TextMessage(prompt);
        if (!allowQuickReply) {
            StringBuilder sb = new StringBuilder(prompt);
            for (int i = 0; i < cleanButtons.size(); i++) sb.append('\n').append(i + 1).append(". ").append(cleanButtons.get(i).title());
            return new TextMessage(sb.toString());
        }
        String headerImg = allowImage && ProductCepCatalogViewService.isValidRasterImageUrl(qrm.headerImageUrl())
                ? qrm.headerImageUrl().strip() : null;
        return new QuickReplyMessage(prompt, headerImg, cleanButtons);
    }

    private CepMessage sanitizeCardList(
            CardListMessage clm, boolean allowCardList, boolean allowImage, boolean isEn) {
        String intro = firstNonBlank(cleanPlain(clm.text()), bi(isEn, "Available eSIM plans:", "Các gói eSIM phù hợp:"));
        List<CardItem> cleanItems = new ArrayList<>();
        int idx = 0;
        for (CardItem item : clm.items()) {
            if (idx >= MAX_CARD_ITEMS) break;
            if (item == null || item.title() == null || item.title().isBlank()
                    || item.action() == null || item.action().value() == null || item.action().value().isBlank()) continue;
            idx++;
            String id = (item.id() == null || item.id().isBlank()) ? "card-" + idx : item.id().strip();
            String rawSub = cleanPlain(item.subtitle());
            String img = allowImage && ProductCepCatalogViewService.isValidRasterImageUrl(item.imageUrl()) ? item.imageUrl().strip() : null;
            String actionType = (item.action().type() == null || item.action().type().isBlank()) ? "POSTBACK" : item.action().type().strip();
            cleanItems.add(new CardItem(id, truncate(cleanPlain(item.title()), MAX_CARD_TITLE),
                    rawSub.isBlank() ? null : truncate(rawSub, MAX_CARD_SUBTITLE), img, new CardAction(actionType, item.action().value().strip())));
        }
        if (cleanItems.isEmpty()) return new TextMessage(intro);
        if (!allowCardList) {
            StringBuilder sb = new StringBuilder(intro);
            for (int i = 0; i < cleanItems.size(); i++) {
                CardItem item = cleanItems.get(i);
                sb.append('\n').append(i + 1).append(". ").append(item.title());
                if (item.subtitle() != null) sb.append(" - ").append(item.subtitle());
                sb.append(" [").append(item.action().value()).append(']');
            }
            return new TextMessage(sb.toString());
        }
        String btnLabel = truncate(firstNonBlank(cleanPlain(clm.buttonLabel()), bi(isEn, "Select", "Chọn gói")), MAX_QUICK_REPLY_TITLE);
        return new CardListMessage(intro, btnLabel, cleanItems);
    }

    private Optional<String> resolveBannerForState(ProductConversationState state, List<CepPackageSummary> packages) {
        if (state.countries() != null && state.countries().size() == 1) {
            Optional<String> configured = cepProperties.resolveBannerUrl(state.countries().iterator().next());
            if (configured.isPresent()) return configured;
        }
        return packages.stream().map(CepPackageSummary::imageUrl).filter(ProductCepCatalogViewService::isValidRasterImageUrl).findFirst();
    }

    private QuickReplyMessage buildSelectedSkuQuickReply(String sku, boolean isEn) {
        return new QuickReplyMessage(bi(isEn, "Would you like to proceed with this plan?", "Bạn muốn tiếp tục với gói này không?"), null, List.of(
                new QuickReplyButton("buy", bi(isEn, "Buy this plan", "Mua gói này"), "BUY_ESIM_SKU:" + sku),
                new QuickReplyButton("detail", bi(isEn, "View details", "Xem chi tiết"), "VIEW_ESIM_DETAIL:" + sku),
                new QuickReplyButton("agent", bi(isEn, "Talk to agent", "Gặp tư vấn viên"), "REQUEST_HUMAN_AGENT")));
    }

    private QuickReplyMessage buildFallbackQuickReply(boolean isEn) {
        return new QuickReplyMessage(bi(isEn, "You can pick a quick option below:", "Bạn có thể chọn nhanh bên dưới:"), null, List.of(
                new QuickReplyButton("guide", bi(isEn, "Install guide", "Hướng dẫn cài đặt"), "GUIDE_ESIM_INSTALL"),
                new QuickReplyButton("agent", bi(isEn, "Talk to agent", "Gặp tư vấn viên"), "REQUEST_HUMAN_AGENT"),
                new QuickReplyButton("menu", bi(isEn, "Main menu", "Menu chính"), "BACK_TO_MAIN_MENU")));
    }

    private String buildCardSubtitle(CepPackageSummary pkg, boolean isEn) {
        List<String> parts = new ArrayList<>();
        if (pkg.volumeLabel() != null && !pkg.volumeLabel().isBlank()) parts.add(pkg.volumeLabel());
        if (pkg.durationDays() != null) parts.add(pkg.durationDays() + bi(isEn, "d", " ngày"));
        parts.add(formatSellingPrice(pkg, isEn));
        return truncate(String.join(" · ", parts), MAX_CARD_SUBTITLE);
    }

    private String sanitizeReplyText(String rawMessage, boolean isEn) {
        String clean = cleanPlain(rawMessage);
        return clean.isBlank() ? bi(isEn, "Sorry, I do not have enough verified information yet.",
                "Xin lỗi, mình chưa có đủ thông tin đã xác minh để trả lời.") : clean;
    }

    private double computeConfidence(boolean fallback, ProductConversationState productState) {
        if (fallback) return 0.35;
        if (productState != null && ((productState.selectedSku() != null && !productState.selectedSku().isBlank())
                || (productState.displayedSkus() != null && !productState.displayedSkus().isEmpty()))) return 0.92;
        return 0.88;
    }

    private static String foldAccents(String input) {
        return COMBINING_MARKS.matcher(Normalizer.normalize(input, Normalizer.Form.NFD)).replaceAll("")
                .replace('đ', 'd').replace('Đ', 'D');
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) if (v != null && !v.isBlank()) return v.strip();
        return "";
    }
}
