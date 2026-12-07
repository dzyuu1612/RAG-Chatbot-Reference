package com.blueai.rag.chat.guard;

import com.blueai.rag.chat.service.GroundedReplyComposer;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.pipeline.tier3.ProductCatalogToolAgent;
import com.blueai.product.model.ProductFacts;
import com.blueai.rag.conversation.model.AnswerStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ProductCatalogReplyGuardTest {

    private static final ReplyLanguagePolicy.State EN = new ReplyLanguagePolicy.State("en", true);
    private static final ReplyLanguagePolicy.State VI = new ReplyLanguagePolicy.State("vi", true);

    private static ProductFacts fact(String sku, String price, String currency, String env) {
        return new ProductFacts(
                sku,
                "Travel eSIM " + sku,
                Set.of("JP"),
                7,
                new ProductFacts.DataAllowance(BigDecimal.valueOf(10240), "MB", ProductFacts.DataAllowance.Period.TOTAL),
                new BigDecimal(price),
                currency,
                new ProductFacts.Provenance("https://catalog.test", env, "snap-1", Instant.now())
        );
    }

    private static ProductAdvisor.Grounding grounding(ProductAdvisor.Status status, ProductFacts... facts) {
        return new ProductAdvisor.Grounding("PRODUCT CATALOGUE", List.of(), status, List.of(facts), Set.of());
    }

    @Test
    void rejectsNullBlankAndFallbackLlmRepliesUsingDeterministicFallback() {
        var f1 = fact("BLU-ESIM-JP-7D", "150000", "VND", "PRODUCTION");
        var g = grounding(ProductAdvisor.Status.MATCHES, f1);

        var nullReply = ProductCatalogReplyGuard.verifyOrFallback(null, g, EN);
        assertThat(nullReply.status()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(nullReply.text()).contains("BLU-ESIM-JP-7D");

        var blankReply = ProductCatalogReplyGuard.verifyOrFallback(GroundedReplyComposer.Reply.answered("   "), g, EN);
        assertThat(blankReply.status()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(blankReply.text()).contains("BLU-ESIM-JP-7D");

        var llmFallback = ProductCatalogReplyGuard.verifyOrFallback(GroundedReplyComposer.safeFallback(EN), g, EN);
        assertThat(llmFallback.status()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(llmFallback.text()).contains("BLU-ESIM-JP-7D");

        var staleGrounding = grounding(ProductAdvisor.Status.STALE);
        var staleFallback = ProductCatalogReplyGuard.verifyOrFallback(null, staleGrounding, EN);
        assertThat(staleFallback.fallback()).isTrue();
        assertThat(staleFallback.status()).isEqualTo(AnswerStatus.SAFE_FALLBACK);
    }

    @Test
    void rejectsHallucinatedSkusInAllSupportedTokenShapes() {
        var f1 = fact("BLU-ESIM-JP-7D", "150000", "VND", "PRODUCTION");
        var g = grounding(ProductAdvisor.Status.MATCHES, f1);

        var badBlu = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("Try BLU-ESIM-JP-30D for 150,000 VND."), g, EN);
        assertThat(badBlu.text()).contains("BLU-ESIM-JP-7D").doesNotContain("BLU-ESIM-JP-30D");

        var badSkuPrefix = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("You can choose SKU: FAKE99 for 150,000 VND."), g, EN);
        assertThat(badSkuPrefix.text()).contains("BLU-ESIM-JP-7D").doesNotContain("FAKE99");

        var badBareUppercaseSku = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("Try SKU AB for 150,000 VND."), g, EN);
        assertThat(badBareUppercaseSku.text()).contains("BLU-ESIM-JP-7D").doesNotContain("SKU AB");

        var badBareAlnumSku = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("Try SKU FAKE99 for 150,000 VND."), g, EN);
        assertThat(badBareAlnumSku.text()).contains("BLU-ESIM-JP-7D").doesNotContain("FAKE99");

        var validProseAroundSku = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered(
                        "This SKU is BLU-ESIM-JP-7D and the SKU for Japan costs 150,000 VND."),
                g, EN);
        assertThat(validProseAroundSku.text())
                .isEqualTo("This SKU is BLU-ESIM-JP-7D and the SKU for Japan costs 150,000 VND.");

        var badCode = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("Recommended plan is DASH-KR-1GB-7D at 150,000 VND."), g, EN);
        assertThat(badCode.text()).contains("BLU-ESIM-JP-7D").doesNotContain("DASH-KR-1GB-7D");
    }

    @Test
    void rejectsFabricatedOrCurrencyMismatchedPricesAndAllowsNonCurrencyNumbers() {
        var f1 = fact("BLU-ESIM-JP-7D", "150000", "VND", "PRODUCTION");
        var f2 = fact("DASH-JP-10GB-7D", "12.50", "EUR", "PRODUCTION");
        var g = grounding(ProductAdvisor.Status.MATCHES, f1, f2);

        var wrongPrice = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("BLU-ESIM-JP-7D is 99,000 VND."), g, EN);
        assertThat(wrongPrice.text()).contains("150,000 VND").doesNotContain("99,000");

        var wrongCurrency = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("BLU-ESIM-JP-7D is $150000."), g, EN);
        assertThat(wrongCurrency.text()).doesNotContain("$150000");

        var validMultiFact = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered(
                        "Option 1: BLU-ESIM-JP-7D. (7 days, 10 GB) costs 150,000 VND; Option 2: DASH-JP-10GB-7D costs 12,50 €."),
                g, EN);
        assertThat(validMultiFact.text())
                .contains("BLU-ESIM-JP-7D", "150,000 VND", "DASH-JP-10GB-7D", "12,50 €");
    }

    @Test
    void rejectsLeakedCitationMarkers() {
        var f1 = fact("BLU-ESIM-JP-7D", "150000", "VND", "PRODUCTION");
        var g = grounding(ProductAdvisor.Status.MATCHES, f1);

        var leaked = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("BLU-ESIM-JP-7D costs 150,000 VND [S1]."), g, EN);
        assertThat(leaked.text()).doesNotContain("[S1]");
        assertThat(leaked.text()).contains("BLU-ESIM-JP-7D");
    }

    @Test
    void appendsSandboxNoticeOnlyWhenSandboxPresentAndMissingFromReply() {
        var sandboxFact = fact("BLU-ESIM-JP-7D", "150000", "VND", "SANDBOX");
        var sandboxGrounding = grounding(ProductAdvisor.Status.MATCHES, sandboxFact);

        var missingNotice = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("Gói BLU-ESIM-JP-7D có giá 150,000 VND."),
                sandboxGrounding, VI);
        assertThat(missingNotice.status()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(missingNotice.text()).contains(ProductCatalogToolAgent.sandboxNotice(VI));

        var alreadyHasSandbox = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("BLU-ESIM-JP-7D is 150,000 VND (sandbox test data)."),
                sandboxGrounding, EN);
        assertThat(alreadyHasSandbox.text())
                .isEqualTo("BLU-ESIM-JP-7D is 150,000 VND (sandbox test data).");

        var prodFact = fact("BLU-ESIM-JP-7D", "150000", "VND", "PRODUCTION");
        var prodGrounding = grounding(ProductAdvisor.Status.MATCHES, prodFact);
        var prodReply = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("BLU-ESIM-JP-7D is 150,000 VND."),
                prodGrounding, EN);
        assertThat(prodReply.text()).isEqualTo("BLU-ESIM-JP-7D is 150,000 VND.");
    }

    @Test
    void containsUnauthorizedSkuTokenDetectsSkuTokensWithoutFalsePositivesOnTravelProse() {
        assertThat(ProductCatalogReplyGuard.containsUnauthorizedSkuToken("Gợi ý gói BLU-ESIM-FAKE-99D cho chuyến đi")).isTrue();
        assertThat(ProductCatalogReplyGuard.containsUnauthorizedSkuToken("Bạn có thể chọn SKU: ABC-123")).isTrue();
        assertThat(ProductCatalogReplyGuard.containsUnauthorizedSkuToken("Tham khảo SKU ABC-123 nhé")).isTrue();

        assertThat(ProductCatalogReplyGuard.containsUnauthorizedSkuToken(
                "Đi Thái Lan tháng 12 thời tiết mát mẻ, taxi sân bay khoảng 400 THB, bấm *#06# kiểm tra EID và eSIM 4G/5G"))
                .isFalse();
        assertThat(ProductCatalogReplyGuard.containsUnauthorizedSkuToken("Đón xe tại suvarnabhumi-airport")).isFalse();
        assertThat(ProductCatalogReplyGuard.containsUnauthorizedSkuToken(null)).isFalse();
        assertThat(ProductCatalogReplyGuard.containsUnauthorizedSkuToken("   ")).isFalse();

        Set<String> allowed = Set.of("BLU-ESIM-JP-7D", "DASH-JP-10GB-7D");
        assertThat(ProductCatalogReplyGuard.containsUnauthorizedSkuToken(
                "Gói BLU-ESIM-JP-7D (SKU DASH-JP-10GB-7D) dùng cho máy quốc tế không khóa mạng.", allowed)).isFalse();
        assertThat(ProductCatalogReplyGuard.containsUnauthorizedSkuToken(
                "Bạn thử gói BLU-ESIM-FAKE-99D này nhé.", allowed)).isTrue();
        assertThat(ProductCatalogReplyGuard.containsUnauthorizedSkuToken(
                "Mã thay thế SKU FAKE-999", allowed)).isTrue();
    }

    @Test
    void allowsDataAndNetworkRangesWhileStillRejectingHallucinatedHyphenatedSkus() {
        var f1 = fact("BLU-ESIM-JP-7D", "150000", "VND", "PRODUCTION");
        var g = grounding(ProductAdvisor.Status.MATCHES, f1);

        String naturalWithRanges = "Gói BLU-ESIM-JP-7D giá 150,000 VND hỗ trợ mạng 4G-5G; "
                + "Google Maps tốn 3MB-5MB/giờ, TikTok khoảng 500MB-1.5GB/giờ (500MB-1GB hoặc 1GB-2GB, 30GB-50GB).";
        var allowed = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered(naturalWithRanges), g, VI);
        assertThat(allowed.text()).isEqualTo(naturalWithRanges);

        var badCode = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("Thử gói DASH-KR-1GB-7D giá 150,000 VND nhé."), g, VI);
        assertThat(badCode.text()).contains("BLU-ESIM-JP-7D").doesNotContain("DASH-KR-1GB-7D");

        var fakeDash = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("Thử gói FAKE-999 giá 150,000 VND nhé."), g, VI);
        assertThat(fakeDash.text()).contains("BLU-ESIM-JP-7D").doesNotContain("FAKE-999");
    }

    @Test
    void allowsVerifiedSkusContainingInternalSpacesWhileRejectingMutatedVariants() {
        String southKoreaSku = "BLU-ESIM-04-SOUTH -7D-3072-5A665956";
        var f1 = fact(southKoreaSku, "69000", "VND", "SANDBOX");
        var g = grounding(ProductAdvisor.Status.MATCHES, f1);

        String naturalEnglish = "Recommended plan — SKU: BLU-ESIM-04-SOUTH -7D-3072-5A665956 costs 69 000 VND (SANDBOX).";
        assertThat(ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered(naturalEnglish), g, EN).text())
                .isEqualTo(naturalEnglish);

        String naturalRussian = "Рекомендуемый тариф — SKU: BLU-ESIM-04-SOUTH -7D-3072-5A665956 стоит 69 000 VND (SANDBOX).";
        assertThat(ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered(naturalRussian), g, new ReplyLanguagePolicy.State("ru-RU", true)).text())
                .isEqualTo(naturalRussian);

        var mutated = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("SKU: BLU-ESIM-04-SOUTH -7D-3072-FAKE9999 costs 69 000 VND (SANDBOX)."),
                g, EN);
        assertThat(mutated.text()).contains(southKoreaSku).doesNotContain("FAKE9999");

        var truncatedPrefix = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("SKU: BLU-ESIM-04-SOUTH costs 69 000 VND (SANDBOX)."),
                g, EN);
        assertThat(truncatedPrefix.text()).contains(southKoreaSku);

        var extendedSuffix = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("SKU: BLU-ESIM-04-SOUTH -7D-3072-5A665956X costs 69 000 VND (SANDBOX)."),
                g, EN);
        assertThat(extendedSuffix.text()).contains(southKoreaSku).doesNotContain("5A665956X");

        Set<String> allowed = Set.of(southKoreaSku);
        assertThat(ProductCatalogReplyGuard.containsUnauthorizedSkuToken(
                "Plan BLU-ESIM-04-SOUTH -7D-3072-5A665956 for Korea (SANDBOX)", allowed)).isFalse();
        assertThat(ProductCatalogReplyGuard.containsUnauthorizedSkuToken(
                "Plan BLU-ESIM-04-SOUTH-7D-3072-5A665956 for Korea (SANDBOX)", allowed)).isFalse();
        assertThat(ProductCatalogReplyGuard.containsUnauthorizedSkuToken(
                "Plan BLU-ESIM-04-SOUTH -7D-3072-FAKE9999 for Korea (SANDBOX)", allowed)).isTrue();
    }

    @Test
    void canonicalizesBluEsimWhitespaceBeforeHyphenAndAllowsIntegerMultiplesUpTo20() {
        String catalogSku = "BLU-ESIM-04-SOUTH -5D-UNL-BD8ABFB1";
        var f1 = fact(catalogSku, "95000", "VND", "SANDBOX");
        var g = grounding(ProductAdvisor.Status.MATCHES, f1);

        String canonicalInReply = "Gói BLU-ESIM-04-SOUTH-5D-UNL-BD8ABFB1 có giá 95.000 VND/eSIM. Tổng 2 eSIM là 190.000 VND (SANDBOX).";
        assertThat(ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered(canonicalInReply), g, VI).text())
                .isEqualTo(canonicalInReply);

        String twentyMultiples = "Gói BLU-ESIM-04-SOUTH-5D-UNL-BD8ABFB1 cho 20 eSIM là 1.900.000 VND (SANDBOX).";
        assertThat(ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered(twentyMultiples), g, VI).text())
                .isEqualTo(twentyMultiples);

        var twentyOneMultiples = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("Gói BLU-ESIM-04-SOUTH-5D-UNL-BD8ABFB1 cho 21 eSIM là 1.995.000 VND (SANDBOX)."),
                g, VI);
        assertThat(twentyOneMultiples.text()).contains(catalogSku).doesNotContain("1.995.000");

        var fakePrice = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("Gói BLU-ESIM-04-SOUTH-5D-UNL-BD8ABFB1 giá 123.000 VND (SANDBOX)."),
                g, VI);
        assertThat(fakePrice.text()).contains(catalogSku).doesNotContain("123.000");

        var wrongCurrencyMultiple = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered("Gói BLU-ESIM-04-SOUTH-5D-UNL-BD8ABFB1 cho 2 eSIM là $190,000 (SANDBOX)."),
                g, VI);
        assertThat(wrongCurrencyMultiple.text()).contains(catalogSku).doesNotContain("$190,000");
    }

    @Test
    void allowsBenignNonSkuHyphenatedTokensWhileStillRejectingHallucinatedSkus() {
        var f1 = fact("BLU-ESIM-JP-7D", "150000", "VND", "PRODUCTION");
        var g = grounding(ProductAdvisor.Status.MATCHES, f1);

        String naturalWithBenignTokens = "Các nước EU-27 đã bỏ quy định COVID-19; gói BLU-ESIM-JP-7D giá 150,000 VND dùng trên SIM-1 hoặc ESIM-2 (chuẩn ISO-3166, UTF-8, TYPE-C).";
        var verified = ProductCatalogReplyGuard.verifyOrFallback(
                GroundedReplyComposer.Reply.answered(naturalWithBenignTokens), g, VI);
        assertThat(verified.text()).isEqualTo(naturalWithBenignTokens);

        for (String fakeSku : List.of("FAKE-999", "DASH-KR-1GB-7D", "BLU-ESIM-FAKE-99D")) {
            var rejected = ProductCatalogReplyGuard.verifyOrFallback(
                    GroundedReplyComposer.Reply.answered("Thử gói " + fakeSku + " giá 150,000 VND nhé."), g, VI);
            assertThat(rejected.text()).contains("BLU-ESIM-JP-7D").doesNotContain(fakeSku);
        }
    }
}
