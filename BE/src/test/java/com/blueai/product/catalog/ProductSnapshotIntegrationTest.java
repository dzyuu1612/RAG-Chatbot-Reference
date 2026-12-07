package com.blueai.product.catalog;

import com.blueai.product.sync.BluecomProductClient;
import com.blueai.product.model.Product;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.model.ProductDataRequirement;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.config.ProductProperties;
import com.blueai.product.repository.ProductRepository;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.BlueAiAuthApplication;
import com.blueai.auth.exception.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(classes=BlueAiAuthApplication.class,properties={"app.products.api-key=synthetic-key","app.products.auto-sync-enabled=false"})
@ActiveProfiles("test")
@Transactional
class ProductSnapshotIntegrationTest {
    @Autowired ProductCatalogService catalog;
    @Autowired ProductRepository products;
    @Autowired ProductProperties properties;
    @Autowired ObjectMapper mapper;
    @MockitoBean BluecomProductClient client;
    @BeforeEach void setup() {
        properties.setBaseUrl("https://api.sandbox.bluesim.com.vn/api/open/v1");
        properties.setSourceEnvironment("AUTO"); properties.setApiKey("synthetic-key");
        properties.setProductionApproved(false); properties.setMaxAge(Duration.ofMinutes(30));
        properties.setSellingPriceCurrencyConfirmed(true);
        products.deleteAll();
    }
    @AfterEach void resetProperties() {
        properties.setBaseUrl("https://api.sandbox.bluesim.com.vn/api/open/v1"); properties.setSourceEnvironment("AUTO");
        properties.setApiKey("synthetic-key"); properties.setProductionApproved(false); properties.setMaxAge(Duration.ofMinutes(30));
        properties.setSellingPriceCurrencyConfirmed(false);
    }
    private ObjectNode plan(String sku,String countries,int days,String price,String currency) {
        var item = mapper.createObjectNode().put("sku",sku).put("name","Synthetic "+sku)
                .put("sellingPrice",new BigDecimal(price)).put("currencyCode",currency).put("price",12345);
        item.putObject("extraData").put("location",countries).put("duration",days).put("volume","1024");
        return item;
    }
    private void sync(JsonNode... incoming) { when(client.fetchAll()).thenReturn(List.of(incoming)); catalog.sync(); }
    private ProductCatalogService.AdviceSnapshot lookup(Set<String> countries,Integer days) {
        return catalog.adviceSnapshot(countries,days,null,null);
    }
    @Test void dataRequirementsScanPastCheaperSmallPlansAndKeepBasisBudgetCoverageAndShorterValidity() {
        List<JsonNode> incoming=new ArrayList<>();
        for(int i=0;i<70;i++) {
            var small=plan("SMALL-"+i,"US",30,"1","USD");
            ((ObjectNode)small.get("extraData")).put("dataType",1).put("volume","3072");incoming.add(small);
        }
        var large=plan("LARGE","US",30,"20","USD");((ObjectNode)large.get("extraData")).put("dataType",1).put("volume","10240");incoming.add(large);
        var daily=plan("DAILY-LARGE","US",30,"2","USD");((ObjectNode)daily.get("extraData")).put("dataType",2).put("volume","10240");incoming.add(daily);
        var wrongCountry=plan("JP-LARGE","JP",30,"3","USD");((ObjectNode)wrongCountry.get("extraData")).put("dataType",1).put("volume","10240");incoming.add(wrongCountry);
        sync(incoming.toArray(JsonNode[]::new));
        var data=new ProductDataRequirement(new BigDecimal("10240"),ProductFacts.DataAllowance.Period.TOTAL,false);
        assertThat(catalog.adviceSnapshot(Set.of("US"),30,null,null,data).facts()).extracting(ProductFacts::sku).containsExactly("LARGE");
        assertThat(catalog.adviceSnapshot(Set.of("US"),30,new ProductCatalogService.Budget(BigDecimal.TEN,"USD"),null,data).facts()).isEmpty();
        assertThat(catalog.adviceSnapshot(Set.of("US"),31,null,null,data).shorterPlans()).extracting(ProductFacts::sku).containsExactly("LARGE");
        assertThat(catalog.adviceSnapshot(Set.of("US"),30,null,"SMALL-0",data).facts()).isEmpty();
    }
    @Test void environmentSwitchCannotRelabelOrReuseTheStoredSandboxRows() {
        sync(plan("JP","JP",31,"19.95","USD"));
        var before = lookup(Set.of("JP"),31);
        assertThat(before.facts().getFirst().provenance().environment()).isEqualTo("SANDBOX");
        properties.setBaseUrl("https://production.example.invalid/api/open/v1");
        properties.setSourceEnvironment("PRODUCTION"); properties.setProductionApproved(true);
        assertThat(lookup(Set.of("JP"),31).availability()).isEqualTo(ProductCatalogService.Availability.UNAVAILABLE);
        assertThat(catalog.summary().available()).isZero();
        assertThat(catalog.summary().source()).isNull();
        assertThat(before.facts().getFirst().provenance().environment()).isEqualTo("SANDBOX");
        assertThat(before.facts().getFirst().provenance().sourceBaseUrl()).contains("sandbox");
    }
    @Test void unconfiguredStaleAndUnapprovedProductionAreNotCurrentAdvice() {
        sync(plan("JP","JP",31,"19.95","USD"));
        properties.setApiKey("");
        assertThat(lookup(Set.of("JP"),31).availability()).isEqualTo(ProductCatalogService.Availability.UNAVAILABLE);
        properties.setApiKey("synthetic-key");
        Product product = products.findById("JP").orElseThrow();
        ReflectionTestUtils.setField(product,"syncedAt",Instant.now().minus(Duration.ofHours(2)));
        products.saveAndFlush(product);
        assertThat(lookup(Set.of("JP"),31).availability()).isEqualTo(ProductCatalogService.Availability.STALE);
        properties.setBaseUrl("https://production.example.invalid"); properties.setSourceEnvironment("PRODUCTION");
        assertThat(lookup(Set.of("JP"),31).availability()).isEqualTo(ProductCatalogService.Availability.UNAVAILABLE);
    }
    @Test void allCoverageAndValidityConstraintsMustHoldAndCurrencyComparisonsStayInOneCurrency() {
        sync(plan("JP-30","JP",30,"10","USD"),plan("JP-SG-31","JP,SG",31,"15","USD"),plan("JP-SG-VND","JP,SG",31,"100","VND"));
        assertThat(lookup(Set.of("JP","SG"),31).facts()).extracting(ProductFacts::sku).containsExactly("JP-SG-31","JP-SG-VND");
        var usd = catalog.adviceSnapshot(Set.of("JP","SG"),31,new ProductCatalogService.Budget(new BigDecimal("20"),"USD"),null);
        assertThat(usd.facts()).extracting(ProductFacts::sku).containsExactly("JP-SG-31");
        assertThat(lookup(Set.of("JP","SG"),32).facts()).isEmpty();
    }
    @Test void documentedMbDailyTotalAndUnlimitedValuesRetainTheirDistinctMeaning() {
        var unknown = plan("UNKNOWN","JP",31,"0","USD");
        ((ObjectNode)unknown.get("extraData")).put("volume","unexpected");
        var daily = plan("DAILY","JP",31,"1.25","USD");
        ((ObjectNode)daily.get("extraData")).put("volume","1024.00").put("dataType",2).put("speed","5G/4G").put("supportTopUpType",1);
        var unlimited = plan("UNLIMITED","JP",31,"2","USD");
        ((ObjectNode)unlimited.get("extraData")).put("volume","unlimited").put("dataType",1);
        sync(unknown,daily,unlimited);
        var facts = lookup(Set.of("JP"),31).facts();
        assertThat(facts.stream().filter(item->item.sku().equals("UNKNOWN")).findFirst().orElseThrow().data()).isNull();
        var data = facts.stream().filter(item->item.sku().equals("DAILY")).findFirst().orElseThrow().data();
        assertThat(data.amount()).isEqualByComparingTo("1024.00");
        assertThat(data.unit()).isEqualTo("MB");
        assertThat(data.period()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);
        var unlimitedData = facts.stream().filter(item->item.sku().equals("UNLIMITED")).findFirst().orElseThrow().data();
        assertThat(unlimitedData.unlimited()).isTrue();
        assertThat(unlimitedData.amount()).isNull();
        assertThat(unlimitedData.period()).isEqualTo(ProductFacts.DataAllowance.Period.TOTAL);
        var conditions = facts.stream().filter(item->item.sku().equals("DAILY")).findFirst().orElseThrow().conditions();
        assertThat(conditions.supportedNetworks()).containsExactly("4G","5G");
        assertThat(conditions.topUpSupported()).isFalse();
    }
    @Test void retailCurrencyIsNotAssumedFromAFieldDocumentedOnlyForInputCost() {
        sync(plan("RETAIL","JP",31,"19.95","USD"));
        properties.setSellingPriceCurrencyConfirmed(false);
        var fact = lookup(Set.of("JP"),31).facts().getFirst();
        assertThat(fact.sellingPrice()).isEqualByComparingTo("19.95");
        assertThat(fact.currencyCode()).isNull();
        assertThat(catalog.detail("RETAIL",false).path("currencyCode").isMissingNode()).isTrue();
        assertThat(catalog.adviceSnapshot(Set.of("JP"),31,new ProductCatalogService.Budget(new BigDecimal("20"),"USD"),null).availability())
                .isEqualTo(ProductCatalogService.Availability.UNAVAILABLE);
    }
    @Test void malformedDuplicateAndCompleteEmptySyncsRetainTheLastGoodSnapshot() {
        sync(plan("GOOD","JP",31,"19.95","USD"));
        String snapshot = products.findById("GOOD").orElseThrow().getSnapshotId();
        for (List<JsonNode> invalid : List.of(List.<JsonNode>of(),List.<JsonNode>of(plan("DUP","JP",31,"1","USD"),plan("dup","JP",31,"2","USD")))) {
            when(client.fetchAll()).thenReturn(invalid);
            assertThatThrownBy(catalog::sync).isInstanceOf(ApiException.class);
            assertThat(lookup(Set.of("JP"),31).facts()).extracting(ProductFacts::sku).containsExactly("GOOD");
            assertThat(products.findById("GOOD").orElseThrow().getSnapshotId()).isEqualTo(snapshot);
        }
    }
    @Test void removedSkusAreWithdrawnBySnapshotIdAndLegacyRowsHaveNoAuthority() {
        sync(plan("OLD","JP",31,"1","USD"),plan("KEPT","JP",31,"2","USD"));
        sync(plan("KEPT","JP",31,"3","USD"));
        assertThat(lookup(Set.of("JP"),31).facts()).extracting(ProductFacts::sku).containsExactly("KEPT");
        Product kept = products.findById("KEPT").orElseThrow();
        kept.setProvenance(null,null,null); products.saveAndFlush(kept);
        assertThat(lookup(Set.of("JP"),31).availability()).isEqualTo(ProductCatalogService.Availability.UNAVAILABLE);
    }
    @Test void publicDetailAndEvidenceContainNoNestedWholesaleFields() {
        var item = plan("SAFE","JP",31,"19.95","USD");
        ((ObjectNode)item.get("extraData")).put("costPrice",12345).putObject("refundPolicy").put("price",12345);
        sync(item);
        assertThat(catalog.detail("SAFE",false).toString()).doesNotContain("12345","costPrice","refundPolicy");
        var advisor = new ProductAdvisor(catalog,mapper);
        assertThat(advisor.grounding("Recommend eSIM Japan 31 days",List.of()).context()).doesNotContain("12345","costPrice","refundPolicy");
        assertThat(catalog.detail("SAFE",true).path("price").asInt()).isEqualTo(12345);
    }

    @Test void adviceSkipsRejectedCheapestRowsAndFindsEligibleProductsBeyondFirstPage() {
        List<JsonNode> incoming=new ArrayList<>();
        for(int i=0;i<70;i++) incoming.add(plan("DEMO-"+i,"JP",7,"1","VND"));
        var conflict=plan("BAD-30","JP",3,"2","VND");conflict.put("name","Japan - 30 Ngày");incoming.add(conflict);
        var good=plan("JP-VERIFIED","JP",7,"3","VND");good.put("name","Japan - 07 Ngày");incoming.add(good);
        sync(incoming.toArray(JsonNode[]::new));
        assertThat(lookup(Set.of("JP"),null).facts()).extracting(ProductFacts::sku).containsExactly("JP-VERIFIED");
        assertThat(products.findById("BAD-30")).isPresent();
        assertThat(catalog.detail("BAD-30",true).path("adviceEligible").asBoolean()).isFalse();
        assertThat(catalog.detail("BAD-30",true).path("adviceExclusionReasons").toString()).contains("VALIDITY_CONFLICT");
        assertThat(catalog.detail("JP-VERIFIED",false).has("adviceExclusionReasons")).isFalse();
    }
    @Test void shorterOptionsUseLongestVerifiedValidityAndKeepCoverageBudgetAndSourceConstraints() {
        var invalid=plan("BAD-90","US",90,"1","USD");invalid.put("name","United States - 30 days");
        sync(plan("US-1","US",1,"1","USD"),plan("US-30","US",30,"20","USD"),
                plan("US-SG-30","US,SG",30,"25","USD"),plan("US-EXPENSIVE","US",30,"200","USD"),
                plan("JP-90","JP",90,"1","USD"),invalid);
        var advice=catalog.adviceSnapshot(Set.of("US"),31,new ProductCatalogService.Budget(new BigDecimal("50"),"USD"),null);
        assertThat(advice.facts()).isEmpty();
        assertThat(advice.shorterPlans()).extracting(ProductFacts::sku).containsExactly("US-30","US-SG-30","US-1");
        assertThat(catalog.adviceSnapshot(Set.of("US","SG"),31,null,null).shorterPlans()).extracting(ProductFacts::sku).containsExactly("US-SG-30");
        assertThat(catalog.adviceSnapshot(Set.of("US"),31,null,"MISSING").shorterPlans()).isEmpty();
        assertThat(catalog.adviceSnapshot(Set.of("US"),30,null,null).shorterPlans()).isEmpty();
    }
    @Test void searchSupportsJapaneseKoreanCountryNamesAndNonVndBudgetsAndRelaxedSpeed() {
        var jp=plan("JP-LTE","JP",7,"19.50","USD");
        ((ObjectNode)jp.get("extraData")).put("speed","4G LTE").put("supportTopUpType",2);
        var jp5g=plan("JP-5G","JP",7,"25.00","USD");
        ((ObjectNode)jp5g.get("extraData")).put("speed","4G, 5G").put("supportTopUpType",2);
        sync(jp,jp5g);
        assertThat(catalog.search("日本",null,null,null,0,20,false).items()).hasSize(2);
        assertThat(catalog.search("일본",null,null,null,0,20,false).items()).hasSize(2);
        assertThat(catalog.search("","JP",7,new BigDecimal("20"),0,20,false).items())
                .extracting(n->n.path("sku").asText()).containsExactly("JP-LTE");
        var fact5g=catalog.adviceSnapshot(Set.of("JP"),7,null,null,null,
                new ProductSalesRequirements(null,Set.of("5G"),null,false,Set.of(),List.of())).facts();
        assertThat(fact5g).extracting(ProductFacts::sku).containsExactly("JP-5G");
        assertThat(fact5g.getFirst().conditions().topUpSupported()).isNull();
        var advisor=new ProductAdvisor(catalog,mapper);
        var topUp=advisor.grounding("Tư vấn eSIM Nhật Bản 7 ngày có thể nạp thêm dung lượng",List.of());
        assertThat(topUp.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(topUp.details()).contains(ProductAdvisor.Detail.TOPUP_UNCONFIRMED);
        assertThat(topUp.deterministicReply(new com.blueai.rag.chat.service.ReplyLanguagePolicy.State("vi",false)).orElseThrow())
                .contains("Chưa xác nhận được gói này có hỗ trợ nạp thêm hay không.");
    }
    @Test void eligibleScanFinds5GPlanBeyondFirst1024CheapestRows() {
        List<JsonNode> incoming=new ArrayList<>();
        for(int i=0;i<1100;i++) {
            var cheap=plan(String.format("JP-4G-%04d",i),"JP",7,"1","VND");
            ((ObjectNode)cheap.get("extraData")).put("speed","4G");
            incoming.add(cheap);
        }
        var target=plan("JP-5G-TARGET","JP",7,"999999","VND");
        ((ObjectNode)target.get("extraData")).put("speed","4G / 5G");
        incoming.add(target);
        sync(incoming.toArray(JsonNode[]::new));
        var found=catalog.adviceSnapshot(Set.of("JP"),7,null,null,null,
                new ProductSalesRequirements(null,Set.of("5G"),null,false,Set.of(),List.of())).facts();
        assertThat(found).extracting(ProductFacts::sku).containsExactly("JP-5G-TARGET");
    }
    @Test void adviceSnapshotByRegionSupportsAsiaGlobalMissingShorterAndStale() {
        var asia7 = plan("ASIA-7", "JP,KR,SG", 7, "10", "USD").put("regional", "Asia");
        var asia30 = plan("ASIA-30", "JP,KR,SG", 30, "25", "USD").put("regional", "Asia");
        var global30 = plan("GLOBAL-30", "US,JP,FR", 30, "40", "USD").put("regional", "Global");
        var europe30 = plan("EU-30", "FR,DE", 30, "20", "USD").put("regional", "Europe");
        sync(asia7, asia30, global30, europe30);

        var asia = catalog.adviceSnapshotByRegion("  asia ", 7, null, null, null);
        assertThat(asia.availability()).isEqualTo(ProductCatalogService.Availability.READY);
        assertThat(asia.facts()).extracting(ProductFacts::sku).containsExactly("ASIA-7", "ASIA-30");

        var global = catalog.adviceSnapshotByRegion("Global", 30, new ProductCatalogService.Budget(new BigDecimal("45"), "USD"), null, null);
        assertThat(global.availability()).isEqualTo(ProductCatalogService.Availability.READY);
        assertThat(global.facts()).extracting(ProductFacts::sku).containsExactly("GLOBAL-30");

        var missing = catalog.adviceSnapshotByRegion("Oceania", 7, null, null, null);
        assertThat(missing.availability()).isEqualTo(ProductCatalogService.Availability.READY);
        assertThat(missing.facts()).isEmpty();
        assertThat(missing.shorterPlans()).isEmpty();

        var blank = catalog.adviceSnapshotByRegion("   ", 7, null, null, null);
        assertThat(blank.availability()).isEqualTo(ProductCatalogService.Availability.READY);
        assertThat(blank.facts()).isEmpty();

        var shorter = catalog.adviceSnapshotByRegion("Asia", 45, null, null, null);
        assertThat(shorter.availability()).isEqualTo(ProductCatalogService.Availability.READY);
        assertThat(shorter.facts()).isEmpty();
        assertThat(shorter.shorterPlans()).extracting(ProductFacts::sku).containsExactly("ASIA-30", "ASIA-7");

        properties.setSellingPriceCurrencyConfirmed(false);
        assertThat(catalog.adviceSnapshotByRegion("Asia", 7, new ProductCatalogService.Budget(BigDecimal.TEN, "USD"), null, null).availability())
                .isEqualTo(ProductCatalogService.Availability.UNAVAILABLE);
        properties.setSellingPriceCurrencyConfirmed(true);

        Instant staleAt = Instant.now().minus(Duration.ofHours(2));
        products.findAll().forEach(p -> ReflectionTestUtils.setField(p, "syncedAt", staleAt));
        products.flush();
        assertThat(catalog.adviceSnapshotByRegion("Asia", 7, null, null, null).availability())
                .isEqualTo(ProductCatalogService.Availability.STALE);
    }
    @Test void adviceSnapshotByBundleMatchesNormalizedEscapedTermsAndRespectsGuards() {
        var apacPro = plan("APAC-PRO-15", "JP,SG", 15, "18", "USD").put("regional", "Asia").put("name", "APAC Pro 100% 15 Days");
        var apacLite = plan("APAC-LITE-7", "JP,TH", 7, "8", "USD").put("regional", "Asia").put("name", "APAC_Lite 7 Days");
        var europe = plan("EU-PASS-30", "FR,DE", 30, "30", "USD").put("regional", "Europe").put("name", "Europe Explorer 30");
        sync(apacPro, apacLite, europe);

        var proMatch = catalog.adviceSnapshotByBundle("APAC Pro", 10, null, null, null);
        assertThat(proMatch.availability()).isEqualTo(ProductCatalogService.Availability.READY);
        assertThat(proMatch.facts()).extracting(ProductFacts::sku).containsExactly("APAC-PRO-15");

        var percentEscaped = catalog.adviceSnapshotByBundle("100%", 1, null, null, null);
        assertThat(percentEscaped.facts()).extracting(ProductFacts::sku).containsExactly("APAC-PRO-15");

        var underscoreEscaped = catalog.adviceSnapshotByBundle("apac_lite", 1, null, null, null);
        assertThat(underscoreEscaped.facts()).extracting(ProductFacts::sku).containsExactly("APAC-LITE-7");

        var shorter = catalog.adviceSnapshotByBundle("APAC", 30, null, null, null);
        assertThat(shorter.availability()).isEqualTo(ProductCatalogService.Availability.READY);
        assertThat(shorter.facts()).isEmpty();
        assertThat(shorter.shorterPlans()).extracting(ProductFacts::sku).containsExactly("APAC-PRO-15", "APAC-LITE-7");

        assertThat(catalog.adviceSnapshotByBundle("   ", 1, null, null, null).facts()).isEmpty();

        Instant staleAt = Instant.now().minus(Duration.ofHours(2));
        products.findAll().forEach(p -> ReflectionTestUtils.setField(p, "syncedAt", staleAt));
        products.flush();
        assertThat(catalog.adviceSnapshotByBundle("APAC", 1, null, null, null).availability())
                .isEqualTo(ProductCatalogService.Availability.STALE);
    }
}
