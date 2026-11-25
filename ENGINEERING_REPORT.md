# Engineering report: Pulse 1.0.0 deployment candidate

**Starting point:** `pulse-clean-source.zip` (Spring Boot 4.2 baseline), committed unchanged as tag `baseline-clean-source`.
**Result:** tag `pulse-v1.0.0-rc2` (rc plus the Mac-pass fixes), 20 commits on top of the baseline, one step each. Status and evidence for every
requirement: [RELEASE_READINESS.md](RELEASE_READINESS.md).

## What was done, by phase
| Phase | Outcome | Details |
|---|---|---|
| 3.4 Infra image remediation | Postgres without gosu, RabbitMQ 3.13→4.2, Mailpit 1.27→1.34, nginx test target→busybox, current OTel/Prometheus/Grafana; all images pinned by digest | `docs/security/security-audit.md` |
| 3 Docker hardening, dev/prod split, secrets, deploy/backup/rollback | Hardened dev and prod Compose, Caddy TLS, generated secrets, preflight, stable project names, deploy/rollback/restore/upgrade scripts, Makefile | `docs/operations/deployment.md`, `docs/configuration/secrets.md` |
| 4 Leases, fencing, failure tests | Execution leases with fencing tokens and a lease reaper; 16 fault-injection integration tests | `ReliabilityIT`, `TEST_REPORT.md` |
| 5 Application security | TOTP 2FA (QR, recovery codes, replay protection), session revocation, OAuth takeover fix, key rotation, abuse quotas, kill switches, suspension, operator console, CSP and limits | `docs/security/threat-model.md` |
| 6 Tests | 223 unit + 41 integration (backend), 30 unit + 3 E2E (frontend); critical branch coverage 81.1% (overall 57.8%) | `TEST_REPORT.md` |
| 7 Disaster recovery | Backup with checksum, disposable and live restore, both executed; baseline→release upgrade executed | `docs/operations/disaster-recovery.md`, `verification/` |
| 8 Benchmarks | k6 + pipeline drain with 1, 3, 5 workers executed. **API p95 target missed under burst** on the 4-vCPU sandbox | `docs/benchmarks/README.md` |
| 9 Observability | Alert rules, runbooks, OTLP traces verified end to end, Prometheus targets verified | `verification/observability.txt`, `docs/runbooks/` |
| 10 Terraform and cost | fmt/validate clean, MQ version variable, connection budget; cost estimate (not applied; prices not fetched live) | `docs/operations/cost-estimate.md` |
| 11 CI/CD | SHA-pinned actions, gitleaks, OWASP, npm audit, Trivy image/config/SBOM, multi-arch, Compose E2E; deploy gated off by default. **Never run on GitHub** | `.github/workflows/` |
| 12 Frontend | 2FA settings and MFA sign-in, subscription pages, operator console, timing breakdown, exact Midnight palette | `frontend/` |
| 13 FaultLens v1 | Experimental, rule-based diagnosis API + UI, documented limits | `docs/features/faultlens.md` |

## Defects found and fixed (all with tests)
Successful webhooks reported as failures and retried 6×; 500 on manual incidents for orgs with channels; alerts
suppressed during Redis outages; threads pinned by a stalled DB; Postgres connections exhausted at 5 workers; RabbitMQ
data orphaned when its container was recreated (random hostname); an overriding duplicate CSP header; preflight
accepting missing production values (inline comments); Compose volume names depending on the folder name; restore able
to drop an earlier safety copy; IT contexts interfering with each other; JaCoCo silently disabled by `-DargLine`;
scripts not portable to macOS (bash 3.2, `sha256sum`, `xargs -r`).

## Environment limits that shaped the work (disclosed)
- Sandbox: Linux/amd64, 4 vCPUs. Nothing has run on your Mac (arm64) yet: [docs/LOCAL_MAC_VERIFICATION.md](docs/LOCAL_MAC_VERIFICATION.md).
- The Alpine CDN was blocked, so images were built with `APK_UPGRADE=false`; one fixable libxml2 finding remains in the sandbox Postgres image.
- Build containers could not use the sandbox's TLS proxy directly. Images were built with proxy-aware *build-stage* base
  images (runtime bases unchanged); the frontend's runtime proxy variables were blanked afterwards. The committed
  Dockerfiles are unchanged.
- No GitHub repository, cloud account, domain, SMTP or OAuth app was used. CI, AWS, real TLS, email delivery and OAuth
  are therefore unverified.
- OWASP Dependency-Check was not run (NVD download); Trivy covered the Java classpath instead.

## Recommended next steps
1. Mac verification pass (one hour).
2. A single-host staging deployment with a real domain and SMTP; run deploy, rollback and DR there.
3. Re-run the benchmark on production-like hardware; then decide on worker counts and API sizing.
4. Raise overall coverage in the monitor, org and maintenance packages; add bulk re-encryption and a nonce-based CSP.
5. Before 2026-12-25: re-check Caddy for a release that fixes the two excepted CVEs.
