# ADR 006: Transactional outbox and consumer inbox

Date: 2026-12-14

Status: accepted design; implementation is phased.

## Decision

Insert each event into a local outbox in the business transaction. A polling relay claims rows with recoverable leases, publishes, then marks delivered after acknowledgment. Consumers store event deduplication and business changes in one local transaction before committing offsets.

## Alternatives

Writing the database and then publishing directly loses events if the process crashes between writes. Publishing first can advertise an operation that later rolls back. CDC can replace polling later, but adds infrastructure before the initial workflow is established.

## Consequences and verification

Publication and delivery may repeat. A crash after broker acknowledgment but before the database update republishes the same event ID. Inbox uniqueness prevents duplicate database effects. Persist backlog and poison-message visibility. SQL and Kafka transactions do not combine into distributed atomicity.

## Interview prompts

Which crash window produces duplicates? Why must inbox insertion and business updates commit together?
