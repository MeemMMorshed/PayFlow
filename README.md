# PayFlow

PayFlow is a Java 21 platform for studying reliable distributed payment processing.
All money is simulated. It does not accept card information or connect to real payment rails.

**Current stage: identity is available and Ledger's financial core is internal.**
Account and Ledger start independently and migrate separate PostgreSQL databases.
Account registration, login, refresh, logout, and owner-scoped metadata endpoints
are implemented. New accounts remain `PENDING_LEDGER`. Ledger can post simulated
funding and transfers through its internal service, with journal and concurrency
tests. Owner-scoped Ledger balance, history, and journal evidence reads are
available. Payment Service, public financial writes, Kafka, Redis, and
notifications are still planned.

## Run locally

Prerequisites: JDK 21, Docker with Compose v2, Bash, and OpenSSL. Maven is provided
by the checksum-pinned wrapper. The first build requires internet access to download
dependencies and container images. No paid services are needed.

On macOS, select Java 21 if necessary:

```bash
export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
```

From the repository root:

```bash
./scripts/setup-local-env.sh
docker compose --env-file .env -f infrastructure/compose/compose.yml up -d --wait
./mvnw verify
```

The setup script generates distinct local passwords in a private, ignored `.env`;
it never overwrites an existing file. Alternatively, copy `.env.example` to `.env`
and fill every password. Compose refuses empty credentials. Do not commit `.env`.

In one terminal, start Account:

```bash
set -a
. ./.env
set +a
SPRING_PROFILES_ACTIVE=local ./mvnw -pl services/account-service spring-boot:run
```

In another terminal, start Ledger:

```bash
set -a
. ./.env
set +a
SPRING_PROFILES_ACTIVE=local ./mvnw -pl services/ledger-service spring-boot:run
```

The local profile binds HTTP to loopback. PostgreSQL is also published on loopback.

```bash
curl --fail http://localhost:8081/actuator/health/readiness
curl --fail http://localhost:8083/actuator/health/readiness
```

Both return `{"status":"UP"}` when ready. Stop applications with Ctrl-C. Stop the
database with the following command; the data volume is retained:

```bash
docker compose --env-file .env -f infrastructure/compose/compose.yml down
```

For standalone deployment, `./mvnw verify` produces executable jars under each
service's `target/`. Set the required environment variables and use `java -jar`.
Container images for applications are scheduled for Phase 11.

## Current service boundaries

| Service | HTTP port | Database | Runtime schema |
| --- | --- | --- | --- |
| Account | 8081 | `payflow_account` | `account` |
| Ledger | 8083 | `payflow_ledger` | `ledger` |

Each database has a migration owner and a restricted runtime role. Runtime roles
cannot create tables, access Flyway history, or connect to the other service's
database. Account V2 adds users, roles, refresh sessions, and pending account
metadata. Ledger V2 adds financial accounts, balances, operation outcomes, journals,
and entries. Hibernate validates schemas and never creates them.

Flyway currently runs at application startup using separate migration credentials.
The JVM therefore still has migration credentials; a restricted connection pool
does not make the entire process least privileged. A separate deployment migration
step is planned before production deployment.

## Target architecture

This diagram describes the approved destination, not the current deployment.

```mermaid
flowchart TB
    Client[Client / future ResolveAI] --> Gateway[API Gateway]
    Gateway --> Account[Account Service]
    Gateway --> Payment[Payment Service]
    Gateway -->|Authorized financial reads| Ledger[Ledger Service]
    Account -->|Provision financial account| Ledger
    Payment -->|Idempotent financial command| Ledger
    Account --> ADB[(Account DB)]
    Payment --> PDB[(Payment DB)]
    Ledger --> LDB[(Ledger DB)]
    Account -->|Outbox| Kafka[Kafka]
    Payment -->|Outbox| Kafka
    Ledger -->|Outbox| Kafka
    Kafka -->|Financial outcomes| Payment
    Kafka --> Notification[Notification Service]
    Notification --> NDB[(Notification DB)]
    Notification --> Simulator[Local delivery simulators]
    Gateway --> Redis[(Rate limits / nonfinancial cache)]
```

Ledger owns immutable journals and transactionally maintained balance projections.
Its internal posting service commits both sides of a transfer in one PostgreSQL
transaction. No external caller can use those operations yet.
Payment will own durable intents and recovery, and will treat a timeout as an
unknown outcome. Kafka will distribute committed facts with at-least-once
delivery; Redis will never authorize spending.

The initial financial scope is CAD integer cents, no FX, fees, overdrafts, or card
data. See the [architecture and financial model](docs/architecture/system-design.md)
for planned schemas, state machines, API contracts, refund policy, and failure handling.

## Build and tests

```bash
./mvnw test                         # Security slice tests; no Docker required
./mvnw verify                       # Includes real PostgreSQL integration tests
./mvnw -pl services/ledger-service -am verify
```

`*Test` runs through Surefire; `*IT` runs through Failsafe. `verify` fails if Docker
is unavailable; integration tests are never silently skipped. Each integration
test class starts a disposable PostgreSQL instance using the same initialization
script as Compose. It does not use or alter the Compose database.

Current checks cover health probes, authentication and account ownership, refresh
rotation under concurrent use, Flyway validation, restricted database permissions,
balanced and immutable journals, replayed financial operations, insufficient funds,
concurrent debits, and projection reconciliation. Cross-service recovery and
failure-injection tests remain future work. No public payment API or performance
results are claimed yet.

See [local operations and troubleshooting](docs/runbooks/local-development.md),
[dependency choices](docs/architecture/dependencies.md), and
[Phase 1 validation](docs/phases/phase-1.md),
[Phase 2 implementation](docs/phases/phase-2.md), and
[financial core progress](docs/phases/phase-3-progress.md).

## Configuration and security

Outside the local profile, each service requires its own `${SERVICE}_DB_URL`,
`${SERVICE}_DB_USERNAME`, `${SERVICE}_DB_PASSWORD`, `${SERVICE}_DB_MIGRATION_USERNAME`,
and `${SERVICE}_DB_MIGRATION_PASSWORD`, where `SERVICE` is `ACCOUNT` or `LEDGER`.
There are no default passwords or automatic fallback to an embedded database.

Public health probes are `GET /actuator/health`, `/actuator/health/liveness`, and
`/actuator/health/readiness`. Health responses hide component details.
Readiness includes database availability; liveness intentionally does not. Account
registration, login, and refresh are public POST endpoints. Account reads and
creation require a signed bearer token with the CUSTOMER role; ownership is
checked in the database query. Unknown endpoints remain closed. There is no
generated development user. JWT signing uses a local RSA keypair generated by
`scripts/setup-local-env.sh`; rerun it once after upgrading an existing Phase 1
`.env` to add those keys without changing existing database passwords.

The Account API currently provides `POST /api/v1/auth/register`, `/login`,
`/refresh`, `/logout`; `POST /api/v1/accounts`; and `GET /api/v1/accounts` and
`/api/v1/accounts/{id}`. Access tokens expire after 15 minutes. Refresh tokens
are random, stored only as hashes, rotate on use, and expire after seven days.
Account creation returns `PENDING_LEDGER` until financial provisioning exists.

Ledger validates the same public RSA key, issuer, audience, and CUSTOMER role
before serving `GET /api/v1/accounts/{id}/balance`,
`/api/v1/accounts/{id}/transactions`, and `/api/v1/ledger/journals/{id}`.
Every read filters by the signed-in owner. Journal evidence exposes only the
caller's entry, without another user's account ID. These reads become useful to
normal users after cross-service account provisioning is implemented.

JSON ECS logs and graceful shutdown are enabled. Prometheus dashboards,
OpenTelemetry tracing, HTTP/Kafka correlation propagation, and alert rules are
scheduled for later phases. Logs must never contain passwords, tokens, or request
payloads containing sensitive information.

## Repository

```text
services/                 Independent Account and Ledger Maven modules
infrastructure/compose/   PostgreSQL and database bootstrap
scripts/                  Local credential setup
docs/architecture/        Target design and dependency decisions
docs/adr/                 Architectural decision records
docs/runbooks/            Local operation and troubleshooting
docs/phases/              Delivery plan and phase evidence
docs/benchmarks/          Measurement policy; no invented results
```

Payment, Gateway, Notification, Kafka, Redis, k6, CI/CD, and Terraform will be added
as their phases need them. There is no shared entity model and no
service-to-service Java implementation dependency.

## Delivery plan and learning

Follow the [12-phase roadmap](docs/phases/roadmap.md). Every phase ends with tests,
limitations, and an explanation of design trade-offs. The user authorized
incremental commits during continued development. No push or paid infrastructure
provisioning is performed.

The [ADR index](docs/adr/README.md) records decisions and alternatives. The
[Phase 1 notes](docs/phases/phase-1.md) include interview questions. Benchmarks
remain [unmeasured](docs/benchmarks/README.md) until reproducible runs exist.

This is a portfolio system under construction, not a certified financial product.
