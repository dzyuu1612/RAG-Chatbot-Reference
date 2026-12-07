package com.blueai.studio.service;

import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.pipeline.tier3.ProductCatalogToolAgent;
import com.blueai.product.model.ProductConversationState;
import com.blueai.rag.chat.service.BilingualReplyService;
import com.blueai.rag.chat.service.GroundedReplyComposer;
import com.blueai.rag.chat.service.RagChatService;
import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import com.blueai.rag.conversation.model.AnswerStatus;
import org.springframework.beans.factory.ObjectProvider;
import com.blueai.studio.config.WidgetProtectionProperties;
import com.blueai.studio.dto.BotStudioDtos.DialogNodeInput;
import com.blueai.studio.dto.BotStudioDtos.IntentInput;
import com.blueai.studio.dto.BotStudioDtos.PreviewContext;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageRequest;
import com.blueai.studio.dto.BotStudioDtos.RuntimeResponse;
import com.blueai.studio.model.Bot;
import com.blueai.studio.model.BotRelease;
import com.blueai.studio.model.BotSession;
import com.blueai.studio.model.DialogNextStep;
import com.blueai.studio.model.DialogNodeType;
import com.blueai.studio.repository.BotReleaseRepository;
import com.blueai.studio.repository.BotRepository;
import com.blueai.studio.repository.BotSessionRepository;
import com.blueai.studio.repository.BotTurnRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BotRuntimeServiceRoutingTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private BotRepository botRepository;
    private BotReleaseRepository releaseRepository;
    private BotSessionRepository sessionRepository;
    private BotTurnRepository turnRepository;
    private RagChatService ragChatService;
    private BilingualReplyService bilingualReplyService;
    private BotRuntimeService runtimeService;
    private Bot bot;
    private BotRelease release;

    @BeforeEach
    void setUp() throws Exception {
        botRepository = mock(BotRepository.class);
        releaseRepository = mock(BotReleaseRepository.class);
        sessionRepository = mock(BotSessionRepository.class);
        turnRepository = mock(BotTurnRepository.class);
        ragChatService = mock(RagChatService.class);
        bilingualReplyService = mock(BilingualReplyService.class);

        when(bilingualReplyService.dialogSnapshot(any(), any())).thenAnswer(inv -> inv.getArgument(0));
        when(bilingualReplyService.dialogReply(any(), any(), any())).thenAnswer(inv -> inv.getArgument(0));

        User owner = new User("owner@example.test", "hash", "Owner", UserRole.ADMIN);
        bot = new Bot(owner, "Test Bot", "", "vi-VN", "Asia/Ho_Chi_Minh");
        BotSnapshot snapshot = new BotSnapshot(
                3, "bot-1", owner.getId(), "Test Bot", "", 1, "vi-VN", "Asia/Ho_Chi_Minh",
                true, null, null,
                List.of(new IntentInput("canned_unknown", "Unknown", List.of("eSIM là gì"))),
                List.of(),
                List.of(new DialogNodeInput("CannedUnknown", DialogNodeType.ROUTE, null, "canned_unknown",
                        null, null, null, "Hiện mình chưa có thông tin về vấn đề này.",
                        null, DialogNextStep.WAIT_FOR_REPLY, null, null, 1))
        );
        release = new BotRelease(bot, 1L, mapper.writeValueAsString(snapshot));
        when(releaseRepository.findByIdAndBot_Id(anyString(), any())).thenReturn(Optional.of(release));
        when(turnRepository.findBySession_IdAndRequestId(anyString(), anyString())).thenReturn(Optional.empty());
        when(sessionRepository.saveAndFlush(any(BotSession.class))).thenAnswer(inv -> inv.getArgument(0));

        WidgetProtectionProperties props = new WidgetProtectionProperties();
        WidgetProtectionMetrics metrics = mock(WidgetProtectionMetrics.class);
        WidgetRateLimiter rateLimiter = mock(WidgetRateLimiter.class);
        when(rateLimiter.clientKey(anyString())).thenReturn("client");
        WidgetConversationContextStore contextStore = mock(WidgetConversationContextStore.class);
        when(contextStore.recordDuplicateAttempt(anyString(), anyString()))
                .thenReturn(WidgetConversationContextStore.DuplicateResult.notDuplicate());
        @SuppressWarnings("unchecked")
        ObjectProvider<org.springframework.data.redis.core.StringRedisTemplate> redisProvider = mock(ObjectProvider.class);
        WidgetSessionRequestCoordinator coordinator = new WidgetSessionRequestCoordinator(redisProvider, props, metrics);

        runtimeService = new BotRuntimeService(
                botRepository, releaseRepository, sessionRepository, turnRepository,
                new DialogRuntimeService(), rateLimiter, contextStore, coordinator,
                props, metrics, mapper, ragChatService, bilingualReplyService
        );
    }

    private BotSession sessionWithProductState(ProductConversationState productState) throws Exception {
        String token = "test-token";
        String tokenHash = BotRuntimeService.sha256Hex(token);
        PreviewContext ctx = new PreviewContext(null, null, null, Map.of())
                .withLanguage(new ReplyLanguagePolicy.State("vi", false))
                .withProductState(productState);
        String stateJson = mapper.writeValueAsString(Map.of(
                "dialogContext", ctx,
                "history", List.of()
        ));
        BotSession session = new BotSession(bot, release.getId(), tokenHash, stateJson, Instant.now().plusSeconds(600));
        when(sessionRepository.findById(session.getId())).thenReturn(Optional.of(session));
        return session;
    }

    @Test
    void s1t5_cannedNonAnswerFromDialogFallsThroughToKbRag() throws Exception {
        BotSession session = sessionWithProductState(null);
        when(ragChatService.resolveProductForWidgetTurn(any(), anyString(), anyList(), any()))
                .thenReturn(new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.NONE, List.of(), Set.of()));
        when(ragChatService.resolveTier3CatalogForWidgetTurn(any(), anyString(), anyList(), any()))
                .thenReturn(ProductCatalogToolAgent.Resolution.passToKb());
        when(ragChatService.answerWidgetKbOnly(any(), anyString(), anyList(), any(), any()))
                .thenReturn(new RagChatService.WidgetCoreReply(
                        new GroundedReplyComposer.Reply(
                                "eSIM là SIM điện tử tích hợp sẵn trên máy.", AnswerStatus.ANSWERED, false),
                        null));

        var response = runtimeService.message(
                session.getId(), "test-token", new RuntimeMessageRequest("req-1", "eSIM là gì"), "127.0.0.1");

        assertThat(response.result().message()).contains("SIM điện tử");
        assertThat(response.result().fallback()).isFalse();
        verify(ragChatService).answerWidgetKbOnly(any(), eq("eSIM là gì"), anyList(), any(), isNull());
    }

    @Test
    void s2b_noneProductStatusRoutesThroughKbAndPersistsClearedCancelState() throws Exception {
        ProductConversationState stale = new ProductConversationState(
                1, Set.of("JP"), List.of(5), false, false, false, false,
                null, null, null, null, false, null, false,
                null, false, List.of("BLU-ESIM-JP-5D"));
        BotSession session = sessionWithProductState(stale);

        when(ragChatService.resolveProductForWidgetTurn(any(), anyString(), anyList(), eq(stale)))
                .thenReturn(new ProductAdvisor.Grounding("", List.of(), ProductAdvisor.Status.NONE, List.of(), Set.of()));
        when(ragChatService.resolveTier3CatalogForWidgetTurn(any(), anyString(), anyList(), eq(stale)))
                .thenReturn(ProductCatalogToolAgent.Resolution.passToKb());
        when(ragChatService.answerWidgetKbOnly(any(), anyString(), anyList(), any(), eq(stale)))
                .thenReturn(new RagChatService.WidgetCoreReply(
                        new GroundedReplyComposer.Reply(
                                "Bạn vào Cài đặt > Di động > Thêm eSIM.", AnswerStatus.ANSWERED, false),
                        null));

        var response = runtimeService.message(
                session.getId(), "test-token", new RuntimeMessageRequest("req-2", "Cách cài đặt eSIM trên iPhone?"), "127.0.0.1");

        assertThat(response.result().message()).contains("Thêm eSIM");
        verify(ragChatService).resolveTier3CatalogForWidgetTurn(any(), anyString(), anyList(), eq(stale));
        verify(ragChatService).answerWidgetKbOnly(any(), anyString(), anyList(), any(), eq(stale));
        assertThat(runtimeService.readWidgetState(session.getStateJson()).dialogContext().productState()).isNull();
    }

    @Test
    void j3t2_capabilitiesFollowUpWithoutNewTripSlotsRoutesToKbOnly() throws Exception {
        ProductConversationState active = new ProductConversationState(
                1, Set.of("JP"), List.of(5), false, false, false, false,
                null, null, null, null, false, null, false,
                null, false, List.of("BLU-ESIM-JP-5D"));
        BotSession session = sessionWithProductState(active);

        ProductAdvisor.Grounding capabilitiesGrounding = new ProductAdvisor.Grounding(
                "", List.of(), ProductAdvisor.Status.NEEDS_DETAILS, List.of(),
                Set.of(ProductAdvisor.Detail.CAPABILITIES),
                new ProductAdvisor.RequestInfo(Set.of("JP"), 5, null),
                active);
        when(ragChatService.resolveProductForWidgetTurn(any(), anyString(), anyList(), eq(active)))
                .thenReturn(capabilitiesGrounding);
        when(ragChatService.answerWidgetKbOnly(any(), anyString(), anyList(), any(), eq(active)))
                .thenReturn(new RagChatService.WidgetCoreReply(
                        new GroundedReplyComposer.Reply(
                                "Gói hỗ trợ phát hotspot và áp dụng FUP 512kbps sau khi hết tốc độ cao.",
                                AnswerStatus.ANSWERED, false),
                        active));

        var response = runtimeService.message(
                session.getId(), "test-token",
                new RuntimeMessageRequest("req-3", "Gói này có phát hotspot không? Chính sách FUP thế nào?"),
                "127.0.0.1");

        assertThat(response.result().message()).contains("hotspot").contains("FUP");
        verify(ragChatService).answerWidgetKbOnly(any(), anyString(), anyList(), any(), eq(active));
        verify(ragChatService, never()).widgetProductReply(any(), any());
    }
}
