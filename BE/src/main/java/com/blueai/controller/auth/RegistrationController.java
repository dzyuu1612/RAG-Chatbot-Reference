package com.blueai.controller.auth;

import com.blueai.view.auth.AuthResponse;
import com.blueai.view.auth.RegisterRequest;
import com.blueai.service.auth.AuthService;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Test-only compatibility endpoint. Public registration is disabled by default. */
@RestController
@RequestMapping("/api/v1/auth")
@ConditionalOnProperty(name = "app.auth.public-registration-enabled", havingValue = "true")
public class RegistrationController {

    private final AuthService authService;

    RegistrationController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.register(request));
    }
}
