package com.payflow.ledger.read;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
class LedgerReadController {
    private final LedgerReadService reads;

    LedgerReadController(LedgerReadService reads) {
        this.reads = reads;
    }

    @GetMapping("/accounts/{accountId}/balance")
    LedgerReadService.Balance balance(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID accountId) {
        return reads.balance(UUID.fromString(jwt.getSubject()), accountId);
    }

    @GetMapping("/accounts/{accountId}/transactions")
    List<LedgerReadService.Transaction> transactions(@AuthenticationPrincipal Jwt jwt,
                                                      @PathVariable UUID accountId,
                                                      @RequestParam(defaultValue = "20") int limit) {
        if (limit < 1 || limit > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "limit must be between 1 and 100");
        return reads.transactions(UUID.fromString(jwt.getSubject()), accountId, limit);
    }

    @GetMapping("/ledger/journals/{journalId}")
    LedgerReadService.JournalEvidence journal(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID journalId) {
        return reads.journal(UUID.fromString(jwt.getSubject()), journalId);
    }
}
