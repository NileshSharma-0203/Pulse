# Release readiness: Pulse 1.0.0 deployment candidate

**Verdict:** ready for a supervised first deployment on a single host. The Mac verification pass is done
(`verification/mac-2026-11-25-summary.txt`). It is **not** certified for unattended public launch;
see "Blocking before public launch" below.

**Where the evidence comes from.** Everything marked *verified* was executed in a Linux/amd64 sandbox (4 vCPUs) on
2026-11-25 and, where noted, repeated on the owner's MacBook Pro M2 (arm64) the same day (`verification/mac-2026-11-25-summary.txt`), against the code at the release commit (`RELEASE_COMMIT` in the archive). Evidence lives in
`verification/`, `tests/performance/results/`, the test sources, and `TEST_REPORT.md`. Anything that needs your Mac
(arm64), a real host, a domain, SMTP, OAuth apps or AWS is marked *unverified*.

Status values: **Implemented and verified** · **Implemented but unverified** · **Partially implemented** · **Not implemented** · **Not applicable**.

## 1. Build, images and containers
| Item | Status | Evidence |
|---|---|---|
| Single backend image for all five roles | Implemented and verified | `verification/verify-deployment.txt` ("all backend roles run <one image id>") |
| Images pinned by digest, OCI labels, non-root users | Implemented and verified | Dockerfiles; `scripts/build-images.sh` output (user=pulse / app / postgres) |
| linux/arm64 images (your Mac) | Implemented and verified | Built and run natively on an M2 Mac: 11/11 healthy, `make verify` 31 ok (`verification/mac-2026-11-25-summary.txt`) |
| Runtime hardening (read-only FS, no-new-privileges, cap-drop ALL, limits, loopback-only ports) | Implemented and verified | `verification/verify-deployment.txt` |
| Network segmentation (data / web / egress / mail; data internal in prod) | Implemented and verified (dev) / Implemented but unverified (prod host) | E2E monitor reached the target only via `egress`; `docker compose -f docker-compose.prod.yml config` |
| Infrastructure image CVE remediation (Postgres without gosu, RabbitMQ 4.2, Mailpit 1.29, busybox target, current otel/Prometheus/Grafana) | Implemented and verified | `docs/security/security-audit.md` scan table |
| Caddy (prod TLS edge) image findings | Partially implemented | 2 HIGH in the newest Caddy (2.11.9): two path-scoped exceptions **expiring 2026-12-25** in `.trivyignore.yaml`, justified in `docs/security/security-audit.md` |
| `apk upgrade` in hardened images | Implemented and verified | Mac build with `APK_UPGRADE=true`: 0 HIGH/CRITICAL in all production images (the sandbox's libxml2 finding is gone) |

## 2. Configuration, secrets and deployment
| Item | Status | Evidence |
|---|---|---|
| Secret generation (CSPRNG, 600, never overwrites) | Implemented and verified | `scripts/generate-secrets.sh`; used for the sandbox `.env` |
| Preflight validation incl. inline-comment handling and volume-prefix warning | Implemented and verified | bash 3.2 test of `env_get` (empty `PULSE_VERSION`/`DOMAIN` detected); preflight run |
| Startup refusal of unsafe production config | Implemented and verified | `StartupChecksTest` |
| Encryption-key rotation (decrypt with previous key) | Implemented and verified | `CryptoTest` |
| Bulk re-encryption after rotation | Not implemented | Documented in `docs/configuration/secrets.md` |
| Dev stack setup (`make setup`) | Implemented and verified | stack started; `verify-deployment.txt` |
| Production single-host compose with Caddy TLS | Implemented but unverified | No real host or domain; config validates |
| Deploy / rollback scripts | Implemented but unverified | Syntax and bash-3.2 checks only; not run against a prod host |
| Baseline → release upgrade (DB V1–V2 → V5, data kept) | Implemented and verified | `verification/upgrade-test.txt` |
| RabbitMQ 3.13 → 4.2 upgrade of an existing volume | Implemented and verified | `verification/upgrade-test.txt` (queues and 11 messages kept) |
| Stable volume names (`name: pulse`, `COMPOSE_PROJECT_NAME`) | Implemented and verified | stack ran under the override project; preflight warning |

## 3. Reliability (leases, fencing, failures)
| Item | Status | Evidence |
|---|---|---|
| Execution leases with fencing tokens; stale results rejected | Implemented and verified | `ReliabilityIT` (concurrent claims, stale token, reaper) |
| Worker crash after request, scheduler restart, stale expiry | Implemented and verified | `ReliabilityIT` |
| Exactly one incident under duplicates | Implemented and verified | `ReliabilityIT` |
| Outbox survives broker restart; replay | Implemented and verified | `ReliabilityIT` |
| Short DB outage without loss; long outage → DLQ | Implemented and verified | `ReliabilityIT`; DLQ replay is manual (runbook) |
| Stalled DB cannot pin threads (socket timeout) | Implemented and verified | `ReliabilityIT` long-outage test: failed in a full run before the change, passes in every run since |
| Redis outage: writes fail closed, reads stay available | Implemented and verified | `ReliabilityIT` |
| Alerts still delivered during a Redis outage | Implemented and verified | `ReliabilityIT` regression (fails on the old code) |
| Webhook retry / DLQ; 2xx no longer reported as failure | Implemented and verified | `ReliabilityIT`, `NotificationSendersTest` regression |
| Kill switches | Implemented and verified (API, workers) | `ReliabilityIT`; the console toggle UI has not been clicked through |
| Exactly-once processing | Not applicable | Not claimed: at least once with idempotent consumers and fencing |
| Throttled checks deferred instead of skipped | Not implemented | Documented behaviour (`docs/runbooks/checks-stalled.md`) |

## 4. Application security
| Item | Status | Evidence |
|---|---|---|
| TOTP 2FA (QR, recovery codes, replay protection, lockout) | Implemented and verified | `TotpTest`, `MfaServiceTest` (100% branches), `SecurityIT`, E2E journey (`verification/e2e.txt`) |
| MFA after OAuth sign-in (`#mfa=`) | Implemented but unverified | Unit-tested handler and UI; no real OAuth app configured |
| Session revocation / logout-all | Implemented and verified | `SecurityIT` |
| Tenant isolation (35-route BOLA matrix) | Implemented and verified | `SecurityIT` |
| SSRF guard incl. edge cases and connect-time validation | Implemented and verified | `SsrfGuardTest`, `SsrfGuardEdgeCasesTest`, checker tests |
| Abuse quotas, suspension, operator console | Implemented and verified | `SecurityIT` (admin surface, suspension, quotas); console UI built and type-checked |
| Body limit, public rate limit, CSP and security headers | Implemented and verified | `RequestGuardFilterTest`, `SecurityIT` |
| Frontend CSP without `'unsafe-inline'` (nonces) | Not implemented | Residual risk in `docs/security/threat-model.md` |
| Secret scanning (history and tree) | Implemented and verified | gitleaks: no leaks in history; tree hits only in ignored `.env` and build output |
| Dependency vulnerabilities (npm prod deps) | Implemented and verified | `npm audit --omit=dev`: 0 |
| OWASP Dependency-Check (Java) | Implemented and verified | Mac run with NVD key: 118 dependencies, 0 vulnerable, 1 documented suppression; runs without a key now warn instead of failing |
| External penetration test | Not implemented | — |

## 5. Tests and coverage
| Item | Status | Evidence |
|---|---|---|
| Backend unit + integration suite green | Implemented and verified | 223 unit + 41 integration, 0 failures, in the sandbox and on the Mac (JDK 21) after fixing a test race (`TEST_REPORT.md`) |
| ≥ 80% branch coverage on critical code | Implemented and verified | 81.1% (737/909 branches), `TEST_REPORT.md` |
| Overall coverage ≥ 80% | Partially implemented | 72.3% lines / 57.8% branches (`TEST_REPORT.md`) |
| Frontend lint, types, unit tests, build | Implemented and verified | `TEST_REPORT.md` |
| Browser E2E against Docker Compose | Implemented and verified | 3 passed in the sandbox (`verification/e2e.txt`) and on the Mac |

## 6. Disaster recovery
| Item | Status | Evidence |
|---|---|---|
| Backup with checksum and retention | Implemented and verified | `verification/restore-verify.txt` |
| Restore drill into disposable DB | Implemented and verified | `verification/restore-verify.txt` |
| Live restore with safety copy | Implemented and verified | `verification/restore-live.txt` |
| Whole-host rebuild on a second machine | Implemented but unverified | Procedure in `docs/operations/disaster-recovery.md` |
| Off-host backup copy | Not implemented | Operator responsibility (documented) |

## 7. Performance
| Item | Status | Evidence |
|---|---|---|
| k6 benchmark with 1, 3 and 5 workers | Implemented and verified | `tests/performance/results/20261125T055209Z/`, `docs/benchmarks/README.md` |
| API p95 < 500 ms during check bursts | Partially implemented | **Not met** on the 4-vCPU sandbox during a 3,000-check burst (0.7–1.4 s); met at idle (13 ms) |
| Benchmarks on production-like hardware | Not implemented | — |

## 8. Observability
| Item | Status | Evidence |
|---|---|---|
| Prometheus scraping all roles and RabbitMQ; alert rules load | Implemented and verified | `verification/observability.txt` |
| OTLP trace export to a collector | Implemented and verified | `verification/observability.txt` (span names and counts) |
| Grafana dashboards | Implemented but unverified | Provisioned files; not opened in this session |
| Alert routing to a pager | Not implemented | Operator choice (documented) |

## 9. Infrastructure as code, CI/CD, cost
| Item | Status | Evidence |
|---|---|---|
| Terraform fmt + validate (bootstrap, staging, production) | Implemented and verified | `verification/terraform-validate.txt` |
| Terraform misconfiguration scan | Implemented and verified | SNS alarm topic now KMS-encrypted; 4 remaining findings are accepted by design (`docs/security/security-audit.md` §4b) |
| Terraform plan / apply | Not implemented | No AWS account used, by instruction |
| CI workflow (SHA-pinned actions, tests, gitleaks, OWASP, Trivy, SBOM, multi-arch, E2E) | Implemented but unverified | YAML validated; never run on GitHub (no repository was created) |
| Deploy workflow inert by default | Implemented and verified | `if:` guards on `vars.AWS_DEPLOY_ENABLED` (review of `.github/workflows/deploy.yml`) |
| Cost estimate | Implemented but unverified | `docs/operations/cost-estimate.md` (list prices from knowledge, not fetched live) |

## 10. Frontend and product
| Item | Status | Evidence |
|---|---|---|
| 2FA settings, MFA sign-in, recovery codes | Implemented and verified | E2E journey |
| Status-page subscribe / confirm / manage pages | Implemented and verified (API) / Implemented but unverified (UI) | `SecurityIT` subscription flow; pages build and type-check, not clicked through |
| Operator console | Implemented but unverified | Built and type-checked; API covered by `SecurityIT` |
| Connect/TLS timing display | Implemented and verified | `security-ui.test.tsx`; data present in the API |
| Midnight Intelligence palette | Implemented and verified | `globals.css` tokens equal the specified hex values |
| Visual review against reference designs | Implemented but unverified | No screenshots reviewed in this session |
| FaultLens v1 (experimental) | Implemented and verified | `FaultLensTest` (9), `SecurityIT` route, `verification/faultlens-live.txt` |
| Stripe billing, multi-region, private agents | Not implemented | Out of scope by instruction |

## Blocking before public launch
1. ~~Mac verification pass~~ done 2026-11-25: all steps pass (`verification/mac-2026-11-25-summary.txt`).
1. Re-check Caddy before 2026-12-25, when the scan exceptions expire.
2. Real host or staging deployment with domain, SMTP and OAuth; then the deploy, rollback and whole-host DR drills.
3. Re-measure API latency under load on production-like hardware.
4. Rotate every credential that has ever been shared; store `ENCRYPTION_KEY` offline.
5. Configure off-host backups, alert routing and an external uptime check.
