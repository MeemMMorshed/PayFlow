package com.payflow.account.accounts;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/accounts")
class AccountController {
    private final AccountService accounts;

    AccountController(AccountService accounts) {
        this.accounts = accounts;
    }

    @PostMapping
    ResponseEntity<AccountService.Account> create(@AuthenticationPrincipal Jwt jwt,
                                                   @Valid @RequestBody CreateAccount request) {
        var account = accounts.create(UUID.fromString(jwt.getSubject()), request.label());
        return ResponseEntity.created(URI.create("/api/v1/accounts/" + account.id())).body(account);
    }

    @GetMapping("/{id}")
    AccountService.Account get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return accounts.get(UUID.fromString(jwt.getSubject()), id);
    }

    @GetMapping
    List<AccountService.Account> list(@AuthenticationPrincipal Jwt jwt,
                                      @RequestParam(defaultValue = "20") int limit) {
        if (limit < 1 || limit > 100) {
            throw new com.payflow.account.api.ApiException(org.springframework.http.HttpStatus.BAD_REQUEST,
                    "limit must be between 1 and 100");
        }
        return accounts.list(UUID.fromString(jwt.getSubject()), limit);
    }

    record CreateAccount(@NotBlank @Size(max = 80) String label) {}
}
