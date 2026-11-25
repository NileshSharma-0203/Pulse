# Handover: Pulse 1.0.0 deployment candidate

## Where things stand
- **Source of truth:** this repository; git history starts at tag `baseline-clean-source` (your clean source zip, unchanged).
  Each later commit is one reviewed step. Release tag: `pulse-v1.0.0-rc`. It is a *deployment candidate*, not a production
  certification.
- **Status of every requirement, with evidence:** [RELEASE_READINESS.md](RELEASE_READINESS.md).
- **Tested here:** Linux/amd64 sandbox, 4 vCPUs. **Not yet tested:** your Mac (arm64), a real production host, AWS.
  [docs/LOCAL_MAC_VERIFICATION.md](docs/LOCAL_MAC_VERIFICATION.md) is the checklist to close the first gap.

## First steps for the next engineer
1. `make setup` (local) and read `make help`.
2. Read the open items in RELEASE_READINESS (section "Not done / unverified").
3. Before a real deployment: rotate every credential that ever left your machine (`docs/configuration/secrets.md`),
   choose single host vs AWS (`docs/operations/deployment.md`), set up off-host backups and an external uptime check.

## How the system works (one paragraph)
One backend image runs as five roles selected by `PULSE_ROLES`. The **scheduler** claims due monitors with
`SKIP LOCKED` and writes executions plus outbox rows in one transaction. The **outbox relay** publishes them to RabbitMQ. A
**worker** claims an execution lease (with a fencing token), runs the check through the SSRF-guarded client and publishes the
result. The **incident** role accepts the result only if its lease token still matches, updates the monitor state machine,
opens or resolves incidents and enqueues notifications and subscriber emails. The **notifier** delivers them with retries and
DLQs. The **api** serves REST plus SSE to the Next.js frontend. Delivery is at least once with idempotent consumers. Details:
`docs/architecture/overview.md`.

## Things that will surprise you
| | |
|---|---|
| Throttled checks are **skipped**, not deferred | `DESTINATION_CHECKS_PER_MINUTE` (120 per hostname) protects third parties. The benchmark raises it in its own override only. |
| Long DB outages dead-letter results | They are not lost but need a manual replay (`docs/runbooks/dead-letter-queue.md`). |
| `ENCRYPTION_KEY` | Never regenerate it for existing data; rotation keeps the previous key (no bulk re-encryption job yet). |
| Registration rate limit | 5 per IP per 10 minutes; reruns of the E2E journeys can hit it. |
| Compose project name | Fixed to `pulse` (`pulse-prod` for prod). To keep volumes from an older folder, set `COMPOSE_PROJECT_NAME`. |
| Sandbox-only build overrides | The sandbox could not reach the Alpine CDN, and build containers could not use its TLS proxy. Images were built with `APK_UPGRADE=false` and proxy-aware *build-stage* base images. Rebuild on your machine with the defaults. |

## Known gaps (prioritised)
1. API p95 during a 3,000-check burst on a 4-vCPU host was 0.7–1.4 s (idle 13 ms). Re-measure on production-like hardware.
2. Not deployed anywhere real; Terraform never applied.
3. Coverage: critical-path branches 81.1%, overall 57.8% (lines 72.3%) (maintenance, org management and status pages are thinner).
4. No bulk re-encryption job; no nonce-based CSP; single monitoring region; no external penetration test.
5. Caddy 2.11.9 has 2 HIGH findings with no fixed release: path-scoped exceptions expire 2026-12-25, so re-check then.
   Prometheus and Grafana (optional, localhost-only) still have upstream Go-library findings (`docs/security/security-audit.md`).

## Contacts and access
No cloud accounts, domains, registries or paid services were used or created. Nothing was pushed to a public repository.
