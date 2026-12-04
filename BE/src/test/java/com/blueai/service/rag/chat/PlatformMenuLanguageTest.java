package com.blueai.service.rag.chat;

import com.blueai.model.rag.conversation.AnswerStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.blueai.model.rag.chat.LlmChatMessage;

class PlatformMenuLanguageTest {
    private final ReplyLanguagePolicy.State ja=new ReplyLanguagePolicy.State("ja-JP",false);
    @ParameterizedTest @CsvSource(delimiter='|',value={
        "ja-JP|次の設定を確認してください：Cài đặt > Di động > Chuyển vùng dữ liệu|次の設定を確認してください：設定 > モバイル通信 > データローミング",
        "zh-CN|请查看设置：Cài đặt > Di động > Chuyển vùng dữ liệu|请查看设置：设置 > 蜂窝网络 > 数据漫游",
        "ko-KR|다음 설정을 확인해 주세요：Cài đặt > Di động > Chuyển vùng dữ liệu|다음 설정을 확인해 주세요：설정 > 셀룰러 > 데이터 로밍",
        "vi|Bạn mở các mục sau trong cài đặt: Settings > Cellular > Data Roaming|Bạn mở các mục sau trong cài đặt: Cài đặt > Di động > Chuyển vùng dữ liệu",
        "en|Please open these menus: Cài đặt > Di động > Chuyển vùng dữ liệu|Please open these menus: Settings > Cellular > Data Roaming"})
    void registeredTermsAreTranslatedByTheSharedGlossary(String code,String text,String expected) {
        assertThat(UiTerminology.normalize(text,new ReplyLanguagePolicy.State(code,false),List.of())).isEqualTo(expected);
    }
    @ParameterizedTest @ValueSource(strings={
        "設定を開き、回線をオン（Turn on This Line）にします。データローミング（Data Roaming）を有効にします。",
        "設定で\"Data Roaming\"を確認してください。",
        "設定で（Allow Cellular Data Switching）を確認してください。"})
    void recognizedLabelsUseOneGenerationAndLocalizedNames(String text) {
        var completion=mock(RagCompletionClient.class);var messages=List.of(new LlmChatMessage("user","eSIMの設定を教えてください。"));
        when(completion.complete(messages)).thenReturn(text);
        var reply=new GroundedReplyComposer(completion,new ObjectMapper()).compose(messages,ja,List.of());
        assertThat(reply.status()).isEqualTo(AnswerStatus.ANSWERED);assertThat(reply.text()).doesNotContain("Data Roaming","Turn on This Line","Allow Cellular Data Switching");assertThat(reply.repaired()).isFalse();
        verify(completion).complete(messages);verifyNoMoreInteractions(completion);
    }
    @ParameterizedTest @ValueSource(strings={
        "設定を確認してください。 Please enable `Data Roaming` on your phone.",
        "設定で「Please enable Data Roaming on your phone」を確認してください。",
        "設定で（Turn on This Line and contact support）を確認してください。",
        "設定を確認してください。 Please select (Turn on This Line) now.",
        "設定で `Data Roaming` を確認してください。 Hãy mở Cài đặt.",
        "設定で `Data Roaming` を確認してください。请开启数据漫游。"})
    void glossaryDoesNotHideForeignInstructions(String text) {
        assertThat(OutputLanguageAssessment.assess(UiTerminology.normalize(text,ja,List.of()),ja,List.of())).isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
    }
    @Test void anotherCjkLanguageIsStillForeignAfterUiLocalization() {
        assertThat(OutputLanguageAssessment.assess(UiTerminology.normalize("请开启（Data Roaming）。",ja,List.of()),ja,List.of()))
                .isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
    }
    @Test void capturedVietnameseMenuLeakIsLocalizedWithoutASecondCompletion() {
        String text="設定からモバイル通信を開きます。eSIM du lịch（旅行用eSIM）を選択します。Đường dây này（この回線をオンにする）とデータローミングを有効にします。";
        var completion=mock(RagCompletionClient.class);var messages=List.of(new LlmChatMessage("user","データローミングを有効にする方法を教えてください。"));when(completion.complete(messages)).thenReturn(text);
        var reply=new GroundedReplyComposer(completion,new ObjectMapper()).compose(messages,ja,List.of());
        assertThat(reply.status()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(reply.text()).isEqualTo("設定からモバイル通信を開きます。旅行用eSIMを選択します。「この回線をオンにする」とデータローミングを有効にします。");
        verify(completion).complete(messages);verifyNoMoreInteractions(completion);
    }
    @Test void namesFactsAndNegationsSurviveGlossaryLocalization() {
        String text="まだ有効にしないでください。Travel eSIM PremiumはSKU JP-30D-10GB、SKU-Settings-01です。価格101,000 VND、30日、10 GB、APN Cellular.Data、net.example、https://help.example/Settings。Cài đặtを確認します。";
        String result=UiTerminology.normalize(text,ja,List.of("Travel eSIM Premium","net.example","https://help.example/a"));
        assertThat(result).contains("しない","Travel eSIM Premium","JP-30D-10GB","SKU-Settings-01","101,000 VND","30日","10 GB","Cellular.Data","net.example","https://help.example/Settings","設定").doesNotContain("Cài đặt");
    }
    @Test void unsupportedTermsAreNotGuessedOrErased() {
        assertThat(UiTerminology.normalize("独自メニューFoo-ZXとChính sách mới",ja,List.of())).isEqualTo("独自メニューFoo-ZXとChính sách mới");
        assertThat(OutputLanguageAssessment.assess("请看 `data roaming`。",new ReplyLanguagePolicy.State("zh-CN",false),List.of())).isEqualTo(OutputLanguageAssessment.Result.MISMATCH);
    }
    @Test void foreignProseStillUsesOnlyOneRepairAndCannotInjectNewFacts() {
        var completion=mock(RagCompletionClient.class);when(completion.complete(anyList())).thenReturn("Please enable data roaming on your phone.","{\"translation\":\"eSIM du lịch（旅行用eSIM）を選択してください。\"}");
        var reply=new GroundedReplyComposer(completion,new ObjectMapper()).compose(List.of(new LlmChatMessage("user","設定を教えてください。")),ja,List.of());
        assertThat(reply.status()).isEqualTo(AnswerStatus.SAFE_FALLBACK);verify(completion,times(2)).complete(anyList());
    }
    @Test void translatedNetworkControlsStillCannotBePresentedAsAlternatives() {
        var completion=mock(RagCompletionClient.class);when(completion.complete(anyList())).thenReturn("Chuyển vùng dữ liệu または Cho phép chuyển đổi dữ liệu di động を有効にしてください。");
        var reply=new GroundedReplyComposer(completion,new ObjectMapper()).compose(List.of(new LlmChatMessage("user","設定を教えてください。")),ja,List.of());
        assertThat(reply.status()).isEqualTo(AnswerStatus.NEEDS_DETAILS);verify(completion).complete(anyList());
    }
    @ParameterizedTest @ValueSource(strings={"vi","en","zh-CN","ko-KR","ja-JP"})
    void everyRegisteredLocaleHasAllRuntimeGlossaryEntries(String code) {
        String source="Settings; Cellular; Cellular Data; Cellular Data Options; Data Roaming; Turn On This Line; Allow Cellular Data Switching; Travel eSIM; Airplane Mode; Add eSIM; Scan QR Code; Connections; SIM Manager; Mobile Networks";
        if("en".equals(code))source="Cài đặt; Di động; Dữ liệu di động; Tùy chọn dữ liệu di động; Chuyển vùng dữ liệu; Bật đường dây này; Cho phép chuyển đổi dữ liệu di động; eSIM du lịch; Chế độ máy bay; Thêm eSIM; Quét mã QR; Kết nối; Quản lý SIM; Các mạng di động";
        String prefix=switch(code){case "vi"->"Vui lòng mở các mục sau trong phần cài đặt: ";case "en"->"Please open the following menus: ";case "zh-CN"->"请查看以下设置：";case "ko-KR"->"다음 설정을 확인해 주세요: ";default->"次の設定を確認してください: ";};
        assertThat(UiTerminology.normalize(prefix+source,new ReplyLanguagePolicy.State(code,false),List.of())).isNotBlank();
    }
    @ParameterizedTest @ValueSource(strings={"または","or","hoặc","或者","또는"})
    void localizedLabelsCannotHideAnAlternativeOperatorInAnotherLanguage(String operator) {
        var completion=mock(RagCompletionClient.class);when(completion.complete(anyList())).thenReturn("Chuyển vùng dữ liệu "+operator+" Cho phép chuyển đổi dữ liệu di động を有効にしてください。");
        var reply=new GroundedReplyComposer(completion,new ObjectMapper()).compose(List.of(new LlmChatMessage("user","設定を教えてください。")),ja,List.of());
        assertThat(reply.status()).isEqualTo(AnswerStatus.NEEDS_DETAILS);verify(completion).complete(anyList());
    }
    @Test void labelsMayTouchOrdinaryUiPunctuationWithoutChangingIdentifiers() {
        String text="設定手順：Cài đặt: Di động/Đường dây này。SKU-Settings-01、APN Cellular.Data、https://help.example/Settings は変更しないでください。";
        String result=UiTerminology.normalize(text,ja,List.of());
        assertThat(result).contains("設定:","モバイル通信/「この回線をオンにする」","SKU-Settings-01","Cellular.Data","https://help.example/Settings","変更しない").doesNotContain("Cài đặt","Đường dây này");
    }
    @Test void englishDataAliasesUseEnglishSourceAndDuplicateParentheticalsAreStripped() {
        var vi=new ReplyLanguagePolicy.State("vi",false);
        assertThat(UiTerminology.normalize("Bạn mở Cellular Data và Cellular Data Options.",vi,List.of()))
                .isEqualTo("Bạn mở Dữ liệu di động và Tùy chọn dữ liệu di động.");
        assertThat(UiTerminology.normalize("Bạn mở Mobile Data và Mobile Data Options.",vi,List.of()))
                .isEqualTo("Bạn mở Dữ liệu di động và Tùy chọn dữ liệu di động.");
        assertThat(UiTerminology.normalize("Cài đặt (Settings)を開いてください。",ja,List.of()))
                .isEqualTo("設定を開いてください。");
        assertThat(UiTerminology.normalize("設定 (設定)と設定（Cài đặt）を確認してください。",ja,List.of()))
                .isEqualTo("設定と設定を確認してください。");
    }
}
