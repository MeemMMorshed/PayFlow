# Approved target architecture

Status: approved design. Account identity and pending metadata are implemented.
Ledger can post balanced simulated funding and transfers internally and serves
owner-scoped financial reads; Payment Service and the other services remain planned.

## Ownership and deployment boundaries

| Service | Authoritative data | Must not own |
| --- | --- | --- |
| Account | Users, credentials, roles, metadata, provisioning workflow | Financial balances or journals |
| Ledger | Financial accounts, posting restrictions, journals, balance projections, adjustment limits | Login credentials or client request orchestration |
| Payment | Requests, client idempotency, payment/refund workflow, recovery attempts | An independent balance or financial outcome |
| Gateway | Routing, edge checks, rate limits | Business decisions |
| Notification | Preferences, delivery jobs, attempts | Payment success or rollback decisions |

Each service owns a database and credentials. One local PostgreSQL server hosts
separate databases; it is not a license for cross-database queries. References
across services are IDs validated through APIs. No cross-service foreign keys or
shared JPA entities are permitted.

Account owns names and labels. Ledger owns whether a financial account can send
or receive funds, because the posting restriction must be checked with the debit.
Account provisioning stays incomplete until the Ledger account is activated.

## Financial authority and accounting

Ledger journals and entries are the permanent financial evidence. Balance rows
are transactionally maintained projections that can be rebuilt from that evidence.
One local transaction writes both sides of a transfer, updates balances, records
the operation result, and, from Phase 5 onward, inserts an outbox event.

Initial scope: CAD only, integer cents (`BIGINT` / Java `long`), no FX, fees, or
overdrafts. APIs use positive `amountMinor` values with explicit limits. Checked
arithmetic rejects overflow. Decimal inputs and unsupported currencies are
rejected; there is no implicit rounding policy hiding fractional cents.

| Operation | Debit | Credit |
| --- | --- | --- |
| Simulated funding | Simulation clearing asset | Customer liability |
| Alice pays Bob | Alice liability | Bob liability |
| Bob refunds Alice | Bob liability | Alice liability |

Every journal has at least two positive entries and balances within its currency.
Customer liability balances never become negative. System clearing accounts are
typed separately; they are not user wallets. Funding is capped and explicitly
simulated. Self-transfers are rejected initially.

Posted journals and entries cannot be modified or deleted. Posting enforcement
must also prevent appending entries to an already completed journal. Corrections
create new journals linked to the original. Runtime database privileges and
commit-time constraints support, rather than replace, application validation.

## Planned schema

These are logical shapes. Account identity and account metadata tables are now
implemented in V2. Ledger core tables are also implemented in V2. Other domains remain planned. Each domain phase finalizes
its indexes and constraints alongside executable tests.

| Database | Tables |
| --- | --- |
| Account | `users(id, normalized_email, password_hash, status)`, `user_roles`, `refresh_sessions(token_hash, expires_at, revoked_at)`, `accounts(id, owner_user_id, label, provisioning_state, version)`, `provisioning_workflows` |
| Payment | `payments(id, requester_id, source_id, destination_id, amount_minor, currency, state, ledger_operation_id, version)`, `refund_requests`, `idempotency_records`, `workflow_attempts` |
| Ledger | `financial_accounts(id, owner_user_id, currency, kind, posting_status)`, `balances(account_id, amount_minor, version)`, `journals(id, operation_id, type, original_journal_id, currency, posted_at)`, `entries(journal_id, account_id, side, amount_minor)`, `operation_results`, `refund_totals`, `reconciliation_runs`, `reconciliation_findings` |
| Notification | `subscriptions`, `deliveries(event_id, recipient_id, channel, state, next_attempt_at)`, `delivery_attempts` |
| Event participants | Local `outbox_events` and consumer-specific `inbox_events` |

Constraints include unique normalized emails, unique client idempotency scope,
unique Ledger operation IDs, inbox uniqueness, positive entry amounts, matching
currencies, nonnegative customer balances, and balanced completed journals.
Transaction history will index `(account_id, posted_at, entry_id)` for stable
cursor pagination. Pending workflows and outbox rows need due-time indexes.

## Payment lifecycle and recovery

```mermaid
stateDiagram-v2
    [*] --> RECEIVED
    RECEIVED --> PROCESSING
    PROCESSING --> SUCCEEDED: Confirmed ledger commit
    PROCESSING --> FAILED: Confirmed business rejection
    PROCESSING --> RECOVERY_PENDING: Unknown outcome
    RECOVERY_PENDING --> PROCESSING: Query or retry same operation
```

```mermaid
sequenceDiagram
    participant C as Client
    participant P as Payment
    participant PD as Payment DB
    participant L as Ledger
    participant LD as Ledger DB
    participant K as Kafka
    C->>P: Payment + idempotency key
    P->>PD: Commit durable intent and fingerprint
    P->>L: Execute stable operation ID
    L->>LD: Claim operation, lock accounts, validate
    L->>LD: Commit journal, balances, result, outbox
    L-->>P: Confirmed journal ID
    P->>PD: Commit successful workflow + outbox
    P-->>C: Result
    L->>K: Publish committed financial outcome
    K-->>P: Repair workflow if response was lost
    Note over P,L: Timeout is unknown; never issue a new operation ID
```

The diagram includes Phase 5 event publication. Before Kafka exists, a persistent
worker queries/retries unresolved Ledger operations. Network calls occur outside
long-running local database transactions. Workers use claims with expiry and
bounded backoff so process crashes do not strand requests.

Financial rejection (such as insufficient funds) is a durable operation result.
A rolled-back transaction must not accidentally erase that rejection and allow
the same key to succeed later. Infrastructure failures remain retriable unknown
outcomes until the Ledger can establish a definitive result.

## Concurrency and idempotency

Use `READ COMMITTED` with explicit row locks and constraints. Claim the operation
ID first, then lock an original-payment adjustment record when needed, then lock
financial accounts in sorted ID order. All posting paths follow the same lock
hierarchy. Keep transactions short and retry deadlocks with the same operation ID.

Client keys are scoped to the authenticated principal and operation kind. Hash
canonical business fields, not raw JSON. Concurrent matching keys converge on
one intent. A changed payload returns 409. Pending requests return 202 with a
status URL. Durable operation identities outlive response caches.

Refunds and reversals share the original payment's adjustment limit. Lock and
validate the cumulative adjusted amount in the same Ledger transaction as the
new journal. A failed adjustment changes no balances. The recipient must have
enough funds; administrative permissions do not bypass solvency. Refund status
is separate from the original successful payment status.

## Sagas and reconciliation

Do not split debit and credit merely to create a distributed transaction example.
Account provisioning is a real cross-service Saga: record intent, create inactive
Ledger account, persist metadata, activate Ledger account, confirm completion.
Before activation, failure can close the unused account. If activation is
uncertain, query actual state and recover forward before considering compensation.

Payments and refunds use durable orchestration and outcome repair. Notification
failure never causes compensation. A legitimate financial compensation is a new,
authorized, idempotent journal and may require manual intervention if funds are
unavailable. There is no claim of distributed atomicity across service databases.

Reconciliation recomputes balances and adjustment totals from journals using a
consistent snapshot, then compares Payment state to Ledger operation results
through APIs. Allow for event lag; never query another service's database.
Record findings and recovery actions. Do not silently rewrite financial evidence.

## Events

| Topic | Partition key | Main consumers |
| --- | --- | --- |
| `payflow.account.events.v1` | Account ID | Provisioning projections, Notification |
| `payflow.ledger.events.v1` | Operation ID | Payment recovery, Notification |
| `payflow.payment.events.v1` | Payment ID | Notification, workflow projections |

Versioned envelopes include event ID, schema version, aggregate ID/version,
operation ID, timestamp, correlation ID, and trace context. Events contain the
minimum data needed; no credentials or payment card information.

An outbox relay publishes with recoverable claims and marks delivered only after
broker acknowledgment. A crash can duplicate publication. Consumers persist
inbox deduplication with their business changes before acknowledging offsets.
Delivery is at least once; PostgreSQL uniqueness produces idempotent effects.

Kafka ordering is per partition, not global. Operation partitioning does not
order every mutation of an account. Consumers reject stale aggregate versions,
detect gaps, and fetch authoritative state or defer when prerequisites are absent.
Bounded retries lead to consumer-specific dead-letter topics with audited replay.
Poisoned outbox rows remain visible and alertable rather than being discarded.

## Proposed API contracts and ResolveAI

Business APIs are versioned under `/api/v1`. Authentication and owner-scoped account
metadata are implemented; financial routes remain planned.

| Area | Routes |
| --- | --- |
| Authentication | `/auth/register`, `/auth/login`, `/auth/refresh`, `/auth/logout` |
| Accounts | `/accounts`, `/accounts/{id}`, `/accounts/{id}/status` |
| Financial reads | `/accounts/{id}/balance`, `/accounts/{id}/transactions` |
| Simulated funding | `/accounts/{id}/fundings` |
| Payments | `/payments`, `/payments/{id}` |
| Refunds | `/payments/{id}/refund-eligibility`, `/payments/{id}/refunds`, `/refunds/{id}` |
| Evidence | `/ledger/journals/{id}` |
| Restricted operations | `/payments/{id}/reversals`, `/reconciliations` |

Use immutable DTOs, validation, bounded pagination, allowlisted filters/sorts,
Problem Details errors, and OpenAPI contracts. Balances and transaction history
come from Ledger. Eligibility reads are advisory and revalidated on execution.

Security will include password hashing, short-lived signed JWTs, issuer/audience
checks, rotating hashed refresh sessions, RBAC, resource ownership checks, and
service identities. Each service enforces authorization independently of Gateway.
HTTP and Kafka propagate correlation and tracing context without logging secrets.

ResolveAI will use delegated, narrowly scoped access to these APIs, with ownership
filtering and minimal evidence responses. It receives no database access or
automatic authorization to issue refunds. Agent implementation is outside scope.

## Limits and validation obligations

The Ledger database is a deliberate financial write boundary. Horizontal API
instances still contend on hot account rows. Measure lock waits before choosing
sharding, reservation schemes, or stronger isolation. Redis is not a balance store.
Cross-service status is eventually consistent even when Ledger posting is atomic.

Tests must cover concurrent debits/refunds, conflicting idempotency keys, stale
events, producer/consumer crashes, unavailable services, lost responses, failed
compensation, and reconciliation. See the roadmap for when each guarantee becomes
implemented. No proposed invariant should be presented as verified until tests exist.
