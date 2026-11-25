# Runbook: checks are not running (`PulseNoChecksExecuted`, `PulseLeasesLost`, `PulseRabbitQueueBacklog`)

1. **Kill switch?** Operator console (`/app/admin`) or `SELECT * FROM platform_settings;` — `scheduling_paused` / `checks_paused` must be false. Every change is in `platform_audit_logs`.
2. **Scheduler alive?** `docker compose logs --since 10m scheduler | grep -i tick`. Exactly one scheduler should run (more is safe — `SKIP LOCKED` — but wasteful).
3. **Backpressure?** The scheduler stops enqueuing when the execution queue exceeds `MAX_EXECUTION_QUEUE_DEPTH` (default 20000). RabbitMQ UI → `monitor.execution.queue`. A deep queue with idle workers means workers cannot consume: check worker logs and the `egress` network.
4. **Workers alive and consuming?** `docker compose ps worker`; RabbitMQ UI consumers on `monitor.execution.queue`. Scale: `docker compose up -d --scale worker=3` (each worker adds 8 DB connections).
5. **Lease loss** (`pulse_worker_lease_lost_total` rising): checks take longer than their lease (2× timeout + 15 s) — long GC pauses, CPU starvation, or a very slow target. The scheduler's lease reaper re-queues expired executions up to 3 times; results from an expired lease are rejected by fencing token, so there are no duplicate incidents.
6. **Throttling** (`pulse_worker_throttled_total`): checks to one destination are capped (`DESTINATION_CHECKS_PER_MINUTE`, default 120) and globally (`GLOBAL_CHECKS_PER_MINUTE`, 6000). Throttled executions are **skipped, not deferred**: the monitor is checked again at its next interval.

Delivery semantics: at-least-once with idempotent consumers and fencing — not exactly-once.
