# Changelog

## 1.0.0 deployment candidate — 2026-11-25
Built on the clean Spring Boot 4 baseline (`baseline-clean-source`). Evidence for every item: `RELEASE_READINESS.md`.

**Security**
- TOTP two-factor authentication: locally rendered QR, hashed single-use recovery codes, replay protection, 5-attempt challenges, OAuth `#mfa=` hand-off.
- Session revocation on logout-all and password change (`sessions_valid_after`, millisecond `iat`); JWT audience.
- OAuth account-takeover fix (unverified local password cleared on linking).
- Encryption-key rotation (`ENCRYPTION_KEY_PREVIOUS`); ambiguous leading-zero IPv4 literals rejected by the SSRF guard.
- Abuse controls: per-user/per-destination quotas, kill switches, suspension, operator console with audit log; 256 KB body limit, public per-IP limit, CSP; duplicate frontend CSP header removed.

**Reliability**
- Execution leases with fencing tokens and a lease reaper; stale results rejected.
- Fixed: successful webhooks reported as failures and retried 6× (closing an aborted 2xx response threw).
- Fixed: manual incident creation returned 500 when the organization had notification channels.
- Fixed: alerts raised while Redis was down were marked SUPPRESSED by the fail-closed throttle; the per-channel throttle now allows delivery when Redis cannot decide (security limits still fail closed).
- Bounded JDBC socket timeout (a stalled database no longer pins threads); per-role DB pools (5 workers no longer exhaust Postgres).
- RabbitMQ 4.2 with a pinned node hostname (recreating the container no longer orphans broker data) and an upgrade script for 3.13 volumes.

**Features**
- Status-page email subscriptions (double opt-in, preferences, unsubscribe).
- Connect and TLS timings recorded and shown as a phase breakdown.
- FaultLens v1 (experimental, rule-based diagnosis).
- "Midnight Intelligence" dark palette applied exactly.

**Operations**
- Hardened dev and production Compose files (non-root, read-only, no-new-privileges, cap-drop, limits, segmented networks, Caddy TLS), stable project names.
- Scripts: setup, build, preflight, verify-deployment, backup, restore (verify/live), deploy, rollback, DB password rotation, RabbitMQ upgrade, security scan, benchmarks; portable to macOS bash 3.2.
- Infrastructure images remediated (Postgres without gosu, Mailpit 1.34, busybox test target, RabbitMQ 4.2, current otel/Prometheus/Grafana).
- Prometheus alert rules and runbooks; OTLP trace export verified; OTLP metric push made opt-in.
- CI: actions pinned by SHA, gitleaks over full history, OWASP + npm audit, multi-arch builds, Trivy image/config/SBOM, Compose E2E. Deploy workflow inert by default.
- Terraform: Amazon MQ engine version as a variable, per-role pools with a documented connection budget; fmt/validate clean.

**After the Mac verification pass (2026-11-25)**
- Fixed a race in `SecurityIT` (two results sent back to back; see TEST_REPORT).
- `make security` no longer fails without an NVD API key, and OWASP reports are now written to `security-reports/<ts>/owasp`.
- Terraform: alarm SNS topic encrypted with a customer-managed KMS key; remaining config findings documented as accepted.

**Tests**
- 223 backend unit tests and 41 integration tests (including 16 fault-injection and 11 security scenarios), 30 frontend unit tests, 3 Playwright journeys. Critical-path branch coverage 81.1%.

## Release candidate 2 — 2026-11-24
- Cross-origin monitor redirect protection, stricter destination checks and bounded webhook delivery.
- Global capacity and distributed fixed-window monitoring limits, heartbeat limits, read-only Redis degradation policy.
- Dedicated execution subnets/security group/NACL draft for AWS.
- Scheduled-time ordering migration and regression scenarios.
- Workspace quick search, stale-state overview, expanded monitor browser journey and browser CI.
- Java source verification harness and local release verification script.
- Candidate status only; no runtime release certification.
