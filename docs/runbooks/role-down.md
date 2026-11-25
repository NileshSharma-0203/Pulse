# Runbook: a Pulse role is down (`PulseRoleDown`)

**Signal:** Prometheus cannot scrape `/actuator/prometheus` on a backend role for 2 minutes.

1. Which role? `docker compose ps` (or `PULSE_TARGET=prod scripts/... ` / ECS console). Status `Restarting` or `unhealthy`?
2. Logs: `docker compose logs --tail=200 <role>`. Common causes:
   - `password authentication failed` → the DB password in the env file differs from the database: `scripts/rotate-db-password.sh`.
   - `Migrations have failed validation` → the database was migrated by a different build. Do **not** run `flyway repair` blindly; compare `flyway_schema_history` with `backend/src/main/resources/db/migration` and restore from backup if needed.
   - `OutOfMemoryError` / exit 137 → raise `mem_limit` (compose) or task memory (ECS); the JVM uses 65% of the container limit.
   - `too many clients` → Postgres connection budget exceeded (see header of `docker-compose.yml`); reduce worker replicas or pool sizes.
3. Dependencies: `docker compose ps postgres redis rabbitmq` must all be `healthy`.
4. Recover: `docker compose up -d --wait <role>`; then `scripts/verify-deployment.sh`.
5. If a new release caused it: `make prod-rollback` (production) — see `docs/operations/deployment.md`.

Impact by role: **api** down = UI/API unavailable; **scheduler** = no new checks; **worker** = checks queue up (no data loss, they run when workers return); **incident** = results queue up; **notifier** = alerts delayed (queued, not lost).
