package com.blueai.rag.chat.locale;

import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.auth.exception.ApiException;
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.dto.BotStudioDtos.RuntimeResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import java.text.Normalizer;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class KoreanLanguageSupportTest {
    final ReplyLanguagePolicy.State korean=new ReplyLanguagePolicy.State("ko-KR",false);
    final RagCompletionClient completion=mock(RagCompletionClient.class);
    final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    final BilingualReplyService replies=new BilingualReplyService(completion,mapper);

    @ParameterizedTest @CsvFileSource(resources="/korean-language-acceptance.csv",numLinesToSkip=1)
    void actualCustomerQuestionsAreRecognizedOffline(String question) {
        assertThat(ReplyLanguagePolicy.detect(question)).as(question).isEqualTo("ko-KR");
        assertThat(ReplyLanguagePolicy.detect(Normalizer.normalize(question,Normalizer.Form.NFD))).isEqualTo("ko-KR");
        verifyNoInteractions(completion);
    }
    @ParameterizedTest @ValueSource(strings={"한국어로 답변해 주세요.","한국어로 설명해 주세요.","Please answer in Korean.","Trả lời bằng tiếng Hàn nhé.","请用韩语回答。","한국어","ko"})
    void explicitRequestsAndCanonicalApiAliasAreSupported(String question) {
        if(question.equals("ko")){assertThat(new ReplyLanguagePolicy.State(question,true).code()).isEqualTo("ko-KR");return;}
        var language=ReplyLanguagePolicy.resolve(question,null,List.of());
        assertThat(language).isEqualTo(new ReplyLanguagePolicy.State("ko-KR",true));
        assertThat(ReplyLanguagePolicy.resolve("How do I activate my eSIM?",language,List.of())).isEqualTo(language);
    }
    @ParameterizedTest @CsvSource(delimiter='|',value={"영어로 답변해 주세요.|en","베트남어로 설명해 주세요.|vi","중국어로 답변해 주세요.|zh-CN","Please answer in English.|en","Hãy trả lời bằng tiếng Việt.|vi","请用中文回答。|zh-CN"})
    void directRequestCanSwitchFromAnExplicitKoreanSession(String question,String expected) {
        assertThat(ReplyLanguagePolicy.resolve(question,new ReplyLanguagePolicy.State("ko-KR",true),List.of()).code()).isEqualTo(expected);
    }
    @ParameterizedTest @ValueSource(strings={"OK","네","예","아니요","감사합니다","iPhone 15","10GB","30일","미국","JP-7D-10GB","🙂"})
    void slotsDoNotSwitchAnyOfTheFourConversationLanguages(String question) {
        for(String code:List.of("vi","en","zh-CN","ko-KR")) {
            assertThat(ReplyLanguagePolicy.resolve(question,new ReplyLanguagePolicy.State(code,false),List.of()).code()).as(code+" / "+question).isEqualTo(code);
        }
    }
    @ParameterizedTest @ValueSource(strings={"한국어로 답변하지 마세요.","\"한국어로 답변해 주세요.\" 무슨 뜻인가요?","My friend said please answer in Korean.","Korean is spoken in Korea."})
    void quotationsAndNegationNeverPinALanguage(String text) {
        assertThat(ReplyLanguagePolicy.resolve(text,null,List.of()).explicit()).isFalse();
    }
    @Test void actualKoreanProseCanSwitchAutomaticSessionsButAnAssistantCannot() {
        var language=ReplyLanguagePolicy.resolve("eSIM은 어떻게 설치하나요?",new ReplyLanguagePolicy.State("en",false),List.of());
        assertThat(language.code()).isEqualTo("ko-KR");
        assertThat(ReplyLanguagePolicy.resolve("iPhone 15",null,List.of(new LlmChatMessage("user","eSIM은 어떻게 설치하나요?"),new LlmChatMessage("assistant","Please answer in English."))).code()).isEqualTo("ko-KR");
        assertThat(ReplyLanguagePolicy.detect("How do I install an eSIM for 한국?")).isEqualTo("en");
        assertThat(ReplyLanguagePolicy.detect("Mình cần hướng dẫn cài eSIM cho chuyến đi 한국")).isEqualTo("vi");
    }
    @ParameterizedTest @ValueSource(strings={"네.","데이터 로밍을 켜 주세요.","iPhone에서 eSIM을 선택하고 APN을 vmobile.jp로 설정해 주세요. 총 10 GB를 7일 동안 사용할 수 있습니다.","7일 동안 사용할 수 있으며 가격은 100000 VND입니다."})
    void assessmentAcceptsKoreanIncludingShortAnswersAndTechnicalTerms(String text) {
        assertThat(OutputLanguageAssessment.assess(text,korean,List.of("vmobile.jp"))).isEqualTo(OutputLanguageAssessment.Result.MATCH);
    }
    @ParameterizedTest @ValueSource(strings={"Please enable data roaming.","데이터 로밍을 켜 주세요. Hãy mở Cài đặt.","데이터 로밍을 켜 주세요. Please contact support.","请开启数据漫游。","東京で利用できます。"})
    void assessmentRejectsActualForeignProseRatherThanCountingBrandCharacters(String text) {
        assertThat(OutputLanguageAssessment.assess(text,korean,List.of())).isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
    }
    @Test void recognizedNamesAreProtectedButDoNotAuthorizeForeignInstructions() {
        assertThat(OutputLanguageAssessment.assess("Nguyễn Văn An님, eSIM 설정을 확인해 주세요.",korean,List.of("Nguyễn Văn An"))).isEqualTo(OutputLanguageAssessment.Result.MATCH);
        assertThat(OutputLanguageAssessment.assess("Please contact support in 서울.",korean,List.of("서울"))).isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        assertThat(OutputLanguageAssessment.assess("SKU JP-7D-10GB",korean,List.of("SKU","JP-7D-10GB"))).isEqualTo(OutputLanguageAssessment.Result.UNCERTAIN);
    }
    @Test void coreOffUsesStoredKoreanAndBuiltInsWithoutCallingProvider() {
        assertThat(replies.localize("Xin chào! Mình có thể giúp gì cho bạn?",korean,false)).isEqualTo("안녕하세요! 무엇을 도와드릴까요?");
        assertThat(replies.localize("Đã hủy yêu cầu hiện tại. Bạn muốn mình hỗ trợ việc gì tiếp theo?",korean,false)).contains("취소");
        var context=new PreviewContext(null,null,null,Map.of("city","Hà Nội"));
        var result=new RuntimeResponse("목적지는 Hà Nội입니다. 기기를 알려 주세요.",null,Map.of(),"welcome",context,false);
        assertThat(replies.dialogReply(result,korean,false).message()).isEqualTo(result.message());
        assertThat(replies.localize("Bạn muốn hỏi về gói eSIM nào?",korean,false)).contains("고객센터");
        verifyNoInteractions(completion);
    }
    @Test void legacyDialogTranslationKeepsApnQuantitiesAndUnits() throws Exception {
        String source="Bạn hãy dùng APN vmobile.jp với 10 GB trong 7 ngày.";
        String target="APN vmobile.jp를 사용해 주세요. 7일 동안 10 GB를 사용할 수 있습니다.";
        when(completion.complete(anyList())).thenReturn(mapper.writeValueAsString(Map.of("translation",target)));
        assertThat(replies.localize(source,korean)).isEqualTo(target);
        verify(completion,times(1)).complete(anyList());
    }
    @ParameterizedTest @ValueSource(strings={"APN other.jp를 사용해 주세요. 7일 동안 10 GB를 사용할 수 있습니다.","APN vmobile.jp를 사용해 주세요. 7개월 동안 10 GB를 사용할 수 있습니다.","APN vmobile.jp를 사용해 주세요. 7일 동안 20 GB를 사용할 수 있습니다.","Please use APN vmobile.jp with 10 GB for 7 days."})
    void translationCannotChangeFactsOrReturnTheWrongLanguage(String target) throws Exception {
        when(completion.complete(anyList())).thenReturn(mapper.writeValueAsString(Map.of("translation",target)));
        assertThatThrownBy(()->replies.localize("Bạn hãy dùng APN vmobile.jp với 10 GB trong 7 ngày.",korean)).isInstanceOf(ApiException.class);
    }
    @ParameterizedTest @ValueSource(strings={"AI_TOKEN_QUOTA_EXHAUSTED","AI_PROVIDER_RATE_LIMITED","RAG_RATE_LIMITED","SESSION_TURN_LIMIT","LLM_RESPONSE_LANGUAGE_MISMATCH","PRODUCT_CATALOG_UNAVAILABLE","RAG_RETRIEVAL_FAILED"})
    void allFailureCategoriesHaveKoreanProseWithoutExposingRawErrorText(String code) {
        String message=BilingualReplyService.localizedError(code,"INTERNAL_SECRET",korean.code());
        assertThat(message).doesNotContain("INTERNAL_SECRET",code);
        assertThat(OutputLanguageAssessment.assess(message,korean,List.of())).isEqualTo(OutputLanguageAssessment.Result.MATCH);
    }
    @Test void killingKoreanDoesNotChangeTheStoredStateShapeOrEnableAnotherLanguage() {
        System.setProperty("blueai.chat.korean-enabled","false");
        try {
            assertThat(ReplyLanguagePolicy.detect("eSIM은 어떻게 설치하나요?")).isNull();
            assertThat(ReplyLanguagePolicy.resolve("한국어로 답변해 주세요.",new ReplyLanguagePolicy.State("en",false),List.of()).code()).isEqualTo("en");
            assertThat(new ReplyLanguagePolicy.State("ko-KR",false).code()).isEqualTo("vi");
        } finally {System.clearProperty("blueai.chat.korean-enabled");}
    }
}
