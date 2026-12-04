package com.blueai.controller.rag.conversation;

import com.blueai.controller.rag.chat.RagChatController;
import com.blueai.view.rag.conversation.ConversationMessageResponse;
import com.blueai.view.rag.conversation.CreateUserMessageRequest;
import com.blueai.service.rag.conversation.ConversationMessageService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/conversations/{conversationId}/messages")
public class ConversationMessageController {

    private final ConversationMessageService messageService;

    public ConversationMessageController(ConversationMessageService messageService) {
        this.messageService = messageService;
    }

    @PostMapping
    ResponseEntity<ConversationMessageResponse> addUserMessage(
            @AuthenticationPrincipal Jwt jwt,
            Authentication authentication,
            @PathVariable String conversationId,
            @Valid @RequestBody CreateUserMessageRequest request
    ) {
        ConversationMessageResponse response = messageService.addUserMessage(jwt.getSubject(), conversationId, request);
        if (!RagChatController.isAdminCaller(jwt, authentication)) {
            response = response.withoutDocumentSources();
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    List<ConversationMessageResponse> listRecentMessages(
            @AuthenticationPrincipal Jwt jwt,
            Authentication authentication,
            @PathVariable String conversationId,
            @RequestParam(defaultValue = "50") int limit
    ) {
        List<ConversationMessageResponse> messages = messageService.listRecentMessages(jwt.getSubject(), conversationId, limit);
        if (RagChatController.isAdminCaller(jwt, authentication)) {
            return messages;
        }
        return messages.stream().map(ConversationMessageResponse::withoutDocumentSources).toList();
    }
}
