# Threat model (STRIDE, v1.0)

## System and trust boundaries
```
Internet ──TLS──▶ Caddy / ALB ──▶ frontend (Next.js, proxies /api) ──▶ api ─┐
                                                                             ├─▶ Postgres · Redis · RabbitMQ   (data network: internal)
                         scheduler · incident · notifier · worker ──────────┘
worker / notifier ──▶ egress network ──▶ customer targets, webhooks, SMTP      (cannot reach api/frontend)
```
Boundaries: (1) internet ↔ edge; (2) browser ↔ API (JWT + refresh cookie); (3) **tenant ↔ tenant** inside one
database; (4) workers ↔ arbitrary customer-chosen URLs; (5) operators ↔ platform controls; (6) CI/CD ↔ registry/AWS.

## Assets
Account credentials and sessions, TOTP secrets and recovery codes, API keys, encrypted monitor headers and channel
configs (third-party tokens), customers' monitoring data, status-page subscriber emails, the platform's network position
(it can be abused to attack others), `ENCRYPTION_KEY`, `JWT_SECRET`.

## Threats and mitigations
| # | STRIDE | Threat | Mitigation (where) | Residual / verification |
|---|---|---|---|---|
| T1 | Info disclosure / EoP | **SSRF**: a monitor or webhook targets internal services or cloud metadata | `SsrfGuard`: blocklist incl. IPv4-mapped/NAT64/6to4, ambiguous literals; validation at connect time (no DNS-rebinding window); per-hop redirect checks; port allow-list; separate egress network/subnet | Tests: `SsrfGuardTest` (48), `SsrfGuardEdgeCasesTest` (33), checker tests. Network-level deny of VPC ranges in Terraform NACLs |
| T2 | EoP | **Cross-tenant access (BOLA/IDOR)** | Every org route goes through `OrgAccess.require`; every query is scoped by org ID; 404 for foreign objects | `SecurityIT` 35-route matrix (incl. FaultLens), plus "own org id + foreign object id" |
| T3 | Spoofing | Credential stuffing, brute force | BCrypt, Redis rate limits per IP/account (fail closed on writes when Redis is down), TOTP 2FA, generic error messages | `AuthServiceTest`, `ReliabilityIT` Redis outage |
| T4 | Spoofing | TOTP code replay or guessing | Last-used step stored and rejected; ±1 step window; 5 attempts per challenge; challenges hashed and expire in 5 min; recovery codes hashed and single use | `TotpTest` (RFC 6238 vectors), `MfaServiceTest` (100% branches), E2E journey |
| T5 | Spoofing | Stolen session or token after logout or password change | Short-lived JWT (15 min) with audience; rotating refresh tokens with reuse detection; `sessions_valid_after` checked on every request | `SecurityIT` logout-all, forged tokens |
| T6 | Spoofing | OAuth account takeover via an unverified local password | Linking clears an unverified password; unverified provider emails rejected | `OAuthLoginHandlerTest` regression |
| T7 | Tampering | Webhook spoofing towards customers | HMAC-SHA256 over timestamp + body | `NotificationSendersTest` |
| T8 | Info disclosure | Secrets at rest | AES-256-GCM with key rotation support; hashes for API keys, recovery codes, tokens; log redaction | `CryptoTest`; key-loss risk documented in `docs/configuration/secrets.md` |
| T9 | Info disclosure | Subscriber enumeration or harvesting | Identical 202 response for subscribe; double opt-in; masked emails; manage tokens encrypted | `SecurityIT` subscription test |
| T10 | DoS | Platform used to flood a third party; noisy tenants | Per-destination (120/min) and global check throttles; per-user and per-destination monitor quotas; global monitor cap; queue backpressure; kill switches; suspensions | Throttle behaviour observed in the benchmark; `SecurityIT` quota test |
| T10b | DoS | Redis outage suppressing alerts during an incident | Alert throttle is a courtesy limit that allows delivery when Redis cannot decide (`RateLimiter#tryAcquireCourtesy`); security limits still fail closed | `ReliabilityIT` regression (fails on the old code), `RateLimiterTest` |
| T11 | DoS | Oversized requests, slowloris | 256 KB body limit, per-IP public rate limit, response size and time caps on checks | `RequestGuardFilterTest`, `SecurityIT` 413 |
| T12 | Tampering / repudiation | Duplicate or late results corrupting incident state | Execution leases with fencing tokens; stale results rejected; idempotent consumers; single incident per monitor (unique index) | `ReliabilityIT` (15 scenarios) |
| T13 | Repudiation | Operators abusing platform controls | Admin API returns 404 to non-admins; every action needs a reason and is written to `platform_audit_logs` | `SecurityIT` admin surface |
| T14 | EoP | Container breakout or lateral movement | Non-root, read-only root FS, no-new-privileges, cap-drop ALL, PID/memory limits, network segmentation; production data network internal | `verify-deployment.sh` checks each property |
| T15 | Tampering | Supply chain (images, actions, packages) | Base images pinned by digest; Actions pinned by SHA; lockfiles; Trivy, OWASP, npm audit, gitleaks in CI; SBOMs | `docs/security/security-audit.md` |
| T16 | Info disclosure | XSS stealing tokens | Access token in memory only; HttpOnly refresh cookie; CSP (`default-src 'self'`, no third-party scripts, `frame-ancestors 'none'`); React escaping | CSP requires `'unsafe-inline'` for Next.js bootstrap scripts (documented residual) |

## Known residual risks (accepted for v1.0, tracked)
- Single region: monitoring cannot distinguish regional outages; FaultLens says so.
- Result DLQ after a database outage of more than a few seconds needs manual replay (runbook).
- Throttled checks are skipped until the next interval, not deferred.
- `ENCRYPTION_KEY` rotation has no bulk re-encryption job.
- The frontend CSP allows inline scripts (Next.js); there is no nonce-based CSP yet.
- No external penetration test has been performed.
