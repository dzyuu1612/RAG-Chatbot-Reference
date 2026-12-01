package com.blueai.product;

import com.blueai.rag.chat.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ProductSalesQualificationTest {
    final ProductCatalogService catalog=mock(ProductCatalogService.class);
    final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    final ProductAdvisor advisor=new ProductAdvisor(catalog,mapper);
    ProductConversationState state;
    ProductFacts plan(int index){return new ProductFacts("TW-"+index,"Taiwan plan",Set.of("TW"),30,null,BigDecimal.valueOf(100+index),"VND",
            new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1","SANDBOX","qualification",Instant.now()));}
    @BeforeEach void setup() {
        when(catalog.integrationConfigured()).thenReturn(true);when(catalog.publicAdviceEnabled()).thenReturn(true);
        when(catalog.adviceSnapshot(anySet(),any(),any(),any())).thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,Stream.iterate(1,i->i+1).limit(6).map(this::plan).toList()));
        when(catalog.browseSnapshot(anySet(),any(),any(),any(),any(),anyInt())).thenAnswer(call->new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,
                (int)call.getArgument(5)==0?Stream.iterate(1,i->i+1).limit(7).map(this::plan).toList():List.of(plan(7),plan(8))));
    }
    ProductAdvisor.Grounding turn(String text)throws Exception {
        var answer=advisor.grounding(text,List.of(),false,state);
        state=answer.continuation()==null?null:mapper.readValue(mapper.writeValueAsString(answer.continuation()),ProductConversationState.class);
        return answer;
    }
    static Stream<Arguments> languages(){return Stream.of(
            Arguments.of("vi","Tôi muốn mua eSIM","Đài Loan","7"),
            Arguments.of("en","I want to buy an eSIM","Taiwan","seven"),
            Arguments.of("zh-CN","我想购买eSIM","台湾","七"),
            Arguments.of("ko-KR","eSIM 구매하고 싶어요","대만","칠"),
            Arguments.of("ja-JP","eSIMを購入したいです","台湾","７"));}
    @ParameterizedTest @MethodSource("languages")
    void destinationThenDurationIsRequiredAcrossAllLanguages(String language,String opening,String country,String days)throws Exception {
        var first=turn(opening);assertThat(first.details()).contains(ProductAdvisor.Detail.COUNTRY);
        assertThat(first.facts()).isEmpty();assertThat(state.flow().awaiting()).isEqualTo(ProductSalesFlow.Slot.COUNTRY);
        var second=turn(country);assertThat(second.details()).contains(ProductAdvisor.Detail.DAYS);
        assertThat(second.facts()).isEmpty();assertThat(state.flow().awaiting()).isEqualTo(ProductSalesFlow.Slot.DAYS);
        verify(catalog,never()).adviceSnapshot(anySet(),any(),any(),any());
        var last=turn(days);assertThat(last.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(last.request().countries()).containsExactly("TW");assertThat(last.request().days()).isEqualTo(7);
        assertThat(last.facts()).hasSize(3);assertThat(state.displayedSkus()).hasSize(3);
        assertThat(last.deterministicReply(new ReplyLanguagePolicy.State(language,false)).orElseThrow()).doesNotContain("[S1]","LLM_RESPONSE");
        verify(catalog).adviceSnapshot(Set.of("TW"),7,null,null);
    }
    @ParameterizedTest @ValueSource(strings={"Có những gói eSIM Đài Loan nào?","Which eSIM plans for Taiwan?","台湾有哪些eSIM套餐？","대만 eSIM 요금제 알려주세요","台湾のeSIMプランを教えてください"})
    void askingForOptionsDoesNotBecomeAnUnfilteredCatalogue(String question)throws Exception {
        var answer=turn(question);assertThat(answer.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(answer.details()).contains(ProductAdvisor.Detail.DAYS);assertThat(answer.facts()).isEmpty();
    }
    @ParameterizedTest @ValueSource(strings={"Mình cần mua eSIM","Mình muốn dùng eSIM","I need an eSIM","I'm looking for an eSIM","我需要eSIM","我想买eSIM","eSIM이 필요해요","eSIM 사고 싶어요","eSIMが欲しいです","eSIMを探しています"})
    void naturalPurchaseRequestsStartQualificationInsteadOfFallingThroughToTheModel(String question)throws Exception {
        var answer=turn(question);assertThat(answer.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(answer.details()).contains(ProductAdvisor.Detail.COUNTRY);assertThat(answer.facts()).isEmpty();
    }
    @Test void confirmationCombinedWithCatalogueRequestNeverLosesTheCandidate()throws Exception {
        turn("đi Đài");var answer=turn("đúng rồi, xem tất cả gói eSIM");
        assertThat(answer.status()).isEqualTo(ProductAdvisor.Status.MATCHES);assertThat(answer.request().countries()).containsExactly("TW");
    }
    @ParameterizedTest @ValueSource(strings={"Đổi sang 10 ngày","Change to 10 days","换到10天","10일로 변경해 주세요","10日間に変更します"})
    void changingDurationNeverBecomesAChangeOfDestination(String question)throws Exception {
        turn("Tư vấn eSIM Đài Loan 7 ngày");var answer=turn(question);
        assertThat(answer.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(answer.request().countries()).containsExactly("TW");assertThat(answer.request().days()).isEqualTo(10);
        assertThat(answer.details()).doesNotContain(ProductAdvisor.Detail.DESTINATION_CHANGE);
    }
    @Test void colloquialTaiwanNeedsConfirmationAndRemembersSeparateDuration()throws Exception {
        turn("Tôi muốn mua eSIM");var candidate=turn("đi Đài");
        assertThat(candidate.details()).contains(ProductAdvisor.Detail.CONFIRM_COUNTRY);
        assertThat(candidate.deterministicReply(new ReplyLanguagePolicy.State("vi",false)).orElseThrow()).contains("Đài Loan");
        assertThat(candidate.facts()).isEmpty();var days=turn("7");assertThat(days.details()).contains(ProductAdvisor.Detail.CONFIRM_COUNTRY);
        verify(catalog,never()).adviceSnapshot(anySet(),any(),any(),any());
        var confirmed=turn("đúng rồi");assertThat(confirmed.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(confirmed.request().countries()).containsExactly("TW");assertThat(confirmed.request().days()).isEqualTo(7);
    }
    @Test void colloquialConfirmationCanIncludeDurationAndCanBeRejected()throws Exception {
        turn("đi Đài");var accepted=turn("đúng rồi, 7 ngày");assertThat(accepted.request().days()).isEqualTo(7);
        assertThat(accepted.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        state=null;turn("Tôi muốn mua eSIM");turn("Đài");var rejected=turn("không phải");
        assertThat(rejected.details()).contains(ProductAdvisor.Detail.COUNTRY);assertThat(state.flow().candidateCountry()).isNull();
        assertThat(turn("Nhật Bản 10 ngày").request().countries()).containsExactly("JP");
    }
    @Test void numberWhileWaitingForCountryNeverBecomesDurationOrResetsTheTrip()throws Exception {
        turn("Tôi muốn mua eSIM");var answer=turn("7");assertThat(answer.details()).contains(ProductAdvisor.Detail.COUNTRY);
        assertThat(state.durations()).isEmpty();assertThat(turn("Đài Loan").details()).contains(ProductAdvisor.Detail.DAYS);
    }
    @Test void explicitCatalogueIsPagedAndDurationRefinementReturnsToAdvice()throws Exception {
        var first=turn("Xem tất cả gói eSIM Đài Loan");assertThat(first.facts()).hasSize(6);
        assertThat(state.flow().hasMore()).isTrue();assertThat(state.flow().page()).isZero();
        var second=turn("trang tiếp");assertThat(second.facts()).extracting(ProductFacts::sku).containsExactly("TW-7","TW-8");
        assertThat(state.flow().page()).isEqualTo(1);assertThat(state.flow().hasMore()).isFalse();
        assertThat(turn("trang tiếp").details()).contains(ProductAdvisor.Detail.BROWSE_END);
        var advice=turn("7 ngày");assertThat(advice.status()).isEqualTo(ProductAdvisor.Status.MATCHES);assertThat(advice.facts()).hasSize(3);
    }
    @Test void availabilityConfirmsCoverageThenAsksDurationWithoutDumpingProducts()throws Exception {
        var answer=turn("Có eSIM đi Đài Loan không?");assertThat(answer.details()).contains(ProductAdvisor.Detail.COUNTRY_AVAILABLE);
        assertThat(answer.facts()).isEmpty();assertThat(answer.deterministicReply(new ReplyLanguagePolicy.State("vi",false)).orElseThrow()).contains("có gói","bao nhiêu ngày");
        assertThat(turn("7").status()).isEqualTo(ProductAdvisor.Status.MATCHES);
    }
    @ParameterizedTest @ValueSource(strings={"Có eSIM đi Đài Loan không?","Do you offer eSIM for Taiwan?","有没有台湾eSIM套餐？","대만 eSIM 요금제가 있나요?","台湾のeSIMプランはありますか？"})
    void availabilityIsSharedAcrossLanguages(String question)throws Exception {
        var answer=turn(question);assertThat(answer.details()).contains(ProductAdvisor.Detail.COUNTRY_AVAILABLE);
        assertThat(answer.facts()).isEmpty();assertThat(state.flow().awaiting()).isEqualTo(ProductSalesFlow.Slot.DAYS);
    }
    @ParameterizedTest @ValueSource(strings={"7 or 10","7 hoặc 10","7到10","7 또는 10","7か10","-7","99999","chưa rõ"})
    void unclearDurationRemainsAClarificationAndNeverInvokesTheModel(String reply)throws Exception {
        turn("Tôi muốn mua eSIM");turn("Đài Loan");var answer=turn(reply);
        assertThat(answer.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(answer.facts()).isEmpty();assertThat(answer.request().countries()).containsExactly("TW");
        assertThat(turn("7").status()).isEqualTo(ProductAdvisor.Status.MATCHES);
    }
    @Test void legacySavedStateCannotBypassDurationAndExactSkuStillWorks()throws Exception {
        state=new ProductConversationState(1,Set.of("TW"),List.of(),false,false,false,false,null,null,null,null,false,null,false,null,false,List.of());
        assertThat(turn("Đài Loan").details()).contains(ProductAdvisor.Detail.DAYS);
        var price=turn("Giá SKU: TW-1");assertThat(price.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        verify(catalog).adviceSnapshot(Set.of(),null,null,"TW-1");
    }
    @Test void supportAndUnrelatedQuestionsHaveDifferentContextSemantics()throws Exception {
        turn("Tôi muốn mua eSIM");turn("Đài Loan");
        assertThat(turn("How do I install my eSIM?").status()).isEqualTo(ProductAdvisor.Status.NONE);
        assertThat(turn("7").request().countries()).containsExactly("TW");
        assertThat(turn("Write a poem about winter").status()).isEqualTo(ProductAdvisor.Status.NONE);
        assertThat(turn("7").status()).isEqualTo(ProductAdvisor.Status.NONE);
    }
}
