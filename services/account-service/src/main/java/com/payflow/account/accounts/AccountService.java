package com.payflow.account.accounts;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.payflow.account.api.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {
    private final JdbcTemplate jdbc;

    public AccountService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Account create(UUID owner, String label) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into account.accounts(id, owner_user_id, label, provisioning_state) values (?, ?, ?, 'PENDING_LEDGER')",
                id, owner, label.strip());
        return get(owner, id);
    }

    @Transactional(readOnly = true)
    public Account get(UUID owner, UUID id) {
        return jdbc.query("""
                select id, owner_user_id, label, provisioning_state, created_at
                from account.accounts where id = ? and owner_user_id = ?
                """, (rs, n) -> new Account(rs.getObject("id", UUID.class),
                rs.getObject("owner_user_id", UUID.class), rs.getString("label"),
                rs.getString("provisioning_state"), rs.getTimestamp("created_at").toInstant()), id, owner)
                .stream().findFirst().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Account not found"));
    }

    @Transactional(readOnly = true)
    public List<Account> list(UUID owner, int limit) {
        return jdbc.query("""
                select id, owner_user_id, label, provisioning_state, created_at
                from account.accounts where owner_user_id = ? order by created_at, id limit ?
                """, (rs, n) -> new Account(rs.getObject("id", UUID.class),
                rs.getObject("owner_user_id", UUID.class), rs.getString("label"),
                rs.getString("provisioning_state"), rs.getTimestamp("created_at").toInstant()), owner, limit);
    }

    public record Account(UUID id, UUID ownerUserId, String label, String provisioningState, Instant createdAt) {}
}
