# Pulse — API monitoring and status pages

Pulse is a multi-tenant service that checks APIs and websites on a schedule, opens and resolves incidents
automatically, alerts teams (email, Slack, Discord, signed webhooks), and publishes public status pages.

**Release:** 1.0.0 deployment candidate · **Stack:** Java 21, Spring Boot 4.2, PostgreSQL 16, RabbitMQ 4.2, Redis 7,
Next.js 15 / React 19 / TypeScript, Docker (linux/amd64 and linux/arm64), Terraform (AWS ECS Fargate), GitHub Actions.

> **Read first:** [RELEASE_READINESS.md](RELEASE_READINESS.md) (what is verified, unverified or missing, with evidence),
> [HANDOVER.md](HANDOVER.md), [ENGINEERING_REPORT.md](ENGINEERING_REPORT.md), and [docs/LOCAL_MAC_VERIFICATION.md](docs/LOCAL_MAC_VERIFICATION.md).

## Features
| Area | Implemented |
|---|---|
| Monitoring | HTTP(S), keyword, JSON-path, TCP, DNS, TLS-expiry and heartbeat monitors. Intervals from 30 s to 60 min. Encrypted request headers. Redirect validation per hop. DNS / connect / TLS / time-to-first-byte timings |
| Engine | Scheduler (`FOR UPDATE SKIP LOCKED`) → transactional outbox → RabbitMQ → stateless workers → result processor. **Execution leases with fencing tokens**, a lease reaper, retry queues, DLQs, backpressure. Delivery is **at least once** with idempotent consumers (not exactly once) |
| Incidents | State machine with failure/recovery thresholds, degraded-latency incidents, deduplication, acknowledge/assign/notes/resolve, timeline, maintenance windows |
| Notifications | Email, Slack, Discord, HMAC-signed webhooks. Async with retries, DLQ, throttling, delivery history |
| Status pages | Public pages with components, 90-day uptime, incidents, maintenance, branding. **Email subscriptions** with double opt-in, preferences and unsubscribe |
| Accounts | Email/password and Google/GitHub OAuth. **TOTP two-factor authentication** with QR enrolment, hashed single-use recovery codes and replay protection. Session revocation ("sign out everywhere"), RBAC, scoped API keys, audit log |
| Platform safety | SSRF guard checked at connect time. Workers on a separate egress network/subnet. Per-user, per-destination and global quotas. Throttles, kill switches, organization/user suspension. **Operator console** (`/app/admin`) |
| Diagnostics | **FaultLens v1 (experimental):** rule-based hints about which phase is failing or slowing. No ML ([docs](docs/features/faultlens.md)) |
| Operations | Hardened containers (non-root, read-only, no-new-privileges, cap-drop ALL, resource limits). Dev/prod Compose. Backup/restore/rollback scripts. Prometheus metrics and alert rules. OpenTelemetry traces |

## Quick start (local)
```bash
make setup        # generates .env with fresh secrets, builds images, migrates, starts, verifies
```
| URL | |
|---|---|
| http://localhost:3000 | App (register, then open the verification mail in Mailpit) |
| http://localhost:8025 | Mailpit (dev mail) |
| http://localhost:8080/api/docs | OpenAPI / Swagger UI |
| http://localhost:15672 | RabbitMQ UI (credentials in `.env`) |

`make help` lists every command. `make stop` keeps all data; no script deletes volumes. Without make, use the scripts in `scripts/`.

## Tests
```bash
make test-backend     # JUnit unit + Testcontainers integration tests, JaCoCo summary
make test-frontend    # ESLint, TypeScript, Vitest, production build
make e2e              # Playwright journeys against the running stack (incl. full 2FA)
make security         # Trivy images/config/secrets/SBOM, npm audit, OWASP Dependency-Check
```
Latest results and coverage: [TEST_REPORT.md](TEST_REPORT.md). Benchmarks: [docs/benchmarks](docs/benchmarks/README.md).

## Deploy
- Single host with automatic TLS: [docs/operations/deployment.md](docs/operations/deployment.md) (`docker-compose.prod.yml`, Caddy).
- AWS ECS Fargate (Terraform): same guide, part B, plus [docs/deployment/aws.md](docs/deployment/aws.md). The Terraform is validated
  but has **never been applied**; the deploy workflow stays inert until `AWS_DEPLOY_ENABLED=true`.
- Costs: [docs/operations/cost-estimate.md](docs/operations/cost-estimate.md).

## Documentation
| Topic | |
|---|---|
| Architecture and decisions | [docs/architecture/overview.md](docs/architecture/overview.md), [docs/adr](docs/adr) |
| Configuration and secrets | [docs/configuration/secrets.md](docs/configuration/secrets.md) |
| Security | [docs/security/security-audit.md](docs/security/security-audit.md), [docs/security/threat-model.md](docs/security/threat-model.md), [SECURITY.md](SECURITY.md) |
| Operations | [deployment](docs/operations/deployment.md), [disaster recovery](docs/operations/disaster-recovery.md), [runbooks](docs/runbooks) |
| API and database | [docs/api](docs/api/README.md), [docs/database/schema.md](docs/database/schema.md) |
| Change history | [CHANGELOG.md](CHANGELOG.md) |

## Repository layout
```
backend/          Spring Boot service (all roles in one image, selected by PULSE_ROLES), Flyway migrations, tests
frontend/         Next.js app, Vitest unit tests, Playwright E2E
infrastructure/   Hardened images, Caddy/Redis config, Prometheus/Grafana/OTel, Terraform
scripts/          setup, build, verify, backup/restore, deploy/rollback, security scan, upgrades
tests/            k6 benchmarks (performance/), load and security probes
verification/     evidence captured for this release (deployment, upgrade, restore, observability, Terraform)
docs/             guides, runbooks, security, benchmarks, ADRs
```

## License
Proprietary; see [LICENSE](LICENSE). Third-party components: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
