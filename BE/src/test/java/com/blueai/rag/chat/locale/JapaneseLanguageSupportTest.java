package com.blueai.rag.chat.locale;

import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.auth.exception.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import java.text.Normalizer;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class JapaneseLanguageSupportTest {
    final ReplyLanguagePolicy.State japanese=new ReplyLanguagePolicy.State("ja-JP",false);
    final RagCompletionClient completion=mock(RagCompletionClient.class);
    final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    final BilingualReplyService replies=new BilingualReplyService(completion,mapper);

    @ParameterizedTest @CsvFileSource(resources="/japanese-language-acceptance.csv",numLinesToSkip=1)
    void customerQuestionsAreRecognizedWithoutAProviderCall(String question) {
        assertThat(ReplyLanguagePolicy.detect(question)).as(question).isEqualTo("ja-JP");
        assertThat(ReplyLanguagePolicy.detect(Normalizer.normalize(question,Normalizer.Form.NFD))).isEqualTo("ja-JP");
        verifyNoInteractions(completion);
    }
    @ParameterizedTest @ValueSource(strings={"日本語で回答してください。","日本語でお願いします。","Please answer in Japanese.","Hãy trả lời bằng tiếng Nhật.","请用日语回答。","일본어로 답변해 주세요.","日本語"})
    void explicitRequestsPinJapanese(String question) {
        var state=ReplyLanguagePolicy.resolve(question,null,List.of());
        assertThat(state).isEqualTo(new ReplyLanguagePolicy.State("ja-JP",true));
        assertThat(ReplyLanguagePolicy.resolve("How do I install eSIM?",state,List.of())).isEqualTo(state);
    }
    @ParameterizedTest @CsvSource(delimiter='|',value={"英語で回答してください。|en","ベトナム語で説明してください。|vi","中国語でお願いします。|zh-CN","韓国語で説明してください。|ko-KR"})
    void directRequestsSwitchExistingExplicitSessions(String question,String expected) {
        assertThat(ReplyLanguagePolicy.resolve(question,new ReplyLanguagePolicy.State("ja-JP",true),List.of()).code()).isEqualTo(expected);
    }
    @ParameterizedTest @ValueSource(strings={"はい","いいえ","ありがとうございます","日本","アメリカ","東京","３０日","3GB","2つ目","JP-30D-10GB","🙂"})
    void neutralAndSlotRepliesPreserveAllFiveLanguages(String question) {
        for(String code:List.of("vi","en","zh-CN","ko-KR","ja-JP"))
            assertThat(ReplyLanguagePolicy.resolve(question,new ReplyLanguagePolicy.State(code,false),List.of()).code()).as(code+"/"+question).isEqualTo(code);
    }
    @ParameterizedTest @ValueSource(strings={"日本語で回答しないでください。","日本語で話さないでください。","「日本語で回答してください」はどういう意味ですか？","My friend said please answer in Japanese."})
    void negatedAndQuotedRequestsDoNotPinJapanese(String text) {
        assertThat(ReplyLanguagePolicy.resolve(text,null,List.of()).explicit()).isFalse();
    }
    @ParameterizedTest @ValueSource(strings={"こんにちは。","設定でデータローミングを有効にしてください。","iPhoneでeSIMを選択し、APNをvmobile.jpに設定してください。7日間で合計10 GBを利用できます。","有効期間：30日。価格：101,000 VNDです。","はい。"})
    void assessmentAcceptsJapaneseWithoutRejectingKanjiInsideJapanese(String text) {
        assertThat(OutputLanguageAssessment.assess(text,japanese,List.of("vmobile.jp"))).isEqualTo(OutputLanguageAssessment.Result.MATCH);
    }
    @ParameterizedTest @ValueSource(strings={"Please enable data roaming.","設定を確認してください。 Hãy mở Cài đặt.","設定を確認してください。 Please contact support.","設定を確認してください。请开启数据漫游。","데이터 로밍을 켜 주세요。"})
    void assessmentRejectsForeignProseAndMixedReplies(String text) {
        assertThat(OutputLanguageAssessment.assess(text,japanese,List.of())).isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
    }
    @Test void namesAreExemptButDoNotAuthorizeForeignInstructions() {
        assertThat(OutputLanguageAssessment.assess("Nguyễn Văn An様、設定を確認してください。",japanese,List.of("Nguyễn Văn An"))).isEqualTo(OutputLanguageAssessment.Result.MATCH);
        assertThat(OutputLanguageAssessment.assess("JP-30D-10GB",japanese,List.of("JP-30D-10GB"))).isEqualTo(OutputLanguageAssessment.Result.UNCERTAIN);
        assertThat(ReplyLanguagePolicy.detect("How do I install an eSIM for アメリカ?")).isEqualTo("en");
        assertThat(ReplyLanguagePolicy.instruction(japanese)).contains("Japanese (ja-JP)","JPY","推測しない");
    }
    @Test void coreOffBuiltinsAndHandoffUseNoModel() {
        assertThat(replies.localize("Xin chào! Mình có thể giúp gì cho bạn?",japanese,false)).startsWith("こんにちは");
        assertThat(replies.localize("Đã hủy yêu cầu hiện tại. Bạn muốn mình hỗ trợ việc gì tiếp theo?",japanese,false)).contains("キャンセル");
        assertThat(replies.localize("Bạn muốn hỏi về gói nào?",japanese,false)).contains("サポート");
        verifyNoInteractions(completion);
    }
    @Test void dialogTranslationKeepsAmountsUnitsAndApn()throws Exception {
        String source="Bạn hãy dùng APN vmobile.jp với 10 GB trong 7 ngày.";
        String translated="APN vmobile.jpを使用してください。合計10 GBを7日間利用できます。";
        when(completion.complete(anyList())).thenReturn(mapper.writeValueAsString(Map.of("translation",translated)));
        assertThat(replies.localize(source,japanese)).isEqualTo(translated);
        verify(completion,times(1)).complete(anyList());
    }
    @ParameterizedTest @ValueSource(strings={"APN other.jpを使用してください。合計10 GBを7日間利用できます。","APN vmobile.jpを使用してください。合計10 GBを7か月利用できます。","APN vmobile.jpを使用してください。合計20 GBを7日間利用できます。","Please use APN vmobile.jp with 10 GB for 7 days."})
    void dialogTranslationCannotChangeFactsOrUseWrongLanguage(String translated)throws Exception {
        when(completion.complete(anyList())).thenReturn(mapper.writeValueAsString(Map.of("translation",translated)));
        assertThatThrownBy(()->replies.localize("Bạn hãy dùng APN vmobile.jp với 10 GB trong 7 ngày.",japanese)).isInstanceOf(ApiException.class);
    }
    @ParameterizedTest @ValueSource(strings={"AI_TOKEN_QUOTA_EXHAUSTED","AI_PROVIDER_RATE_LIMITED","RAG_RATE_LIMITED","SESSION_TURN_LIMIT","LLM_RESPONSE_LANGUAGE_MISMATCH","PRODUCT_CATALOG_UNAVAILABLE","RAG_RETRIEVAL_FAILED","UNKNOWN_INTERNAL_ERROR"})
    void errorCategoriesAreJapaneseAndDoNotLeakRawDetails(String code) {
        String text=BilingualReplyService.localizedError(code,"INTERNAL_SECRET",japanese.code());
        assertThat(text).doesNotContain(code,"INTERNAL_SECRET");
        assertThat(OutputLanguageAssessment.assess(text,japanese,List.of())).isEqualTo(OutputLanguageAssessment.Result.MATCH);
    }
    @Test void disablingJapaneseDoesNotSwitchAnotherExistingLanguage() {
        System.setProperty("blueai.chat.japanese-enabled","false");
        try {
            assertThat(ReplyLanguagePolicy.detect("eSIMをどうインストールしますか？")).isNull();
            assertThat(ReplyLanguagePolicy.resolve("日本語で回答してください。",new ReplyLanguagePolicy.State("en",false),List.of()).code()).isEqualTo("en");
            assertThat(new ReplyLanguagePolicy.State("ja",true).code()).isEqualTo("vi");
        }finally{System.clearProperty("blueai.chat.japanese-enabled");}
    }
}
