package com.blueai.rag.chat.service;

import com.blueai.product.ProductAdvisor;
import com.blueai.product.ProductCatalogToolAgent;
import com.blueai.product.ProductFacts;
import com.blueai.rag.conversation.model.AnswerStatus;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Post-LLM reply verifier for catalog consultation turns.
 * Ensures every mentioned SKU and currency-bearing price matches verified {@link ProductFacts},
 * rejects leaked citation markers, and enforces the localized SANDBOX notice when applicable.
 */
public final class ProductCatalogReplyGuard {

    private static final Pattern CITATION_MARKER = Pattern.compile("\\[S\\d+]");
    private static final Pattern BLU_ESIM_SKU = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_])BLU-ESIM-(?:[A-Za-z0-9_-]|\\.(?=[A-Za-z0-9_-]))+(?![A-Za-z0-9_])");
    private static final Pattern EXPLICIT_SKU_PREFIX = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_])SKU\\s*(?:[:=]\\s*([A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)*)"
                    + "|(?=[A-Za-z0-9_-]*(?:\\d|-|_))([A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)*)"
                    + "|((?-i:[A-Z0-9]{2,})))(?![A-Za-z0-9_])");
    private static final Pattern HYPHENATED_PRODUCT_CODE = Pattern.compile(
            "(?<![A-Za-z0-9_-])(?=[A-Z0-9-]*[A-Z])(?=[A-Z0-9-]*\\d)[A-Z0-9]+(?:-[A-Z0-9]+)+(?![A-Za-z0-9_-])");
    private static final Pattern DATA_OR_NETWORK_RANGE = Pattern.compile(
            "^\\d+(?:KB|MB|GB|TB|G)-\\d+(?:KB|MB|GB|TB|G)?$");

    private ProductCatalogReplyGuard() { }

    public static GroundedReplyComposer.Reply verifyOrFallback(
            GroundedReplyComposer.Reply llmReply,
            ProductAdvisor.Grounding grounding,
            ReplyLanguagePolicy.State language) {
        if (llmReply == null || llmReply.fallback() || llmReply.text() == null || llmReply.text().isBlank()) {
            return deterministicFallback(grounding, language);
        }
        String text = llmReply.text();
        if (CITATION_MARKER.matcher(text).find()) {
            return deterministicFallback(grounding, language);
        }
        if (grounding == null || grounding.facts().isEmpty()) {
            if (containsAnySkuToken(text) || containsAnyCurrencyPrice(text)) {
                return deterministicFallback(grounding, language);
            }
            return llmReply;
        }

        Set<String> allowedSkus = new LinkedHashSet<>();
        for (ProductFacts fact : grounding.facts()) {
            if (fact.sku() != null && !fact.sku().isBlank()) {
                allowedSkus.add(fact.sku().toUpperCase(Locale.ROOT));
            }
        }
        if (hasUnauthorizedSku(text, allowedSkus)) {
            return deterministicFallback(grounding, language);
        }
        if (hasUnauthorizedPrice(text, grounding)) {
            return deterministicFallback(grounding, language);
        }

        boolean hasSandbox = grounding.facts().stream()
                .anyMatch(fact -> fact.provenance() != null
                        && "SANDBOX".equalsIgnoreCase(fact.provenance().environment()));
        if (hasSandbox && !text.toLowerCase(Locale.ROOT).contains("sandbox")) {
            String notice = ProductCatalogToolAgent.sandboxNotice(language);
            return new GroundedReplyComposer.Reply(
                    text.stripTrailing() + "\n" + notice,
                    llmReply.status(),
                    llmReply.repaired());
        }
        return llmReply;
    }

    /**
     * Checks whether free-form conversational text leaks an explicit SKU or {@code BLU-ESIM-*}
     * token without flagging ordinary hyphenated terms, device codes, or travel prose.
     */
    public static boolean containsUnauthorizedSkuToken(String text) {
        return containsUnauthorizedSkuToken(text, Set.of());
    }

    /**
     * Variant allowing previously verified SKUs from active conversation state (e.g., answering
     * support/lock questions about an already-displayed or selected SKU on {@code PASS_TO_KB}).
     */
    public static boolean containsUnauthorizedSkuToken(String text, Set<String> allowedSkus) {
        if (text == null) {
            return false;
        }
        if (allowedSkus == null || allowedSkus.isEmpty()) {
            return BLU_ESIM_SKU.matcher(text).find() || EXPLICIT_SKU_PREFIX.matcher(text).find();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String sku : allowedSkus) {
            if (sku != null && !sku.isBlank()) {
                normalized.add(sku.trim().toUpperCase(Locale.ROOT));
            }
        }
        Matcher bluMatcher = BLU_ESIM_SKU.matcher(text);
        while (bluMatcher.find()) {
            if (!normalized.contains(bluMatcher.group().toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        Matcher prefixMatcher = EXPLICIT_SKU_PREFIX.matcher(text);
        while (prefixMatcher.find()) {
            String token = prefixMatcher.group(1) != null ? prefixMatcher.group(1)
                    : (prefixMatcher.group(2) != null ? prefixMatcher.group(2) : prefixMatcher.group(3));
            if (token != null && !normalized.contains(token.toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsAnySkuToken(String text) {
        return text != null
                && (containsUnauthorizedSkuToken(text) || hasUnauthorizedHyphenatedCode(text, Set.of()));
    }

    private static boolean containsAnyCurrencyPrice(String text) {
        Matcher quotes = CheckoutQuoteText.PRICE.matcher(text);
        while (quotes.find()) {
            if (quotes.group("prefix") != null || quotes.group("suffix") != null) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasUnauthorizedSku(String text, Set<String> allowedSkus) {
        Matcher bluMatcher = BLU_ESIM_SKU.matcher(text);
        while (bluMatcher.find()) {
            if (!allowedSkus.contains(bluMatcher.group().toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        Matcher prefixMatcher = EXPLICIT_SKU_PREFIX.matcher(text);
        while (prefixMatcher.find()) {
            String token = prefixMatcher.group(1) != null ? prefixMatcher.group(1)
                    : (prefixMatcher.group(2) != null ? prefixMatcher.group(2) : prefixMatcher.group(3));
            if (token != null && !allowedSkus.contains(token.toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        return hasUnauthorizedHyphenatedCode(text, allowedSkus);
    }

    private static boolean hasUnauthorizedHyphenatedCode(String text, Set<String> allowedSkus) {
        Matcher codeMatcher = HYPHENATED_PRODUCT_CODE.matcher(text);
        while (codeMatcher.find()) {
            String token = codeMatcher.group().toUpperCase(Locale.ROOT);
            if (DATA_OR_NETWORK_RANGE.matcher(token).matches()) {
                continue;
            }
            if (!allowedSkus.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasUnauthorizedPrice(String text, ProductAdvisor.Grounding grounding) {
        Matcher quotes = CheckoutQuoteText.PRICE.matcher(text);
        while (quotes.find()) {
            String prefix = quotes.group("prefix");
            String suffix = quotes.group("suffix");
            if (prefix == null && suffix == null) {
                continue;
            }
            BigDecimal amount = CheckoutQuoteText.parseAmount(quotes.group("amount"));
            if (amount == null) {
                return true;
            }
            boolean matchedFact = grounding.facts().stream().anyMatch(fact ->
                    fact.sellingPrice() != null
                            && fact.currencyCode() != null
                            && amount.compareTo(fact.sellingPrice()) == 0
                            && CheckoutQuoteText.currencyMatches(prefix, fact.currencyCode())
                            && CheckoutQuoteText.currencyMatches(suffix, fact.currencyCode()));
            if (!matchedFact) {
                return true;
            }
        }
        return false;
    }

    private static GroundedReplyComposer.Reply deterministicFallback(
            ProductAdvisor.Grounding grounding,
            ReplyLanguagePolicy.State language) {
        ReplyLanguagePolicy.State safeLang = language == null ? new ReplyLanguagePolicy.State("vi", false) : language;
        if (grounding == null) {
            return GroundedReplyComposer.safeFallback(safeLang);
        }
        return grounding.deterministicReply(safeLang)
                .filter(text -> !text.isBlank())
                .map(text -> new GroundedReplyComposer.Reply(
                        text,
                        grounding.status() == ProductAdvisor.Status.MATCHES
                                ? AnswerStatus.ANSWERED
                                : AnswerStatus.SAFE_FALLBACK,
                        false))
                .orElseGet(() -> GroundedReplyComposer.safeFallback(safeLang));
    }
}
