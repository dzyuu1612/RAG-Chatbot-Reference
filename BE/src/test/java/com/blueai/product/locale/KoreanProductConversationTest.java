package com.blueai.product.locale;

import com.blueai.rag.chat.locale.OutputLanguageAssessment;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductDataRequirement;
import com.blueai.product.model.ProductFacts;
import com.blueai.rag.chat.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class KoreanProductConversationTest {
    final ProductCatalogService catalog=mock(ProductCatalogService.class);
    final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    final ProductAdvisor advisor=new ProductAdvisor(catalog,mapper);
    final ReplyLanguagePolicy.State language=new ReplyLanguagePolicy.State("ko-KR",false);
    final List<LlmChatMessage> history=new ArrayList<>();
    List<ProductFacts> plans;
    ProductFacts fact(String sku,int days,int mb,String price) {
        return new ProductFacts(sku,"United States - Vietnamese source name",Set.of("US"),days,
                new ProductFacts.DataAllowance(BigDecimal.valueOf(mb),"MB",ProductFacts.DataAllowance.Period.TOTAL),
                new BigDecimal(price),"USD",new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1","SANDBOX","one",Instant.now()));
    }
    @BeforeEach void setup() {
        plans=List.of(fact("US-SMALL",30,3072,"10"),fact("US-LARGE",30,10240,"20"));
        when(catalog.integrationConfigured()).thenReturn(true);when(catalog.publicAdviceEnabled()).thenReturn(true);
        when(catalog.adviceSnapshot(anySet(),nullable(Integer.class),nullable(ProductCatalogService.Budget.class),nullable(String.class)))
                .thenAnswer(c->snapshot(c.getArgument(0),c.getArgument(1),c.getArgument(2),c.getArgument(3),null));
        when(catalog.adviceSnapshot(anySet(),nullable(Integer.class),nullable(ProductCatalogService.Budget.class),nullable(String.class),any(ProductDataRequirement.class)))
                .thenAnswer(c->snapshot(c.getArgument(0),c.getArgument(1),c.getArgument(2),c.getArgument(3),c.getArgument(4)));
    }
    ProductCatalogService.AdviceSnapshot snapshot(Set<String> countries,Integer days,ProductCatalogService.Budget budget,String sku,ProductDataRequirement data) {
        var compatible=plans.stream().filter(f->f.countryCodes().containsAll(countries))
                .filter(f->budget==null||budget.currencyCode().equals(f.currencyCode())&&f.sellingPrice().compareTo(budget.amount())<=0)
                .filter(f->sku==null||sku.equals(f.sku())).filter(f->data==null||data.matches(f)).toList();
        var found=compatible.stream().filter(f->days==null||f.validityDays()>=days).toList();
        return new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,found,
                found.isEmpty()&&days!=null&&sku==null?compatible.stream().filter(f->f.validityDays()<days).toList():List.of());
    }
    ProductAdvisor.Grounding turn(String text) {
        var result=advisor.grounding(text,history);
        history.add(new LlmChatMessage("user",text));
        result.deterministicReply(language).ifPresent(reply->history.add(new LlmChatMessage("assistant",reply)));
        return result;
    }
    @ParameterizedTest @CsvSource(delimiter='|',value={"30일|30","삼십 일|30","삼십일 일|31","서른 날|30","두 주|14","일주일|7","한 주|7","이틀|2","열흘|10"})
    void koreanCountsHaveTheirActualDuration(String duration,int days) {
        var answer=advisor.grounding("미국 여행용 eSIM을 "+duration+" 동안 추천해 주세요.",List.of());
        assertThat(answer.request().days()).as(duration).isEqualTo(days);
        assertThat(answer.request().countries()).containsExactly("US");
    }
    @Test void calendarMonthAsksForExactDaysRatherThanClaimingItIsThirtyDays() {
        var result=turn("미국에서 한 달 동안 사용할 eSIM을 추천해 주세요.");
        assertThat(result.details()).contains(ProductAdvisor.Detail.CALENDAR_MONTH);
        assertThat(result.deterministicReply(language).orElseThrow()).contains("30","31","출발일");
        var clarified=turn("그럼 30일로 찾아 주세요.");
        assertThat(clarified.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(clarified.request().countries()).containsExactly("US");
    }
    @Test void unsupportedThirtyOneDayRequirementIsExplainedAndThirtyDayCorrectionWorks() {
        var answer=turn("미국 eSIM 31일 동안 최소 총 10GB를 추천해 주세요.");
        assertThat(answer.details()).contains(ProductAdvisor.Detail.SHORTER_VALIDITY);
        String reply=answer.deterministicReply(language).orElseThrow();
        assertThat(reply).contains("미국","30","31","단일 상품","충족할 수 없습니다").doesNotContain("LLM_","Lỗi","Vietnamese source name");
        var corrected=turn("그럼 30일로 찾아 주세요.");
        assertThat(corrected.facts()).extracting(ProductFacts::sku).containsExactly("US-LARGE");
    }
    @ParameterizedTest @ValueSource(strings={"미국 eSIM 30일 추천해 주세요. 일본 말고 미국으로 갑니다.","일본이 아니라 미국 eSIM 30일을 추천해 주세요.","일본 대신 미국 eSIM 30일 추천해 주세요.","미국 eSIM 30일 추천해 주세요. 일본에는 가지 않아요."})
    void negatedKoreanDestinationDoesNotConstrainCoverage(String question) {
        assertThat(advisor.grounding(question,List.of()).request().countries()).containsExactly("US");
    }
    @Test void separateDepartureReturnAndBareEndpointKeepDestinationAndData() {
        turn("미국 eSIM 한 달 총 10GB 추천해 주세요.");
        assertThat(turn("2026년 12월 1일 출발합니다.").details()).contains(ProductAdvisor.Detail.RETURN_DATE);
        var range=turn("2026년 12월 31일 귀국합니다.");
        assertThat(range.request().dates().elapsedDays()).isEqualTo(30);
        assertThat(range.request().dates().inclusiveDays()).isEqualTo(31);
        assertThat(range.request().countries()).containsExactly("US");
        assertThat(range.deterministicReply(language).orElseThrow()).contains("30","31","확인");
        assertThat(turn("30일만 사용할게요.").facts()).extracting(ProductFacts::sku).containsExactly("US-LARGE");
    }
    @ParameterizedTest @ValueSource(strings={"2026년 2월 30일 출발합니다.","12월 1일 출발합니다.","2026년 12월 31일부터 2026년 12월 1일까지 여행합니다."})
    void invalidPartialAndReversedDatesAreClarified(String dates) {
        turn("미국 여행용 eSIM 한 달 추천해 주세요.");
        assertThat(turn(dates).details()).contains(ProductAdvisor.Detail.INVALID_DATES);
    }
    @Test void missingCurrencyCanBeCompletedAndBudgetRemovedWithoutDroppingOtherPreferences() {
        assertThat(turn("미국 eSIM 30일 예산은 200").details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
        clearInvocations(catalog);turn("USD");
        verify(catalog).adviceSnapshot(Set.of("US"),30,new ProductCatalogService.Budget(new BigDecimal("200"),"USD"),null);
        clearInvocations(catalog);turn("예산 제한은 없어요.");
        verify(catalog).adviceSnapshot(Set.of("US"),30,null,null);
    }
    @Test void koreanWonIsExplicitlyKrwAndNeverConvertedToTheSuppliersUsd() throws Exception {
        var answer=turn("미국 eSIM 30일 예산은 20만 원이에요.");
        assertThat(answer.continuation().budgetAmount()).isEqualTo("200000");
        assertThat(answer.continuation().budgetCurrency()).isEqualTo("KRW");
        assertThat(answer.facts()).isEmpty();
        assertThat(answer.status()).isEqualTo(ProductAdvisor.Status.NO_MATCHES);
        try(var factory=Validation.buildDefaultValidatorFactory()){
            assertThat(factory.getValidator().validate(answer.continuation())).isEmpty();
        }
    }

    @ParameterizedTest @ValueSource(strings={"로 추천해 주세요.","로 추천해주세요.","이하로 추천해 주세요.","이내로 찾아 주세요.","로 알려 주세요.","예요.","으로 부탁드립니다."})
    void explicitBudgetWithKoreanRequestEndingKeepsCurrencyAndOtherConstraints(String ending) {
        var result=turn("안녕하세요. 미국 여행용 eSIM을 31일 동안 쓰고 싶어요. 총 10GB 이상, 예산 300000 VND"+ending);
        assertThat(result.details()).doesNotContain(ProductAdvisor.Detail.BUDGET_CURRENCY);
        assertThat(result.continuation().budgetAmount()).isEqualTo("300000");
        assertThat(result.continuation().budgetCurrency()).isEqualTo("VND");
        assertThat(result.request().countries()).containsExactly("US");
        assertThat(result.request().days()).isEqualTo(31);
        verify(catalog).adviceSnapshot(eq(Set.of("US")),eq(31),eq(new ProductCatalogService.Budget(new BigDecimal("300000"),"VND")),isNull(),any(ProductDataRequirement.class));
    }

    @ParameterizedTest @ValueSource(strings={"VND로","VND로 해 주세요.","USD으로 해주세요."})
    void currencyClarificationAcceptsBoundedKoreanParticles(String reply) {
        turn("미국 eSIM 30일 예산은 200");
        var result=turn(reply);
        assertThat(result.details()).doesNotContain(ProductAdvisor.Detail.BUDGET_CURRENCY);
        assertThat(result.continuation().budgetAmount()).isEqualTo("200");
        assertThat(result.continuation().budgetCurrency()).isEqualTo(reply.startsWith("VND")?"VND":"USD");
    }

    @Test void unknownTextAfterBudgetStillAsksRatherThanDiscardingPossibleConstraints() {
        assertThat(turn("미국 eSIM 30일 예산은 300000 VND 알수없는조건").details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
    }
    @Test void ordinalUsesPreviouslyDisplayedSkuAndRevalidatesCurrentPriceAfterTranscriptTrimming() throws Exception {
        var answer=advisor.grounding("미국 여행용 eSIM 30일 추천해 주세요.",List.of(),false,null);
        var saved=mapper.readValue(mapper.writeValueAsString(answer.continuation()),ProductConversationState.class);
        plans=List.of(fact("US-LARGE",30,10240,"25"),fact("US-SMALL",30,3072,"10"));
        var chosen=advisor.grounding("두 번째 상품을 자세히 알려 주세요.",List.of(),false,saved);
        assertThat(chosen.facts()).extracting(ProductFacts::sku).containsExactly("US-LARGE");
        assertThat(chosen.facts().getFirst().sellingPrice()).isEqualByComparingTo("25");
        assertThat(mapper.writeValueAsString(saved)).doesNotContain("sellingPrice","apiKey","sources");
        String reply=chosen.deterministicReply(language).orElseThrow();
        assertThat(reply).contains("미국","25 USD","30일").doesNotContain("Vietnamese source name","Ngày","[S1]");
    }
    @Test void historyOnlyOrdinalAndWithdrawnOptionNeverUseAStalePrice() {
        turn("미국 eSIM 30일 추천해 주세요.");
        assertThat(turn("두 번째 상품").facts()).extracting(ProductFacts::sku).containsExactly("US-LARGE");
        plans=List.of(fact("US-SMALL",30,3072,"10"));
        assertThat(turn("첫 번째 상품").facts()).extracting(ProductFacts::sku).containsExactly("US-SMALL");
        assertThat(turn("두 번째 상품").status()).isEqualTo(ProductAdvisor.Status.NO_MATCHES);
        assertThat(turn("여섯 번째 상품").details()).contains(ProductAdvisor.Detail.SELECTION);
    }
    @Test void dailyTotalUnlimitedAndDataRemovalDoNotGetConflated() {
        assertThat(turn("미국 eSIM 30일 최소 총 10 GB 추천해 주세요.").facts()).extracting(ProductFacts::sku).containsExactly("US-LARGE");
        var daily=turn("매일 1 GB가 필요해요.");
        assertThat(daily.continuation().data().period()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);
        assertThat(daily.facts()).isEmpty();
        assertThat(turn("데이터 조건은 없어요.").facts()).extracting(ProductFacts::sku).containsExactly("US-SMALL","US-LARGE");
        assertThat(turn("무제한 데이터가 필요해요.").continuation().data().unlimited()).isTrue();
    }
    @ParameterizedTest @ValueSource(strings={"2~3주","두 주 반","2주에서 3주"})
    void ambiguousOrFractionalDurationsAskInsteadOfSilentlyChoosing(String duration) {
        assertThat(turn("미국 eSIM "+duration+" 추천해 주세요.").details()).contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS);
    }
    @Test void pureInstallationDoesNotCallTheProductCatalogueAndLeavesTheSalesState() {
        turn("미국 eSIM 30일 추천해 주세요.");clearInvocations(catalog);
        var support=turn("iPhone에서 eSIM을 어떻게 설치하나요?");
        assertThat(support.status()).isEqualTo(ProductAdvisor.Status.NONE);
        assertThat(support.continuation()).isNull();verifyNoInteractions(catalog);
    }
    @Test void mixedSalesAndInstallationReturnsVerifiedPlansAndAsksDeviceDetails() {
        String reply=turn("미국 eSIM 30일 추천해 주시고 설치 방법도 알려 주세요.").deterministicReply(language).orElseThrow();
        assertThat(reply).contains("US-LARGE","휴대전화 모델");
    }
    @Test void languageBundlesHaveEveryReplyKeyAndNoFallbackToForeignProse() {
        var base=ResourceBundle.getBundle("com.blueai.product.labels",Locale.US);
        for(String code:List.of("vi","en","zh-CN","ko-KR","ja-JP"))for(String key:base.keySet())
            assertThat(ProductLabels.label(code,key)).as(code+":"+key).isNotBlank();
        for(var status:List.of(ProductAdvisor.Status.UNAVAILABLE,ProductAdvisor.Status.STALE,ProductAdvisor.Status.NO_MATCHES)) {
            String reply=new ProductAdvisor.Grounding("",List.of(),status,List.of(),Set.of()).deterministicReply(language).orElseThrow();
            assertThat(OutputLanguageAssessment.assess(reply,language,List.of())).isEqualTo(OutputLanguageAssessment.Result.MATCH);
        }
    }
    @Test void requestedLanguageNeverFallsBackToTheHostMachinesDefaultLocale() {
        Locale previous=Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("vi-VN"));ResourceBundle.clearCache();
            assertThat(ProductLabels.label("en","reply.list")).startsWith("Plans in");
            assertThat(ProductLabels.label("ko-KR","reply.list")).startsWith("동기화된");
        } finally {Locale.setDefault(previous);ResourceBundle.clearCache();}
    }
}
