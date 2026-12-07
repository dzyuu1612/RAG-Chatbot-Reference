package com.blueai.rag.chat.guard;

import com.blueai.rag.chat.service.GroundedReplyComposer;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.pipeline.tier3.ProductCatalogToolAgent;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductFacts;
import com.blueai.rag.conversation.model.AnswerStatus;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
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
    private static final Pattern BLU_ESIM_SPACED_SKU = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_])BLU-ESIM-(?:[A-Za-z0-9_.-]|\\h+-(?=[A-Za-z0-9_]))+(?![A-Za-z0-9_])");
    private static final Pattern EXPLICIT_SKU_PREFIX = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_])SKU\\s*(?:[:=]\\s*([A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)*)"
                    + "|(?=[A-Za-z0-9_-]*(?:\\d|-|_))([A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)*)"
                    + "|((?-i:[A-Z0-9]{2,})))(?![A-Za-z0-9_])");
    private static final Pattern HYPHENATED_PRODUCT_CODE = Pattern.compile(
            "(?<![A-Za-z0-9_-])(?=[A-Z0-9-]*[A-Z])(?=[A-Z0-9-]*\\d)[A-Z0-9]+(?:-[A-Z0-9]+)+(?![A-Za-z0-9_-])");
    private static final Pattern DATA_OR_NETWORK_RANGE = Pattern.compile(
            "^\\d+(?:KB|MB|GB|TB|KO|MO|GO|TO|G)-\\d+(?:KB|MB|GB|TB|KO|MO|GO|TO|G)?$");
    private static final Pattern NON_SKU_HYPHENATED_TOKEN = Pattern.compile(
            "^(?:COVID-19|UTF-8|ISO-\\d+|EU-\\d+|E?SIM-[12]|TYPE-[A-Z0-9])$");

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
        String canonicalText = canonicalizeBluEsimSkus(text);
        if (allowedSkus == null || allowedSkus.isEmpty()) {
            return BLU_ESIM_SKU.matcher(canonicalText).find() || EXPLICIT_SKU_PREFIX.matcher(canonicalText).find();
        }
        String masked = maskAllowedSkus(canonicalText, allowedSkus);
        return BLU_ESIM_SKU.matcher(masked).find() || EXPLICIT_SKU_PREFIX.matcher(masked).find();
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
        String masked = maskAllowedSkus(canonicalizeBluEsimSkus(text), allowedSkus);
        return BLU_ESIM_SKU.matcher(masked).find()
                || EXPLICIT_SKU_PREFIX.matcher(masked).find()
                || hasUnauthorizedHyphenatedCode(masked, Set.of());
    }

    private static String canonicalizeBluEsimSkus(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        Matcher matcher = BLU_ESIM_SPACED_SKU.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String normalized = matcher.group().replaceAll("\\h+-", "-");
            matcher.appendReplacement(out, Matcher.quoteReplacement(normalized));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String maskAllowedSkus(String text, Set<String> allowedSkus) {
        if (text == null || text.isEmpty() || allowedSkus == null || allowedSkus.isEmpty()) {
            return text;
        }
        Set<String> expanded = new LinkedHashSet<>();
        for (String sku : allowedSkus) {
            if (sku == null || sku.isBlank()) {
                continue;
            }
            String upper = sku.trim().toUpperCase(Locale.ROOT);
            expanded.add(upper);
            if (upper.startsWith("BLU-ESIM-")) {
                expanded.add(upper.replaceAll("\\s+-", "-"));
            }
        }
        List<String> sortedSkus = expanded.stream()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList();
        String masked = text;
        for (String sku : sortedSkus) {
            Pattern exactSku = Pattern.compile(
                    "(?i)(?<![A-Za-z0-9_-])" + Pattern.quote(sku) + "(?![A-Za-z0-9_-])");
            masked = exactSku.matcher(masked).replaceAll(";");
        }
        return masked;
    }

    private static boolean hasUnauthorizedHyphenatedCode(String text, Set<String> allowedSkus) {
        Matcher codeMatcher = HYPHENATED_PRODUCT_CODE.matcher(text);
        while (codeMatcher.find()) {
            String token = codeMatcher.group().toUpperCase(Locale.ROOT);
            if (DATA_OR_NETWORK_RANGE.matcher(token).matches()
                    || NON_SKU_HYPHENATED_TOKEN.matcher(token).matches()) {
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
                            && isAllowedPriceAmount(amount, fact.sellingPrice())
                            && CheckoutQuoteText.currencyMatches(prefix, fact.currencyCode())
                            && CheckoutQuoteText.currencyMatches(suffix, fact.currencyCode()));
            if (!matchedFact && !isAllowedStatedBudget(amount, prefix, suffix, grounding)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAllowedStatedBudget(
            BigDecimal amount,
            String prefix,
            String suffix,
            ProductAdvisor.Grounding grounding) {
        if (grounding == null || grounding.continuation() == null) {
            return false;
        }
        ProductConversationState continuation = grounding.continuation();
        if (continuation.budgetPending()
                || continuation.budgetAmount() == null
                || continuation.budgetCurrency() == null) {
            return false;
        }
        BigDecimal budget;
        try {
            budget = new BigDecimal(continuation.budgetAmount().trim());
        } catch (NumberFormatException exception) {
            return false;
        }
        if (budget.signum() <= 0) {
            return false;
        }
        String budgetCurrency = continuation.budgetCurrency().trim().toUpperCase(Locale.ROOT);
        if (!CheckoutQuoteText.currencyMatches(prefix, budgetCurrency)
                || !CheckoutQuoteText.currencyMatches(suffix, budgetCurrency)) {
            return false;
        }
        if (amount.compareTo(budget) == 0) {
            return true;
        }
        Integer quantity = continuation.requirements() == null
                ? null
                : continuation.requirements().quantity();
        if (quantity != null && quantity >= 2) {
            BigDecimal qty = BigDecimal.valueOf(quantity);
            if (amount.compareTo(budget.multiply(qty)) == 0) {
                return true;
            }
            if (budget.remainder(qty).compareTo(BigDecimal.ZERO) == 0) {
                BigDecimal perPerson = budget.divideToIntegralValue(qty);
                if (amount.compareTo(perPerson) == 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isAllowedPriceAmount(BigDecimal amount, BigDecimal unitPrice) {
        if (amount.compareTo(unitPrice) == 0) {
            return true;
        }
        if (unitPrice.signum() <= 0) {
            return false;
        }
        for (int k = 2; k <= 20; k++) {
            if (amount.compareTo(unitPrice.multiply(BigDecimal.valueOf(k))) == 0) {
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
