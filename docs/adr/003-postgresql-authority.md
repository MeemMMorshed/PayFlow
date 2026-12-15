# ADR 003: PostgreSQL as financial authority

Date: 2026-12-14

Status: accepted design; implementation is phased.

## Decision

Ledger PostgreSQL holds immutable double-entry journals and balance projections updated in the same transaction. Customer amounts are CAD integer minor units. Redis and Payment status are never authoritative for spendability. Each operation has durable identity and evidence.

## Alternatives

Balances in Account with entries in Ledger would require a distributed consistency protocol. Redis balance authority makes cache loss and eviction financial correctness problems. Recalculating every balance from all entries is simple but expensive on the payment path.

## Consequences and verification

The projection must always update with the journal and be independently reconcilable. Database constraints and restricted posting paths supplement application checks. The Ledger database is an intentional write-scaling boundary. Phase 1 installs schemas only; financial enforcement begins in Phase 3.

## Interview prompts

What is authoritative when the cached balance and the journal disagree? How can a materialized balance remain auditable?
