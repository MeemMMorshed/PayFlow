package com.payflow.account.auth;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
class AuthController {
    private final AuthService auth;

    AuthController(AuthService auth) {
        this.auth = auth;
    }

    @PostMapping("/register")
    ResponseEntity<Registered> register(@Valid @RequestBody Registration request) {
        UUID id = auth.register(request.email(), request.password());
        return ResponseEntity.status(201).body(new Registered(id));
    }

    @PostMapping("/login")
    AuthService.Tokens login(@Valid @RequestBody Credentials request) {
        return auth.login(request.email(), request.password());
    }

    @PostMapping("/refresh")
    AuthService.Tokens refresh(@Valid @RequestBody Refresh request) {
        return auth.refresh(request.refreshToken());
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Refresh request) {
        auth.logout(UUID.fromString(jwt.getSubject()), request.refreshToken());
        return ResponseEntity.noContent().build();
    }

    record Registration(@NotBlank @Email String email, @NotBlank @Size(min = 12, max = 128) String password) {}
    record Credentials(@NotBlank @Email String email, @NotBlank String password) {}
    record Refresh(@NotBlank String refreshToken) {}
    record Registered(UUID id) {}
}
