package com.blueai.product.pipeline.tier1;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductDataRequirement;
import com.blueai.product.model.ProductFacts;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ProductClarificationCompletenessTest {
    final ProductCatalogService catalog=mock(ProductCatalogService.class);
    final ProductAdvisor advisor=new ProductAdvisor(catalog,new ObjectMapper().findAndRegisterModules());
    final List<LlmChatMessage> history=new ArrayList<>();
    List<ProductFacts> plans;
    ProductFacts fact(String sku,int mb,String price) {
        return new ProductFacts(sku,"United States",Set.of("US"),30,
                new ProductFacts.DataAllowance(BigDecimal.valueOf(mb),"MB",ProductFacts.DataAllowance.Period.TOTAL),
                new BigDecimal(price),"USD",new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1","SANDBOX","one",Instant.now()));
    }
    @BeforeEach void setup() {
        plans=List.of(fact("US-SMALL",3072,"10"),fact("US-LARGE",10240,"20"));
        when(catalog.integrationConfigured()).thenReturn(true);when(catalog.publicAdviceEnabled()).thenReturn(true);
        when(catalog.adviceSnapshot(anySet(),nullable(Integer.class),nullable(ProductCatalogService.Budget.class),nullable(String.class)))
                .thenAnswer(call->snapshot(call.getArgument(1),call.getArgument(3),null));
        when(catalog.adviceSnapshot(anySet(),nullable(Integer.class),nullable(ProductCatalogService.Budget.class),nullable(String.class),any(ProductDataRequirement.class)))
                .thenAnswer(call->snapshot(call.getArgument(1),call.getArgument(3),call.getArgument(4)));
    }
    ProductCatalogService.AdviceSnapshot snapshot(Integer days,String sku,ProductDataRequirement data) {
        return new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,
                plans.stream().filter(f->days==null||f.validityDays()>=days).filter(f->sku==null||f.sku().equals(sku)).filter(f->data==null||data.matches(f)).toList());
    }
    ProductAdvisor.Grounding turn(String text) {
        var answer=advisor.grounding(text,history);
        history.add(new LlmChatMessage("user",text));
        answer.deterministicReply(new ReplyLanguagePolicy.State("vi",false)).ifPresent(reply->history.add(new LlmChatMessage("assistant",reply)));
        return answer;
    }
    @Test void missingCurrencyIsCompletedByBareCodeThenBudgetCanBeRemoved() {
        assertThat(turn("Recommend USA eSIM 30 days under 200").details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
        clearInvocations(catalog);
        assertThat(turn("USD").status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        verify(catalog).adviceSnapshot(Set.of("US"),30,new ProductCatalogService.Budget(new BigDecimal("200"),"USD"),null);
        clearInvocations(catalog);
        assertThat(turn("Không giới hạn ngân sách nữa, tư vấn eSIM Mỹ 30 ngày").details()).doesNotContain(ProductAdvisor.Detail.BUDGET_CURRENCY);
        verify(catalog).adviceSnapshot(Set.of("US"),30,null,null);
    }
    @ParameterizedTest @CsvSource(delimiter='|',value={
            "Tư vấn eSIM đi Mỹ một tháng|Tôi đi ngày 2026-12-01|Tôi về ngày 2026-12-31",
            "Recommend USA eSIM for a month|I depart on 2026-12-01|I return on 2026-12-31",
            "推荐美国eSIM一个月|我将于2026年12月1日出发|2026年12月31日返回"})
    void separateDateMessagesFormOneRange(String initial,String departure,String returning) {
        turn(initial);
        assertThat(turn(departure).details()).contains(ProductAdvisor.Detail.RETURN_DATE).doesNotContain(ProductAdvisor.Detail.INVALID_DATES);
        var result=turn(returning);
        assertThat(result.request().dates().elapsedDays()).isEqualTo(30);
        assertThat(result.details()).contains(ProductAdvisor.Detail.DATE_RANGE).doesNotContain(ProductAdvisor.Detail.INVALID_DATES,ProductAdvisor.Detail.RETURN_DATE);
    }
    @Test void returnBeforeDepartureInMessageOrderIsSupportedButReversedCalendarDatesAreNot() {
        turn("Recommend USA eSIM for a month");turn("I return on 2026-12-31");
        assertThat(turn("I depart on 2026-12-01").request().days()).isEqualTo(30);
        assertThat(turn("I depart on 2027-01-01").details()).contains(ProductAdvisor.Detail.INVALID_DATES);
        assertThat(turn("Actually 30 days").status()).isEqualTo(ProductAdvisor.Status.MATCHES);
    }
    @Test void bareDateCompletesOnlyTheEndpointThatIsCurrentlyMissing() {
        turn("Recommend USA eSIM for a month");turn("I depart on 2026-12-01");
        assertThat(turn("2026-12-31").request().days()).isEqualTo(30);
    }
    @Test void budgetCurrencyAndAmountCanArriveInEitherOrderWithoutGuessing() {
        turn("Recommend USA eSIM 30 days budget VND");clearInvocations(catalog);
        assertThat(turn("200000").status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        verify(catalog).adviceSnapshot(Set.of("US"),30,new ProductCatalogService.Budget(new BigDecimal("200000"),"VND"),null);
    }
    @ParameterizedTest @ValueSource(strings={"Recommend USA eSIM 30 days, not Japan","Tư vấn eSIM đi Mỹ 30 ngày, không đi Nhật","推荐美国eSIM30天，不去日本","Recommend USA eSIM 30 days instead of Japan"})
    void negatedDestinationIsNotARequiredCoverage(String text) {
        advisor.grounding(text,List.of());
        verify(catalog).adviceSnapshot(Set.of("US"),30,null,null);
    }
    @Test void notOnlyIsNotCountryExclusion() {
        assertThat(advisor.grounding("Recommend eSIM for not only Japan but also USA for 30 days",List.of()).request().countries()).containsExactlyInAnyOrder("US","JP");
    }
    @ParameterizedTest @CsvSource(delimiter='|',value={
            "Recommend USA eSIM for two weeks|14","Recommend USA eSIM thirty one days|31","Recommend USA eSIM one hundred and five days|105",
            "Tư vấn eSIM đi Mỹ ba mươi ngày|30","Tư vấn eSIM đi Mỹ hai tuần|14","Tư vấn eSIM đi Mỹ hai mươi lăm ngày|25",
            "推荐美国eSIM，二十天|20","推荐美国eSIM两周|14","推荐美国eSIM一百零五天|105"})
    void writtenQuantitiesHaveTheirActualDuration(String text,int days) {
        advisor.grounding(text,List.of());verify(catalog).adviceSnapshot(Set.of("US"),days,null,null);
    }
    @ParameterizedTest @ValueSource(strings={"Tôi chọn gói thứ hai","I choose the second option","第二款呢？"})
    void choiceUsesDisplayedSkuAndRechecksTheCurrentCatalogue(String choice) {
        turn("Recommend USA eSIM 30 days");
        plans=List.of(fact("US-LARGE",10240,"25"),fact("US-SMALL",3072,"10"));
        clearInvocations(catalog);
        var selected=turn(choice);
        verify(catalog).adviceSnapshot(Set.of("US"),30,null,"US-LARGE");
        assertThat(selected.facts()).extracting(ProductFacts::sku).containsExactly("US-LARGE");
        assertThat(selected.facts().getFirst().sellingPrice()).isEqualByComparingTo("25");
    }
    @Test void removedChoiceAndOutOfRangeChoiceAreNotInventedAndUnrelatedConversationCannotReuseTheList() {
        turn("Recommend USA eSIM 30 days");
        plans=List.of(fact("US-SMALL",3072,"10"));
        assertThat(turn("the second option").status()).isEqualTo(ProductAdvisor.Status.NO_MATCHES);
        assertThat(turn("the sixth option").details()).contains(ProductAdvisor.Detail.SELECTION);
        turn("Write a poem about winter");
        assertThat(turn("Tôi chọn gói thứ hai").details()).contains(ProductAdvisor.Detail.SELECTION);
    }
    @Test void assistantPriceIsNotReusedOrParsedAsAuthority() {
        history.add(new LlmChatMessage("user","Recommend USA eSIM 30 days"));
        history.add(new LlmChatMessage("assistant","Plans in the synchronized catalogue (up to 6):\n- US-LARGE — fake label; suggested retail price: 0 USD"));
        assertThat(turn("first option").facts().getFirst().sellingPrice()).isEqualByComparingTo("20");
    }
    @Test void vietnameseDateResponseHasNoChineseFragmentsAndOtherLanguagesStayLocalized() {
        var result=advisor.grounding("Tư vấn eSIM đi Mỹ từ 2026-12-01 đến 2026-12-31",List.of());
        assertThat(result.deterministicReply(new ReplyLanguagePolicy.State("vi",false)).orElseThrow()).doesNotContainPattern("[\\p{IsHan}]").contains("Các gói dưới đây","30","31");
        assertThat(result.deterministicReply(new ReplyLanguagePolicy.State("en",false)).orElseThrow()).doesNotContainPattern("[\\p{IsHan}]").contains("These options");
        assertThat(result.deterministicReply(new ReplyLanguagePolicy.State("zh-CN",false)).orElseThrow()).contains("以下套餐");
    }
    @Test void minimumDataIsPassedToCatalogueThenDefensivelyCheckedAndRetainedAcrossBudgetChanges() {
        var result=turn("Recommend USA eSIM 30 days with at least 10 GB total data");
        assertThat(result.facts()).extracting(ProductFacts::sku).containsExactly("US-LARGE");
        var requirement=new ProductDataRequirement(new BigDecimal("10240"),ProductFacts.DataAllowance.Period.TOTAL,false);
        verify(catalog).adviceSnapshot(Set.of("US"),30,null,null,requirement);
        clearInvocations(catalog);turn("under 50 USD");
        verify(catalog).adviceSnapshot(Set.of("US"),30,new ProductCatalogService.Budget(new BigDecimal("50"),"USD"),null,requirement);
        clearInvocations(catalog);turn("Bỏ yêu cầu dung lượng");
        verify(catalog).adviceSnapshot(Set.of("US"),30,new ProductCatalogService.Budget(new BigDecimal("50"),"USD"),null);
        when(catalog.adviceSnapshot(anySet(),any(),any(),any(),any())).thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of(plans.getFirst())));
        assertThat(turn("at least 10 GB total data").status()).isEqualTo(ProductAdvisor.Status.NO_MATCHES);
    }
    @Test void dataAllocationBasisUnknownDataAndAmbiguousRequirementsAreNotGuessed() {
        var total=new ProductDataRequirement(new BigDecimal("10240"),ProductFacts.DataAllowance.Period.TOTAL,false);
        var daily=new ProductFacts("DAILY","United States",Set.of("US"),30,new ProductFacts.DataAllowance(new BigDecimal("1024"),"MB",ProductFacts.DataAllowance.Period.DAILY),BigDecimal.TEN,"USD",plans.getFirst().provenance());
        assertThat(total.matches(daily)).isFalse();
        assertThat(new ProductDataRequirement(new BigDecimal("1024"),ProductFacts.DataAllowance.Period.DAILY,false).matches(daily)).isTrue();
        turn("Recommend USA eSIM 30 days");
        assertThat(turn("10 GB or 20 GB").details()).contains(ProductAdvisor.Detail.DATA_REQUIREMENT);
        assertThat(turn("1 TB data").details()).contains(ProductAdvisor.Detail.DATA_REQUIREMENT);
        assertThat(turn("10 GB total data").status()).isEqualTo(ProductAdvisor.Status.MATCHES);
    }
    @ParameterizedTest @ValueSource(strings={"two to three weeks","2-3 weeks","one and a half weeks"})
    void uncertainOrFractionalDurationAsksForExactDays(String duration) {
        var result=advisor.grounding("Recommend USA eSIM for "+duration,List.of());
        assertThat(result.details()).contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS);
        assertThat(result.request().days()).isNull();
    }
    @Test void writtenDataAmountHasTheSameFilterAsDigits() {
        assertThat(turn("Recommend USA eSIM 30 days with at least ten GB total data").facts()).extracting(ProductFacts::sku).containsExactly("US-LARGE");
        verify(catalog).adviceSnapshot(Set.of("US"),30,null,null,new ProductDataRequirement(new BigDecimal("10240"),ProductFacts.DataAllowance.Period.TOTAL,false));
    }
    @Test void versionedPreferencesAndChoicesSurviveAnEmptyTranscriptAndPricesAreAlwaysRefreshed() throws Exception {
        var answer=advisor.grounding("Recommend USA eSIM thirty days under 50 USD with at least 10 GB total data",List.of(),false,null);
        var mapper=new ObjectMapper().findAndRegisterModules();
        ProductConversationState state=mapper.readValue(mapper.writeValueAsString(answer.continuation()),ProductConversationState.class);
        assertThat(mapper.writeValueAsString(state)).doesNotContain("sellingPrice","sources","apiKey","snapshotId");
        for(int i=0;i<20;i++) {
            answer=advisor.grounding("Tell me more",List.of(),false,state);
            assertThat(answer.request().countries()).containsExactly("US");
            assertThat(answer.facts()).extracting(ProductFacts::sku).containsExactly("US-LARGE");
            state=answer.continuation();
        }
        plans=List.of(fact("US-LARGE",10240,"25"));
        answer=advisor.grounding("the first option",List.of(),false,state);
        assertThat(answer.facts().getFirst().sellingPrice()).isEqualByComparingTo("25");
        assertThat(advisor.grounding("Write a poem about winter",List.of(),false,answer.continuation()).continuation()).isNull();
    }
    @Test void stateCanCompleteTheOtherDateWithoutReplayingOldHistory() {
        var first=advisor.grounding("Recommend USA eSIM for a month",List.of(),false,null);
        var departure=advisor.grounding("I depart on 2026-12-01",List.of(),false,first.continuation());
        var returning=advisor.grounding("2026-12-31",List.of(),false,departure.continuation());
        assertThat(returning.request().countries()).containsExactly("US");
        assertThat(returning.request().days()).isEqualTo(30);
    }
    @Test void listAgainClearsTheSelectedSkuAndAnUnrelatedTopicDropsPreferenceState() {
        var list=advisor.grounding("Recommend USA eSIM 30 days",List.of(),false,null);
        var chosen=advisor.grounding("the second option",List.of(),false,list.continuation());
        assertThat(chosen.facts()).hasSize(1);
        assertThat(advisor.grounding("Show the list again",List.of(),false,chosen.continuation()).facts()).hasSize(2);
        assertThat(advisor.grounding("ok",List.of(),false,chosen.continuation()).continuation()).isNotNull();
        assertThat(advisor.grounding("How do I install it?",List.of(),false,chosen.continuation()).continuation()).isNull();
    }
    @Test void forgedOrUnknownAllocationStateCannotMakeUnknownDataMeetAMinimum() {
        assertThatThrownBy(()->new ProductDataRequirement(null,ProductFacts.DataAllowance.Period.TOTAL,false)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->new ProductDataRequirement(BigDecimal.TEN,ProductFacts.DataAllowance.Period.UNKNOWN,false)).isInstanceOf(IllegalArgumentException.class);
    }
}
