package com.blueai.controller.studio;

import com.blueai.service.task.PublishedBotApiService;
import com.blueai.repository.auth.UserRepository;
import com.blueai.model.rag.document.RagDocument;
import com.blueai.repository.rag.document.RagDocumentRepository;
import com.blueai.view.studio.BotStudioDtos.*;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.blueai.model.auth.User;
import com.blueai.model.auth.UserRole;
import com.blueai.model.rag.chat.LlmChatMessage;
import com.blueai.model.studio.BotCreationTemplate;
import com.blueai.model.studio.DialogContextReusePolicy;
import com.blueai.model.studio.DialogNextStep;
import com.blueai.model.studio.DialogNodeType;
import com.blueai.service.rag.chat.BilingualReplyService;
import com.blueai.service.rag.chat.RagChatService;
import com.blueai.service.rag.chat.RagCompletionClient;
import com.blueai.service.rag.chat.RagRestClientFactory;
import com.blueai.service.studio.BotRuntimeService;
import com.blueai.service.studio.BotStudioService;

/** Real runtime/HTTP/persistence with controlled provider responses. Live-provider acceptance is separate. */
@SpringBootTest(properties={"spring.datasource.url=${BLUEAI_KOREAN_QA_DB_URL:jdbc:h2:mem:korean-integration;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE}",
        "spring.datasource.driver-class-name=${BLUEAI_KOREAN_QA_DB_DRIVER:org.h2.Driver}","app.rag.retrieval-base-url=http://korean-rag.test",
        "app.widget.allowed-origins=https://shop.example.test"})
@AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class KoreanChatIntegrationTest {
    static final String ANSWER="휴대전화 설정에서 eSIM을 추가하고 QR 코드를 스캔해 주세요. 총 10 GB를 7일 동안 사용할 수 있습니다.";
    static final String GREETING="안녕하세요! eSIM과 설치 방법을 안내해 드립니다.";
    static final String MISSING="방문하실 국가를 알려 주세요.";
    @Autowired UserRepository users;
    @Autowired RagDocumentRepository documents;
    @Autowired BotStudioService studio;
    @Autowired BotRuntimeService runtime;
    @Autowired PublishedBotApiService published;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired RagChatService chat;
    @Value("${app.rag.requests-per-user-per-minute:30}") int previewLimit;
    @MockitoBean RagRestClientFactory factory;
    @MockitoBean RagCompletionClient completion;
    MockRestServiceServer retrieval;
    User owner;
    RagDocument approved,restricted;
    List<List<LlmChatMessage>> prompts;

    @BeforeEach void setup() {
        owner=users.saveAndFlush(new User(UUID.randomUUID()+"@korean.test","unused-hash","Korean QA",UserRole.ADMIN));
        approved=document("Approved guide");restricted=document("RESTRICTED_QA_SECRET");
        RestClient.Builder builder=RestClient.builder();retrieval=MockRestServiceServer.bindTo(builder).build();
        when(factory.create()).thenAnswer(i->builder.clone());prompts=new ArrayList<>();
        when(completion.complete(anyList())).thenAnswer(i->{
            List<LlmChatMessage> messages=List.copyOf(i.getArgument(0));prompts.add(messages);
            String system=messages.getFirst().content();
            assertThat(system).doesNotContain("RESTRICTED_QA_SECRET",restricted.getId());
            if(system.contains("Korean (ko-KR)"))return ANSWER;
            if(system.contains("English (en)"))return "Please add the eSIM and scan the QR code. The plan includes 10 GB for 7 days.";
            if(system.contains("Vietnamese (vi)"))return "Bạn hãy thêm eSIM và quét mã QR. Gói có 10 GB trong 7 ngày.";
            if(system.contains("Simplified Chinese (zh-CN)"))return "请添加eSIM并扫描二维码。套餐包含10 GB流量，有效期7天。";
            throw new AssertionError("Missing supported language instruction");
        });
    }
    @AfterEach void verifyRequests(){retrieval.verify();}
    RagDocument document(String name){var d=new RagDocument(owner,name,UUID.randomUUID().toString(),"text/plain",100,500,50);d.markReady(1);return documents.saveAndFlush(d);}
    BotConfigurationResponse bot(boolean dialog,boolean core,boolean withDocuments) {
        var config=studio.create(owner.getId(),new CreateBotRequest("Korean QA "+UUID.randomUUID(),"Controlled QA","vi-VN","Asia/Ho_Chi_Minh",true,BotCreationTemplate.RAG_DIALOG_DEMO));
        var b=config.bot();
        List<IntentInput> intents=List.of(new IntentInput("greeting","",List.of("안녕하세요","안녕하십니까")),new IntentInput("plan","",List.of("요금제 문의","여행 상품 문의")));
        List<EntityInput> entities=List.of(new EntityInput("country","",List.of(new EntityValueInput("Japan",List.of("일본")),new EntityValueInput("Vietnam",List.of("베트남")))));
        List<DialogNodeInput> nodes=List.of(node("welcome",DialogNodeType.WELCOME,null,null,"Xin chào! Mình có thể giúp gì cho bạn?",new DialogReplyInput(GREETING,null,null),0),
                node("greeting",DialogNodeType.ROUTE,"greeting",null,"Xin chào! Mình có thể giúp gì cho bạn?",new DialogReplyInput(GREETING,null,null),1),
                node("plan",DialogNodeType.ROUTE,"plan","country","Gói {{country}} có 10 GB trong 7 ngày.",new DialogReplyInput("{{country}} 상품은 총 10 GB를 7일 동안 사용할 수 있습니다.",MISSING,"국가를 다시 알려 주세요."),2),
                node("fallback",DialogNodeType.FALLBACK,null,null,"Mình chưa hiểu yêu cầu này. Bạn thử diễn đạt theo cách khác nhé.",new DialogReplyInput("요청을 다시 알려 주세요.",null,null),100));
        return studio.save(owner.getId(),b.id(),new SaveConfigurationRequest(b.draftRevision(),b.name(),b.description(),b.locale(),b.timezone(),core,"",intents,entities,nodes,config.customization(),dialog,withDocuments?List.of(approved.getId()):List.of()));
    }
    DialogNodeInput node(String name,DialogNodeType type,String intent,String entity,String text,DialogReplyInput translated,int priority) {
        return new DialogNodeInput(name,type,null,intent,null,null,entity,text,"Bạn đi nước nào?",DialogNextStep.WAIT_FOR_REPLY,null,"Vui lòng cho biết quốc gia.",priority,DialogContextReusePolicy.NONE,null,null,null,Map.of("ko-KR",translated));
    }
    CreateWidgetSessionResponse session(BotConfigurationResponse b){studio.publish(owner.getId(),b.bot().id());return runtime.createSession(b.bot().publicKey(),"127.0.0.91");}
    RuntimeMessageResponse message(CreateWidgetSessionResponse s,String text,String id){return runtime.message(s.sessionId(),s.accessToken(),new RuntimeMessageRequest(id,text),"127.0.0.91");}
    void retrieval(String... questions) {
        for(String question:questions)retrieval.expect(requestTo("http://korean-rag.test/v1/retrieval/search"))
                .andExpect(header("X-Worker-Api-Key","test-worker-api-key-for-integration-tests"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.query").value(question))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.allowedDocumentIds.length()").value(1))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.allowedDocumentIds[0]").value(approved.getId()))
                .andRespond(withSuccess("{\"matches\":[{\"documentId\":\""+approved.getId()+"\",\"chunkId\":\"a\",\"content\":\"Cài đặt > Thêm eSIM; 10 GB; 7 ngày.\",\"score\":0.9},{\"documentId\":\""+restricted.getId()+"\",\"chunkId\":\"b\",\"content\":\"RESTRICTED_QA_SECRET\",\"score\":0.99}]}",MediaType.APPLICATION_JSON));
    }
    JsonNode state(String session)throws Exception{return mapper.readTree(jdbc.queryForObject("select state_json from studio_bot_sessions where id=?",String.class,session));}
    @Test void publicRagKeepsOriginalQueryScopesDocumentsAndHidesSources()throws Exception {
        var s=session(bot(true,true,true));String question="안녕하세요. iPhone에서 eSIM을 어떻게 설치하나요?";retrieval(question);
        mvc.perform(post("/api/v1/runtime/sessions/"+s.sessionId()+"/messages").header("Origin","https://shop.example.test").header("X-Widget-Token",s.accessToken())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(new RuntimeMessageRequest("rag",question))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result.message").value(ANSWER))
                .andExpect(jsonPath("$.result.sources").doesNotExist()).andExpect(jsonPath("$.result.context").doesNotExist()).andExpect(jsonPath("$.result.trace").doesNotExist());
        assertThat(state(s.sessionId()).path("dialogContext").path("replyLanguage").asText()).isEqualTo("ko-KR");
        assertThat(prompts.getFirst().getFirst().content()).contains("Korean (ko-KR)");verify(completion,times(1)).complete(anyList());
    }
    @Test void languageSwitchReplayAndSecondVisitorRemainIndependent()throws Exception {
        var b=bot(false,true,true);var a=session(b);var other=runtime.createSession(b.bot().publicKey(),"127.0.0.92");
        String first="한국어로 답변해 주세요. eSIM을 어떻게 설치하나요?",english="Please answer in English. How do I install eSIM?";
        retrieval(first,"iPhone 15",english,"Tôi cần hướng dẫn cài eSIM");
        var initial=message(a,first,"one");assertThat(initial.result().message()).isEqualTo(ANSWER);
        assertThat(message(a,"iPhone 15","two").result().message()).isEqualTo(ANSWER);
        assertThat(message(a,english,"three").result().message()).contains("Please add");
        var before=state(a.sessionId());assertThat(message(a,first,"one")).isEqualTo(initial);assertThat(state(a.sessionId())).isEqualTo(before);
        assertThat(runtime.message(other.sessionId(),other.accessToken(),new RuntimeMessageRequest("vi","Tôi cần hướng dẫn cài eSIM"),"127.0.0.92").result().message()).startsWith("Bạn hãy");
        assertThat(state(a.sessionId()).path("dialogContext").path("replyLanguage").asText()).isEqualTo("en");
        assertThat(state(other.sessionId()).path("dialogContext").path("replyLanguage").asText()).isEqualTo("vi");verify(completion,times(4)).complete(anyList());
    }
    @Test void storedDialogAndKoreanParticlesWorkWithCoreOffThenCancelClearsPendingTask()throws Exception {
        var s=session(bot(true,false,true));assertThat(message(s,"안녕하세요","hi").result().message()).isEqualTo(GREETING);
        assertThat(message(s,"요금제 문의","ask").result().message()).isEqualTo(MISSING);
        assertThat(message(s,"일본으로","country").result().message()).contains("Japan","7일","10 GB");
        message(s,"요금제 문의","again");assertThat(message(s,"취소","cancel").result().message()).contains("취소");
        assertThat(state(s.sessionId()).path("dialogContext").path("pendingEntity").asText("")).isEmpty();verifyNoInteractions(completion,factory);
    }
    @ParameterizedTest @CsvSource(delimiter='|',value={"ko-KR|안녕하세요! eSIM과 설치 방법을 안내해 드립니다.","ko|안녕하세요! eSIM과 설치 방법을 안내해 드립니다.","en|Hello! How can I help you?","vi|Xin chào! Mình có thể giúp gì cho bạn?","zh-CN|您好！有什么可以帮您？"})
    void previewAcceptsKoreanAndCanonicalizesContext(String locale,String expected)throws Exception {
        var b=bot(true,false,true);var context=new PreviewContext(null,null,null,Map.of(),null,Map.of(),null,locale,true);
        mvc.perform(post("/api/v1/studio/bots/"+b.bot().id()+"/preview").with(jwt().jwt(j->j.subject(owner.getId())).authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(new PreviewRequest("안녕하세요",context))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.message").value(expected)).andExpect(jsonPath("$.context.replyLanguage").value(locale.equals("ko")?"ko-KR":locale));
        verifyNoInteractions(completion,factory);
    }
    @Test void firstPreviewCanRecoverKoreanFromUserHistoryWithoutTrustingTheAssistant()throws Exception {
        var b=bot(true,false,true);
        var request=new PreviewRequest("네",null,null,List.of(new PreviewHistoryMessage("user","한국어로 답변해 주세요."),new PreviewHistoryMessage("assistant","Please answer in English.")));
        mvc.perform(post("/api/v1/studio/bots/"+b.bot().id()+"/preview").with(jwt().jwt(j->j.subject(owner.getId())).authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(request)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.context.replyLanguage").value("ko-KR"))
                .andExpect(jsonPath("$.message").value("요청을 다시 알려 주세요."));
        verifyNoInteractions(completion,factory);
    }
    @Test void firstPreviewRateLimitKeepsKoreanAndRetryAfterWithoutCallingProviders()throws Exception {
        var b=bot(true,false,true);for(int i=0;i<previewLimit;i++)chat.checkUserQuota(owner.getId());
        mvc.perform(post("/api/v1/studio/bots/"+b.bot().id()+"/preview").with(jwt().jwt(j->j.subject(owner.getId())).authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(new PreviewRequest("한국어로 답변해 주세요.",null))))
                .andExpect(status().isTooManyRequests()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("RAG_RATE_LIMITED"))
                .andExpect(jsonPath("$.message").value(BilingualReplyService.localizedError("RAG_RATE_LIMITED","","ko-KR")));
        verifyNoInteractions(completion,factory);
    }
    @Test void providerQuotaIsNotRetriedAndReturnsKoreanWithTheOriginalHttpStatus()throws Exception {
        var s=session(bot(false,true,true));String text="한국어로 답변해 주세요. eSIM은 어떻게 설치하나요?";retrieval(text);
        doThrow(new com.blueai.config.auth.ApiException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,"AI_PROVIDER_RATE_LIMITED","PRIVATE_PROVIDER_DETAIL")).when(completion).complete(anyList());
        mvc.perform(post("/api/v1/runtime/sessions/"+s.sessionId()+"/messages").header("Origin","https://shop.example.test").header("X-Widget-Token",s.accessToken())
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(new RuntimeMessageRequest("quota",text))))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("AI_PROVIDER_RATE_LIMITED"))
                .andExpect(jsonPath("$.message").value(BilingualReplyService.localizedError("AI_PROVIDER_RATE_LIMITED","","ko-KR")));
        verify(completion,times(1)).complete(anyList());
    }
    @Test void noPublicDocumentsReturnsKoreanInsufficientWithoutProviderCalls() {
        var s=session(bot(false,true,false));assertThat(message(s,"eSIM은 어떻게 설치하나요?","none").result().message()).contains("확인된 정보");verifyNoInteractions(completion,factory);
    }
    @Test void wrongProviderLanguageGetsOnlyOneRepairAndSafeKoreanFallback() {
        var s=session(bot(false,true,true));String text="한국어로 답변해 주세요. eSIM은 어떻게 설치하나요?";retrieval(text);
        doReturn("Please enable data roaming.").when(completion).complete(anyList());
        var reply=message(s,text,"bad").result();assertThat(reply.fallback()).isTrue();assertThat(reply.message()).contains("고객센터").doesNotContain("LLM_RESPONSE_LANGUAGE_MISMATCH","Please");
        verify(completion,times(2)).complete(anyList());
    }
    @Test void publishedIntegrationApiKeepsSessionAndExactMessageReplay()throws Exception {
        var b=bot(false,true,true);studio.publish(owner.getId(),b.bot().id());String key=(String)published.settings(owner.getId(),b.bot().id(),false).get("apiKey");
        String question="한국어로 답변해 주세요. eSIM은 어떻게 설치하나요?";retrieval(question,"iPhone 15");
        var body=mapper.createObjectNode().put("userId","korean-qa").put("conversationId","trip-qa").put("channel","telegram").put("messageId","one").put("message",question);
        var first=api(key,body);body.put("messageId","two").put("message","iPhone 15");var second=api(key,body);var replay=api(key,body);
        assertThat(first.path("answer").asText()).isEqualTo(ANSWER);assertThat(second.path("answer").asText()).isEqualTo(ANSWER);
        assertThat(second.path("sessionId")).isEqualTo(first.path("sessionId"));assertThat(replay).isEqualTo(second);
        assertThat(second.has("sources")).isFalse();assertThat(second.has("context")).isFalse();verify(completion,times(2)).complete(anyList());
    }
    JsonNode api(String key,JsonNode body)throws Exception {
        var response=mvc.perform(post("/api/v1/ai/tasks/chat").header("Authorization","Bearer "+key).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
                .andExpect(status().isOk()).andReturn().getResponse();return mapper.readTree(response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }
}
