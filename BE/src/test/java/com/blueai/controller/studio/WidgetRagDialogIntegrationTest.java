package com.blueai.controller.studio;

import com.blueai.config.auth.ApiException;
import com.blueai.model.auth.User;
import com.blueai.model.auth.UserRole;
import com.blueai.repository.auth.UserRepository;
import com.blueai.view.rag.chat.AskQuestionRequest;
import com.blueai.model.rag.conversation.Conversation;
import com.blueai.repository.rag.conversation.ConversationRepository;
import com.blueai.model.rag.document.RagDocument;
import com.blueai.repository.rag.document.RagDocumentRepository;
import com.blueai.view.studio.BotStudioDtos.*;
import com.blueai.model.studio.BotCreationTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.blueai.model.rag.chat.LlmChatMessage;
import com.blueai.service.rag.chat.RagChatService;
import com.blueai.service.rag.chat.RagCompletionClient;
import com.blueai.service.rag.chat.RagRestClientFactory;
import com.blueai.service.studio.BotRuntimeService;
import com.blueai.service.studio.BotStudioService;

@SpringBootTest(properties = {"app.rag.retrieval-base-url=http://widget-rag.test",
        "app.widget.allowed-origins=https://shop.example.test"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class WidgetRagDialogIntegrationTest {
    @Autowired UserRepository users;
    @Autowired RagDocumentRepository documents;
    @Autowired ConversationRepository conversations;
    @Autowired BotStudioService studio;
    @Autowired BotRuntimeService runtime;
    @Autowired RagChatService rag;
    @Autowired ObjectMapper mapper;
    @Autowired MockMvc mvc;
    @Autowired com.blueai.service.task.PublishedBotApiService publishedApi;
    @MockitoBean RagRestClientFactory clientFactory;
    @MockitoBean RagCompletionClient completion;
    MockRestServiceServer retrieval;
    User owner;
    RagDocument publicDocument;
    RagDocument privateDocument;
    AtomicReference<List<LlmChatMessage>> prompt;

    @BeforeEach
    void setUp() {
        owner = users.saveAndFlush(new User(UUID.randomUUID() + "@example.test", "test-unused-hash", "Widget admin", UserRole.ADMIN));
        publicDocument = document(owner, "Public FAQ", "PUBLIC_RETURN_POLICY");
        privateDocument = document(owner, "Private internal", "PRIVATE_SALARY_SECRET");
        RestClient.Builder builder = RestClient.builder();
        retrieval = MockRestServiceServer.bindTo(builder).build();
        when(clientFactory.create()).thenAnswer(invocation -> builder.clone());
        prompt = new AtomicReference<>();
        when(completion.complete(anyList())).thenAnswer(invocation -> {
            prompt.set(List.copyOf(invocation.getArgument(0)));
            if (!prompt.get().isEmpty() && prompt.get().getFirst().content().contains("Reply language for this turn: English (en)"))
                return "RAG: Returns are allowed within 7 days according to the public FAQ.";
            return "RAG: đổi trả trong 7 ngày theo FAQ công khai.";
        });
    }

    RagDocument document(User user, String filename, String key) {
        var document = new RagDocument(user, filename, UUID.randomUUID() + key, "text/plain", 100, 500, 50);
        document.markReady(1);
        return documents.saveAndFlush(document);
    }

    BotConfigurationResponse create() {
        return studio.create(owner.getId(), new CreateBotRequest("Hybrid " + UUID.randomUUID(), "Demo", "vi-VN",
                "Asia/Ho_Chi_Minh", true, BotCreationTemplate.RAG_DIALOG_DEMO));
    }

    BotConfigurationResponse configure(BotConfigurationResponse configuration, boolean dialog, boolean core, List<String> ids) {
        var bot = configuration.bot();
        return studio.save(owner.getId(), bot.id(), new SaveConfigurationRequest(bot.draftRevision(), bot.name(),
                bot.description(), bot.locale(), bot.timezone(), core, bot.customInstructions(), configuration.intents(),
                configuration.entities(), configuration.dialogNodes(), configuration.customization(), dialog, ids));
    }

    CreateWidgetSessionResponse session(BotConfigurationResponse configuration) {
        studio.publish(owner.getId(), configuration.bot().id());
        return runtime.createSession(configuration.bot().publicKey(), "127.0.0.77");
    }

    RuntimeMessageResponse message(CreateWidgetSessionResponse session, String question, String requestId) {
        return runtime.message(session.sessionId(), session.accessToken(), new RuntimeMessageRequest(requestId, question), "127.0.0.77");
    }

    void expectRetrieval(boolean publicOnly) {
        var expected = retrieval.expect(requestTo("http://widget-rag.test/v1/retrieval/search"))
                .andExpect(header("X-Worker-Api-Key", "test-worker-api-key-for-integration-tests"));
        if (publicOnly) expected.andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.allowedDocumentIds[0]").value(publicDocument.getId()))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.allowedDocumentIds.length()").value(1));
        expected.andRespond(withSuccess("""
                {"matches":[
                  {"documentId":"%s","chunkId":"public-1","content":"PUBLIC_RETURN_POLICY: đổi trả trong 7 ngày.","score":0.9},
                  {"documentId":"%s","chunkId":"private-1","content":"PRIVATE_SALARY_SECRET","score":0.99}
                ]}
                """.formatted(publicDocument.getId(), privateDocument.getId()), MediaType.APPLICATION_JSON));
    }

    @Test
    void hybridTemplateUsesDialogFirstAndRagForUnmatchedQuestionsWithOnlyPublicKnowledge() {
        var configuration = configure(create(), true, true, List.of(publicDocument.getId()));
        assertThat(configuration.bot().dialogEnabled()).isTrue();
        assertThat(configuration.bot().blueAiCoreEnabled()).isTrue();
        var session = session(configuration);
        assertThat(message(session, "xin chào", "greeting").result().message()).contains("Sản phẩm A/B");
        verifyNoInteractions(completion);
        expectRetrieval(true);
        assertThat(message(session, "Điều kiện hoàn trả hàng lỗi là gì?", "knowledge").result().message()).startsWith("RAG:");
        assertThat(prompt.get().getFirst().content()).contains("PUBLIC_RETURN_POLICY").doesNotContain("PRIVATE_SALARY_SECRET");
        assertThat(prompt.get()).anyMatch(item -> item.role().equals("user") && item.content().equals("xin chào"));
        retrieval.verify();
    }

    @Test
    void ragOnlyBypassesMatchingDialogAndPendingSlots() {
        var session = session(configure(create(), false, true, List.of(publicDocument.getId())));
        assertThat(session.welcome().message()).doesNotContain("DEMO SALES");
        expectRetrieval(true);
        assertThat(message(session, "xin chào", "rag-only").result().message()).startsWith("RAG:");
        retrieval.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "chào bạn , nếu tôi du lịch châu Âu thì có các gói esim nào và tốc độ ra sao ?",
            "du lịch Nhật Bản thì gói esim nào là tối ưu, dung lượng nhiều và tốc độ cao?",
            "esim có sài được cho máy lock không ?"
    })
    void hybridWidgetRoutesBusinessQuestionsToOnlyApprovedPublicKnowledge(String question) {
        var session = session(configure(create(), true, true, List.of(publicDocument.getId())));
        message(session, "xin chào", "greeting");
        expectRetrieval(true);
        assertThat(message(session, question, "business").result().message()).startsWith("RAG:");
        assertThat(prompt.get().getFirst().content()).contains("PUBLIC_RETURN_POLICY").doesNotContain("PRIVATE_SALARY_SECRET");
        verify(completion, times(1)).complete(anyList());
        retrieval.verify();
    }

    @Test
    void hybridWidgetLetsNewKnowledgeQuestionLeavePendingDemoSlots() {
        var session = session(configure(create(), true, true, List.of(publicDocument.getId())));
        assertThat(message(session, "giờ hoạt động", "pending").result().message()).contains("Hà Nội");
        expectRetrieval(true);
        assertThat(message(session, "Máy lock có dùng được eSIM không?", "switch").result().message()).startsWith("RAG:");
        verify(completion, times(1)).complete(anyList());
        retrieval.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "chào bạn , nếu tôi du lịch châu Âu thì có các gói esim nào và tốc độ ra sao ?",
            "esim có sài được cho máy lock không ?"
    })
    void previewAndAuthenticatedChatShareTheBusinessQuestionRoutingFix(String question) {
        var configuration = configure(create(), true, true, List.of(publicDocument.getId()));
        expectRetrieval(false);
        expectRetrieval(false);
        assertThat(studio.preview(owner.getId(), configuration.bot().id(), new PreviewRequest(question, null)).message()).startsWith("RAG:");
        studio.publish(owner.getId(), configuration.bot().id());
        studio.activate(owner.getId(), configuration.bot().id());
        var conversation = conversations.saveAndFlush(new Conversation(owner, "Hybrid knowledge routing"));
        var answer = rag.ask(owner.getId(), conversation.getId(), new AskQuestionRequest(question));
        assertThat(answer.assistantMessage().content()).startsWith("RAG:");
        assertThat(answer.sources()).isNotEmpty();
        verify(completion, times(2)).complete(anyList());
        retrieval.verify();
    }

    @Test
    void dialogOnlyNeverCallsProvidersIncludingUnmatchedQuestions() {
        var session = session(configure(create(), true, false, List.of(publicDocument.getId())));
        assertThat(message(session, "Điều kiện hoàn trả hàng lỗi là gì?", "dialog-only").result().fallback()).isTrue();
        verifyNoInteractions(completion, clientFactory);
    }

    @Test
    void hybridDoesNotSendPendingDialogSlotsToRag() {
        var session = session(configure(create(), true, true, List.of(publicDocument.getId())));
        assertThat(message(session, "giờ hoạt động", "missing").result().message()).contains("Hà Nội");
        assertThat(message(session, "Hà Nội", "slot").result().message()).contains("08:00–21:00");
        verifyNoInteractions(completion, clientFactory);
    }

    @Test
    void pinnedReleaseSurvivesModeChangesAndRetryDoesNotGenerateTwice() {
        var configuration = configure(create(), false, true, List.of(publicDocument.getId()));
        var existing = session(configuration);
        var newConfiguration = configure(configuration, true, false, List.of(publicDocument.getId()));
        var newest = session(newConfiguration);
        expectRetrieval(true);
        var result = message(existing, "Điều kiện hoàn trả hàng lỗi là gì?", "idempotent");
        assertThat(message(existing, "Điều kiện hoàn trả hàng lỗi là gì?", "idempotent")).isEqualTo(result);
        assertThat(message(newest, "Điều kiện hoàn trả hàng lỗi là gì?", "new-dialog").result().fallback()).isTrue();
        verify(completion, times(1)).complete(anyList());
        retrieval.verify();
    }

    @Test
    void noPublicKnowledgeAndDeletedKnowledgeFailClosed() {
        var empty = session(configure(create(), false, true, List.of()));
        assertThat(message(empty, "xem chính sách đổi trả", "empty").result().message()).contains("chưa tìm thấy");
        var configured = session(configure(create(), false, true, List.of(publicDocument.getId())));
        documents.delete(publicDocument); documents.flush();
        assertThat(message(configured, "xem chính sách đổi trả", "removed").result().message()).contains("chưa tìm thấy");
        verifyNoInteractions(completion, clientFactory);
    }

    @Test
    void providerLimitIsReportedInEnglishWithTheSameStatusAndRetryAfter() throws Exception {
        var session = session(configure(create(), false, true, List.of(publicDocument.getId())));
        expectRetrieval(true);
        when(completion.complete(anyList())).thenThrow(new ApiException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,
                "AI_PROVIDER_RATE_LIMITED", "Nhà cung cấp AI đang giới hạn lượt dùng chung.", 7L));
        mvc.perform(post("/api/v1/runtime/sessions/" + session.sessionId() + "/messages")
                        .header("X-Widget-Token", session.accessToken()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"provider-limit\",\"message\":\"How do I install my eSIM?\"}"))
                .andExpect(status().isTooManyRequests()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Retry-After", "7"))
                .andExpect(jsonPath("$.code").value("AI_PROVIDER_RATE_LIMITED"))
                .andExpect(jsonPath("$.message").value("The AI provider has reached its usage limit. Please wait and try again."));
        retrieval.verify();
    }

    @Test
    void languageDictionarySurvivesLegacySavePublicationAndExplicitRemoval() {
        var configuration = create();
        var translations = new java.util.LinkedHashMap<String, DialogReplyInput>();
        for (String locale : List.of("en", "fr", "de", "es", "it", "pt", "ja", "ko", "zh", "ru", "th", "id", "ms", "ar", "hi", "nl")) {
            translations.put(locale, new DialogReplyInput("Hello! How can I help you with your eSIM?", null, null));
        }
        var nodes = configuration.dialogNodes().stream().map(node -> new DialogNodeInput(
                node.name(), node.type(), node.parentNode(), node.matchIntent(), node.matchEntityName(), node.matchEntityValue(),
                node.requiredEntityName(), node.responseText(), node.missingEntityPrompt(), node.nextStep(), node.jumpToNode(),
                node.irrelevantResponseText(), node.priority(), node.contextReusePolicy(), "Old English text.", null, null,
                "chao_hoi".equals(node.matchIntent()) ? translations : java.util.Map.of())).toList();
        var bot = configuration.bot();
        var saved = studio.save(owner.getId(), bot.id(), new SaveConfigurationRequest(bot.draftRevision(), bot.name(),
                bot.description(), bot.locale(), bot.timezone(), false, bot.customInstructions(), configuration.intents(),
                configuration.entities(), nodes, configuration.customization(), true, List.of()));
        assertThat(studio.get(owner.getId(), bot.id()).dialogNodes().stream()
                .filter(node -> "chao_hoi".equals(node.matchIntent())).findFirst().orElseThrow().translations())
                .hasSize(16).containsKey("ja");
        var visitor = session(saved);
        assertThat(message(visitor, "hello", "dictionary-greeting").result().message()).isEqualTo("Hello! How can I help you with your eSIM?");
        var legacyNodes = saved.dialogNodes().stream().map(node -> new DialogNodeInput(node.name(), node.type(), node.parentNode(),
                node.matchIntent(), node.matchEntityName(), node.matchEntityValue(), node.requiredEntityName(), node.responseText(),
                node.missingEntityPrompt(), node.nextStep(), node.jumpToNode(), node.irrelevantResponseText(), node.priority(), node.contextReusePolicy())).toList();
        saved = studio.save(owner.getId(), bot.id(), new SaveConfigurationRequest(saved.bot().draftRevision(), bot.name(),
                bot.description(), bot.locale(), bot.timezone(), false, bot.customInstructions(), saved.intents(), saved.entities(),
                legacyNodes, saved.customization(), true, List.of()));
        assertThat(saved.dialogNodes().stream().filter(node -> "chao_hoi".equals(node.matchIntent())).findFirst().orElseThrow().translations()).hasSize(16);
        var clearedNodes = saved.dialogNodes().stream().map(node -> new DialogNodeInput(node.name(), node.type(), node.parentNode(),
                node.matchIntent(), node.matchEntityName(), node.matchEntityValue(), node.requiredEntityName(), node.responseText(),
                node.missingEntityPrompt(), node.nextStep(), node.jumpToNode(), node.irrelevantResponseText(), node.priority(), node.contextReusePolicy(),
                node.englishResponseText(), node.englishMissingEntityPrompt(), node.englishIrrelevantResponseText(), java.util.Map.of())).toList();
        saved = studio.save(owner.getId(), bot.id(), new SaveConfigurationRequest(saved.bot().draftRevision(), bot.name(),
                bot.description(), bot.locale(), bot.timezone(), false, bot.customInstructions(), saved.intents(), saved.entities(),
                clearedNodes, saved.customization(), true, List.of()));
        assertThat(saved.dialogNodes()).allSatisfy(node -> {
            assertThat(node.translations()).isEmpty();
            assertThat(node.englishResponseText()).isNull();
        });
        verifyNoInteractions(completion, clientFactory);
    }

    @Test
    void configuredEnglishDialogSurvivesSaveAndPublicationWithoutAnyAiCall() {
        var configuration = create();
        var nodes = configuration.dialogNodes().stream().map(node -> new DialogNodeInput(
                node.name(), node.type(), node.parentNode(), node.matchIntent(), node.matchEntityName(), node.matchEntityValue(),
                node.requiredEntityName(), node.responseText(), node.missingEntityPrompt(), node.nextStep(), node.jumpToNode(),
                node.irrelevantResponseText(), node.priority(), node.contextReusePolicy(),
                "chao_hoi".equals(node.matchIntent()) ? "Hello! How can I help you with your eSIM?" : null, null, null)).toList();
        var bot = configuration.bot();
        var saved = studio.save(owner.getId(), bot.id(), new SaveConfigurationRequest(bot.draftRevision(), bot.name(),
                bot.description(), bot.locale(), bot.timezone(), false, bot.customInstructions(), configuration.intents(),
                configuration.entities(), nodes, configuration.customization(), true, List.of()));
        assertThat(studio.get(owner.getId(), bot.id()).dialogNodes()).anyMatch(node ->
                "Hello! How can I help you with your eSIM?".equals(node.englishResponseText()));
        // A caller built before the new fields existed must not silently erase translations.
        var legacyNodes = nodes.stream().map(node -> new DialogNodeInput(node.name(), node.type(), node.parentNode(), node.matchIntent(),
                node.matchEntityName(), node.matchEntityValue(), node.requiredEntityName(), node.responseText(), node.missingEntityPrompt(),
                node.nextStep(), node.jumpToNode(), node.irrelevantResponseText(), node.priority(), node.contextReusePolicy())).toList();
        saved = studio.save(owner.getId(), bot.id(), new SaveConfigurationRequest(saved.bot().draftRevision(), bot.name(),
                bot.description(), bot.locale(), bot.timezone(), false, bot.customInstructions(), configuration.intents(),
                configuration.entities(), legacyNodes, configuration.customization(), true, List.of()));
        var session = session(saved);
        assertThat(message(session, "hello", "english-greeting").result().message()).isEqualTo("Hello! How can I help you with your eSIM?");
        verifyNoInteractions(completion);
    }

    @Test
    void publishedApiCarriesEnglishAcrossTelegramStyleMessagesAndReplays() throws Exception {
        var configuration = configure(create(), false, true, List.of(publicDocument.getId()));
        studio.publish(owner.getId(), configuration.bot().id());
        String key = (String) publishedApi.settings(owner.getId(), configuration.bot().id(), false).get("apiKey");
        expectRetrieval(true);
        expectRetrieval(true);
        String first = "{\"userId\":\"telegram-customer\",\"conversationId\":\"private-chat\",\"channel\":\"telegram\",\"messageId\":\"first\",\"message\":\"Please answer in English.\"}";
        String second = first.replace("\"first\"", "\"second\"").replace("Please answer in English.", "iPhone 15");
        for (String body : List.of(first, second, second)) {
            mvc.perform(post("/api/v1/ai/tasks/chat").header("Authorization", "Bearer " + key)
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.userId").value("telegram-customer"));
        }
        assertThat(prompt.get().getFirst().content()).contains("Reply language for this turn: English (en)")
                .doesNotContain("PRIVATE_SALARY_SECRET");
        verify(completion, times(2)).complete(anyList());
        retrieval.verify();
    }

    @Test
    void englishSupportQuestionUsesVietnamesePublicEvidenceAndEnglishSystemLanguage() {
        var session = session(configure(create(), true, true, List.of(publicDocument.getId())));
        expectRetrieval(true);
        message(session, "Hello, I can't set up my eSIM.", "english-setup");
        assertThat(prompt.get().getFirst().content()).contains("Reply language for this turn: English (en)", "PUBLIC_RETURN_POLICY")
                .doesNotContain("PRIVATE_SALARY_SECRET");
        assertThat(prompt.get().getLast().content()).isEqualTo("Hello, I can't set up my eSIM.");
        retrieval.verify();
    }

    @Test
    void explicitPreferenceSurvivesShortRepliesAndVisitorsAreIsolated() {
        var configuration = configure(create(), false, true, List.of(publicDocument.getId()));
        var first = session(configuration);
        var second = runtime.createSession(configuration.bot().publicKey(), "127.0.0.78");
        expectRetrieval(true);
        expectRetrieval(true);
        expectRetrieval(true);
        message(first, "Please answer in English.", "choose-english");
        message(first, "iPhone 15", "device");
        assertThat(prompt.get().getFirst().content()).contains("Reply language for this turn: English (en)");
        var duplicate = message(first, "iPhone 15", "device");
        assertThat(duplicate.requestId()).isEqualTo("device");
        message(second, "Tôi cần hướng dẫn cài eSIM", "vietnamese");
        assertThat(prompt.get().getFirst().content()).contains("Reply language for this turn: Vietnamese (vi)");
        verify(completion, times(3)).complete(anyList());
        retrieval.verify();
    }

    @Test
    void noPublicEvidenceUsesEnglishFallbackWithoutCallingAi() {
        var session = session(configure(create(), false, true, List.of()));
        var result = message(session, "How do I install my eSIM?", "no-public-docs");
        assertThat(result.result().message()).startsWith("I do not have enough verified information");
        verifyNoInteractions(completion);
    }

    @Test
    void authenticatedWebKeepsExplicitLanguageAndCanSwitchBack() {
        var configuration = configure(create(), false, true, List.of(publicDocument.getId()));
        studio.publish(owner.getId(), configuration.bot().id());
        studio.activate(owner.getId(), configuration.bot().id());
        var conversation = conversations.saveAndFlush(new Conversation(owner, "Bilingual web"));
        expectRetrieval(false);
        expectRetrieval(false);
        expectRetrieval(false);
        rag.ask(owner.getId(), conversation.getId(), new AskQuestionRequest("Please answer in English."));
        rag.ask(owner.getId(), conversation.getId(), new AskQuestionRequest("Tôi muốn cài eSIM"));
        assertThat(prompt.get().getFirst().content()).contains("Reply language for this turn: English (en)");
        rag.ask(owner.getId(), conversation.getId(), new AskQuestionRequest("Please explain in Vietnamese."));
        assertThat(prompt.get().getFirst().content()).contains("Reply language for this turn: Vietnamese (vi)");
        retrieval.verify();
    }

    @Test
    void englishCancellationIsLocalizedAndKeepsLanguageAfterClearingSlots() {
        var session = session(configure(create(), true, true, List.of()));
        var response = message(session, "cancel", "cancel-default");
        assertThat(response.result().message()).startsWith("Đã hủy");
        message(session, "Please answer in English.", "select-english");
        var cancelled = message(session, "cancel", "cancel-english");
        assertThat(cancelled.result().message()).startsWith("Your current request has been cancelled");
        var stillEnglish = message(session, "iPhone 15", "after-cancel");
        assertThat(stillEnglish.result().message()).startsWith("I do not have enough verified information");
        verifyNoInteractions(completion);
    }

    @Test
    void rejectsBothModesOffAndPublicDocumentsBelongingToAnotherAdmin() {
        var configuration = create();
        assertThatThrownBy(() -> configure(configuration, false, false, List.of())).isInstanceOf(ApiException.class).hasMessageContaining("RAG hoặc Dialog");
        User other = users.saveAndFlush(new User(UUID.randomUUID() + "@example.test", "unused", "Other admin", UserRole.ADMIN));
        var foreign = document(other, "Other admin KB", "OTHER_OWNER");
        var shared = configure(configuration, true, true, List.of(foreign.getId()));
        assertThat(shared.bot().widgetDocumentIds()).containsExactly(foreign.getId());
        User privateOwner = users.saveAndFlush(new User(UUID.randomUUID() + "@example.test", "unused", "Private user", UserRole.USER));
        var privateFile = document(privateOwner, "Private user KB", "PRIVATE_OTHER_USER");
        assertThatThrownBy(() -> configure(shared, true, true, List.of(privateFile.getId())))
                .isInstanceOf(ApiException.class).hasMessageContaining("thuộc tài khoản");
    }

    @ParameterizedTest
    @CsvSource({"true,true", "false,true", "true,false"})
    void sameModeControlsStudioPreviewAndAuthenticatedChat(boolean dialog, boolean core) {
        var configuration = configure(create(), dialog, core, List.of());
        if (!dialog) { expectRetrieval(false); expectRetrieval(false); }
        var preview = studio.preview(owner.getId(), configuration.bot().id(), new PreviewRequest("xin chào", null));
        assertThat(preview.message().startsWith("RAG:")).isEqualTo(!dialog);
        studio.publish(owner.getId(), configuration.bot().id());
        studio.activate(owner.getId(), configuration.bot().id());
        var conversation = conversations.saveAndFlush(new Conversation(owner, "Mode check"));
        var answer = rag.ask(owner.getId(), conversation.getId(), new AskQuestionRequest("xin chào"));
        assertThat(answer.assistantMessage().content().startsWith("RAG:")).isEqualTo(!dialog);
        retrieval.verify();
    }

    @Test
    void widgetHistoryBelongsOnlyToItsOwnVisitorSession() {
        var configuration = configure(create(), false, true, List.of(publicDocument.getId()));
        var first = session(configuration);
        var second = runtime.createSession(configuration.bot().publicKey(), "127.0.0.78");
        expectRetrieval(true); expectRetrieval(true);
        message(first, "CLIENT_A_PERSONAL_NOTE", "visitor-a");
        message(second, "Điều kiện đổi trả là gì?", "visitor-b");
        assertThat(prompt.get()).noneMatch(item -> item.content().contains("CLIENT_A_PERSONAL_NOTE"));
        retrieval.verify();
    }

    @Test
    void thirdPartyWebsiteUsesPublicSessionAndReceivesOnlyPublicOutput() throws Exception {
        var configuration = configure(create(), false, true, List.of(publicDocument.getId()));
        studio.publish(owner.getId(), configuration.bot().id());
        var created = mvc.perform(post("/api/v1/widget/" + configuration.bot().publicKey() + "/sessions")
                        .header("Origin", "https://shop.example.test"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        var session = mapper.readTree(created.getContentAsString());
        expectRetrieval(true);
        mvc.perform(post("/api/v1/runtime/sessions/" + session.get("sessionId").asText() + "/messages")
                        .header("Origin", "https://shop.example.test").header("X-Widget-Token", session.get("accessToken").asText())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"requestId\":\"embed\",\"message\":\"Điều kiện hoàn trả hàng lỗi là gì?\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result.message").value("RAG: đổi trả trong 7 ngày theo FAQ công khai."))
                .andExpect(jsonPath("$.result.context").doesNotExist()).andExpect(jsonPath("$.result.trace").doesNotExist());
        retrieval.verify();
    }
}
