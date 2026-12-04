package com.blueai.controller.hubcore;

import com.blueai.service.hubcore.HubCoreStudioService;
import com.blueai.view.hubcore.HubCoreConfigView;
import com.blueai.view.hubcore.HubCoreTestPreviewRequest;
import com.blueai.view.hubcore.HubCoreTestPreviewResponse;
import com.blueai.view.hubcore.UpdateHubCoreConfigRequest;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/studio/bots/{botId}/hubcore")
public class BotHubCoreController {

    private final HubCoreStudioService hubCoreStudioService;

    public BotHubCoreController(HubCoreStudioService hubCoreStudioService) {
        this.hubCoreStudioService = hubCoreStudioService;
    }

    @GetMapping
    public ResponseEntity<HubCoreConfigView> getConfig(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String botId
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(hubCoreStudioService.getConfig(jwt.getSubject(), botId));
    }

    @PutMapping
    public ResponseEntity<HubCoreConfigView> updateConfig(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String botId,
            @Valid @RequestBody UpdateHubCoreConfigRequest request
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(hubCoreStudioService.updateConfig(jwt.getSubject(), botId, request));
    }

    @PostMapping("/test-preview")
    public ResponseEntity<HubCoreTestPreviewResponse> testPreview(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String botId,
            @Valid @RequestBody(required = false) HubCoreTestPreviewRequest request
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(hubCoreStudioService.testPreview(jwt.getSubject(), botId, request));
    }
}
