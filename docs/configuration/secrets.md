# Secrets and configuration

All configuration is environment variables: `.env` (development, `docker-compose.yml`),
`.env.production` (single host, `docker-compose.prod.yml`), or AWS Secrets Manager + task
environment (Terraform). Templates: `.env.example`, `.env.production.example`. Env files are created
with `scripts/generate-secrets.sh [--production]`, which uses `openssl rand`, writes mode 600 and
**refuses to overwrite** an existing file. Env files, `redis.conf`, backups and keys are git-ignored
and excluded from release archives.

## Secrets

| Variable | Format | Used for | Rotation |
|---|---|---|---|
| `JWT_SECRET` | ≥ 32 bytes (generated: base64 of 48) | HS256 access tokens (15 min) | Replace and restart `api`: every session must sign in again. Safe at any time. |
| `ENCRYPTION_KEY` | base64 of exactly 32 bytes | AES-256-GCM for monitor request headers, notification channel configs, TOTP secrets, status-subscriber manage tokens | **Never just replace it.** See below. |
| `ENCRYPTION_KEY_PREVIOUS` | same, optional | Decrypt-only fallback during key rotation | Remove once re-encryption is done. |
| `POSTGRES_PASSWORD` | ≥ 16 chars (generated: 48 hex) | DB role `pulse` | Edit env file → `scripts/rotate-db-password.sh` → recreate backend roles. |
| `REDIS_PASSWORD` | ≥ 16 chars | Redis `requirepass` (prod: in `redis.conf`) | Change env + `redis.conf`, restart redis and backend roles. Redis holds only counters/caches. |
| `RABBITMQ_PASSWORD` | ≥ 16 chars | Broker user | Set it in the broker first (`rabbitmqctl change_password pulse …`), then env, then restart backend roles. |
| `SMTP_PASSWORD`, `GOOGLE_CLIENT_SECRET`, `GITHUB_CLIENT_SECRET` | provider issued | Email, OAuth | Rotate at the provider, update env, restart `api`/`notifier`. |
| `GRAFANA_ADMIN_PASSWORD` | optional | Observability profile | — |

### Rotating `ENCRYPTION_KEY` without losing data
1. Generate a new key: `openssl rand -base64 32`.
2. Set `ENCRYPTION_KEY_PREVIOUS=<old key>` and `ENCRYPTION_KEY=<new key>`; restart all backend roles.
   New writes use the new key; reads fall back to the previous key (tested in `CryptoTest`).
3. Existing values are re-encrypted with the new key when they are next saved (editing a monitor, channel, or
   re-enrolling 2FA). There is no bulk re-encryption job in v1.0. Keep `ENCRYPTION_KEY_PREVIOUS` until every row
   has been rewritten. That is not tracked automatically, so in practice keep it indefinitely or plan a manual rewrite.
4. Losing both keys makes monitor headers, channel configs and TOTP secrets unreadable. Back up the env file
   (offline, encrypted) together with the database backups.

### Previously exposed credentials
Any credential that ever appeared in a shared archive, chat or screenshot must be treated as compromised:
generate new values with `scripts/generate-secrets.sh` into a fresh file and rotate as above. The release
archive contains no real secrets: templates have empty values, and gitleaks checks the whole git history.

## Startup safety checks
With `PULSE_ENV=staging|production`, the backend refuses to start when: `JWT_SECRET` or `ENCRYPTION_KEY` is
missing or invalid, `ALLOW_PRIVATE_TARGETS=true`, `COOKIE_SECURE=false`, or `PUBLIC_BASE_URL` is not https.
`scripts/preflight.sh [--production]` checks the env file before starting anything.

## Other settings (selection)

| Variable | Default | Meaning |
|---|---|---|
| `PULSE_VERSION` | `local` | Image tag for every backend role and the frontend |
| `COMPOSE_PROJECT_NAME` | `pulse` / `pulse-prod` | Volume prefix. Set it to keep using volumes created under another name. |
| `DEFAULT_PLAN` | TEAM (dev), FREE (prod) | Plan for new organizations |
| `PLATFORM_ADMIN_EMAILS` | empty | Verified accounts that may use `/api/v1/admin` and `/app/admin` |
| `ALLOW_PRIVATE_TARGETS` | true (dev only) | Allow private/loopback targets. Production rejects it. |
| `GLOBAL_MONITOR_LIMIT` / `MAX_MONITORS_PER_USER` / `MAX_MONITORS_PER_DESTINATION` | 1000 / 200 (prod 50) / 10 | Abuse quotas on creation |
| `GLOBAL_CHECKS_PER_MINUTE` / `DESTINATION_CHECKS_PER_MINUTE` | 6000 / 120 | Worker throttles. Throttled executions are skipped until the next interval. |
| `MAX_EXECUTION_QUEUE_DEPTH` | 20000 | Scheduler backpressure |
| `DATABASE_POOL_SIZE` | per role (10/5/8/8/5) | Hikari pool. Mind the Postgres connection budget. |
| `DATABASE_SOCKET_TIMEOUT_S` | 30 | JDBC socket timeout; a stalled DB cannot pin threads |
| `TRACING_ENABLED` / `TRACING_SAMPLE_RATE` / `OTLP_ENDPOINT` | false / 0.1 (prod) | OpenTelemetry trace export (OTLP/HTTP) |
| `OTLP_METRICS_ENABLED` | false | Push metrics over OTLP (Prometheus scraping is the default) |
| `APK_UPGRADE` | true | Build-time `apk upgrade` in the hardened Postgres/Mailpit images |
