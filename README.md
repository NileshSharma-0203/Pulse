# Pulse — API Monitoring & Observability Platform

Pulse is a multi-tenant SaaS for monitoring the availability and performance of APIs and websites.
It runs scheduled health checks on horizontally scalable workers, opens and resolves incidents
automatically, alerts teams via email, Slack, Discord and signed webhooks, and publishes public
status pages.

**Stack:** Java 21 · Spring Boot 3.5 · PostgreSQL 16 (partitioned time-series) · RabbitMQ · Redis ·
Next.js 15 / React 19 / TypeScript · Tailwind · TanStack Query · Recharts · Docker · Terraform (AWS ECS Fargate) · GitHub Actions

---

## Features

| Area | What's implemented |
|---|---|
| **Monitoring** | HTTP(S), keyword, JSON-path assertions, TCP port, DNS, SSL-certificate expiry, heartbeat (cron) monitors · 30 s – 60 min intervals · custom headers (encrypted at rest), body, methods, expected status codes · redirects (validated per hop) · pause/resume/duplicate/check-now · tags · per-monitor notification channels |
| **Distributed engine** | Scheduler claims due monitors with `FOR UPDATE SKIP LOCKED` → transactional outbox → RabbitMQ → stateless workers → results queue → incident processor. Idempotent consumers, retry queues with exponential backoff, dead-letter queues, per-host concurrency limits, graceful shutdown, stale-execution expiry |
| **Incidents** | Pure state machine with failure/recovery thresholds, latency (degraded) incidents, dedup via partial unique index, acknowledge/assign/notes/resolve, timeline, maintenance-window suppression |
| **Notifications** | Email (SMTP/SES/Resend), Slack, Discord, HMAC-signed webhooks, in-app · async queue with retries (10 s → 160 s), DLQ, per-channel throttling, delivery history, test sends |
| **Analytics** | Uptime = (eligible − confirmed downtime)/eligible with maintenance excluded and coverage reported separately · p50/p90/p95/p99 · time series · latency histograms · error breakdown · 90-day daily bars · CSV export · hourly rollups with mergeable histograms for long ranges |
| **Status pages** | Public pages with components, live status, 90-day uptime, active/past incidents (sanitized), maintenance, branding, custom-domain lookup, Redis + HTTP caching |
| **Tenancy & auth** | Email/password (BCrypt-12) with verification and reset, Google & GitHub OAuth, short-lived JWT + rotating refresh tokens with reuse detection, organizations, invitations, RBAC (Owner/Admin/Developer/Viewer), scoped & rotatable API keys (hashed), plan limits, audit log, account deletion |
| **Security** | SSRF guard validated at connect time (no DNS-rebinding window), blocked private/link-local/metadata/IPv6-mapped ranges, port allow-list, redirect validation, response size & time caps, Redis rate limiting, CSRF defence for cookie endpoints, AES-GCM secrets, log redaction, production fail-fast on unsafe config |
| **Real-time UI** | Server-Sent Events fanned out through RabbitMQ so any API replica can serve any client |
| **Observability** | Micrometer/Prometheus metrics (scheduler lag, outbox backlog, check rate/duration, notification outcomes…), Grafana dashboard, structured JSON logs with request IDs, OpenTelemetry tracing (opt-in), Actuator probes |
| **Delivery** | Multi-stage Docker images, Docker Compose full stack, GitHub Actions CI (tests, coverage, Trivy scans, Terraform validate) and CD (ECR → staging → gated production with rollback), Terraform for VPC/ALB/ECS/RDS/ElastiCache/Amazon MQ/Secrets Manager/Route 53/ACM/CloudWatch |

See [what is not done yet](#status--known-gaps) before treating this as finished.

## Architecture

```mermaid
flowchart LR
  U[Browser] --> FE[Next.js frontend]
  FE -->|/api proxy| API
  ALB[(AWS ALB)] -.-> FE & API
  subgraph Pulse services (one image, PULSE_ROLES)
    API[API + SSE]
    SCH[Scheduler + maintenance jobs]
    W1[Worker] & W2[Worker …N]
    INC[Incident processor]
    NOT[Notifier]
  end
  API & SCH & INC & NOT & W1 --> PG[(PostgreSQL)]
  API --> R[(Redis)]
  SCH -->|outbox relay| MQ{{RabbitMQ}}
  MQ -->|monitor.execution| W1 & W2
  W1 & W2 -->|SSRF-guarded HTTP/TCP/DNS/TLS| EXT[(Monitored endpoints)]
  W1 & W2 -->|monitor.result| MQ
  MQ --> INC
  INC -->|outbox| MQ
  MQ -->|notification.delivery| NOT --> CH[Email · Slack · Discord · Webhooks]
  MQ -->|pulse.events fanout| API
```

Details: [docs/architecture/overview.md](docs/architecture/overview.md) · decisions: [docs/adr](docs/adr)

## Quick start (Docker)

```bash
cp .env.example .env
# put real values in .env:  JWT_SECRET=$(openssl rand -base64 48)  ENCRYPTION_KEY=$(openssl rand -base64 32)
docker compose up --build
```

| URL | What |
|---|---|
| http://localhost:3000 | App (register → the verification email lands in Mailpit) |
| http://localhost:8025 | Mailpit inbox |
| http://localhost:8080/api/docs | Swagger UI / OpenAPI |
| http://localhost:15672 | RabbitMQ (guest/guest) |

`.env.example` enables `ALLOW_PRIVATE_TARGETS=true` so you can monitor the bundled
`http://e2e-target/health` container. Scale workers with `docker compose up --scale worker=3`.
Add `--profile observability` for Prometheus (`:9090`) and Grafana (`:3001`).

## Local development

```bash
docker compose up -d postgres redis rabbitmq mailpit                # infrastructure only
cd backend && JWT_SECRET=$(openssl rand -base64 48) ENCRYPTION_KEY=$(openssl rand -base64 32) \
  ALLOW_PRIVATE_TARGETS=true DEFAULT_PLAN=TEAM mvn spring-boot:run   # all roles in one JVM
cd frontend && npm install && npm run dev                            # http://localhost:3000
```

Without `PULSE_ROLES` a single process runs every role, which is convenient for development.

## Testing

```bash
cd backend && mvn verify          # 84 unit tests + 12 Testcontainers integration tests, JaCoCo report in target/site/jacoco
cd frontend && npm test           # 23 Vitest/RTL tests
cd frontend && npx playwright test   # E2E against a running stack (docker compose up)
```

Measured coverage (JaCoCo, unit + integration merged): **55% lines / 37% branches overall**.
Critical classes: `MonitorStateMachine` 95%/95%, `ResultProcessor` 90%/61%, `MonitorScheduler`
91%/56%, `HttpChecker` 88%/57%, `SsrfGuard` 83%/61%. The brief's 80% branch target for critical
logic is **not met yet**. The weakest areas are notification senders, maintenance and org
management, and they are the next tests to write.

Highlights: SSRF guard (48 cases incl. IPv4-mapped IPv6, NAT64, 6to4, decimal IPs), state-machine
transitions, WireMock HTTP checker behaviour (timeouts, resets, redirects, loops, JSON/keyword
assertions), and integration tests proving tenant isolation, RBAC, API-key scoping, duplicate
message idempotency, concurrent-scheduler safety and full incident open→resolve. See [tests/README.md](tests/README.md).

## Configuration

All configuration is environment variables — see [.env.example](.env.example) and
[`application.yml`](backend/src/main/resources/application.yml). With `PULSE_ENV=production`
(or `staging`) the server **refuses to start** with missing `JWT_SECRET`/`ENCRYPTION_KEY`,
`ALLOW_PRIVATE_TARGETS=true` or `COOKIE_SECURE=false`.

| Variable | Purpose |
|---|---|
| `PULSE_ROLES` | Which components this process runs: `api`, `scheduler`, `worker`, `incident`, `notifier`, `maintenance` |
| `DATABASE_URL` / `_USERNAME` / `_PASSWORD` | PostgreSQL |
| `RABBITMQ_HOST` / `_PORT` / `_USERNAME` / `_PASSWORD` / `_SSL` | Broker |
| `REDIS_URL` | Rate limiting and status-page cache |
| `JWT_SECRET`, `ENCRYPTION_KEY` | Token signing and AES-256-GCM key (32 bytes, base64) |
| `PUBLIC_BASE_URL`, `ALLOWED_ORIGINS` | Links in emails, OAuth redirect, CORS |
| `SMTP_*`, `MAIL_FROM` | Outgoing email |
| `GOOGLE_CLIENT_ID/SECRET`, `GITHUB_CLIENT_ID/SECRET` | Optional OAuth |
| `DEFAULT_PLAN` | Plan for new orgs (`FREE`, `PRO`, `TEAM`) |
| `WORKER_CONCURRENCY` | Max in-flight checks per worker |

## Deploying to AWS

Terraform in [`infrastructure/terraform`](infrastructure/terraform) creates a VPC, ALB with ACM
TLS and Route 53, ECS Fargate services per role (worker autoscaling on queue depth), RDS
PostgreSQL, ElastiCache Redis, Amazon MQ, Secrets Manager and CloudWatch alarms. Step-by-step:
[docs/deployment/aws.md](docs/deployment/aws.md).

## Repository layout

```
backend/          Spring Boot service (all roles), Flyway migrations, tests
frontend/         Next.js app, Vitest tests, Playwright E2E
infrastructure/   Terraform (bootstrap, modules, staging/production), Prometheus, Grafana, Docker helpers
scripts/          deploy-ecs.sh, smoke-test.sh
tests/            k6 load tests, security probes
docs/             architecture, ADRs, API, database, deployment, security, runbooks, benchmarks
.github/workflows CI and deploy pipelines
```

## Status & known gaps

Verified in this repository: backend unit and integration suites, frontend unit tests, production
builds of both images, the full Docker Compose stack with every role in its own container (scaled
to 3 workers), and the Playwright journey (register → email verification → org → monitor →
first successful check). `terraform validate` passes for bootstrap, staging and production.

Not done, or only partially done:

- **Not deployed**: Terraform has been validated but not applied; `scripts/deploy-ecs.sh` has not run against real AWS. Fill in the `CHANGE-ME` state bucket, domain and Route 53 zone first.
- **Not implemented**: Stripe billing (plans and limits are enforced, but there is no checkout or portal), MFA, status-page email subscriptions, multi-region workers, private monitoring agents, Sentry.
- **Custom status-page domains**: the API resolves pages by domain, but TLS certificates and routing for customer domains are not provisioned.
- **Check timings**: DNS time and TTFB are recorded for HTTP checks; TCP-connect and TLS-handshake times are only recorded by TCP and SSL monitors.
- **Network-level egress restriction**: SSRF protection is enforced in the application (connect-time IP validation). A dedicated worker subnet with NACLs that deny VPC-internal ranges is recommended (see the [security doc](docs/security/security-architecture.md)) but not in the Terraform yet.
- **Test coverage** is below the 80% branch target (see Testing).
- **Benchmarks**: the k6 scripts exist, but the performance targets in the brief have **not** been measured. Record real numbers in `docs/benchmarks/` before quoting them.

## License

Private development source — see [LICENSE](LICENSE). Third-party licenses remain applicable.

### Release candidate verification

Read [RELEASE_READINESS.md](RELEASE_READINESS.md) and [TEST_REPORT.md](TEST_REPORT.md) before any public deployment. Run `./scripts/verify-source-java.sh` for dependency-free source checks or `./scripts/verify-release.sh` for core local runtime checks on a Docker-capable development machine. The latter does not provision AWS. These are release-candidate changes, not a production certification.
