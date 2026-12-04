package com.blueai.controller.rag.chat;

import com.blueai.view.rag.chat.AskQuestionRequest;
import com.blueai.view.rag.chat.RagAnswerResponse;
import com.blueai.service.rag.chat.RagChatService;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collection;

@RestController
@RequestMapping("/api/v1/conversations/{conversationId}/ask")
public class RagChatController {

    private final RagChatService ragChatService;

    public RagChatController(RagChatService ragChatService) {
        this.ragChatService = ragChatService;
    }

    @PostMapping
    RagAnswerResponse ask(
            @AuthenticationPrincipal Jwt jwt,
            Authentication authentication,
            @PathVariable String conversationId,
            @Valid @RequestBody AskQuestionRequest request
    ) {
        RagAnswerResponse response = ragChatService.ask(jwt.getSubject(), conversationId, request);
        return isAdminCaller(jwt, authentication) ? response : response.withoutDocumentSources();
    }

    public static boolean isAdminCaller(Jwt jwt, Authentication authentication) {
        if (authentication != null && authentication.getAuthorities() != null) {
            for (GrantedAuthority authority : authentication.getAuthorities()) {
                String value = authority.getAuthority();
                if ("ROLE_ADMIN".equalsIgnoreCase(value) || "ADMIN".equalsIgnoreCase(value)) {
                    return true;
                }
            }
        }
        if (jwt != null) {
            Object rolesClaim = jwt.getClaim("roles");
            if (rolesClaim instanceof Collection<?> roles) {
                for (Object role : roles) {
                    if (role != null && isAdminRoleName(role.toString())) {
                        return true;
                    }
                }
            } else if (rolesClaim instanceof String value && isAdminRoleName(value)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAdminRoleName(String value) {
        return "ROLE_ADMIN".equalsIgnoreCase(value) || "ADMIN".equalsIgnoreCase(value);
    }
}
