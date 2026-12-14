package com.blueai.studio.service;

import com.blueai.auth.exception.ApiException;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.rag.chat.locale.ReplyLanguages;
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.service.BotRuntimeService.WidgetState;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pure utility helpers for public widget session initialization, follow-up detection,
 * persisted state deserialization, and token hashing used by {@link BotRuntimeService}.
 */
final class WidgetRuntimeSupport {

    static final int MAX_PERSISTED_STATE_ENTRIES = 30;

    private static final Pattern POLICY_FOLLOWUP_CUE = Pattern.compile(
            "(?:hotspot|fup|throttl|tether|chia se|phat wifi|giam toc|gioi han|chinh sach|policy|speed|toc do|"
                    + "locked|khoa mang|compatible|tuong thich|hoan tien|refund|cai dat|install|kich hoat|activate|"
                    + "apn|sms|nghe goi|voice|call|phone number|sim lock|sim-lock)"
    );

    private WidgetRuntimeSupport() {
    }

    static boolean isCapabilitiesPolicyKbFollowup(
            ProductAdvisor.Grounding product,
            String message,
            ProductConversationState originalProductState
    ) {
        if (product == null
                || originalProductState == null
                || product.isOrderSelection()
                || !product.details().contains(ProductAdvisor.Detail.CAPABILITIES)
                || product.details().contains(ProductAdvisor.Detail.DESTINATION_CHANGE)) {
            return false;
        }
        Set<String> origCountries = originalProductState.countries() == null ? Set.of() : originalProductState.countries();
        Set<String> reqCountries = product.request() == null || product.request().countries() == null
                ? Set.of()
                : product.request().countries();
        if (!reqCountries.isEmpty() && !reqCountries.equals(origCountries)) {
            return false;
        }
        Integer origDays = originalProductState.durations() != null && originalProductState.durations().size() == 1
                ? originalProductState.durations().getFirst()
                : null;
        if (product.request() != null) {
            if (product.request().dates() != null) {
                return false;
            }
            Integer reqDays = product.request().days();
            if (reqDays != null) {
                boolean hasDisplayedSkus = originalProductState.displayedSkus() != null
                        && !originalProductState.displayedSkus().isEmpty();
                boolean allowedDisplayedPlanDays = hasDisplayedSkus
                        && (origDays == null || reqDays >= origDays);
                if (!allowedDisplayedPlanDays && !Objects.equals(reqDays, origDays)) {
                    return false;
                }
            }
        }
        String safe = message == null ? "" : message;
        if (safe.contains("?") || safe.contains("？") || safe.contains("؟")) {
            return true;
        }
        return POLICY_FOLLOWUP_CUE.matcher(DialogRuntimeService.normalize(safe)).find();
    }

    static boolean isCannedNonAnswer(String message) {
        String normalized = DialogRuntimeService.normalize(message);
        return normalized.contains("chua co thong tin")
                || normalized.contains("khong co thong tin")
                || normalized.contains("chua hieu yeu cau")
                || normalized.contains("could not understand your request")
                || normalized.contains("do not have enough verified information");
    }

    static ReplyLanguagePolicy.State resolveInitialLanguage(String requestedLang) {
        if (requestedLang == null || requestedLang.isBlank()) {
            return new ReplyLanguagePolicy.State("vi", false);
        }
        for (String part : requestedLang.split(",")) {
            String rawTag = part.split(";")[0].trim();
            if (rawTag.isEmpty() || "*".equals(rawTag) || "auto".equalsIgnoreCase(rawTag)) {
                continue;
            }
            String mapped = normalizeLanguageTag(rawTag);
            if (mapped == null) {
                continue;
            }
            String canonical = ReplyLanguages.canonical(mapped);
            if ("vi".equals(canonical) && !"vi".equals(mapped)) {
                continue;
            }
            return new ReplyLanguagePolicy.State(canonical, false);
        }
        return new ReplyLanguagePolicy.State("vi", false);
    }

    private static String normalizeLanguageTag(String rawTag) {
        String clean = rawTag.replace('_', '-').trim().toLowerCase(Locale.ROOT);
        if (clean.isEmpty()) return null;
        if (clean.equals("vi") || clean.startsWith("vi-")) return "vi";
        if (clean.equals("en") || clean.startsWith("en-")) return "en";
        if (clean.equals("zh-tw") || clean.equals("zh-hk") || clean.equals("zh-mo") || clean.startsWith("zh-hant")) {
            return "zh-TW";
        }
        if (clean.equals("zh") || clean.equals("zh-cn") || clean.equals("zh-sg") || clean.startsWith("zh-hans")) {
            return "zh-CN";
        }
        if (clean.equals("ko") || clean.startsWith("ko-")) return "ko-KR";
        if (clean.equals("ja") || clean.startsWith("ja-")) return "ja-JP";
        if (clean.equals("fr") || clean.startsWith("fr-")) return "fr-FR";
        if (clean.equals("es") || clean.startsWith("es-")) return "es-ES";
        if (clean.equals("pt") || clean.startsWith("pt-")) return "pt-PT";
        if (clean.equals("de") || clean.startsWith("de-")) return "de-DE";
        if (clean.equals("it") || clean.startsWith("it-")) return "it-IT";
        if (clean.equals("ru") || clean.startsWith("ru-")) return "ru-RU";
        if (clean.equals("th") || clean.startsWith("th-")) return "th-TH";
        if (clean.equals("hi") || clean.startsWith("hi-")) return "hi-IN";
        if (clean.equals("lo") || clean.startsWith("lo-")) return "lo-LA";
        if (clean.equals("km") || clean.startsWith("km-")) return "km-KH";
        if (clean.equals("ar") || clean.startsWith("ar-")) return "ar-SA";
        return null;
    }

    static WidgetState readWidgetState(ObjectMapper mapper, String json) {
        if (json == null || json.isBlank()) {
            return new WidgetState(null, List.of(), Map.of(), Map.of());
        }
        try {
            if (mapper.readTree(json).has("dialogContext")) {
                return mapper.readValue(json, WidgetState.class);
            }
            // Sessions created by the earlier Dialog-only runtime remain readable.
            return new WidgetState(mapper.readValue(json, PreviewContext.class), List.of(), Map.of(), Map.of());
        } catch (JsonProcessingException exception) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "WIDGET_STATE_INVALID", "Không thể đọc trạng thái widget.");
        }
    }

    static Map<String, String> putBoundedRecent(Map<String, String> current, String key, String value, int maxEntries) {
        LinkedHashMap<String, String> updated = current == null ? new LinkedHashMap<>() : new LinkedHashMap<>(current);
        if (value == null) {
            updated.remove(key);
        } else {
            updated.remove(key);
            updated.put(key, value);
        }
        return capRecentEntries(updated, maxEntries);
    }

    static Map<String, String> capRecentEntries(Map<String, String> source, int maxEntries) {
        if (source == null || source.isEmpty() || maxEntries <= 0) {
            return Map.of();
        }
        LinkedHashMap<String, String> bounded = source instanceof LinkedHashMap<String, String> linked
                ? linked
                : new LinkedHashMap<>(source);
        Iterator<String> iterator = bounded.keySet().iterator();
        while (bounded.size() > maxEntries && iterator.hasNext()) {
            iterator.next();
            iterator.remove();
        }
        return bounded;
    }

    static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }
}
