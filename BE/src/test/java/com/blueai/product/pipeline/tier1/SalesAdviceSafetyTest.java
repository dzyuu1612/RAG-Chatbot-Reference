package com.blueai.product.pipeline.tier1;

import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductDataRequirement;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.rag.chat.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Regression corpus from the 30 November sales audit; catalogue fixtures are deliberately synthetic. */
public class SalesAdviceSafetyTest {
    final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    public final ProductCatalogService catalog=mock(ProductCatalogService.class);
    final ProductAdvisor advisor=new ProductAdvisor(catalog,mapper);
    final List<LlmChatMessage> history=new ArrayList<>();
    ProductConversationState state;
    public ProductCatalogService.Budget appliedBudget;
    List<ProductFacts> plans;
    ProductFacts fact(String sku,Set<String> countries,int days,int gb,int price,String network,Boolean topup) {
        return new ProductFacts(sku,"Travel package",countries,days,
                new ProductFacts.DataAllowance(BigDecimal.valueOf(gb*1024),"MB",ProductFacts.DataAllowance.Period.TOTAL),
                BigDecimal.valueOf(price),"VND",new ProductFacts.Provenance("https://fixture.invalid","SYNTHETIC","audit",Instant.parse("2026-11-30T00:00:00Z")),
                new ProductFacts.Conditions(Set.of(network),topup));
    }
    @BeforeEach public void setup() {
        plans=List.of(fact("US-SMALL",Set.of("US"),30,3,121000,"4G",false),
                fact("US-MEDIUM",Set.of("US"),30,5,163000,"5G",true),fact("DASH-US-10GB-30D",Set.of("US"),30,10,275000,"4G",false),
                fact("US-BIG",Set.of("US"),30,30,500000,"5G",true),fact("JP-SMALL",Set.of("JP"),7,3,86000,"4G",false),
                fact("FR-SMALL",Set.of("FR"),7,3,70000,"4G",false),fact("KR-SMALL",Set.of("KR"),7,3,92000,"4G",false),
                fact("MULTI-SHORT",Set.of("JP","KR"),7,3,112000,"4G",false),fact("MULTI-LONG",Set.of("JP","KR"),14,3,200000,"5G",true));
        when(catalog.integrationConfigured()).thenReturn(true);when(catalog.publicAdviceEnabled()).thenReturn(true);
        when(catalog.adviceSnapshot(anySet(),nullable(Integer.class),nullable(ProductCatalogService.Budget.class),nullable(String.class)))
                .thenAnswer(i->snapshot(i.getArgument(0),i.getArgument(1),i.getArgument(2),i.getArgument(3),null,ProductSalesRequirements.empty()));
        when(catalog.adviceSnapshot(anySet(),nullable(Integer.class),nullable(ProductCatalogService.Budget.class),nullable(String.class),nullable(ProductDataRequirement.class)))
                .thenAnswer(i->snapshot(i.getArgument(0),i.getArgument(1),i.getArgument(2),i.getArgument(3),i.getArgument(4),ProductSalesRequirements.empty()));
        when(catalog.adviceSnapshot(anySet(),nullable(Integer.class),nullable(ProductCatalogService.Budget.class),nullable(String.class),nullable(ProductDataRequirement.class),any(ProductSalesRequirements.class)))
                .thenAnswer(i->snapshot(i.getArgument(0),i.getArgument(1),i.getArgument(2),i.getArgument(3),i.getArgument(4),i.getArgument(5)));
        when(catalog.comparisonSnapshot(anyList())).thenAnswer(i->{List<String> skus=i.getArgument(0);return new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,
                skus.stream().flatMap(sku->plans.stream().filter(f->f.sku().equalsIgnoreCase(sku))).toList());});
    }
    ProductCatalogService.AdviceSnapshot snapshot(Set<String> countries,Integer days,ProductCatalogService.Budget budget,String sku,ProductDataRequirement data,ProductSalesRequirements requirements) {
        appliedBudget=budget;
        var base=plans.stream().filter(f->f.countryCodes().containsAll(countries)).filter(f->sku==null||f.sku().equalsIgnoreCase(sku))
                .filter(f->budget==null||budget.currencyCode().equals(f.currencyCode())&&f.sellingPrice().compareTo(budget.amount())<=0)
                .filter(f->data==null||data.matches(f)).filter(requirements::matches).toList();
        var matches=base.stream().filter(f->days==null||f.validityDays()>=days).limit(6).toList();
        var shorter=matches.isEmpty()&&days!=null?base.stream().filter(f->f.validityDays()<days).limit(6).toList():List.<ProductFacts>of();
        return new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,matches,shorter);
    }
    public ProductAdvisor.Grounding turn(String question)throws Exception {
        var g=advisor.grounding(question,history,true,state);
        // Exercise the same persisted JSON boundary used by web/widget sessions.
        state=g.continuation()==null?null:mapper.readValue(mapper.writeValueAsString(g.continuation()),ProductConversationState.class);
        history.add(new LlmChatMessage("user",question));
        g.deterministicReply(ReplyLanguagePolicy.resolve(question,null,history)).ifPresent(s->history.add(new LlmChatMessage("assistant",s)));
        return g;
    }
    @ParameterizedTest @ValueSource(strings={
            "Tư vấn eSIM Mỹ 30 ngày không quá 200000 VND","Recommend USA eSIM 30 days for no more than 200000 VND",
            "美国eSIM30天，不超过200000 VND","미국 eSIM 30일 200000 VND 이하로 추천해 주세요.",
            "Tư vấn eSIM Mỹ 30 ngày ngân sách 200.000 VND","Recommend USA eSIM 30 days within 200,000 VND"})
    void naturalBudgetIsNeverIgnored(String question)throws Exception {
        var g=turn(question);assertThat(g.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(appliedBudget.amount()).isEqualByComparingTo("200000");
        assertThat(g.facts()).isNotEmpty().allSatisfy(f->assertThat(f.sellingPrice()).isLessThanOrEqualTo(BigDecimal.valueOf(200000)));
    }
    @ParameterizedTest @CsvSource(delimiter='|',value={
            "Đổi sang Paris, vẫn 7 ngày|Pháp","Change to Paris, still 7 days|France",
            "改去巴黎，还是7天|法国","목적지를 파리로 변경하고 7일로 할게요.|프랑스"})
    void unknownDestinationNeverKeepsPreviousCountry(String change,String clarification)throws Exception {
        turn("Recommend Japan eSIM 7 days");var changed=turn(change);
        assertThat(changed.details()).contains(ProductAdvisor.Detail.DESTINATION_CHANGE);assertThat(changed.facts()).isEmpty();
        var fixed=turn(clarification);assertThat(fixed.request().countries()).containsExactly("FR");
        assertThat(fixed.details()).doesNotContain(ProductAdvisor.Detail.DESTINATION_CHANGE);
    }
    @ParameterizedTest @ValueSource(strings={"Tư vấn eSIM Mỹ 30 ngày chỉ chọn gói có thể nạp thêm dung lượng","Recommend USA eSIM 30 days with top-up support","推荐美国eSIM30天，可充值","미국 eSIM 30일 추가 충전 가능한 상품 추천"})
    void requiredTopupUsesOnlyVerifiedTrue(String q)throws Exception {
        assertThat(turn(q).facts()).isNotEmpty().allSatisfy(f->assertThat(f.conditions().topUpSupported()).isTrue());
        plans=plans.stream().filter(f->!Boolean.TRUE.equals(f.conditions().topUpSupported())).toList();
        assertThat(turn(q).status()).isEqualTo(ProductAdvisor.Status.NO_MATCHES);
    }
    @ParameterizedTest @ValueSource(strings={"Tư vấn eSIM Mỹ 30 ngày bắt buộc 5G","Recommend USA eSIM 30 days, 5G required","推荐美国eSIM30天，必须5G","미국 eSIM 30일 5G 필수"})
    void requiredNetworkCannotFallBackTo4G(String q)throws Exception {
        assertThat(turn(q).facts()).isNotEmpty().allSatisfy(f->assertThat(f.conditions().supportedNetworks()).contains("5G"));
    }
    @ParameterizedTest @ValueSource(strings={"Tư vấn eSIM Nhật Bản 7 ngày rồi Hàn Quốc 7 ngày","Recommend eSIM Japan 7 days then South Korea 7 days","推荐eSIM，日本7天然后韩国7天","일본 eSIM 7일 그다음 한국 7일 추천"})
    void consecutiveLegsRequireConfirmationBeforeOfferingShortPlans(String q)throws Exception {
        var g=turn(q);assertThat(g.details()).contains(ProductAdvisor.Detail.ITINERARY);assertThat(g.facts()).isEmpty();
        assertThat(state.requirements().legs()).hasSize(2);assertThat(g.deterministicReply(new ReplyLanguagePolicy.State("vi",false)).orElseThrow()).contains("14");
        var confirmed=turn("14 days total for both countries");
        assertThat(confirmed.details()).doesNotContain(ProductAdvisor.Detail.ITINERARY);
        assertThat(confirmed.facts()).isNotEmpty().allSatisfy(f->assertThat(f.validityDays()).isGreaterThanOrEqualTo(14));
    }
    @ParameterizedTest @ValueSource(strings={"Tư vấn eSIM Nhật Bản hoặc Hàn Quốc 7 ngày","Recommend Japan or South Korea eSIM 7 days","推荐日本或韩国eSIM7天","일본 또는 한국 eSIM 7일 추천"})
    void alternativeCountriesAskWhichDestination(String q)throws Exception {
        assertThat(turn(q).details()).contains(ProductAdvisor.Detail.ALTERNATIVES);
        assertThat(turn("Japan").request().countries()).containsExactly("JP");
        assertThat(state.requirements().pending()).doesNotContain(ProductSalesRequirements.Clarification.ALTERNATIVES);
    }
    @ParameterizedTest @CsvSource(delimiter='|',value={"Recommend USA eSIM 30 days exactly 3GB total|EXACT","Tư vấn eSIM Mỹ 30 ngày tối đa 3GB|MAXIMUM","推荐美国eSIM30天，最多3GB|MAXIMUM","미국 eSIM 30일 정확히 3GB|EXACT"})
    void exactAndMaximumDataAreNotTreatedAsMinimum(String q,String relation)throws Exception {
        var g=turn(q);assertThat(g.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(state.data().relation().name()).isEqualTo(relation);
        assertThat(g.facts()).isNotEmpty().allSatisfy(f->assertThat(f.data().amount()).isLessThanOrEqualTo(BigDecimal.valueOf(3072)));
    }
    @ParameterizedTest @ValueSource(strings={"Không cần 10GB đâu","I don't need 10GB","不需要10GB","10GB는 필요 없어요"})
    void negatedAmountDoesNotBecomeNewMinimum(String q)throws Exception {
        turn("Recommend USA eSIM 30 days");var g=turn(q);
        assertThat(g.details()).contains(ProductAdvisor.Detail.DATA_REQUIREMENT);assertThat(g.facts()).isEmpty();
        assertThat(turn("Exactly 3GB total").facts()).isNotEmpty().allSatisfy(f->assertThat(f.data().amount()).isEqualByComparingTo("3072"));
    }
    @ParameterizedTest @ValueSource(strings={"Tư vấn eSIM Mỹ từ ngày mai đến chủ nhật tuần sau","Recommend USA eSIM tomorrow through next weekend","推荐美国eSIM，明天到下周末","미국 eSIM 내일부터 다음 주말까지 추천"})
    void relativeDatesAskForConfirmedCalendarDates(String q)throws Exception {
        var g=turn(q);assertThat(g.details()).contains(ProductAdvisor.Detail.INVALID_DATES);assertThat(g.request().days()).isNull();assertThat(g.facts()).isEmpty();
    }
    @Test void bareAndPrefixedSkuUseTheSameAuthoritativeProduct()throws Exception {
        var bare=turn("DASH-US-10GB-30D giá bao nhiêu?");var prefixed=turn("SKU DASH-US-10GB-30D giá bao nhiêu?");
        assertThat(bare.status()).isEqualTo(ProductAdvisor.Status.MATCHES);assertThat(bare.facts()).isEqualTo(prefixed.facts());
    }
    @Test void groupBudgetIsDividedWithoutRoundingUpAndCanBeChangedToPerPerson()throws Exception {
        var limited=turn("Tư vấn eSIM Mỹ 30 ngày cho 4 người, tổng ngân sách cả nhóm 300000 VND");
        assertThat(limited.status()).isEqualTo(ProductAdvisor.Status.NO_MATCHES);assertThat(appliedBudget.amount()).isEqualByComparingTo("75000");
        var perPerson=turn("Ngân sách 300000 VND mỗi người");assertThat(perPerson.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(appliedBudget.amount()).isEqualByComparingTo("300000");
        var affordable=turn("Tổng ngân sách cả nhóm 800000 VND");assertThat(affordable.facts()).isNotEmpty();
        assertThat(affordable.facts()).allSatisfy(f->assertThat(f.sellingPrice().multiply(BigDecimal.valueOf(4))).isLessThanOrEqualTo(BigDecimal.valueOf(800000)));
    }
    @Test void quantityWithoutBudgetScopeAsksInsteadOfGuessing()throws Exception {
        assertThat(turn("Recommend USA eSIM 30 days for 4 people, budget 800000 VND").details()).contains(ProductAdvisor.Detail.BUDGET_SCOPE);
    }
    @ParameterizedTest @ValueSource(strings={"Tư vấn eSIM Mỹ 30 ngày có số điện thoại nghe gọi và SMS","Recommend USA eSIM 30 days with guaranteed hotspot","推荐美国eSIM30天，必须支持短信","미국 eSIM 30일 핫스팟 필수"})
    void unverifiableCapabilitiesAreExplainedRatherThanIgnored(String q)throws Exception {
        var g=turn(q);assertThat(g.details()).contains(ProductAdvisor.Detail.CAPABILITIES);assertThat(g.facts()).isEmpty();
        var cleared=turn("Remove all conditions and requirements");
        assertThat(cleared.details()).doesNotContain(ProductAdvisor.Detail.CAPABILITIES);
        assertThat(cleared.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(cleared.request().countries()).containsExactly("US");
    }
    @ParameterizedTest @ValueSource(strings={"Thanh toán đặt mua 2 eSIM Mỹ 30 ngày bằng Visa","Cancel my order ABC123","订单状态ABC123","주문 취소해 주세요"})
    void transactionRequestsNeverPretendToExecuteAnOrder(String q)throws Exception {
        var g=turn(q);assertThat(g.details()).containsExactly(ProductAdvisor.Detail.TRANSACTION);assertThat(g.facts()).isEmpty();
        assertThat(g.deterministicReply(new ReplyLanguagePolicy.State("vi",false)).orElseThrow()).contains("chưa","CSKH");
    }
    @Test void comparisonRechecksDisplayedIdentitiesAndHandlesRemovedProducts()throws Exception {
        var first=turn("Recommend USA eSIM 30 days");List<String> ids=first.facts().stream().limit(2).map(ProductFacts::sku).toList();
        var compared=turn("So sánh hai gói đầu cho tôi");assertThat(compared.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(compared.facts()).extracting(ProductFacts::sku).containsExactlyElementsOf(ids);
        plans=plans.stream().filter(f->!f.sku().equals(ids.getFirst())).toList();
        assertThat(turn("Compare the first two options").status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
    }
    @Test void additiveStateCanReadLegacyJson()throws Exception {
        turn("Recommend USA eSIM 30 days under 200000 VND");
        var json=mapper.valueToTree(state);((com.fasterxml.jackson.databind.node.ObjectNode)json).remove("requirements");
        var legacy=mapper.treeToValue(json,ProductConversationState.class);
        assertThat(advisor.grounding("Exactly 3GB total",List.of(),true,legacy).facts()).hasSize(1);
    }
    @Test void priceMaximumDoesNotInvertDataMinimum()throws Exception {
        var g=turn("Recommend USA eSIM 30 days maximum 300000 VND, at least 3GB total data");
        assertThat(g.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(state.data().relation()).isEqualTo(ProductDataRequirement.Relation.MINIMUM);
        assertThat(g.facts()).anySatisfy(f->assertThat(f.data().amount()).isGreaterThan(BigDecimal.valueOf(3072)));
    }
    @Test void sevenDaysPerLegIsNotConfirmationOfSevenDaysForTheWholeTrip()throws Exception {
        turn("Recommend eSIM Japan 7 days then South Korea 7 days");
        var separate=turn("7 days per country, separate plans");
        assertThat(separate.details()).contains(ProductAdvisor.Detail.ITINERARY);assertThat(separate.facts()).isEmpty();
        assertThat(turn("14 days total for both countries").facts()).allSatisfy(f->assertThat(f.validityDays()).isGreaterThanOrEqualTo(14));
    }
    @Test void comparisonDoesNotSilentlyExceedBudgetWhenPricesChange()throws Exception {
        turn("Recommend USA eSIM 30 days under 200000 VND");
        plans=List.of(fact("US-SMALL",Set.of("US"),30,3,250000,"4G",false),fact("US-MEDIUM",Set.of("US"),30,5,163000,"5G",true));
        var changed=turn("Compare the first two options");
        assertThat(changed.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(changed.facts()).isEmpty();
    }
    @Test void shorterOnlyGroupPlansExplainTheTotalGroupBudget()throws Exception {
        plans=List.of(fact("US-ONE-DAY",Set.of("US"),1,3,50000,"4G",false),plans.getFirst());
        var g=turn("Tư vấn eSIM Mỹ 30 ngày cho 4 người, tổng ngân sách cả nhóm 300000 VND");
        assertThat(g.details()).contains(ProductAdvisor.Detail.SHORTER_VALIDITY);
        assertThat(g.deterministicReply(new ReplyLanguagePolicy.State("vi",false)).orElseThrow()).contains("4 eSIM","cả nhóm 300.000 VND","không đủ");
    }
    @ParameterizedTest @ValueSource(strings={"200.000đ","200000đ","200kđ","200.000 đồng"})
    void vietnameseDongSymbolAndWordArePreservedBeforeNormalization(String budget)throws Exception {
        var g=turn("Tư vấn eSIM Mỹ 30 ngày dưới "+budget);
        assertThat(g.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(g.continuation().budgetAmount()).isEqualTo("200000");
        assertThat(g.continuation().budgetCurrency()).isEqualTo("VND");
        assertThat(appliedBudget.amount()).isEqualByComparingTo("200000");
    }
    @Test void bareDongCurrencyClarificationCompletesPendingBudgetWithoutResettingTrip()throws Exception {
        assertThat(turn("Tư vấn eSIM Mỹ 30 ngày dưới 200000").details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
        var resolved=turn("đồng");
        assertThat(resolved.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(resolved.continuation().budgetCurrency()).isEqualTo("VND");
        assertThat(resolved.request().countries()).containsExactly("US");
    }
    @ParameterizedTest @CsvSource(delimiter='|',value={
            "vi|Tư vấn eSIM Mỹ 30 ngày có hỗ trợ nạp thêm dung lượng|Chưa xác nhận được gói này có hỗ trợ nạp thêm hay không.",
            "en|Recommend USA eSIM 30 days with top-up support|not been confirmed",
            "zh-CN|推荐美国eSIM30天，可充值|尚未确认",
            "ko-KR|미국 eSIM 30일 추가 충전 가능한 상품 추천|확인되지 않았습니다",
            "ja-JP|アメリカeSIM30日、追加チャージ可能な商品をおすすめしてください。|未確認"})
    void unconfirmedTopUpExplainsClearlyInsteadOfNoMatchesAndAllowsRemovingRequirement(String lang,String q,String expected)throws Exception {
        plans=List.of(fact("US-UNCONFIRMED",Set.of("US"),30,5,163000,"5G",null),fact("US-SMALL",Set.of("US"),30,3,121000,"4G",false));
        var g=turn(q);
        assertThat(g.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(g.details()).contains(ProductAdvisor.Detail.TOPUP_UNCONFIRMED);
        assertThat(g.facts()).isEmpty();
        assertThat(g.deterministicReply(new ReplyLanguagePolicy.State(lang,false)).orElseThrow()).contains(expected);
    }
    @Test void capabilitiesPromptDoesNotHidePendingBudgetCurrencyReminder()throws Exception {
        var g=turn("Tư vấn eSIM Mỹ 30 ngày có hotspot, ngân sách 200");
        assertThat(g.details()).contains(ProductAdvisor.Detail.CAPABILITIES,ProductAdvisor.Detail.BUDGET_CURRENCY);
        assertThat(g.deterministicReply(new ReplyLanguagePolicy.State("vi",false)).orElseThrow()).contains("hotspot","ngân sách");
    }
}
