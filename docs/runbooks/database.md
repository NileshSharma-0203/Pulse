# Runbook: database pressure (`PulseDbPoolExhausted`) and recovery

**Pool exhaustion** (threads waiting for a connection):
1. `SELECT state, count(*) FROM pg_stat_activity GROUP BY 1;` and long queries: `SELECT pid, now()-query_start, left(query,120) FROM pg_stat_activity WHERE state <> 'idle' ORDER BY 2 DESC LIMIT 10;`
2. Connection budget: pools per role are api 10, scheduler 5, worker 8, incident 8, notifier 5 (`DATABASE_POOL_SIZE`). Sum over all replicas must stay below `max_connections` (100 in the dev/single-host image).
3. A stalled database no longer pins threads forever: JDBC `socketTimeout` is 30 s (`DATABASE_SOCKET_TIMEOUT_S`).

**Backups and restore:** `scripts/backup.sh` (pg_dump custom format + SHA-256 + RabbitMQ definitions, retention via `RETENTION_DAYS`, default 14 days). Verify regularly with `make restore-verify` (restores into a throw-away database and runs integrity queries). Full procedure: `docs/operations/disaster-recovery.md`.

**Password rotation / mismatch:** edit `POSTGRES_PASSWORD` in the env file, run `scripts/rotate-db-password.sh`, then recreate the backend roles.
