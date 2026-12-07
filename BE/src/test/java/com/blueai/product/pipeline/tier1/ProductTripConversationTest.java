package com.blueai.product.pipeline.tier1;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductFacts;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.ValueSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ProductTripConversationTest {
    final ProductCatalogService catalog=mock(ProductCatalogService.class);
    final ProductAdvisor advisor=new ProductAdvisor(catalog,new ObjectMapper().findAndRegisterModules());
    final List<LlmChatMessage> history=new ArrayList<>();
    final ProductFacts us=new ProductFacts("US-30","United States - 30 days",Set.of("US"),30,null,new BigDecimal("100"),"USD",
            new ProductFacts.Provenance("https://api.sandbox.bluesim.com.vn/api/open/v1","SANDBOX","one-snapshot",Instant.now()));
    @BeforeEach void setup() {
        when(catalog.integrationConfigured()).thenReturn(true);when(catalog.publicAdviceEnabled()).thenReturn(true);
        when(catalog.adviceSnapshot(anySet(),nullable(Integer.class),nullable(ProductCatalogService.Budget.class),nullable(String.class)))
                .thenAnswer(call->{Integer days=call.getArgument(1);return days!=null&&days>30
                        ? new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of(),List.of(us))
                        : new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY,List.of(us));});
    }
    ProductAdvisor.Grounding turn(String text) {
        var answer=advisor.grounding(text,history);
        assertThat(answer.status()).isNotEqualTo(ProductAdvisor.Status.NONE);
        history.add(new LlmChatMessage("user",text));
        history.add(new LlmChatMessage("assistant",answer.deterministicReply(new ReplyLanguagePolicy.State("zh-CN",false)).orElseThrow()));
        return answer;
    }
    @Test void reportedChineseConversationRecoversFromExistingBadRepliesAndUsesLatestThirtyDays() {
        assertThat(turn("我即将前往美国进行为期一个月的旅行。您能为我提供一些关于eSIM方面的建议吗？").details()).contains(ProductAdvisor.Detail.CALENDAR_MONTH);
        assertThat(turn("从一月初到二月初。").details()).contains(ProductAdvisor.Detail.DAYS);
        var longTrip=turn("我将于2026年12月1日出发，2027年1月1日返回。");
        assertThat(longTrip.request().days()).isEqualTo(31);
        assertThat(longTrip.details()).contains(ProductAdvisor.Detail.SHORTER_VALIDITY);
        String text=longTrip.deterministicReply(new ReplyLanguagePolicy.State("zh-CN",false)).orElseThrow();
        assertThat(text).contains("美国","最长有效期为30天","至少31天","32个日历日").doesNotContain("知识库","LLM_RESPONSE");
        history.add(new LlmChatMessage("assistant","知识库中没有包含关于美国旅行的eSIM套餐信息。"));
        assertThat(turn("那么，你们目前是否支持使用 eSIM 卡前往美国？").details()).contains(ProductAdvisor.Detail.SHORTER_VALIDITY);
        var revisedDates=turn("我想从2026年12月1日至2026年12月31日旅行。");
        assertThat(revisedDates.request().days()).isEqualTo(30);
        assertThat(revisedDates.details()).contains(ProductAdvisor.Detail.DATE_RANGE).doesNotContain(ProductAdvisor.Detail.SHORTER_VALIDITY);
        assertThat(revisedDates.deterministicReply(new ReplyLanguagePolicy.State("zh-CN",false)).orElseThrow()).contains("30天","31个日历日","US-30");
        clearInvocations(catalog);
        var confirmed=turn("那就30天。");
        assertThat(confirmed.status()).isEqualTo(ProductAdvisor.Status.MATCHES);
        assertThat(confirmed.details()).doesNotContain(ProductAdvisor.Detail.DATE_RANGE);
        verify(catalog).adviceSnapshot(Set.of("US"),30,null,null);
    }
    static Stream<Arguments> languages() {
        return Stream.of(new String[]{"Recommend a USA eSIM for a month","From early January to early February","I depart on 2026-12-01 and return on 2027-01-01","Do you support eSIM for the USA?","Actually 30 days"},
                new String[]{"Tư vấn eSIM đi Mỹ một tháng","Từ đầu tháng Một đến đầu tháng Hai","Tôi đi từ 2026-12-01 đến 2027-01-01","Có hỗ trợ eSIM đi Mỹ không?","Đổi thành 30 ngày"}).map(turns->Arguments.of((Object)turns));
    }
    @ParameterizedTest @MethodSource("languages")
    void monthVagueDatesAvailabilityThenDurationCorrectionRetainCountry(String[] turns) {
        for(int i=0;i<turns.length;i++) {
            var reply=turn(turns[i]);assertThat(reply.request().countries()).containsExactly("US");
            if(i==2||i==3)assertThat(reply.details()).contains(ProductAdvisor.Detail.SHORTER_VALIDITY);
        }
        verify(catalog,atLeastOnce()).adviceSnapshot(Set.of("US"),30,null,null);
    }
    @ParameterizedTest @ValueSource(strings={"2026-02-30 to 2026-03-02","2027年1月1日至2026年12月1日","2026-12-01","12月1日至12月31日","01/12/2026 to 01/01/2027"})
    void ambiguousOrInvalidDatesAskInsteadOfTreatingDayOfMonthAsDuration(String dates) {
        turn("Recommend eSIM USA for a month");
        var reply=turn(dates);
        assertThat(reply.status()).isEqualTo(ProductAdvisor.Status.NEEDS_DETAILS);
        assertThat(reply.details()).contains(ProductAdvisor.Detail.INVALID_DATES);
        assertThat(reply.request().days()).isNull();
    }
    @Test void budgetSurvivesClarificationsAndDifferentDestinationOrExactSkuDoesNotInheritTrip() {
        turn("Recommend USA eSIM for a month under 200 USD");turn("Early January to early February");
        clearInvocations(catalog);turn("30 days");
        verify(catalog).adviceSnapshot(Set.of("US"),30,new ProductCatalogService.Budget(new BigDecimal("200"),"USD"),null);
        clearInvocations(catalog);turn("Recommend Japan eSIM for 7 days");
        verify(catalog).adviceSnapshot(Set.of("JP"),7,null,null);
        clearInvocations(catalog);turn("Price for SKU US-30");
        verify(catalog).adviceSnapshot(Set.of(),null,null,"US-30");
    }
    @Test void installationAndUnrelatedQuestionsDoNotStayInSalesMode() {
        turn("Recommend USA eSIM 31 days");
        assertThat(advisor.grounding("How do I install this eSIM?",history).status()).isEqualTo(ProductAdvisor.Status.NONE);
        history.add(new LlmChatMessage("user","Write a poem about winter"));
        assertThat(advisor.grounding("30 days",history).status()).isEqualTo(ProductAdvisor.Status.NONE);
        assertThat(advisor.grounding("Recommend my eSIM 30 days",List.of()).details()).contains(ProductAdvisor.Detail.COUNTRY);
    }
    @Test void EnglishAndVietnameseNoFullDurationRepliesStillExplainAvailableCoverage() {
        var reply=turn("Recommend USA eSIM 31 days");
        assertThat(reply.deterministicReply(new ReplyLanguagePolicy.State("en",false)).orElseThrow()).contains("United States","30 days","at least 31 days");
        assertThat(reply.deterministicReply(new ReplyLanguagePolicy.State("vi",false)).orElseThrow()).contains("Hoa Kỳ","30 ngày","ít nhất 31 ngày");
    }
}
