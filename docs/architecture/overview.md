# Architecture

## Process model

Pulse ships **one backend image**. `PULSE_ROLES` selects which components a process runs
([ADR-0001](../adr/0001-single-image-role-based-services.md)):

| Role | Components | Scale |
|---|---|---|
| `api` | REST controllers, auth, SSE stream, Flyway migrations | horizontally behind the ALB |
| `scheduler` | `MonitorScheduler`, `OutboxRelay` | any number (SKIP LOCKED); 1 is enough |
| `maintenance` | partition management, hourly rollups (advisory-locked) | 1+ |
| `worker` | `HealthCheckWorker` + checkers | horizontally on queue depth |
| `incident` | `ResultProcessor` (state machine, incidents, notification fan-out) | 1–N |
| `notifier` | `NotificationWorker` (email/Slack/Discord/webhooks) | 1–N |

## Check lifecycle

```mermaid
sequenceDiagram
  autonumber
  participant S as Scheduler
  participant DB as PostgreSQL
  participant MQ as RabbitMQ
  participant W as Worker
  participant T as Target
  participant I as Incident processor
  participant N as Notifier
  S->>DB: BEGIN; SELECT due monitors FOR UPDATE SKIP LOCKED
  S->>DB: INSERT monitor_executions (unique monitor_id+scheduled_at)
  S->>DB: INSERT outbox_events; UPDATE next_check_at; COMMIT
  S->>MQ: relay outbox (publisher confirms) → monitor.execution
  MQ->>W: CheckTask
  W->>DB: claim execution (PENDING/RUNNING → RUNNING)
  W->>T: request (connect-time SSRF validation, deadline watchdog)
  W->>MQ: CheckResult → monitor.result (confirmed), then ack task
  MQ->>I: CheckResult
  I->>DB: BEGIN; complete execution (dedupe) ; lock monitor ; insert health_check
  I->>DB: state machine → update monitor, open/resolve incident, delivery rows, outbox; COMMIT
  S->>MQ: relay → notification.delivery, pulse.events
  MQ->>N: NotificationTask → send → DELIVERED | retry (TTL queue) | DLQ
```

## Reliability properties

| Concern | Mechanism |
|---|---|
| No lost publications | Transactional outbox, relayed with publisher confirms ([ADR-0003](../adr/0003-transactional-outbox.md)) |
| No double scheduling | `FOR UPDATE SKIP LOCKED` + unique `(monitor_id, scheduled_at)` |
| Duplicate deliveries | Execution claim in worker; `UPDATE … WHERE status <> 'COMPLETED'` in processor; unique `idempotency_key` for notifications |
| Out-of-order results | Monitor row lock + "ignore results older than `last_checked_at`" for state (still stored for history) |
| Worker crash mid-check | Unacked message is redelivered; RUNNING executions can be re-claimed |
| Infrastructure errors | Retry queue with TTL backoff (5/10 s), then DLQ and `FAILED` execution |
| Lost messages | Executions stuck >10 min become `EXPIRED`; analytics report them as reduced coverage |
| Scheduler outage | `next_check_at` lives in the DB; on restart missed slots are skipped, not burst |
| Graceful shutdown | `server.shutdown=graceful`; listener containers drain; ECS `stopTimeout` 60 s for workers |
| Duplicate incidents | Partial unique index `(monitor_id, incident_type) WHERE status <> 'RESOLVED'` |

## Data model highlights

* `health_checks` is **range-partitioned by day**; partitions are created ahead and dropped after
  `retention.raw-days` (35). Plan retention (7/90/365 days) limits queries.
* `aggregated_metrics` stores hourly rollups including a fixed-bucket **latency histogram**, so
  percentiles over long ranges are recomputed by merging histograms ([ADR-0005](../adr/0005-time-series-storage.md)).
* Secrets (monitor headers, channel configs) are AES-256-GCM encrypted; only header *names* are
  readable.

See [database/schema.md](../database/schema.md).

## Real-time updates

The incident processor writes `UI_EVENT` rows to the outbox; they are published to the
`pulse.events` fanout exchange. Every API replica binds an exclusive auto-delete queue and pushes
events to the SSE connections it holds for that organization. The browser streams with `fetch`
(so it can send the bearer token) and invalidates TanStack Query caches on each event.
