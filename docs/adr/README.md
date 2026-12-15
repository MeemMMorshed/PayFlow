# Architectural decisions

Status: the design was approved before Phase 1. Implementation follows the roadmap;
a decision marked accepted does not imply its future feature already exists.

| ADR | Decision |
| --- | --- |
| [001](001-service-boundaries.md) | Service boundaries and staged deployment |
| [002](002-spring-boot.md) | Java 21 and Spring Boot |
| [003](003-postgresql-authority.md) | PostgreSQL as financial authority |
| [004](004-locking-isolation.md) | Explicit row locking and isolation |
| [005](005-kafka.md) | Kafka for asynchronous committed facts |
| [006](006-transactional-outbox.md) | Transactional outbox and consumer inbox |
| [007](007-saga-orchestration.md) | Orchestrated Sagas and explicit compensation |
| [008](008-redis.md) | Redis for rate limiting and nonfinancial caching |
| [009](009-event-delivery-semantics.md) | At-least-once delivery and idempotent effects |
