package com.blueai.rag.chat.service;

import com.blueai.rag.conversation.model.AnswerStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PlatformMenuLanguageTest {
    private final ReplyLanguagePolicy.State ja=new ReplyLanguagePolicy.State("ja-JP",false);
    @ParameterizedTest @CsvSource(delimiter='|',value={
        "ja-JP|設定で「Turn on This Line」をオンにしてください。",
        "zh-CN|请在设置中开启「Turn on This Line」。",
        "ko-KR|설정에서 `Data Roaming`을 켜 주세요.",
        "vi|Bạn mở phần cài đặt và bật mục `Data Roaming` để sử dụng dữ liệu di động.",
        "en|Please enable Data Roaming on your phone."})
    void exactMenuNamesDoNotMakeLocalizedProseAForeignReply(String code,String text) {
        assertThat(OutputLanguageAssessment.assess(text,new ReplyLanguagePolicy.State(code,false),List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MATCH);
    }
    @ParameterizedTest @ValueSource(strings={
        "設定を開き、回線をオン（Turn on This Line）にします。データローミング（Data Roaming）を有効にします。",
        "設定で\"Data Roaming\"を確認してください。",
        "設定で（Allow Cellular Data Switching）を確認してください。"})
    void recognizedLabelsUseOneGenerationAndPreserveOriginalText(String text) {
        var completion=mock(RagCompletionClient.class);var messages=List.of(new LlmChatMessage("user","eSIMの設定を教えてください。"));
        when(completion.complete(messages)).thenReturn(text);
        var reply=new GroundedReplyComposer(completion,new ObjectMapper()).compose(messages,ja,List.of());
        assertThat(reply.status()).isEqualTo(AnswerStatus.ANSWERED);assertThat(reply.text()).isEqualTo(text);assertThat(reply.repaired()).isFalse();
        verify(completion).complete(messages);verifyNoMoreInteractions(completion);
    }
    @ParameterizedTest @ValueSource(strings={
        "設定を確認してください。 Please enable `Data Roaming` on your phone.",
        "設定で「Please enable Data Roaming on your phone」を確認してください。",
        "設定で（Turn on This Line and contact support）を確認してください。",
        "設定を確認してください。 Please select (Turn on This Line) now.",
        "設定で `data roaming` を確認してください。",
        "設定で `Data Roaming` を確認してください。 Hãy mở Cài đặt.",
        "設定で `Data Roaming` を確認してください。请开启数据漫游。"})
    void exactIdentifierExceptionDoesNotHideForeignInstructions(String text) {
        assertThat(OutputLanguageAssessment.assess(text,ja,List.of())).isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
    }
    @Test void anotherCjkLanguageCannotProvideTheLocalizedContext() {
        assertThat(OutputLanguageAssessment.assess("请开启（Data Roaming）。",ja,List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
        assertThat(OutputLanguageAssessment.assess("（Data Roaming）",ja,List.of()))
                .isNotEqualTo(OutputLanguageAssessment.Result.MATCH);
    }
}
