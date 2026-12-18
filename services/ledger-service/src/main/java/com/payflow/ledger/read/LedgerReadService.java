package com.payflow.ledger.read;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class LedgerReadService {
    private final JdbcTemplate jdbc;

    public LedgerReadService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public Balance balance(UUID ownerId, UUID accountId) {
        return jdbc.query("""
                select a.id, a.currency, a.posting_status, b.amount_minor
                from ledger.financial_accounts a join ledger.balances b on b.account_id = a.id
                where a.id = ? and a.owner_user_id = ? and a.kind = 'CUSTOMER'
                """, (rs, n) -> new Balance(rs.getObject("id", UUID.class), rs.getString("currency"),
                rs.getString("posting_status"), rs.getLong("amount_minor")), accountId, ownerId)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @Transactional(readOnly = true)
    public List<Transaction> transactions(UUID ownerId, UUID accountId, int limit) {
        balance(ownerId, accountId);
        return jdbc.query("""
                select e.id, e.journal_id, e.side, e.amount_minor, j.journal_type, j.created_at
                from ledger.entries e join ledger.journals j on j.id = e.journal_id
                where e.account_id = ? and j.status = 'POSTED'
                order by j.created_at desc, e.id desc limit ?
                """, (rs, n) -> new Transaction(rs.getObject("id", UUID.class),
                rs.getObject("journal_id", UUID.class), rs.getString("side"),
                rs.getLong("amount_minor"), rs.getString("journal_type"),
                rs.getTimestamp("created_at").toInstant()), accountId, limit);
    }

    @Transactional(readOnly = true)
    public JournalEvidence journal(UUID ownerId, UUID journalId) {
        return jdbc.query("""
                select j.id, j.operation_id, j.currency, j.journal_type, j.created_at,
                       e.id as entry_id, e.account_id, e.side, e.amount_minor
                from ledger.journals j join ledger.entries e on e.journal_id = j.id
                join ledger.financial_accounts a on a.id = e.account_id
                where j.id = ? and j.status = 'POSTED' and a.owner_user_id = ?
                  and a.kind = 'CUSTOMER'
                order by e.id
                """, (rs, n) -> new JournalEvidence(rs.getObject("id", UUID.class),
                rs.getObject("operation_id", UUID.class), rs.getString("currency"),
                rs.getString("journal_type"), rs.getTimestamp("created_at").toInstant(),
                rs.getObject("entry_id", UUID.class), rs.getObject("account_id", UUID.class),
                rs.getString("side"), rs.getLong("amount_minor")), journalId, ownerId)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    public record Balance(UUID accountId, String currency, String postingStatus, long amountMinor) {}
    public record Transaction(UUID entryId, UUID journalId, String side, long amountMinor,
                              String journalType, Instant postedAt) {}
    public record JournalEvidence(UUID journalId, UUID operationId, String currency, String journalType,
                                  Instant postedAt, UUID entryId, UUID accountId, String side, long amountMinor) {}
}
