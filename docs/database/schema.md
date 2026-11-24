# Database schema

Migrations: [`backend/src/main/resources/db/migration`](../../backend/src/main/resources/db/migration) (Flyway; Hibernate runs in `validate` mode).

```mermaid
erDiagram
  users ||--o{ oauth_identities : has
  users ||--o{ refresh_tokens : has
  users ||--o{ user_tokens : has
  users ||--o{ organization_members : joins
  organizations ||--o{ organization_members : has
  organizations ||--o{ invitations : sends
  organizations ||--o{ monitors : owns
  organizations ||--o{ incidents : has
  organizations ||--o{ notification_channels : has
  organizations ||--o{ api_keys : has
  organizations ||--o{ status_pages : publishes
  organizations ||--o{ maintenance_windows : schedules
  organizations ||--o{ audit_logs : records
  monitors ||--o{ monitor_executions : scheduled
  monitors ||--o{ health_checks : produces
  monitors ||--o{ aggregated_metrics : rolls_up
  monitors ||--o{ incidents : triggers
  incidents ||--o{ incident_events : timeline
  incidents ||--o{ notification_deliveries : notifies
  notification_channels ||--o{ notification_deliveries : via
  status_pages ||--o{ status_page_components : shows
  status_page_components }o--|| monitors : backed_by
  maintenance_windows ||--o{ maintenance_window_monitors : covers
```

## Key indexes and constraints

| Table | Index / constraint | Why |
|---|---|---|
| `monitors` | `ix_monitors_due (next_check_at) WHERE is_active` | scheduler hot path |
| `monitor_executions` | unique `(monitor_id, scheduled_at)` | duplicate-scheduling guard |
| `health_checks` | PK `(id, checked_at)`; `(monitor_id, checked_at DESC)`; `(organization_id, checked_at DESC)`; unique `(execution_id, checked_at)` | partition-compatible keys, time-range queries, result idempotency |
| `incidents` | partial unique `(monitor_id, incident_type) WHERE status <> 'RESOLVED'` | incident dedup |
| `notification_deliveries` | unique `idempotency_key` | notification dedup |
| `users` | unique `lower(email)` | case-insensitive accounts |
| `outbox_events` | partial `(id) WHERE published_at IS NULL` | relay scan |

## Retention

| Data | Retention | Mechanism |
|---|---|---|
| Raw health checks | 35 days (queries limited by plan: 7/90/365) | daily partitions dropped by `DataMaintenanceJobs` |
| Hourly aggregates | 400 days | deleted by `DataMaintenanceJobs` |
| Executions | 3 days | `MonitorScheduler.expireStale` |
| Published outbox rows | 2 days | `OutboxRelay.purge` |
