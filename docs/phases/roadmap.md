# Implementation roadmap

The user authorized continued development and incremental commits after Phase 1.
The roadmap remains sequential so each feature has a reviewable, tested boundary.
Each phase explains objective, approach, files, and trade-offs; implements the
approved scope; runs appropriate tests; fixes failures; records limitations and
interview questions; then stops at the next approval boundary.

| Phase | Deliverable | Validation focus |
| --- | --- | --- |
| 1 | Maven foundation, Account/Ledger bootstraps, PostgreSQL, migrations, ADRs | Startup, permissions, health, build repeatability |
| 2 | Account management, registration, authentication, roles, ownership | Credential handling, session lifecycle, access isolation |
| 3 | Payment module, simulated funding, double-entry journals, transfers | Balanced journals, solvency, essential locks/idempotency, lost-response recovery |
| 4 | Complete replay semantics, canonical fingerprints, contention policy | Concurrent duplicates, conflicts, deadlocks, worker restarts |
| 5 | Kafka, transactional outbox, inboxes, retry/dead-letter handling | Duplicate delivery, failed publication, restarts, delayed events |
| 6 | Provisioning Saga, refunds, reversals, recovery tooling | Concurrent adjustment limits, compensation, uncertain outcomes |
| 7 | Gateway, Redis rate limits and nonfinancial caching | Routing, service authorization, Redis outage policy |
| 8 | Simulated notifications, retries, delivery tracking | Timeouts, duplicate jobs, dead letters, replay |
| 9 | Security hardening and comprehensive integration/end-to-end tests | Attack cases, full financial journeys, failure injection |
| 10 | Prometheus/Grafana/OpenTelemetry, k6 and measured optimization | Trace continuity, alerts, reproducible load results |
| 11 | Multi-stage images, GitHub Actions, Jenkins, scanning, AWS Terraform | Build/deploy validation without paid provisioning |
| 12 | Complete documentation and architectural review | Fresh setup, recovery drills, guarantee-to-test audit |

Concurrency protection and idempotency are present when money movement first
exists in Phase 3; Phase 4 strengthens them. Recovery is present before Kafka;
Phase 5 adds durable event propagation. Account provisioning may remain pending
until its Ledger integration exists; metadata creation never implies spendability.

Use JUnit 5 and Mockito where unit isolation is useful, Testcontainers for real
PostgreSQL/Kafka/Redis behavior, and k6 for load. Never fabricate benchmark results.
Do not add unused libraries solely to satisfy a technology list. No automatic
commits, pushes, destructive resets, or paid cloud deployment.
