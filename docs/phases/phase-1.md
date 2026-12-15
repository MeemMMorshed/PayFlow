# Phase 1: architecture and repository foundation

Status: implemented and verified on 2026-12-14 (America/Toronto).
Phase 2 is not started and requires approval.

## Objective and implementation

Create a buildable, runnable foundation for the approved architecture without
introducing financial operations before their invariants can be implemented.

- Root Maven reactor with independent Account and Ledger executable jars.
- Java 21 compiler target and enforced build JDK; Maven 3.9.11 wrapper with checksum.
- Spring Boot 3.5.16 BOM, JUnit 5, Mockito, and Testcontainers.
- Spring Security policy allowing only GET health probes; all other routes denied.
- Separate PostgreSQL databases, restricted runtime roles, and migration owners.
- Per-service Flyway V1 schema initialization; Hibernate validation only.
- Environment-only passwords, generated private `.env`, explicit local profile.
- Bounded pool acquisition, graceful shutdown, JSON ECS logs, and readiness/liveness.
- README, target architecture/schema/API design, nine ADRs, roadmap, and runbooks.

Main files: root `pom.xml`, `.mvn/wrapper/`, `services/account-service/`,
`services/ledger-service/`, `infrastructure/compose/`, `scripts/setup-local-env.sh`,
and `docs/`. No empty future-service modules or unused Kafka/Redis dependencies
were introduced.

## Validation evidence

Environment: macOS arm64, Microsoft OpenJDK 21.0.9, Maven 3.9.11,
Docker through Colima, PostgreSQL 17.9-alpine. Shell default Java was 25; the build
explicitly selected Java 21. Docker Desktop helper/plugin remnants were worked
around with an ignored project-local Docker configuration. Global credential
configuration was not edited.

| Check | Result |
| --- | --- |
| Full Maven `verify` reactor | Passed; both executable jars produced |
| Account security slice tests | 5 passed |
| Ledger security slice tests | 5 passed |
| Account real-PostgreSQL integration tests | 5 passed |
| Ledger real-PostgreSQL integration tests | 5 passed |
| Skipped tests in final build | 0 |
| Fresh wrapper download and checksum validation | Passed; Maven 3.9.11 / Java 21 |
| Compose configuration validation | Passed |
| Both packaged jars with local profile and generated credentials | Started; readiness 200 |
| Sensitive Actuator and business routes | 403 on both services |
| Stop disposable Compose PostgreSQL | Readiness 503, liveness 200 on both services |
| Restart PostgreSQL | Both services recovered readiness 200 |
| Shell script syntax and non-overwriting environment setup | Passed |

The first integration run exposed an over-specific assertion for root health:
Spring includes the names of health groups. The corrected test checks UP status
and absence of component/details fields, rather than requiring a particular JSON
string. The final suite passed. Mockito is loaded as an explicit test JVM agent,
avoiding dynamic self-attachment warnings on Java 21.

Testcontainers uses disposable databases and the same bootstrap script as Compose.
The packaged-jar smoke check used a separate `payflow-phase1-check` Compose project
on database port 15432 and random application ports, without any business data.
The smoke application processes were stopped after verification.

Reproduce automated tests with `./mvnw verify` after selecting Java 21 and a working
Docker daemon. Reports are in each service's `target/surefire-reports` and
`target/failsafe-reports`. To reproduce the health outage check in a disposable
development environment, start the services using the README, stop only that
environment's PostgreSQL service, compare readiness/liveness responses, then
restart PostgreSQL and verify readiness recovers.

## Trade-offs and limitations

There are no users, JWTs, account records, balances, journals, payments, refunds,
events, caches, or notifications yet. No financial correctness claim or benchmark
can be inferred from startup tests. Domain migrations and DTOs arrive with their
features. OpenAPI, application images, CI/CD, cloud configuration, and full
observability remain scheduled work.

Runtime database roles are restricted, but Flyway runs in the same JVM with
migration credentials at startup. Separate migration execution is needed before
production deployment. Local PostgreSQL is a single server, not an HA cluster.

Spring Boot 3.5 preserves the explicitly requested JUnit 5 stack. Its maintenance
status must be reviewed before deployment; do not misrepresent stable published
artifacts as an assurance of ongoing free support. Boot 4 requires an approved
JUnit 6 transition. No vulnerability scan was performed in Phase 1.

Two small security configurations and test setups are intentionally local to their
services. A shared infrastructure abstraction is premature until actual reuse
requirements emerge. Database grants are explicit in migrations rather than
blanket defaults that might later permit modifying immutable ledger evidence.

## Learning notes

**Problem:** a service can appear healthy while its database is unavailable.
**Solution:** readiness includes database availability, while liveness checks the
process. A database outage should stop traffic without causing restart loops.
**Evidence:** the packaged applications returned readiness 503 and liveness 200
during the deliberate database outage, then recovered without application restart.

**Problem:** separate service names do not enforce data ownership.
**Solution:** separate databases and credentials, revoking PostgreSQL's default
public connection permissions. Migration ownership is separated from runtime
access. **Evidence:** real connections using runtime credentials cannot open the
other database, perform schema DDL, or read Flyway history.

**Problem:** dependency versions and developer JDKs drift.
**Solution:** pin the wrapper, use Boot's managed dependency set, compile for Java
21, and enforce the build runtime. **Trade-off:** developers with only another JDK
must select/install 21; upgrades become explicit changes with validation.

Interview questions:

1. Why should database availability affect readiness but not liveness?
2. Why is a restricted connection pool insufficient if the process still has migration credentials?
3. Why can H2-based tests miss PostgreSQL role, schema, locking, and migration behavior?
4. Why does a parent Maven module not make independently packaged services a distributed monolith?
5. What financial guarantee is still absent even though all Phase 1 tests pass?

The next approved scope is Phase 2: account management and authentication, with
ownership checks and credential/session tests. It does not introduce money movement.
