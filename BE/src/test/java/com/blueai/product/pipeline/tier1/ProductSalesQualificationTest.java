package com.blueai.product.pipeline.tier1;

import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.pipeline.tier2.ProductHybridExtractor;
import com.blueai.product.model.ProductSalesFlow;
import com.blueai.product.model.ProductSalesRequirements;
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
    @ParameterizedTest @ValueSource(strings={"ok","okay","đồng ý","xác nhận","chính xác","được","được rồi","ừ","yep","sure","confirm","可以","行","没问题","確認","オッケー","오케이","맞습니다","동의"})
    void expandedConfirmationsConfirmTaiwanAndPreserveTripContext(String confirmation)throws Exception {
        turn("Tôi muốn mua eSIM");turn("đi Đài");
        var confirmed=turn(confirmation);
        assertThat(confirmed.details()).contains(ProductAdvisor.Detail.DAYS).doesNotContain(ProductAdvisor.Detail.CONFIRM_COUNTRY);
        assertThat(confirmed.request().countries()).containsExactly("TW");
        assertThat(turn("7").status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        var ack=turn(confirmation);
        assertThat(ack.status()).isEqualTo(ProductAdvisor.Status.NONE);
        assertThat(state).isNotNull();
        assertThat(state.countries()).containsExactly("TW");
        assertThat(state.displayedSkus()).hasSize(3);
    }
    @ParameterizedTest @ValueSource(strings={"u.s.","行程共7天","예산 200000","네덜란드"})
    void nonYesWordsNeverFalseMatchConfirmation(String input) {
        assertThat(ProductSalesFlow.yes(ProductCatalogService.normalize(input))).isFalse();
    }
    @ParameterizedTest @ValueSource(strings={"Tôi muốn đổi sang 10 ngày giúp mình","Switch to 10 days for Taiwan","10日間に変更したいです","10일로 변경해 주세요"})
    void naturalDurationRevisionPreservesCountry(String revision)throws Exception {
        turn("Tư vấn eSIM Đài Loan 7 ngày");
        var answer=turn(revision);
        assertThat(answer.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(answer.request().countries()).containsExactly("TW");
        assertThat(answer.request().days()).isEqualTo(10);
        assertThat(answer.details()).doesNotContain(ProductAdvisor.Detail.DESTINATION_CHANGE);
    }
    @Test void switchingToOneMonthPreservesCountryAndAsksCalendarMonth()throws Exception {
        turn("Tư vấn eSIM Đài Loan 7 ngày");
        var month=turn("Đổi sang 1 tháng");
        assertThat(month.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(month.details()).contains(ProductAdvisor.Detail.CALENDAR_MONTH).doesNotContain(ProductAdvisor.Detail.DESTINATION_CHANGE);
        assertThat(month.request().countries()).containsExactly("TW");
    }
    @ParameterizedTest @CsvSource(delimiter='|',value={
            "Nhật|JP","Hàn|KR","Thái|TH","Trung|CN","Sing|SG","UK|GB","Úc|AU","Mỹ|US","my|US","nhat|JP","han|KR","thai|TH","trung|CN","sing|SG","uk|GB","uc|AU"})
    void shorthandCountriesResolveInCountrySlotAndSalesContext(String input,String expectedCode)throws Exception {
        turn("Tôi muốn mua eSIM");
        var countryTurn=turn(input);
        assertThat(countryTurn.request().countries()).containsExactly(expectedCode);
        assertThat(countryTurn.details()).contains(ProductAdvisor.Detail.DAYS);
        state=null;
        var singleTurn=turn("Tư vấn eSIM "+input+" 7 ngày");
        assertThat(singleTurn.request().countries()).containsExactly(expectedCode);
        assertThat(singleTurn.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
    }
    @ParameterizedTest @ValueSource(strings={"gói rẻ nhất","thời hạn 7 ngày","thái độ phục vụ","trung tâm hỗ trợ","mỹ phẩm","ức chế","Recommend my eSIM 30 days","I like to sing"})
    void falseMatchTrapsNeverResolveAsShorthandCountries(String text)throws Exception {
        turn("Tư vấn eSIM Đài Loan 7 ngày");
        var result=advisor.grounding(text,List.of(),false,null);
        assertThat(result.request().countries()).isEmpty();
    }
    @ParameterizedTest @ValueSource(strings={
            "ORDER ID IN IT NO TO TV OR AS AT BY DO IS ME MY SO",
            "How many GB do I need for my eSIM?",
            "tổng GB mỗi ngày là bao nhiêu?"})
    void commonUppercaseWordsAndStandaloneGbNeverMatchIsoCountries(String text) {
        var result=advisor.grounding("Tư vấn eSIM "+text,List.of(),false,null);
        assertThat(result.request().countries()).isEmpty();
    }
    @Test void nfkcAndDiacriticsDoNotShiftNegationOffsetsAndCountryContextAllowsGb() {
        var nfkc=advisor.grounding("ａｂｃｄｅｆｇ、日本ではなくUS eSIM 7 days",List.of());
        assertThat(nfkc.request().countries()).containsExactly("US");
        var gb=advisor.grounding("Recommend eSIM for GB 7 days",List.of());
        assertThat(gb.request().countries()).containsExactly("GB");
    }
    @Test void ordinalSelectionPreservesDisplayedListAndSupportsNaturalVietnameseOrdinals()throws Exception {
        when(catalog.adviceSnapshot(anySet(),any(),any(),eq("TW-1"))).thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of(plan(1))));
        when(catalog.adviceSnapshot(anySet(),any(),any(),eq("TW-2"))).thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of(plan(2))));
        var list=turn("Tư vấn eSIM Đài Loan 7 ngày");
        assertThat(list.facts()).extracting(ProductFacts::sku).containsExactly("TW-1","TW-2","TW-3");
        var second=turn("cái thứ hai");
        assertThat(second.facts()).extracting(ProductFacts::sku).containsExactly("TW-2");
        assertThat(state.displayedSkus()).containsExactly("TW-1","TW-2","TW-3");
        assertThat(turn("xem lại gói thứ nhất").facts()).extracting(ProductFacts::sku).containsExactly("TW-1");
        assertThat(turn("gói đầu").facts()).extracting(ProductFacts::sku).containsExactly("TW-1");
        assertThat(turn("gói đầu tiên").facts()).extracting(ProductFacts::sku).containsExactly("TW-1");
        assertThat(turn("số 2").facts()).extracting(ProductFacts::sku).containsExactly("TW-2");
        when(catalog.comparisonSnapshot(List.of("TW-1","TW-2"))).thenReturn(
                new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of(plan(1),plan(2))));
        assertThat(turn("so sánh hai gói đầu").facts()).extracting(ProductFacts::sku).containsExactly("TW-1","TW-2");
    }
    @ParameterizedTest @ValueSource(strings={
            "check thiết bị","kiểm tra thiết bị","eSIM bị lỗi","chuẩn bị đi du lịch",
            "SIM ảo","eSIM ảo","mặc áo khoác","giải pháp eSIM","phương pháp cài đặt",
            "biện pháp xử lý","pháp lý","đạo đức","Thủ Đức","lao động","Lào Cai",
            "ngã tư","thiên nga","tiếng Pháp","tiếng Đức","tiếng Nga","tiếng Bỉ",
            "gói Châu Mỹ","Bắc Mỹ","Nam Mỹ"})
    void vietnameseDiacriticSensitiveCountryTrapsNeverFalseMatch(String text)throws Exception {
        turn("Tư vấn eSIM Đài Loan 7 ngày");
        var fresh=advisor.grounding("Tư vấn eSIM "+text+" 7 ngày",List.of(),false,null);
        assertThat(fresh.request().countries()).isEmpty();
        var activeTurn=turn(text);
        assertThat(activeTurn.request().countries()).isEmpty();
    }
    @ParameterizedTest @CsvSource(delimiter='|',value={
            "đi Bỉ 7 ngày|BE","eSIM Bỉ 7 ngày|BE","Bỉ|BE",
            "đi Áo 7 ngày|AT","eSIM Áo 7 ngày|AT","Áo|AT",
            "đi Pháp 7 ngày|FR","Pháp|FR","eSIM Pháp 7 ngày|FR",
            "đi Đức 7 ngày|DE","Đức|DE","đi Lào 5 ngày|LA","Lào|LA",
            "đi Nga 7 ngày|RU","eSIM Nga 7 ngày|RU","Nga|RU",
            "đi Síp 7 ngày|CY","Síp|CY","đi Séc 7 ngày|CZ","Séc|CZ"})
    void legitimateVietnameseCountriesResolveAccurately(String input,String expectedCode)throws Exception {
        turn("Tôi muốn mua eSIM");
        var slotTurn=turn(input);
        assertThat(slotTurn.request().countries()).containsExactly(expectedCode);
        state=null;
        if (input.contains("ngày")) {
            var direct=turn(input.toLowerCase(Locale.ROOT).contains("esim") ? input : "Tư vấn eSIM " + input);
            assertThat(direct.request().countries()).containsExactly(expectedCode);
            assertThat(direct.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        }
    }
    @ParameterizedTest @ValueSource(strings={
            "02:50 PM","9 AM","DD/MM/YYYY","N/A","QA test","PR #27","check BE",
            "NG","VI","SD card","I/O","HR","DM","WF","YT"})
    void highCollisionTwoLetterCodesNeverMatchWithoutContext(String text) {
        var result=advisor.grounding("Tư vấn eSIM "+text,List.of(),false,null);
        assertThat(result.request().countries()).isEmpty();
    }
    @ParameterizedTest @ValueSource(strings={
            "check thiết bị","kiểm tra thiết bị","kiểm tra máy có hỗ trợ eSIM không",
            "check device compatibility","does my phone support eSIM","检查设备",
            "기기 호환 확인","対応機種確認"})
    void deviceCheckSupportQueriesRouteToRagEvenDuringActiveSalesTrip(String query)throws Exception {
        turn("Mình dùng máy Unlock đi nhật 7 ngày thì chọn gói nào");
        var support=turn(query);
        assertThat(support.status()).isEqualTo(ProductAdvisor.Status.NONE);
        assertThat(support.request().countries()).isEmpty();
    }
    @ParameterizedTest @ValueSource(strings={
            "Gói APAC B có gói 7 ngày không","Gói Châu Âu 7 ngày","Gói Đông Nam Á 10 ngày",
            "Global eSIM 7 days","Europe eSIM 15 days"})
    void regionalAndNamedBundlesNeverInheritPreviousCountry(String query)throws Exception {
        turn("Tư vấn eSIM Nhật Bản 7 ngày");
        clearInvocations(catalog);
        var regional=turn(query);
        assertThat(regional.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(regional.details()).contains(ProductAdvisor.Detail.COUNTRY);
        assertThat(regional.request().countries()).isEmpty();
        verify(catalog,never()).adviceSnapshot(eq(Set.of("JP")),any(),any(),any());
        var clarified=turn("Nhật Bản và Singapore");
        assertThat(clarified.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(clarified.request().countries()).containsExactlyInAnyOrder("JP","SG");
    }
    @Test void screenshotConversationReplayAvoidsStaleAndBelgiumHijackInBothCatalogStates()throws Exception {
        when(catalog.adviceSnapshot(eq(Set.of("JP")),eq(7),any(),any()))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.STALE,List.of()));
        var turn1=turn("Mình dùng máy Unlock đi nhật 7 ngày thì chọn gói nào");
        assertThat(turn1.status()).isEqualTo(ProductAdvisor.Status.STALE);
        assertThat(state.countries()).containsExactly("JP");
        clearInvocations(catalog);
        var turn2=turn("Gói APAC B có gói 7 ngày không");
        assertThat(turn2.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(turn2.details()).contains(ProductAdvisor.Detail.COUNTRY);
        assertThat(turn2.request().countries()).isEmpty();
        var turn3=turn("check thiết bị");
        assertThat(turn3.status()).isEqualTo(ProductAdvisor.Status.NONE);
        assertThat(turn3.request().countries()).isEmpty();
        var turn4=turn("muốn mua esim");
        assertThat(turn4.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(turn4.details()).contains(ProductAdvisor.Detail.COUNTRY);
        assertThat(turn4.request().countries()).isEmpty();
        verify(catalog,never()).adviceSnapshot(anySet(),any(),any(),any());
        state=null;
        turn("Tư vấn eSIM Nhật Bản 7 ngày");
        var freshReopen=turn("muốn mua esim");
        assertThat(freshReopen.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(freshReopen.details()).contains(ProductAdvisor.Detail.COUNTRY);
        assertThat(freshReopen.request().countries()).isEmpty();
    }
    @ParameterizedTest @CsvSource(delimiter='|',value={
            "esim Úc có không|AU","eSIM đi Úc có không?|AU",
            "eSIM Nhật có bán không|JP","gói eSIM Mỹ còn không|US"})
    void naturalVietnameseAvailabilityQuestionsAskDaysForTargetCountry(String question,String expectedCountry)throws Exception {
        var answer=turn(question);
        assertThat(answer.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(answer.details()).contains(ProductAdvisor.Detail.COUNTRY_AVAILABLE);
        assertThat(answer.request().countries()).containsExactly(expectedCountry);
        assertThat(state.flow().awaiting()).isEqualTo(ProductSalesFlow.Slot.DAYS);
    }
    @ParameterizedTest @ValueSource(strings={
            "esim có dùng được cho máy lock không ?",
            "esim có hỗ trợ nạp thêm không?"})
    void capabilityAndSupportQuestionsNeverTriggerAvailabilityFlow(String question) {
        assertThat(ProductSalesFlow.availability(ProductCatalogService.normalize(question))).isFalse();
    }

    @ParameterizedTest @CsvSource(delimiter='|',value={
            "Gói Đông Nam Á 10 ngày|Asia|ASIA-10",
            "Southeast Asia eSIM 10 days|Asia|ASIA-10",
            "东南亚eSIM 10天|Asia|ASIA-10",
            "동남아 eSIM 10일|Asia|ASIA-10",
            "東南アジアeSIM 10日|Asia|ASIA-10",
            "Gói Châu Á 10 ngày|Asia|ASIA-10",
            "Gói APAC 7 ngày|Asia|ASIA-10",
            "APAC 7 days|Asia|ASIA-10",
            "亚洲eSIM 10天|Asia|ASIA-10",
            "아시아 eSIM 10일|Asia|ASIA-10",
            "アジアeSIM 10日|Asia|ASIA-10",
            "eSIM toàn cầu 7 ngày|Global|GLOBAL-7",
            "Global eSIM 7 days|Global|GLOBAL-7",
            "全球eSIM 7天|Global|GLOBAL-7",
            "글로벌 eSIM 7일|Global|GLOBAL-7",
            "グローバルeSIM 7日|Global|GLOBAL-7"
    })
    void canonicalAsiaAndGlobalRegionsMatchWithoutPreviousCountryCarryover(String query,String region,String expectedSku)throws Exception {
        ProductFacts regionalPlan=new ProductFacts(expectedSku,region+" plan",Set.of("JP","SG"),10,null,BigDecimal.valueOf(250),"VND",
                new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1","SANDBOX","qualification",Instant.now()));
        when(catalog.adviceSnapshotByRegion(eq(region),any(),any(),any(),any()))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of(regionalPlan)));
        turn("Tư vấn eSIM Nhật Bản 7 ngày");
        clearInvocations(catalog);
        var answer=turn(query);
        assertThat(answer.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(answer.facts()).extracting(ProductFacts::sku).containsExactly(expectedSku);
        assertThat(answer.request().countries()).isEmpty();
        assertThat(state.region()).isEqualTo(region);
        assertThat(state.bundleQuery()).isNull();
        verify(catalog,never()).adviceSnapshot(eq(Set.of("JP")),any(),any(),any());
        var countrySwitch=turn("Tư vấn eSIM Đài Loan 7 ngày");
        assertThat(countrySwitch.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(state.region()).isNull();
        assertThat(state.countries()).containsExactly("TW");
    }

    @Test void twoTurnRegionalFlowAsksDaysFirstAndNeverCountry()throws Exception {
        ProductFacts asiaPlan=new ProductFacts("ASIA-10","Asia plan",Set.of("JP","KR","SG"),10,null,BigDecimal.valueOf(250),"VND",
                new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1","SANDBOX","qualification",Instant.now()));
        when(catalog.adviceSnapshotByRegion(eq("Asia"),eq(10),any(),any(),any()))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of(asiaPlan)));
        var first=turn("Gói Châu Á");
        assertThat(first.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(first.details()).contains(ProductAdvisor.Detail.DAYS).doesNotContain(ProductAdvisor.Detail.COUNTRY);
        assertThat(state.region()).isEqualTo("Asia");
        var second=turn("10 ngày");
        assertThat(second.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(second.facts()).extracting(ProductFacts::sku).containsExactly("ASIA-10");
    }

    @Test void namedBundleMatchesWhenCataloguedAndUncataloguedFallsBackToCountry()throws Exception {
        ProductFacts bundlePlan=new ProductFacts("APAC-B-7","APAC B 7 days",Set.of("JP","SG"),7,null,BigDecimal.valueOf(190),"VND",
                new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1","SANDBOX","qualification",Instant.now()));
        when(catalog.adviceSnapshotByBundle(eq("apac b"),eq(7),any(),any(),any()))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of(bundlePlan)));
        turn("Tư vấn eSIM Nhật Bản 7 ngày");
        clearInvocations(catalog);
        var matched=turn("Gói APAC B có gói 7 ngày không");
        assertThat(matched.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(matched.facts()).extracting(ProductFacts::sku).containsExactly("APAC-B-7");
        assertThat(state.bundleQuery()).isEqualTo("apac b");
        assertThat(state.region()).isNull();
        verify(catalog,never()).adviceSnapshotByRegion(eq("Asia"),any(),any(),any(),any());

        state=null;
        var matchedWithDays=turn("Gói APAC B 7 ngày");
        assertThat(matchedWithDays.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(state.bundleQuery()).isEqualTo("apac b");
        assertThat(state.region()).isNull();

        when(catalog.adviceSnapshotByBundle(eq("apac 1"),eq(7),any(),any(),any()))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of(bundlePlan)));
        state=null;
        var matchedNumericBundle=turn("Gói APAC 1 7 ngày");
        assertThat(matchedNumericBundle.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(state.bundleQuery()).isEqualTo("apac 1");
        assertThat(state.region()).isNull();

        when(catalog.adviceSnapshotByBundle(eq("mega"),eq(7),any(),any(),any()))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of(bundlePlan)));
        state=null;
        var matchedMega=turn("Gói MEGA 7 ngày");
        assertThat(matchedMega.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(state.bundleQuery()).isEqualTo("mega");
        assertThat(state.region()).isNull();

        when(catalog.adviceSnapshotByBundle(eq("apac b"),eq(7),any(),any(),any()))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of()));
        when(catalog.adviceSnapshotByRegion(eq("Europe"),eq(7),any(),any(),any()))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of()));
        state=null;
        var uncataloguedBundle=turn("Gói APAC B có gói 7 ngày không");
        assertThat(uncataloguedBundle.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(uncataloguedBundle.details()).contains(ProductAdvisor.Detail.COUNTRY);
        state=null;
        var uncataloguedEurope=turn("Gói Châu Âu 7 ngày");
        assertThat(uncataloguedEurope.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(uncataloguedEurope.details()).contains(ProductAdvisor.Detail.COUNTRY);
    }

    @Test void hybridFallbackResolvesZoneAAndZoneBCitiesAndColloquialDaysAndSupportOverride()throws Exception {
        RagCompletionClient completion=mock(RagCompletionClient.class);
        ProductHybridExtractor disabledExtractor=new ProductHybridExtractor(completion,mapper,false);
        ProductAdvisor disabledAdvisor=new ProductAdvisor(catalog,mapper);
        disabledAdvisor.setHybridExtractor(disabledExtractor);
        assertThat(disabledAdvisor.grounding("I'm flying to Tokyo for a week",List.of(),false,null).status()).isEqualTo(ProductAdvisor.Status.NONE);
        verifyNoInteractions(completion);

        ProductHybridExtractor enabledExtractor=new ProductHybridExtractor(completion,mapper,true);
        ProductAdvisor hybridAdvisor=new ProductAdvisor(catalog,mapper);
        hybridAdvisor.setHybridExtractor(enabledExtractor);

        ProductFacts jp7=new ProductFacts("JP-7","Japan 7d",Set.of("JP"),7,null,BigDecimal.valueOf(86000),"VND",
                new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1","SANDBOX","qualification",Instant.now()));
        ProductFacts kr15=new ProductFacts("KR-15","Korea 15d",Set.of("KR"),15,null,BigDecimal.valueOf(150000),"VND",
                new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1","SANDBOX","qualification",Instant.now()));
        ProductFacts au14=new ProductFacts("AU-14","Australia 14d",Set.of("AU"),14,null,BigDecimal.valueOf(210000),"VND",
                new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1","SANDBOX","qualification",Instant.now()));
        when(catalog.adviceSnapshot(eq(Set.of("JP")),eq(7),any(),any())).thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of(jp7)));
        when(catalog.adviceSnapshot(eq(Set.of("KR")),eq(15),any(),any())).thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of(kr15)));
        when(catalog.adviceSnapshot(eq(Set.of("AU")),eq(14),any(),any())).thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of(au14)));

        // Trivial greeting, explicit support, and ambiguous duration must never invoke completion even when enabled.
        assertThat(hybridAdvisor.grounding("hello how are you",List.of(),false,null).status()).isEqualTo(ProductAdvisor.Status.NONE);
        assertThat(hybridAdvisor.grounding("How do I install my eSIM?",List.of(),false,null).status()).isEqualTo(ProductAdvisor.Status.NONE);
        assertThat(hybridAdvisor.grounding("7 or 10",List.of(),false,new ProductConversationState(1,Set.of("TW"),List.of(),false,true,false,false,null,null,null,null,false,null,false,null,false,List.of(),ProductSalesRequirements.empty(),ProductSalesFlow.advice().awaiting(ProductSalesFlow.Slot.DAYS))).status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        verifyNoInteractions(completion);

        // Zone A: Tokyo + colloquial week
        when(completion.completeJson(anyList(),anyInt())).thenReturn("""
                {"intent":"SALES_ADVICE","countries":["JP"],"region":null,"bundle_name":null,"days":7,"budget_amount":null,"budget_currency":null,"data_gb":null,"data_period":null,"networks":[],"top_up_required":null,"confidence":0.95}
                """);
        var tokyo=hybridAdvisor.grounding("I'm flying to Tokyo for a week",List.of(),false,null);
        assertThat(tokyo.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(tokyo.facts()).extracting(ProductFacts::sku).containsExactly("JP-7");
        assertThat(tokyo.continuation().countries()).containsExactly("JP");

        // Zone A: Sydney + 2 weeks
        when(completion.completeJson(anyList(),anyInt())).thenReturn("""
                {"intent":"SALES_ADVICE","countries":["AU"],"region":null,"bundle_name":null,"days":14,"budget_amount":null,"budget_currency":null,"data_gb":null,"data_period":null,"networks":[],"top_up_required":null,"confidence":0.92}
                """);
        var sydney=hybridAdvisor.grounding("Going to Sydney for two weeks",List.of(),false,null);
        assertThat(sydney.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(sydney.facts()).extracting(ProductFacts::sku).containsExactly("AU-14");

        // Zone B: >15 chars NEEDS_DETAILS missing country/days (Seoul + nửa tháng)
        when(completion.completeJson(anyList(),anyInt())).thenReturn("""
                {"intent":"SALES_ADVICE","countries":["KR"],"region":null,"bundle_name":null,"days":15,"budget_amount":null,"budget_currency":null,"data_gb":null,"data_period":null,"networks":[],"top_up_required":null,"confidence":0.93}
                """);
        var seoul=hybridAdvisor.grounding("Tôi muốn mua eSIM đi Seoul khoảng nửa tháng",List.of(),false,null);
        assertThat(seoul.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(seoul.facts()).extracting(ProductFacts::sku).containsExactly("KR-15");

        // Zone B SUPPORT override: clears wrong transient state when deterministic picked NEEDS_DETAILS
        when(completion.completeJson(anyList(),anyInt())).thenReturn("""
                {"intent":"SUPPORT","countries":[],"region":null,"bundle_name":null,"days":null,"budget_amount":null,"budget_currency":null,"data_gb":null,"data_period":null,"networks":[],"top_up_required":null,"confidence":0.91}
                """);
        var supportFresh=hybridAdvisor.grounding("Tôi cần eSIM hướng dẫn quét mã lúc nhận máy",List.of(),false,null);
        assertThat(supportFresh.status()).isEqualTo(ProductAdvisor.Status.NONE);
        assertThat(supportFresh.continuation()).isNull();

        ProductConversationState priorTwState=new ProductConversationState(1,Set.of("TW"),List.of(),false,true,false,false,null,null,null,null,false,null,false,null,false,List.of(),ProductSalesRequirements.empty(),ProductSalesFlow.advice().awaiting(ProductSalesFlow.Slot.DAYS));
        var supportActive=hybridAdvisor.grounding("Tôi cần eSIM hướng dẫn quét mã lúc nhận máy",List.of(),false,priorTwState);
        assertThat(supportActive.status()).isEqualTo(ProductAdvisor.Status.NONE);
        assertThat(supportActive.continuation()).isEqualTo(priorTwState);
    }

    @Test void uncataloguedNamedBundleDoesNotInvokeHybridToReinjectPriorCountry()throws Exception {
        ProductHybridExtractor mockExtractor=mock(ProductHybridExtractor.class);
        when(mockExtractor.isEnabled()).thenReturn(true);
        ProductAdvisor hybridAdvisor=new ProductAdvisor(catalog,mapper);
        hybridAdvisor.setHybridExtractor(mockExtractor);

        ProductFacts jp7=new ProductFacts("JP-7","Japan 7d",Set.of("JP"),7,null,BigDecimal.valueOf(86000),"VND",
                new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1","SANDBOX","qualification",Instant.now()));
        when(catalog.adviceSnapshot(eq(Set.of("JP")),eq(7),any(),any())).thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of(jp7)));
        when(catalog.adviceSnapshotByBundle(eq("apac b"),any(),any(),any(),any())).thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of()));

        String firstQ="Mình dùng máy Unlock đi nhật 7 ngày thì chọn gói nào";
        var first=hybridAdvisor.grounding(firstQ,List.of(),false,null);
        assertThat(first.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(first.facts()).extracting(ProductFacts::sku).containsExactly("JP-7");
        verify(mockExtractor,never()).extract(any(),any(),any());

        List<LlmChatMessage> history=List.of(new LlmChatMessage("user",firstQ),new LlmChatMessage("assistant","JP-7"));
        var second=hybridAdvisor.grounding("Gói APAC B có gói 7 ngày không",history,false,first.continuation());
        assertThat(second.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(second.details()).contains(ProductAdvisor.Detail.COUNTRY);
        assertThat(second.facts()).isEmpty();
        verify(mockExtractor,never()).extract(any(),any(),any());
    }
}
