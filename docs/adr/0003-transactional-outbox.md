# ADR-0003: Transactional outbox for all publications

**Status:** accepted

## Context
Scheduling a check (DB row + message) and opening an incident (DB rows + notifications) are
dual writes. Publishing directly can lose messages (crash after commit) or emit messages for
rolled-back transactions.

## Decision
State changes write `outbox_events` rows in the same transaction. `OutboxRelay` (scheduler role)
reads unpublished rows with `FOR UPDATE SKIP LOCKED`, publishes with broker confirms and marks
them published. Consumers are idempotent, so a duplicate after a crash between confirm and
commit is harmless.

Workers publish results directly (with confirms) *before* acking the task: if the worker dies,
the task is redelivered and the processor dedupes the result.

## Consequences
* ✅ No lost or phantom messages.
* ⚠️ ~100–250 ms extra latency (poll interval); acceptable for monitoring.
* ⚠️ Outbox table needs purging (hourly job).
