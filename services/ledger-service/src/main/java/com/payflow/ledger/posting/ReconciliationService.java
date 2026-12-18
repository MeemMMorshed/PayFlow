package com.payflow.ledger.posting;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReconciliationService {
    private final JdbcTemplate jdbc;

    public ReconciliationService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<Finding> balanceDifferences() {
        // One PostgreSQL statement observes a consistent snapshot. CUSTOMER
        // liability balances increase on credits; CLEARING asset balances on debits.
        return jdbc.query("""
                select a.id, b.amount_minor as projected,
                       coalesce(sum(case
                           when (a.kind = 'CUSTOMER' and e.side = 'CREDIT')
                             or (a.kind = 'CLEARING' and e.side = 'DEBIT') then e.amount_minor
                           else -e.amount_minor
                       end), 0) as derived
                from ledger.financial_accounts a
                join ledger.balances b on b.account_id = a.id
                left join ledger.entries e on e.account_id = a.id
                group by a.id, a.kind, b.amount_minor
                having b.amount_minor <> coalesce(sum(case
                           when (a.kind = 'CUSTOMER' and e.side = 'CREDIT')
                             or (a.kind = 'CLEARING' and e.side = 'DEBIT') then e.amount_minor
                           else -e.amount_minor
                       end), 0)
                order by a.id
                """, (rs, n) -> new Finding(rs.getObject("id", UUID.class), rs.getLong("projected"),
                rs.getBigDecimal("derived")));
    }

    public record Finding(UUID accountId, long projectedMinor, BigDecimal journalDerivedMinor) {}
}
