package com.blueai.rag.chat.guard;

import com.blueai.rag.chat.service.GroundedReplyComposer;
import com.blueai.rag.chat.locale.OutputLanguageAssessment;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class NetworkControlAdviceTest {
    @ParameterizedTest @CsvSource(delimiter='|',value={
            "ja-JP|データローミングを許可またはモバイルデータ通信の切り替えを許可します。",
            "ja-JP|データローミングまたはセルラーデータ通信の切り替えを有効にしてください。",
            "en|Enable Data Roaming or Allow Cellular Data Switching.",
            "vi|Bật chuyển vùng dữ liệu hoặc cho phép chuyển đổi dữ liệu di động.",
            "zh-CN|开启数据漫游或允许切换蜂窝数据。",
            "ko-KR|데이터 로밍 또는 모바일 데이터 전환을 켜 주세요."})
    void anUnsafeAlternativeBecomesALocalizedClarificationWithoutAnotherProviderCall(String code,String candidate) {
        var completion=mock(RagCompletionClient.class);when(completion.complete(anyList())).thenReturn(candidate);
        var state=new ReplyLanguagePolicy.State(code,false);
        var result=new GroundedReplyComposer(completion,new ObjectMapper()).compose(List.of(),state,List.of());
        assertThat(result.status()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        assertThat(result.text()).doesNotContain(candidate,"LLM_","RAG API");
        assertThat(OutputLanguageAssessment.assess(result.text(),state,List.of())).isNotEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        verify(completion,times(1)).complete(anyList());
    }
    @ParameterizedTest @ValueSource(strings={
            "データローミングを有効にしてください。モバイルデータ通信の切り替えは別の設定です。",
            "データローミングまたはモバイルデータ通信の切り替えという項目は異なる設定です。",
            "Enable Data Roaming. Allow Cellular Data Switching is a separate control.",
            "Data Roaming and Allow Cellular Data Switching are not interchangeable alternatives.",
            "Bật chuyển vùng dữ liệu. Cho phép chuyển đổi dữ liệu di động là mục khác.",
            "请开启数据漫游。这与允许切换蜂窝数据是不同的设置。",
            "데이터 로밍을 켜 주세요. 모바일 데이터 전환은 별개 설정입니다.",
            "Select iPhone or Android. Enable Data Roaming and check Allow Cellular Data Switching separately."})
    void separateInstructionsAndExplicitWarningsAreNotBlocked(String text) {
        assertThat(NetworkControlAdvice.conflatesControls(text)).isFalse();
    }
    @Test void unsafeMeaningIntroducedByLanguageRepairIsAlsoBlocked()throws Exception {
        var completion=mock(RagCompletionClient.class);
        String unsafe="データローミングを許可またはモバイルデータ通信の切り替えを許可します。";
        when(completion.complete(anyList())).thenReturn("Please enable data roaming.",new ObjectMapper().writeValueAsString(Map.of("translation",unsafe)));
        var result=new GroundedReplyComposer(completion,new ObjectMapper()).compose(List.of(),new ReplyLanguagePolicy.State("ja-JP",false),List.of());
        assertThat(result.status()).isEqualTo(AnswerStatus.NEEDS_DETAILS);
        verify(completion,times(2)).complete(anyList());
    }
}
