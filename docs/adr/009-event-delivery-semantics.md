# ADR 009: At-least-once delivery and idempotent effects

Date: 2026-12-14

Status: accepted design; implementation is phased.

## Decision

Document at-least-once publication and consumption. Stable event IDs plus transactional inbox uniqueness make database effects idempotent. Durable command operation IDs separately prevent repeated financial execution. Carry aggregate versions for stale/gap detection.

## Alternatives

An exactly-once claim across PostgreSQL, Kafka, and external HTTP delivery would be misleading. Kafka's transactional producer can help within Kafka but does not atomically commit arbitrary external stores. Delivery order alone cannot make duplicate side effects safe.

## Consequences and verification

Consumers may replay after crashes and rebalances. External webhook delivery cannot promise exactly once: use stable delivery IDs and require receiver deduplication. Bounded retries and dead letters preserve evidence for investigation. See https://kafka.apache.org/41/design/design/ for Kafka's external-system boundary.

## Interview prompts

How is exactly-once delivery different from an idempotent effect? Can an HTTP notification be delivered twice even with an inbox table?
