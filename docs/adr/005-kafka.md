# ADR 005: Kafka for asynchronous committed facts

Date: 2026-12-14

Status: accepted design; implementation is phased.

## Decision

Introduce Kafka in Phase 5 for committed account, ledger, and payment facts. Use versioned envelopes, operation/aggregate partition keys, distinct consumer groups, bounded retries, and consumer-specific dead-letter topics. REST remains the synchronous command/read interface.

## Alternatives

Synchronous notification calls couple payment latency to delivery. A simple queue could deliver jobs but Kafka also supports replayable event histories and multiple independent projections. Kafka is not a substitute for the Ledger database.

## Consequences and verification

Partition ordering is not a global ordering guarantee. Outbox relay concurrency and retry topics can also reorder processing; consumers must detect stale versions and missing prerequisites. Broker operation and consumer recovery add real costs and are deferred until justified.

## Interview prompts

What does a Kafka partition key guarantee? What happens to ordering when retry topics are introduced?
