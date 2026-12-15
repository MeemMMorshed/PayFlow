# ADR 001: Service boundaries and staged deployment

Date: 2026-12-14

Status: accepted design; implementation is phased.

## Decision

Account owns identity and metadata; Ledger owns all financial state. Payment later owns durable workflows, Gateway owns routing, and Notification owns delivery. Phase 1 deploys only Account and Ledger. Each business service has a separate database and credentials; services share neither entities nor implementation modules.

## Alternatives

One service is simpler but hides the recovery boundaries this project needs to teach. Five full services immediately introduce operational work before useful behavior exists. Splitting balances from journals would make solvency depend on distributed coordination.

## Consequences and verification

Transfers remain atomic inside Ledger; workflow status across services is eventually consistent. A single local PostgreSQL server is an operational convenience, not shared data ownership. Separate runtime roles are tested against both databases.

## Interview prompts

How would you decide whether to extract a service? Why are balances and journals in the same service?
