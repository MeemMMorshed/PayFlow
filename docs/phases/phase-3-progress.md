# Phase 3 progress: Ledger financial core

Status: Ledger core and owner-scoped reads implemented on 2026-12-18. Phase 3 is
not complete. Payment Service, account provisioning across services, financial
write endpoints, and recovery from unknown remote outcomes are still required.

Ledger V2 creates customer and clearing accounts, materialized balances, durable
operation results, journals, and entries. The migration creates a simulated CAD
clearing account with a zero balance. It does not seed customer money. Customer
accounts can be provisioned inactive and later activated through an internal
service method. Account Service still leaves its metadata in `PENDING_LEDGER`;
there is no cross-service provisioning workflow yet.

The internal `PostingService` accepts a stable operation UUID for funding or
transfer. A PostgreSQL unique key claims that ID; a canonical request fingerprint
detects conflicting replays. The service locks affected balance rows in UUID
order. A transfer checks source funds under the lock, then writes both entries,
both balance updates, the posted journal, and its outcome in one transaction.
Insufficient funds produce a durable rejected outcome; retrying the same operation
after later funding cannot turn that rejection into a payment.

Funding is capped at 100,000 CAD minor units per operation and explicitly uses
the clearing account. All amounts are integer cents; zero or negative amounts are
rejected. Checked addition rejects overflow. Customer balances have a database
nonnegative constraint. A deferred PostgreSQL trigger requires every completed
journal to have at least two entries and equal debit and credit totals. An insert
trigger blocks additions after posting; the runtime role cannot update or delete
entries. The financial projection can be recomputed from entries. An internal
reconciliation query reports mismatches without changing financial evidence.

Ledger validates Account Service RSA access tokens and exposes balance, transaction
history, and journal evidence reads. Each query limits data to the signed-in owner;
an unknown or foreign account returns 404. Journal evidence contains only one
entry owned by the caller, avoiding disclosure of another account ID. The current
history endpoint has a bounded limit but no cursor yet. The read API cannot make
Account Service's `PENDING_LEDGER` metadata spendable.

Real PostgreSQL tests cover funding, balanced and immutable journals, request
replay and payload conflict, insufficient funds, concurrent debits, commit-time
rejection of an unbalanced journal, and detection of a deliberately corrupted
balance projection. These tests do not establish cross-service correctness.
An HTTP integration test checks signed token acceptance, missing tokens, owner
isolation for balance and evidence reads, transaction history, and limit validation.

The main trade-off is contention on shared account rows. Simulated funding also
locks one clearing account, so funding throughput will serialize there. Measure
this before optimizing. The posting service uses explicit JDBC SQL so its locks
and transaction boundaries are visible; the cost is manual SQL maintenance.

Before exposing financial writes, Phase 3 still needs authenticated service
identities, customer account provisioning, durable Payment intent state, stable
remote operation IDs, unknown-outcome recovery, and end-to-end tests. A caller
must not infer payment failure from a network timeout.

Interview prompts:

1. Why is the sufficient-funds check inside the row-locked transaction?
2. What happens if a request with the same operation UUID has a different amount?
3. Why does an insufficient-funds rejection remain rejected after later funding?
4. How does the database reject an unbalanced journal at commit?
5. What can reconciliation reveal that the normal posting path might miss?
