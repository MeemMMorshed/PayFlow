# ADR 007: Orchestrated Sagas and explicit compensation

Date: 2026-12-14

Status: accepted design; implementation is phased.

## Decision

Use persisted orchestration for workflows crossing ownership boundaries. Account provisioning creates an inactive Ledger account, persists metadata, activates the Ledger account, and confirms completion. Financial commands commit debit and credit together in Ledger; Payment reconciles uncertain outcomes.

## Alternatives

Choreography reduces central workflow code but makes state, timeout ownership, and compensation harder to inspect. Two-phase commit increases coupling and operational complexity. Splitting the two sides of a transfer just to demonstrate a Saga is rejected.

## Consequences and verification

Before activation, a provisioning failure can close the unused account. Unknown activation outcomes require a query before compensation. Notification failures never reverse payments. Financial compensation is a new, authorized journal and may fail if funds are unavailable. A Saga is not an ACID transaction across databases.

## Interview prompts

Why is a timeout not a failed payment? What happens when a compensating action fails?
