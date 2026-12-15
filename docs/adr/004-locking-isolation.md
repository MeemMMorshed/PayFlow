# ADR 004: Explicit row locking and isolation

Date: 2026-12-14

Status: accepted design; implementation is phased.

## Decision

Use READ COMMITTED with explicit row locks for financial operations. Claim the operation identity, lock the original payment adjustment record if present, then lock affected financial accounts in deterministic ID order. Validate and post while those locks are held.

## Alternatives

Optimistic versions can work but cause repeated retries on hot accounts. SERIALIZABLE offers broader conflict detection but still requires retry design. A distributed Redis lock cannot substitute for the transaction that owns the database state.

## Consequences and verification

Hot accounts serialize. Keep transactions short, never perform network calls while holding account locks, use bounded lock/statement timeouts, and retry deadlocks with stable operation IDs. Phase 3 implements essential protections; Phase 4 expands concurrency testing. PostgreSQL locking semantics are documented at https://www.postgresql.org/docs/current/explicit-locking.html.

## Interview prompts

How can two concurrent debits both see enough money? Why does deterministic lock order reduce but not eliminate all deadlocks?
