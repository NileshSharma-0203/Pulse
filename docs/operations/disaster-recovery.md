# Disaster recovery

## What is backed up
| Data | Where | Backed up by | Loss if not restored |
|---|---|---|---|
| Accounts, organizations, monitors, history, incidents, status pages, encrypted secrets | PostgreSQL (`pgdata` volume / RDS) | `scripts/backup.sh` (pg_dump, custom format, SHA-256) / RDS automated backups (3 days staging, 14 days production) | Everything |
| Broker topology (exchanges, queues, bindings, users) | RabbitMQ | `scripts/backup.sh` exports definitions JSON | Recreated automatically by the app on start; definitions speed up recovery |
| In-flight messages | RabbitMQ (`rabbitdata`) | Not backed up | Little: pending work is re-derived from Postgres (outbox, the scheduler, the lease reaper). Messages in a DLQ are lost. |
| Rate-limit counters, caches | Redis | Not needed | Nothing durable |
| `ENCRYPTION_KEY`, `JWT_SECRET`, other env | `.env.production` / Secrets Manager | **You**: offline, encrypted copy | Without `ENCRYPTION_KEY`, monitor headers, channel configs and TOTP secrets are unreadable |

Targets for the single-host deployment with daily backups: **RPO ≤ 24 h** (shorten with more frequent cron
runs), **RTO ≈ 15–30 min** (restore of a database of a few hundred MB). The AWS layout adds RDS point-in-time recovery
(RPO ≈ 5 min).

## Routine
```bash
scripts/backup.sh                         # dev; PULSE_TARGET=prod for the single host
scripts/restore.sh --verify latest        # restore drill: disposable DB, integrity checks, dropped afterwards
```
Copy `backups/` off the host after every run. `RETENTION_DAYS` (default 14) prunes local copies only.

## Restore the live database
```bash
PULSE_TARGET=prod scripts/restore.sh --live backups/pulse-<timestamp>.dump
```
1. Asks you to type `RESTORE`.
2. Refuses if a `pulse_previous` database from an earlier restore still exists. Inspect it and drop it yourself.
3. Takes a safety backup of the current database.
4. Stops the application roles; the datastores stay up.
5. Renames the current database to `pulse_previous` and restores into a fresh `pulse`. If the restore fails, the previous database is put back.
6. Runs the integrity queries, then starts the roles again (waiting for health).

Afterwards: `scripts/verify-deployment.sh`; after a few days, `docker compose exec postgres dropdb -U pulse pulse_previous`.

## Whole-host loss (single host)
1. New host with Docker, same `DOMAIN` DNS record.
2. Restore `.env.production` (and `redis.conf`) from your offline copy. **Same `ENCRYPTION_KEY`.**
3. Build or pull the same `PULSE_VERSION` images.
4. `docker compose -f docker-compose.prod.yml --env-file .env.production up -d --wait postgres redis rabbitmq`
5. `PULSE_TARGET=prod scripts/restore.sh --live <copied dump>`. The empty database created on first start is kept as `pulse_previous`; drop it afterwards.
6. `scripts/deploy-compose.sh <version>`.

## Verified in this release (sandbox evidence in `verification/`)
- `restore-verify.txt`: backup → disposable restore, flyway 5, 0 failed migrations, 0 orphans.
- `restore-live.txt`: a monitor was renamed *after* the backup, the live restore brought the old name back, and
  the stack verified healthy afterwards.
- `upgrade-test.txt`: a database created by the clean baseline (V1–V2) upgraded to this release (V3–V5) with data
  intact, and the RabbitMQ 3.13 → 4.2 upgrade on an existing volume kept its queued messages.

Not verified: a whole-host rebuild on a second machine, and RDS point-in-time recovery (no AWS account used).
