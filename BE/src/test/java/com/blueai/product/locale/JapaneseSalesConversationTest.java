package com.blueai.product.locale;

import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.pipeline.tier1.SalesAdviceSafetyTest;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductFacts;
import com.blueai.rag.chat.service.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Synthetic catalogue, shared fixture; tests the actual persisted sales flow, not a translation mock. */
class JapaneseSalesConversationTest {
    SalesAdviceSafetyTest h;
    final ReplyLanguagePolicy.State japanese=new ReplyLanguagePolicy.State("ja",false);
    @BeforeEach void setup(){h=new SalesAdviceSafetyTest();h.setup();}
    ProductAdvisor.Grounding turn(String question)throws Exception{return h.turn(question);}
    String text(ProductAdvisor.Grounding g){return g.deterministicReply(japanese).orElseThrow();}

    @ParameterizedTest @CsvSource(delimiter='|',value={"30日|30","３０日間|30","三十日間|30","三十一日|31","一週間|7","2週間|14","二週間|14","1週|7","七日間|7"})
    void durationsAreReadWithoutChangingDestination(String duration,int expected)throws Exception {
        var g=turn("アメリカ旅行用eSIMを"+duration+"使いたいです。おすすめしてください。");
        assertThat(g.request().days()).as(duration).isEqualTo(expected);
        assertThat(g.request().countries()).containsExactly("US");
    }
    @ParameterizedTest @ValueSource(strings={"日本語で回答してください。アメリカのeSIMを30日使います。","韓国語で回答してください。アメリカのeSIMを30日使います。","한국어로 답변해 주세요. 미국 eSIM 30일 추천해 주세요.","日本語でお願いします。米国旅行のeSIMを30日間探しています。"})
    void languageNamesNeverBecomeTravelDestinations(String question)throws Exception {
        assertThat(turn(question).request().countries()).containsExactly("US");
    }
    @ParameterizedTest @ValueSource(strings={"アメリカのeSIMを30日間探しています。日本には行きません。","日本ではなくアメリカのeSIMを30日間おすすめしてください。","日本以外でアメリカのeSIMを30日間使います。"})
    void negatedDestinationIsExcluded(String question)throws Exception {
        assertThat(turn(question).request().countries()).containsExactly("US");
    }
    @Test void monthThenThirtyOneThenThirtyUsesSameDestinationAndData()throws Exception {
        var month=turn("アメリカ旅行用eSIMを一か月、合計10GBでおすすめしてください。");
        assertThat(month.details()).contains(ProductAdvisor.Detail.CALENDAR_MONTH);
        var longer=turn("31日間使います。");
        assertThat(longer.details()).contains(ProductAdvisor.Detail.SHORTER_VALIDITY);
        assertThat(text(longer)).contains("30","31","カバーできません").doesNotContain("LLM_","Lỗi","[S1]");
        var corrected=turn("それでは30日間でお願いします。");
        assertThat(corrected.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(corrected.facts()).allSatisfy(f->{assertThat(f.countryCodes()).contains("US");assertThat(f.data().amount()).isGreaterThanOrEqualTo(BigDecimal.valueOf(10240));});
    }
    @ParameterizedTest @ValueSource(strings={"以内でお願いします。","以下で探してください。","までです。","でお願いします。","です。","以内にしてください。"})
    void moneyCapsWithNaturalRequestEndingsKeepTheActualAmount(String ending)throws Exception {
        var g=turn("アメリカのeSIMを30日、予算は20万VND"+ending);
        assertThat(g.continuation().budgetAmount()).isEqualTo("200000");
        assertThat(g.continuation().budgetCurrency()).isEqualTo("VND");
        assertThat(g.details()).doesNotContain(ProductAdvisor.Detail.BUDGET_CURRENCY);
        assertThat(g.facts()).isNotEmpty().allSatisfy(f->assertThat(f.sellingPrice()).isLessThanOrEqualTo(BigDecimal.valueOf(200000)));
    }
    @ParameterizedTest @ValueSource(strings={"VND","VNDでお願いします。","通貨はVNDです。"})
    void missingCurrencyIsClarifiedWithoutDroppingAmount(String clarification)throws Exception {
        assertThat(turn("アメリカeSIMを30日、予算は200000です。").details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
        var g=turn(clarification);
        assertThat(g.continuation().budgetAmount()).isEqualTo("200000");
        assertThat(g.continuation().budgetCurrency()).isEqualTo("VND");
        assertThat(g.facts()).isNotEmpty();
    }
    @Test void yenIsExplicitButNeverConvertedToDong()throws Exception {
        var g=turn("アメリカのeSIMを30日、予算3万円以内でお願いします。");
        assertThat(g.continuation().budgetAmount()).isEqualTo("30000");
        assertThat(g.continuation().budgetCurrency()).isEqualTo("JPY");
        assertThat(g.status()).isEqualTo(ProductAdvisor.Status.NO_MATCHES);
        assertThat(g.facts()).isEmpty();
        assertThat(text(g)).contains("条件");
    }
    @ParameterizedTest @CsvSource(delimiter='|',value={"12万5千|125000","１２万５千|125000","12 万 5 千|125000","12万5000|125000","12万5千5百|125500","12万5千5百50|125550","2千5百|2500","5百50|550","20万|200000","1.5万|15000"})
    void completeJapaneseMoneyExpressionIsTheAppliedPriceCap(String amount,String expected)throws Exception {
        var g=turn("アメリカeSIM30日、予算"+amount+"VND以内でお願いします。");
        assertThat(g.continuation().budgetAmount()).isEqualTo(expected);
        assertThat(g.continuation().budgetCurrency()).isEqualTo("VND");
        assertThat(h.appliedBudget.amount()).isEqualByComparingTo(expected);
        assertThat(g.facts()).allSatisfy(f->assertThat(f.sellingPrice()).isLessThanOrEqualTo(new BigDecimal(expected)));
    }
    @ParameterizedTest @ValueSource(strings={"12万50千","12万5千5千","12万5千1000","1.5万5千","十二万5000","1億5000"})
    void malformedJapaneseMoneyPlacesAskInsteadOfUsingTheLastNumber(String amount)throws Exception {
        var g=turn("アメリカeSIM30日、予算"+amount+"VND以内です。");
        assertThat(g.details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
        assertThat(g.facts()).isEmpty();
    }
    @Test void compositeYenIsNotConvertedAndCompositeGroupBudgetKeepsQuantity()throws Exception {
        var yen=turn("アメリカeSIM30日、予算3万5千円以内です。");
        assertThat(yen.continuation().budgetAmount()).isEqualTo("35000");
        assertThat(yen.continuation().budgetCurrency()).isEqualTo("JPY");
        assertThat(yen.facts()).isEmpty();
        var group=turn("予算はグループ全体で80万5千VND以内、4人で使います。");
        assertThat(group.continuation().requirements().quantity()).isEqualTo(4);
        assertThat(group.continuation().budgetAmount()).isEqualTo("805000");
        assertThat(h.appliedBudget.amount()).isEqualByComparingTo("201250");
    }
    @Test void unmarkedUnsupportedJapaneseAmountCannotBecomeOnlyItsArabicTail()throws Exception {
        var g=turn("アメリカeSIM30日、十二万5000VND以内でお願いします。");
        assertThat(g.details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
        assertThat(g.facts()).isEmpty();
    }
    @Test void ambiguousYenSymbolRequiresCurrency()throws Exception {
        assertThat(turn("アメリカeSIM30日、予算¥30000以内です。").details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
    }
    @ParameterizedTest @ValueSource(strings={"3〜5GBでお願いします。","3GBから5GBが必要です。","3GBまたは5GBです。"})
    void ambiguousDataRangesAskInsteadOfChoosingAnEndpoint(String request)throws Exception {
        assertThat(turn("アメリカeSIM30日、"+request).details()).contains(ProductAdvisor.Detail.DATA_REQUIREMENT);
    }
    @Test void budgetRangeDoesNotBecomeAnUnconfirmedUpperLimit()throws Exception {
        assertThat(turn("アメリカeSIM30日、予算100000〜200000VNDです。").details()).contains(ProductAdvisor.Detail.BUDGET_CURRENCY);
    }
    @Test void groupBudgetIsDividedByQuantityBeforePriceFiltering()throws Exception {
        var g=turn("アメリカのeSIM30日、4人で合計80万VND以内でお願いします。");
        assertThat(g.continuation().requirements().quantity()).isEqualTo(4);
        assertThat(g.continuation().requirements().groupBudget()).isTrue();
        assertThat(h.appliedBudget.amount()).isEqualByComparingTo("200000");
        assertThat(g.facts()).isNotEmpty().allSatisfy(f->assertThat(f.sellingPrice().multiply(BigDecimal.valueOf(4))).isLessThanOrEqualTo(BigDecimal.valueOf(800000)));
        assertThat(text(g)).contains("グループ全体","800,000 VND");
    }
    @Test void quantityWithUnclearBudgetScopeAsksFirst()throws Exception {
        assertThat(turn("アメリカのeSIM30日、4人、予算は20万VNDです。").details()).contains(ProductAdvisor.Detail.BUDGET_SCOPE);
        var g=turn("1人あたりの予算です。");
        assertThat(g.details()).doesNotContain(ProductAdvisor.Detail.BUDGET_SCOPE);
        assertThat(g.facts()).isNotEmpty();
    }
    @ParameterizedTest @CsvSource(delimiter='|',value={"合計3GB以下|MAXIMUM","ちょうど3GB|EXACT","合計3GB以上|MINIMUM"})
    void minMaxAndExactDataRemainDifferent(String requirement,String expected)throws Exception {
        var g=turn("アメリカeSIM30日、"+requirement+"をおすすめしてください。");
        assertThat(g.continuation().data().relation().name()).isEqualTo(expected);
        if(!expected.equals("MINIMUM"))assertThat(g.facts()).extracting(ProductFacts::sku).containsExactly("US-SMALL");
    }
    @Test void dailyAllowanceIsNotOneDayTrip()throws Exception {
        var g=turn("アメリカ旅行用eSIMを30日、1日2GBでおすすめしてください。");
        assertThat(g.request().days()).isEqualTo(30);
        assertThat(g.continuation().data().period()).isEqualTo(ProductFacts.DataAllowance.Period.DAILY);
        assertThat(g.facts()).isEmpty();
    }
    @ParameterizedTest @ValueSource(strings={"1日間、合計3GB","21日間、合計3GB","31日間、合計3GB"})
    void tripDurationEndingInOneDoesNotImplyDailyData(String request)throws Exception {
        assertThat(turn("アメリカeSIMを"+request+"でおすすめしてください。").continuation().data().period())
                .isEqualTo(ProductFacts.DataAllowance.Period.TOTAL);
    }
    @Test void negatedDataAmountAsksInsteadOfRecommendingThatAmount()throws Exception {
        assertThat(turn("アメリカeSIM30日、10GBはいらないです。").details()).contains(ProductAdvisor.Detail.DATA_REQUIREMENT);
    }
    @ParameterizedTest @ValueSource(strings={"3泊4日の旅行です。","来週末に出発します。","2026年2月30日に出発します。","12月1日に出発します。"})
    void ambiguousNightsRelativeAndInvalidDatesAskForConfirmation(String question)throws Exception {
        turn("アメリカ旅行用eSIMをおすすめしてください。");
        var g=turn(question);
        assertThat(g.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(g.facts()).isEmpty();
    }
    @Test void separateEndpointsExplainInclusiveDaysThenExactDayCorrectionWorks()throws Exception {
        turn("アメリカのeSIMを一か月で探しています。");
        assertThat(turn("２０２６年１２月１日に出発します。").details()).contains(ProductAdvisor.Detail.RETURN_DATE);
        var dates=turn("2026年12月31日に帰国します。");
        assertThat(dates.request().dates().elapsedDays()).isEqualTo(30);
        assertThat(text(dates)).contains("30","31","確認");
        assertThat(turn("30日だけ使います。").status()).isEqualTo(ProductAdvisor.Status.MATCHES);
    }
    @Test void destinationChangeDoesNotKeepJapanAndUnknownCityAsks()throws Exception {
        turn("日本旅行用eSIMを7日間おすすめしてください。");
        var changed=turn("行き先をパリに変更します。");
        assertThat(changed.details()).contains(ProductAdvisor.Detail.DESTINATION_CHANGE);
        assertThat(changed.request().countries()).isEmpty();
        var country=turn("フランス");assertThat(country.request().countries()).containsExactly("FR");
        assertThat(country.facts()).extracting(ProductFacts::sku).containsExactly("FR-SMALL");
    }
    @Test void alternativesAreNotAssumedToBeAMultiCountryTrip()throws Exception {
        assertThat(turn("日本または韓国の旅行用eSIMを7日間おすすめしてください。").details()).contains(ProductAdvisor.Detail.ALTERNATIVES);
        assertThat(turn("日本").facts()).allSatisfy(f->assertThat(f.countryCodes()).contains("JP"));
    }
    @Test void itineraryDoesNotUseOneLegsValidityForTheWholeTrip()throws Exception {
        var g=turn("日本で7日間、その後韓国で7日間の旅行用eSIMをおすすめしてください。");
        assertThat(g.details()).contains(ProductAdvisor.Detail.ITINERARY);
        assertThat(text(g)).contains("14");
    }
    @Test void selectionAndComparisonRecheckCurrentSkusRatherThanOldPrices()throws Exception {
        var shown=turn("アメリカeSIM30日をおすすめしてください。");
        var second=turn("2つ目を詳しく教えてください。");
        assertThat(second.facts()).extracting(ProductFacts::sku).containsExactly(shown.facts().get(1).sku());
        assertThat(text(second)).contains("VND").doesNotContain("Ngày","ngày","JPY","[S1]");
        assertThat(turn("99番目の商品").details()).contains(ProductAdvisor.Detail.SELECTION);
    }
    @Test void supportedAndNegatedNetworkRequirementsUseOnlyVerifiedMetadata()throws Exception {
        var five=turn("アメリカeSIM30日、5Gをおすすめしてください。");
        assertThat(five.facts()).isNotEmpty().allSatisfy(f->assertThat(f.conditions().supportedNetworks()).contains("5G"));
        var none=turn("5Gは不要です。");
        assertThat(none.continuation().requirements().networks()).isEmpty();
    }
    @ParameterizedTest @ValueSource(strings={"テザリングが必要です。","通話が必要です。","端末対応を確認してください。"})
    void unverifiedCapabilitiesAreClarifiedRatherThanPromised(String requirement)throws Exception {
        assertThat(turn("アメリカeSIM30日を探しています。"+requirement).details()).contains(ProductAdvisor.Detail.CAPABILITIES);
    }
    @ParameterizedTest @ValueSource(strings={"注文をキャンセルしてください。","返金してください。","このeSIMの支払いをしてください。"})
    void transactionRequestsDoNotPretendAnActionWasExecuted(String request)throws Exception {
        var g=turn(request);assertThat(g.details()).contains(ProductAdvisor.Detail.TRANSACTION);
        assertThat(text(g)).contains("行っていません");
    }
    @Test void staleAndUnavailableRemainDifferentFromNoMatchingProducts()throws Exception {
        when(h.catalog.adviceSnapshot(anySet(),nullable(Integer.class),nullable(ProductCatalogService.Budget.class),nullable(String.class)))
                .thenReturn(new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.STALE,List.of()));
        assertThat(text(turn("アメリカeSIM30日をおすすめしてください。"))).contains("更新期限");
        when(h.catalog.integrationConfigured()).thenReturn(false);when(h.catalog.requiresVerifiedCatalog()).thenReturn(true);
        assertThat(text(turn("アメリカeSIM30日をおすすめしてください。"))).contains("商品がないという意味ではありません");
    }
}
