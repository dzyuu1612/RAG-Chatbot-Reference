package com.blueai.studio.controller;

import com.blueai.rag.chat.locale.BilingualReplyService;
import com.blueai.rag.chat.locale.ReplyLanguages;
import com.blueai.studio.dto.BotStudioDtos.CreateWidgetSessionResponse;
import com.blueai.studio.dto.BotStudioDtos.RuntimeFeedbackRequest;
import com.blueai.studio.dto.BotStudioDtos.RuntimeFeedbackResponse;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageRequest;
import com.blueai.studio.dto.BotStudioDtos.RuntimeMessageResponse;
import com.blueai.studio.service.BotRuntimeService;
import com.blueai.studio.service.WidgetClientAddressResolver;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;

@RestController
public class BotRuntimeController {

    private final BotRuntimeService runtimeService;
    private final WidgetClientAddressResolver clientAddressResolver;

    public BotRuntimeController(
            BotRuntimeService runtimeService,
            WidgetClientAddressResolver clientAddressResolver
    ) {
        this.runtimeService = runtimeService;
        this.clientAddressResolver = clientAddressResolver;
    }

    @PostMapping("/api/v1/widget/{publicKey}/sessions")
    ResponseEntity<CreateWidgetSessionResponse> createSession(
            @PathVariable String publicKey,
            @RequestParam(value = "lang", required = false) String lang,
            @RequestHeader(value = "Accept-Language", required = false) String acceptLanguage,
            @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
            HttpServletRequest request
    ) {
        String requestedLang = (lang != null && !lang.isBlank() && !"auto".equalsIgnoreCase(lang.trim()))
                ? lang
                : acceptLanguage;
        CreateWidgetSessionResponse created = runtimeService.createSession(
                publicKey,
                clientAddressResolver.resolve(request),
                requestedLang,
                origin
        );
        return withContentLanguage(ResponseEntity.status(HttpStatus.CREATED), request)
                .body(created);
    }

    @PostMapping("/api/v1/runtime/sessions/{sessionId}/messages")
    ResponseEntity<RuntimeMessageResponse> message(
            @PathVariable String sessionId,
            @RequestHeader(value = "X-Widget-Token", required = false) String accessToken,
            @Valid @RequestBody RuntimeMessageRequest request,
            HttpServletRequest httpRequest
    ) {
        RuntimeMessageResponse response = runtimeService.message(
                sessionId,
                accessToken,
                request,
                clientAddressResolver.resolve(httpRequest)
        );
        return withContentLanguage(ResponseEntity.ok(), httpRequest)
                .body(response);
    }

    @PostMapping("/api/v1/runtime/sessions/{sessionId}/feedback")
    ResponseEntity<RuntimeFeedbackResponse> feedback(
            @PathVariable String sessionId,
            @RequestHeader(value = "X-Widget-Token", required = false) String accessToken,
            @Valid @RequestBody RuntimeFeedbackRequest request,
            HttpServletRequest httpRequest
    ) {
        return ResponseEntity.ok(runtimeService.submitFeedback(
                sessionId, accessToken, request, clientAddressResolver.resolve(httpRequest)));
    }

    private static ResponseEntity.BodyBuilder withContentLanguage(
            ResponseEntity.BodyBuilder builder,
            HttpServletRequest request
    ) {
        String raw = request.getAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE) instanceof String code
                ? code
                : "vi";
        return builder.header(HttpHeaders.CONTENT_LANGUAGE, ReplyLanguages.canonical(raw));
    }
}
