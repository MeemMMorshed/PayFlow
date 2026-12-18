package com.payflow.ledger.posting;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PostingService {
    public static final UUID CLEARING_ACCOUNT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final long MAX_FUND_MINOR = 100_000;
    private final JdbcTemplate jdbc;

    public PostingService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void provisionInactive(UUID accountId, UUID ownerId) {
        int inserted = jdbc.update("""
                insert into ledger.financial_accounts(id, owner_user_id, currency, kind, posting_status)
                values (?, ?, 'CAD', 'CUSTOMER', 'INACTIVE') on conflict (id) do nothing
                """, accountId, ownerId);
        if (inserted == 1) {
            jdbc.update("insert into ledger.balances(account_id) values (?)", accountId);
        } else {
            var existing = jdbc.queryForObject("select owner_user_id, kind from ledger.financial_accounts where id = ?",
                    (rs, n) -> new AccountIdentity(rs.getObject("owner_user_id", UUID.class), rs.getString("kind")),
                    accountId);
            if (!ownerId.equals(existing.ownerId()) || !"CUSTOMER".equals(existing.kind())) {
                throw new IllegalArgumentException("Conflicting account identity");
            }
        }
    }

    @Transactional
    public void activate(UUID accountId) {
        int changed = jdbc.update("""
                update ledger.financial_accounts set posting_status = 'ACTIVE'
                where id = ? and kind = 'CUSTOMER' and posting_status = 'INACTIVE'
                """, accountId);
        if (changed != 1) {
            var status = jdbc.queryForList("select posting_status from ledger.financial_accounts where id = ?",
                    String.class, accountId);
            if (status.isEmpty() || !"ACTIVE".equals(status.getFirst())) {
                throw new IllegalArgumentException("Account cannot be activated");
            }
        }
    }

    @Transactional
    public Result fund(UUID operationId, UUID ownerId, UUID destinationId, long amountMinor) {
        if (amountMinor <= 0 || amountMinor > MAX_FUND_MINOR) {
            throw new IllegalArgumentException("Funding amount must be 1 to 100000 minor units");
        }
        return execute(operationId, ownerId, CLEARING_ACCOUNT, destinationId, amountMinor, "FUND");
    }

    @Transactional
    public Result transfer(UUID operationId, UUID ownerId, UUID sourceId, UUID destinationId, long amountMinor) {
        if (amountMinor <= 0 || sourceId.equals(destinationId)) {
            throw new IllegalArgumentException("Invalid transfer");
        }
        return execute(operationId, ownerId, sourceId, destinationId, amountMinor, "TRANSFER");
    }

    private Result execute(UUID operationId, UUID ownerId, UUID sourceId, UUID destinationId,
                           long amountMinor, String type) {
        String fingerprint = fingerprint(type + '|' + ownerId + '|' + sourceId + '|' + destinationId + '|' + amountMinor);
        int claimed = jdbc.update("""
                insert into ledger.operation_results(operation_id, request_fingerprint, operation_type, status)
                values (?, ?, ?, 'PENDING') on conflict (operation_id) do nothing
                """, operationId, fingerprint, type);
        if (claimed == 0) {
            return existingResult(operationId, fingerprint);
        }

        // One lock statement per account gives a deterministic acquisition order.
        List<UUID> ids = List.of(sourceId, destinationId).stream().sorted(Comparator.naturalOrder()).toList();
        LockedAccount first = lock(ids.get(0));
        LockedAccount second = lock(ids.get(1));
        LockedAccount source = sourceId.equals(first.id()) ? first : second;
        LockedAccount destination = destinationId.equals(first.id()) ? first : second;

        if (!"ACTIVE".equals(source.status()) || !"ACTIVE".equals(destination.status())
                || !"CUSTOMER".equals(destination.kind())
                || ("FUND".equals(type) && !ownerId.equals(destination.ownerId()))
                || ("TRANSFER".equals(type) && (!"CUSTOMER".equals(source.kind())
                    || !ownerId.equals(source.ownerId())))) {
            return reject(operationId, "ACCOUNT_NOT_ELIGIBLE");
        }
        if ("TRANSFER".equals(type) && source.balance() < amountMinor) {
            return reject(operationId, "INSUFFICIENT_FUNDS");
        }

        long sourceAfter = "FUND".equals(type) ? Math.addExact(source.balance(), amountMinor)
                : source.balance() - amountMinor;
        long destinationAfter = Math.addExact(destination.balance(), amountMinor);
        UUID journalId = UUID.randomUUID();
        jdbc.update("""
                insert into ledger.journals(id, operation_id, currency, journal_type, status)
                values (?, ?, 'CAD', ?, 'DRAFT')
                """, journalId, operationId, type);
        jdbc.update("insert into ledger.entries(id, journal_id, account_id, side, amount_minor) values (?, ?, ?, 'DEBIT', ?)",
                UUID.randomUUID(), journalId, sourceId, amountMinor);
        jdbc.update("insert into ledger.entries(id, journal_id, account_id, side, amount_minor) values (?, ?, ?, 'CREDIT', ?)",
                UUID.randomUUID(), journalId, destinationId, amountMinor);
        jdbc.update("update ledger.balances set amount_minor = ?, version = version + 1 where account_id = ?",
                sourceAfter, sourceId);
        jdbc.update("update ledger.balances set amount_minor = ?, version = version + 1 where account_id = ?",
                destinationAfter, destinationId);
        jdbc.update("update ledger.journals set status = 'POSTED' where id = ?", journalId);
        jdbc.update("""
                update ledger.operation_results set status = 'SUCCEEDED', journal_id = ?, result_code = 'POSTED'
                where operation_id = ?
                """, journalId, operationId);
        return new Result("SUCCEEDED", "POSTED", journalId);
    }

    private LockedAccount lock(UUID id) {
        return jdbc.query("""
                select a.id, a.owner_user_id, a.kind, a.posting_status, b.amount_minor
                from ledger.financial_accounts a join ledger.balances b on b.account_id = a.id
                where a.id = ? for update of b
                """, (rs, n) -> new LockedAccount(rs.getObject("id", UUID.class),
                rs.getObject("owner_user_id", UUID.class), rs.getString("kind"),
                rs.getString("posting_status"), rs.getLong("amount_minor")), id)
                .stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown financial account"));
    }

    private Result existingResult(UUID operationId, String fingerprint) {
        var row = jdbc.queryForObject("""
                select request_fingerprint, status, result_code, journal_id
                from ledger.operation_results where operation_id = ?
                """, (rs, n) -> new Existing(rs.getString("request_fingerprint"), rs.getString("status"),
                rs.getString("result_code"), rs.getObject("journal_id", UUID.class)), operationId);
        if (!row.fingerprint().equals(fingerprint)) {
            throw new IllegalArgumentException("Operation ID reused with different payload");
        }
        if ("PENDING".equals(row.status())) {
            throw new IllegalStateException("Unresolved operation result");
        }
        return new Result(row.status(), row.code(), row.journalId());
    }

    private Result reject(UUID operationId, String code) {
        jdbc.update("update ledger.operation_results set status = 'REJECTED', result_code = ? where operation_id = ?",
                code, operationId);
        return new Result("REJECTED", code, null);
    }

    private static String fingerprint(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private record AccountIdentity(UUID ownerId, String kind) {}
    private record LockedAccount(UUID id, UUID ownerId, String kind, String status, long balance) {}
    private record Existing(String fingerprint, String status, String code, UUID journalId) {}
    public record Result(String status, String code, UUID journalId) {}
}
