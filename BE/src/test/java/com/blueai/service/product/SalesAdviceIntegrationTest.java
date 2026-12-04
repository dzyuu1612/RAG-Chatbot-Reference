package com.blueai.service.product;

import com.blueai.repository.auth.UserRepository;
import com.blueai.view.rag.chat.AskQuestionRequest;
import com.blueai.model.rag.conversation.Conversation;
import com.blueai.repository.rag.conversation.ConversationRepository;
import com.blueai.view.studio.BotStudioDtos.*;
import com.blueai.model.studio.BotCreationTemplate;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.blueai.model.auth.User;
import com.blueai.model.auth.UserRole;
import com.blueai.model.product.ProductDataRequirement;
import com.blueai.model.product.ProductFacts;
import com.blueai.model.product.ProductSalesRequirements;
import com.blueai.repository.product.ProductRepository;
import com.blueai.service.rag.chat.RagChatService;
import com.blueai.service.rag.chat.RagCompletionClient;
import com.blueai.service.rag.chat.RagRestClientFactory;
import com.blueai.service.studio.BotRuntimeService;
import com.blueai.service.studio.BotStudioService;

/** Real SQL filtering, persisted conversations and the three runtime entry points; no provider calls. */
@SpringBootTest(properties={"app.products.api-key=synthetic-audit-key","app.products.auto-sync-enabled=false",
        "app.products.public-advice-enabled=true","app.products.selling-price-currency-confirmed=true"})
@ActiveProfiles("test") @Transactional
class SalesAdviceIntegrationTest {
    @Autowired ProductCatalogService catalog;
    @Autowired ProductRepository products;
    @Autowired UserRepository users;
    @Autowired ConversationRepository conversations;
    @Autowired ObjectMapper mapper;
    @Autowired BotStudioService studio;
    @Autowired BotRuntimeService runtime;
    @Autowired RagChatService chat;
    @Autowired(required=false) ProductHybridExtractor hybridExtractor;
    @MockitoBean BluecomProductClient upstream;
    @MockitoBean RagCompletionClient completion;
    @MockitoBean RagRestClientFactory retrieval;
    @BeforeEach void setup(){products.deleteAll();}
    ObjectNode plan(String sku,String country,int days,int gb,String price,String network) {
        var value=mapper.createObjectNode().put("sku",sku).put("name","Travel offer").put("sellingPrice",new BigDecimal(price)).put("currencyCode","VND");
        value.putObject("extraData").put("location",country).put("duration",days).put("volume",Integer.toString(gb*1024)).put("dataType",1).put("speed",network).put("supportTopUpType",1);
        return value;
    }
    void sync(List<JsonNode> values){when(upstream.fetchAll()).thenReturn(values);catalog.sync();clearInvocations(upstream);}
    void seed(){sync(List.of(plan("US-SMALL","US",30,3,"121000","4G"),plan("US-OTHER","US,CA",30,3,"146000","4G/5G"),
            plan("US-MEDIUM","US",30,5,"163000","5G"),plan("DASH-US-10GB-30D","US",30,10,"275000","4G/5G"),
            plan("JP-SMALL","JP",7,3,"86000","4G"),plan("FR-SMALL","FR",7,3,"70000","4G")));}
    BotConfigurationResponse bot(User owner,boolean core) {
        var created=studio.create(owner.getId(),new CreateBotRequest("Sales audit "+UUID.randomUUID(),"Synthetic integration test","vi-VN","Asia/Ho_Chi_Minh",true,BotCreationTemplate.RAG_DIALOG_DEMO));
        var b=created.bot();
        var saved=studio.save(owner.getId(),b.id(),new SaveConfigurationRequest(b.draftRevision(),b.name(),b.description(),b.locale(),b.timezone(),core,b.customInstructions(),created.intents(),created.entities(),created.dialogNodes(),created.customization(),true,List.of()));
        studio.publish(owner.getId(),b.id());studio.activate(owner.getId(),b.id());return saved;
    }
    @Test void requiredNetworkIsAppliedBeforeSixResultAndPageBoundaries() {
        List<JsonNode> values=new ArrayList<>();
        for(int i=0;i<70;i++)values.add(plan("LOW-"+i,"US",30,3,"1","4G"));
        values.add(plan("VERIFIED-5G","US",30,3,"100","5G"));
        values.add(plan("UNVERIFIED-NETWORK","US",30,3,"2","unknown"));sync(values);
        var requirement=new ProductSalesRequirements(null,Set.of("5G"),null,false,Set.of(),List.of());
        assertThat(catalog.adviceSnapshot(Set.of("US"),30,null,null,null,requirement).facts()).extracting(ProductFacts::sku).containsExactly("VERIFIED-5G");
        verifyNoInteractions(completion,retrieval);verifyNoInteractions(upstream);
    }
    @Test void unverifiedTopupFlagsNeverBecomeTrue(){
        var missing=plan("MISSING","US",30,3,"1","5G");((ObjectNode)missing.get("extraData")).remove("supportTopUpType");
        var other=plan("UNCONFIRMED","US",30,3,"2","5G");((ObjectNode)other.get("extraData")).put("supportTopUpType",2);
        sync(List.of(missing,other,plan("NO-TOPUP","US",30,3,"3","5G")));
        var requirement=new ProductSalesRequirements(true,Set.of(),null,false,Set.of(),List.of());
        assertThat(catalog.adviceSnapshot(Set.of("US"),30,null,null,null,requirement).facts()).isEmpty();
    }
    @Test void exactDataAndFractionalGroupBudgetRemainExactInSql(){
        sync(List.of(plan("SMALL","US",30,3,"33.3333","4G"),plan("TOO-EXPENSIVE","US",30,3,"33.3334","4G"),plan("TOO-LARGE","US",30,5,"1","4G")));
        var requirement=new ProductSalesRequirements(null,Set.of(),3,true,Set.of(),List.of());
        var budget=requirement.perUnit(new ProductCatalogService.Budget(new BigDecimal("100"),"VND"));
        var data=new ProductDataRequirement(new BigDecimal("3072"),ProductFacts.DataAllowance.Period.TOTAL,false,ProductDataRequirement.Relation.EXACT);
        var found=catalog.adviceSnapshot(Set.of("US"),30,budget,null,data);
        assertThat(found.facts()).extracting(ProductFacts::sku).containsExactly("SMALL");
        assertThat(found.facts()).allSatisfy(f->assertThat(f.sellingPrice().multiply(BigDecimal.valueOf(3))).isLessThanOrEqualTo(new BigDecimal("100")));
    }
    @Test void comparisonUsesOneFreshSnapshotAndRequestedIdentityOrder(){
        seed();var result=catalog.comparisonSnapshot(List.of("DASH-US-10GB-30D","US-SMALL"));
        assertThat(result.facts()).extracting(ProductFacts::sku).containsExactly("DASH-US-10GB-30D","US-SMALL");
        assertThat(result.facts()).extracting(f->f.provenance().snapshotId()).containsOnly(result.facts().getFirst().provenance().snapshotId());
    }
    static List<String[]> scripts(){return List.of(
        new String[]{"Tư vấn eSIM Mỹ 30 ngày không quá 200000 VND","Không cần 10GB đâu","Chính xác 3GB tổng dung lượng","So sánh hai gói đầu cho tôi","DASH-US-10GB-30D giá bao nhiêu?","Tư vấn eSIM Nhật Bản 7 ngày","Đổi sang Paris, vẫn 7 ngày","Pháp","Tư vấn eSIM Mỹ 30 ngày chỉ chọn gói có thể nạp thêm dung lượng"},
        new String[]{"Recommend USA eSIM 30 days for no more than 200000 VND","I don't need 10GB","Exactly 3GB total","Compare the first two options","Price for DASH-US-10GB-30D?","Recommend Japan eSIM 7 days","Change to Paris, still 7 days","France","Recommend USA eSIM 30 days with top-up support"},
        new String[]{"推荐美国eSIM30天，不超过200000 VND","不需要10GB","正好3GB总流量","比较前两款套餐","DASH-US-10GB-30D价格是多少？","推荐日本eSIM7天","改去巴黎，还是7天","法国","推荐美国eSIM30天，可充值"},
        new String[]{"미국 eSIM 30일 200000 VND 이하로 추천해 주세요.","10GB는 필요 없어요","정확히 3GB 총 데이터","첫 두 상품을 비교해 주세요.","DASH-US-10GB-30D 가격이 얼마인가요?","일본 eSIM 7일 추천해 주세요.","목적지를 파리로 변경하고 7일로 할게요.","프랑스","미국 eSIM 30일 추가 충전 가능한 상품 추천"},
        new String[]{"アメリカeSIM30日、予算20万VND以内でおすすめしてください。","10GBはいらないです。","ちょうど3GB合計でお願いします。","最初の二つのプランを比較してください。","DASH-US-10GB-30Dの価格を教えてください。","日本eSIM7日をおすすめしてください。","行き先をパリに変更します。7日です。","フランス","アメリカeSIM30日、追加チャージ可能な商品をおすすめしてください。"});}
    static java.util.stream.Stream<Arguments> languageScripts(){return scripts().stream().map(q->Arguments.of((Object)q));}
    @ParameterizedTest @MethodSource("languageScripts")
    void salesAdviceHasTheSameMeaningOnChatPreviewAndPublicRuntime(String[] questions)throws Exception {
        seed();User owner=users.saveAndFlush(new User(UUID.randomUUID()+"@example.test","unused","Sales audit",UserRole.ADMIN));
        String address="127.12."+Math.floorMod(owner.getId().hashCode(),200)+".2";
        var config=bot(owner,true);var session=runtime.createSession(config.bot().publicKey(),address);
        var conversation=conversations.saveAndFlush(new Conversation(owner,"Synthetic sales audit"));PreviewContext preview=null;
        for(int i=0;i<questions.length;i++) {
            var a=chat.ask(owner.getId(),conversation.getId(),new AskQuestionRequest(questions[i]));
            var p=studio.preview(owner.getId(),config.bot().id(),new PreviewRequest(questions[i],preview));preview=p.context();
            String id=UUID.randomUUID().toString();var request=new RuntimeMessageRequest(id,questions[i]);
            var w=runtime.message(session.sessionId(),session.accessToken(),request,address);
            assertThat(runtime.message(session.sessionId(),session.accessToken(),request,address)).isEqualTo(w);
            List<String> answers=List.of(a.assistantMessage().content(),p.message(),w.result().message());
            assertThat(answers).allSatisfy(text->assertThat(text).doesNotContain("data_usage","[S1]","LLM_RESPONSE","RAG API"));
            if(i==1||i==6)assertThat(a.assistantMessage().answerStatus().name()).isEqualTo("NEEDS_DETAILS");
            else if(i==8)assertThat(a.assistantMessage().answerStatus().name()).isEqualTo("INSUFFICIENT_EVIDENCE");
            else assertThat(a.assistantMessage().answerStatus().name()).isEqualTo("ANSWERED");
            if(i==0)assertThat(a.sources()).hasSize(3);
            if(i==2||i==3)assertThat(a.sources()).hasSize(2);
            if(i==4)assertThat(a.sources()).extracting(s->s.chunkId()).containsExactly("DASH-US-10GB-30D");
            if(i==7)assertThat(a.sources()).extracting(s->s.chunkId()).containsExactly("FR-SMALL");
            if(i==8)assertThat(answers).allSatisfy(text->assertThat(text).doesNotContain("- US-"));
        }
        verifyNoInteractions(completion,retrieval);verifyNoInteractions(upstream);
    }
    @ParameterizedTest @MethodSource("com.blueai.service.product.ProductSalesQualificationTest#languages")
    void qualificationIsSharedByPersistedChatPreviewAndWidget(String language,String opening,String country,String days)throws Exception {
        sync(List.of(plan("TW-ONE","TW",7,3,"100000","4G"),plan("TW-TWO","TW",10,5,"150000","5G"),
                plan("TW-THREE","TW",30,10,"200000","5G"),plan("TW-FOUR","TW",30,20,"300000","5G")));
        User owner=users.saveAndFlush(new User(UUID.randomUUID()+"@example.test","unused","Qualification QA",UserRole.ADMIN));
        var config=bot(owner,true);String address="127.13."+Math.floorMod(owner.getId().hashCode(),200)+".2";
        var session=runtime.createSession(config.bot().publicKey(),address);
        var conversation=conversations.saveAndFlush(new Conversation(owner,"Qualification QA"));PreviewContext preview=null;
        String[] questions={opening,country,days};
        for(int index=0;index<questions.length;index++) {
            String question=questions[index];
            var a=chat.ask(owner.getId(),conversation.getId(),new AskQuestionRequest(question));
            var p=studio.preview(owner.getId(),config.bot().id(),new PreviewRequest(question,preview));
            preview=mapper.readValue(mapper.writeValueAsString(p.context()),PreviewContext.class);
            var request=new RuntimeMessageRequest(UUID.randomUUID().toString(),question);
            var w=runtime.message(session.sessionId(),session.accessToken(),request,address);
            assertThat(runtime.message(session.sessionId(),session.accessToken(),request,address)).isEqualTo(w);
            String expected=index<2?"NEEDS_DETAILS":"ANSWERED";
            assertThat(a.assistantMessage().answerStatus().name()).isEqualTo(expected);
            assertThat(p.answerStatus().name()).isEqualTo(expected);assertThat(w.result().answerStatus().name()).isEqualTo(expected);
            for(String text:List.of(a.assistantMessage().content(),p.message(),w.result().message())) {
                assertThat(text).doesNotContain("[S1]","LLM_RESPONSE","RAG API");
                if(index<2)assertThat(text).doesNotContain("TW-ONE","TW-TWO","TW-THREE");
                else assertThat(text).contains("TW-ONE").doesNotContain("TW-FOUR");
            }
        }
        verifyNoInteractions(completion,retrieval);verifyNoInteractions(upstream);
    }
    @Test void cataloguePagesKeepVerifiedIdentityAcrossSqlPageBoundaries() {
        List<JsonNode> values=new ArrayList<>();
        for(int i=0;i<75;i++)values.add(plan("TW-"+i,"TW",7,3,Integer.toString(100+i),"4G"));
        sync(values);
        var one=catalog.browseSnapshot(Set.of("TW"),null,null,null,ProductSalesRequirements.empty(),0);
        var eleven=catalog.browseSnapshot(Set.of("TW"),null,null,null,ProductSalesRequirements.empty(),11);
        assertThat(one.facts()).hasSize(7);assertThat(eleven.facts()).hasSize(7);
        assertThat(eleven.facts()).extracting(ProductFacts::sku).containsExactly("TW-66","TW-67","TW-68","TW-69","TW-70","TW-71","TW-72");
    }
    @Test void coreOffBotsRemainInDialogWithoutAnyProviderOrProductCall(){
        User owner=users.saveAndFlush(new User(UUID.randomUUID()+"@example.test","unused","Dialog audit",UserRole.ADMIN));var config=bot(owner,false);
        var session=runtime.createSession(config.bot().publicKey(),"127.12.1.1");
        var reply=runtime.message(session.sessionId(),session.accessToken(),new RuntimeMessageRequest(UUID.randomUUID().toString(),"Tư vấn eSIM Mỹ 30 ngày"),"127.12.1.1");
        assertThat(reply.result().message()).doesNotContain("data_usage","Plans in the synchronized catalogue","Các gói trong bản danh mục");
        verifyNoInteractions(upstream,completion,retrieval);
    }

    @Test void regionalAsiaAndGlobalQueriesAreConsistentAcrossChatPreviewAndWidget()throws Exception {
        var asia=plan("ASIA-10","JP,KR,SG",10,5,"180000","4G").put("regional","Asia");
        var global=plan("GLOBAL-7","JP,US,FR",7,3,"220000","5G").put("regional","Global");
        var jp=plan("JP-7","JP",7,3,"86000","4G");
        sync(List.of(asia,global,jp));

        User owner=users.saveAndFlush(new User(UUID.randomUUID()+"@example.test","unused","Regional audit",UserRole.ADMIN));
        var config=bot(owner,true);String address="127.14."+Math.floorMod(owner.getId().hashCode(),200)+".2";
        var session=runtime.createSession(config.bot().publicKey(),address);
        var conversation=conversations.saveAndFlush(new Conversation(owner,"Regional audit"));PreviewContext preview=null;

        String[] questions={"Tư vấn eSIM Nhật Bản 7 ngày","Gói Đông Nam Á 10 ngày","Global eSIM 7 days","Gói Châu Âu 7 ngày"};
        for(int i=0;i<questions.length;i++) {
            String q=questions[i];
            var a=chat.ask(owner.getId(),conversation.getId(),new AskQuestionRequest(q));
            var p=studio.preview(owner.getId(),config.bot().id(),new PreviewRequest(q,preview));
            preview=mapper.readValue(mapper.writeValueAsString(p.context()),PreviewContext.class);
            var req=new RuntimeMessageRequest(UUID.randomUUID().toString(),q);
            var w=runtime.message(session.sessionId(),session.accessToken(),req,address);
            assertThat(runtime.message(session.sessionId(),session.accessToken(),req,address)).isEqualTo(w);

            String expectedStatus=i==3?"NEEDS_DETAILS":"ANSWERED";
            assertThat(a.assistantMessage().answerStatus().name()).isEqualTo(expectedStatus);
            assertThat(p.answerStatus().name()).isEqualTo(expectedStatus);
            assertThat(w.result().answerStatus().name()).isEqualTo(expectedStatus);

            List<String> replies=List.of(a.assistantMessage().content(),p.message(),w.result().message());
            if(i==0) {
                assertThat(replies).allSatisfy(t->assertThat(t).contains("JP-7"));
            } else if(i==1) {
                assertThat(replies).allSatisfy(t->assertThat(t).contains("ASIA-10").doesNotContain("JP-7"));
                assertThat(a.sources()).extracting(s->s.documentId()).containsExactly("product:ASIA-10");
            } else if(i==2) {
                assertThat(replies).allSatisfy(t->assertThat(t).contains("GLOBAL-7").doesNotContain("ASIA-10","JP-7"));
                assertThat(a.sources()).extracting(s->s.documentId()).containsExactly("product:GLOBAL-7");
            } else {
                assertThat(replies).allSatisfy(t->assertThat(t).doesNotContain("JP-7","ASIA-10","GLOBAL-7"));
            }
        }
        verifyNoInteractions(completion,retrieval);verifyNoInteractions(upstream);
    }

    @Test void hybridFallbackWhenEnabledUsesRealSqlCatalogueAcrossChatPreviewAndWidget()throws Exception {
        assertThat(hybridExtractor).isNotNull();
        sync(List.of(plan("JP-7","JP",7,3,"86000","5G"),plan("KR-15","KR",15,5,"150000","4G")));
        User owner=users.saveAndFlush(new User(UUID.randomUUID()+"@example.test","unused","Hybrid audit",UserRole.ADMIN));
        var config=bot(owner,true);String address="127.15."+Math.floorMod(owner.getId().hashCode(),200)+".2";
        var session=runtime.createSession(config.bot().publicKey(),address);
        var conversation=conversations.saveAndFlush(new Conversation(owner,"Hybrid audit"));

        when(completion.completeJson(anyList(),anyInt())).thenReturn("""
                {"intent":"SALES_ADVICE","countries":["JP"],"region":null,"bundle_name":null,"days":7,"budget_amount":null,"budget_currency":null,"data_gb":null,"data_period":null,"networks":["5G"],"top_up_required":null,"confidence":0.95}
                """);
        try {
            ReflectionTestUtils.setField(hybridExtractor,"enabled",true);
            String q="I'm flying to Tokyo for a week with 5G";
            var a=chat.ask(owner.getId(),conversation.getId(),new AskQuestionRequest(q));
            var p=studio.preview(owner.getId(),config.bot().id(),new PreviewRequest(q,null));
            var w=runtime.message(session.sessionId(),session.accessToken(),new RuntimeMessageRequest(UUID.randomUUID().toString(),q),address);

            assertThat(a.assistantMessage().answerStatus().name()).isEqualTo("ANSWERED");
            assertThat(p.answerStatus().name()).isEqualTo("ANSWERED");
            assertThat(w.result().answerStatus().name()).isEqualTo("ANSWERED");
            assertThat(List.of(a.assistantMessage().content(),p.message(),w.result().message()))
                    .allSatisfy(t->assertThat(t).contains("JP-7","86,000 VND").doesNotContain("KR-15"));
            assertThat(a.sources()).extracting(s->s.documentId()).containsExactly("product:JP-7");
            verify(completion,times(3)).completeJson(anyList(),anyInt());
            verifyNoInteractions(retrieval);
        } finally {
            ReflectionTestUtils.setField(hybridExtractor,"enabled",false);
        }
    }
}
