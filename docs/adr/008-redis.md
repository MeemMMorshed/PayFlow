# ADR 008: Redis for rate limiting and nonfinancial caching

Date: 2026-12-14

Status: accepted design; implementation is phased.

## Decision

Introduce Redis in Phase 7 for distributed Gateway rate limits and carefully bounded nonfinancial caches. Read authoritative balances from Ledger. Cache entries have TTLs and explicit invalidation/version rules.

## Alternatives

In-process limits are easy to evade across replicas. PostgreSQL can implement limits but would add load unrelated to financial posting. Caching spendable balances risks stale authorization decisions and is rejected.

## Consequences and verification

Define outage behavior by operation: authentication and write-rate enforcement should fail safely; nonfinancial cached reads can fall back within bounded capacity. Avoid retry storms and cache stampedes. Redis availability must never determine whether a committed journal exists.

## Interview prompts

Which cache consistency failures matter financially? How does the rate limiter behave when Redis is unavailable?
