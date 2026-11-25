# Security audit: 1.0.0 deployment candidate (2026-11-25)

Scope: container images, application dependencies, secrets in source and history, configuration hardening, and
the application controls listed in the [threat model](threat-model.md). This is an internal engineering audit with
automated scanners and tests, **not** an external penetration test.

## 1. Container images (Trivy 0.67.2, HIGH/CRITICAL)
DB: vulnerability DB 2026-11-24 19:04 UTC, Java DB 2026-11-25. Raw output: `verification/image-scan.txt`.

| Image | Role | HIGH | CRITICAL | Notes |
|---|---|---|---|---|
| `pulse-server:1.0.0` (Temurin 21 JRE, Alpine) | backend, all roles | 0 | 0 | OS packages and the Java classpath both scanned |
| `pulse-frontend:1.0.0` (Node 22 Alpine; npm/yarn/corepack removed) | frontend | 0 | 0 | |
| `pulse-postgres:16-hardened` | database | 0 (Mac) / 1 (sandbox) | 0 | The sandbox had to build with `APK_UPGRADE=false` (1 libxml2 HIGH). The Mac build with the default `apk upgrade` scans clean. `gosu` removed (it caused 26 HIGH in the upstream image) |
| `redis:7-alpine` (digest-pinned) | cache | 0 | 0 | |
| `rabbitmq:4.2.9-management-alpine` (digest-pinned) | broker | 0 | 0 | was 3.13: 74 HIGH / 2 CRITICAL |
| `caddy:2.11.9-alpine` (digest-pinned) | TLS edge (prod) | 2 | 0 | Both in the Go binary. **Two scoped exceptions expiring 2026-12-25** (below) |
| `pulse-mailpit:dev` (Mailpit 1.34.0) | dev only | 0 | 0 | was 1.27: 75 HIGH / 3 CRITICAL |
| `pulse-e2e-target:local` (busybox 1.37) | dev/test only | 0 | 0 | replaces nginx (57–77 HIGH) |
| `otel/opentelemetry-collector:0.165.0` | optional observability | 0 | 0 | core distribution instead of contrib (80 findings) |
| `prom/prometheus:v3.16.0` | optional observability | 2 | 0 | `golang.org/x/net`, no fixed Prometheus release yet. Bound to localhost; not in prod compose |
| `grafana/grafana:13.3.2` | optional observability | 15 | 0 | bundled plugins' Go dependencies; no fixed release yet. Bound to localhost; not in prod compose |

### Exceptions (`.trivyignore.yaml`)
| CVE | Scope | Why | Expires |
|---|---|---|---|
| CVE-2026-78661 | `usr/bin/caddy` only | x/net 0.60.0 compiled into Caddy 2.11.9, the newest release. The fix exists only in the library (0.62.0) | 2026-12-25 |
| CVE-2026-116587 | `usr/bin/caddy` only | go-jose v3.0.5 in Caddy 2.11.9; no fixed version published | 2026-12-25 |

The exceptions are path-scoped (verified: Prometheus still reports the same x/net CVE) and expire automatically,
which makes the gate fail again and forces a re-check. Alternative if this is unacceptable: build Caddy with
`xcaddy --replace golang.org/x/net=golang.org/x/net@v0.62.0` (not done; it would change the production TLS binary
without upstream testing).

## 2. Application dependencies
| Check | Result |
|---|---|
| `npm audit --omit=dev` (frontend runtime) | 0 vulnerabilities |
| Trivy over the backend jar's classpath (in `pulse-server:1.0.0`) | 0 HIGH/CRITICAL |
| OWASP Dependency-Check 13.0.0 (fails at CVSS ≥ 7) | Run on the owner's Mac 2026-11-25 with an NVD key: **118 dependencies, 0 vulnerable**, 1 documented suppression (a cross-ecosystem false positive: an OpenTelemetry JS CVE matched to Java artifacts) |
| Licences | `THIRD_PARTY_NOTICES.md` (203 Maven, 131 npm runtime packages; no unknown licences) |

## 3. Secrets
| Check | Result |
|---|---|
| gitleaks 8.30.1, full git history (`.gitleaks.toml`) | **no leaks found** |
| gitleaks, working tree | Hits only in the git-ignored local `.env` (sandbox dev secrets) and the generated `frontend/.next/` build output; neither is in the release archive |
| Allowlist | Three exact test fixtures (a fixed test AES key, a test JWT string, a random-key prefix). No path- or rule-wide suppressions beyond the env *templates* |
| Release archive | Built with `git archive` from tracked files and re-checked for env files, keys, dumps, state and `redis.conf` (`scripts/package-release.sh`) |

## 4. Configuration and runtime hardening
Verified on the running stack (`verification/verify-deployment.txt`): non-root users, read-only root filesystems,
`no-new-privileges`, all capabilities dropped (RabbitMQ gets back only the five its entrypoint needs), memory/CPU/PID limits,
only loopback ports in dev, one image across backend roles. Production compose: internal data network, only 80/443
published (Caddy), `/actuator` blocked at the edge, startup refusal of unsafe settings (`StartupChecksTest`).

### 4b. Terraform misconfiguration scan (Trivy config, HIGH/CRITICAL)
| Check | Status | Decision |
|---|---|---|
| AVD-AWS-0095 SNS topic unencrypted | **Fixed** | Customer-managed KMS key with rotation. The AWS-managed SNS key cannot be used, because CloudWatch alarms cannot publish to it |
| AVD-AWS-0053 Load balancer exposed to the internet | Accepted | Pulse is a public web app; only the ALB is public, and tasks sit in private subnets |
| aws-vpc-no-public-egress-sgr Unrestricted egress | Accepted | Workers must reach arbitrary customer endpoints. Mitigated by the application SSRF guard, a separate execution subnet with NACLs denying private ranges, and its own security group |
| AVD-AWS-0132 S3 not using a customer-managed key (state bucket, app bucket) | Accepted for v1.0 | Buckets are encrypted with S3-managed keys and block public access. Revisit if compliance requires customer-managed keys |

## 5. Application controls (tests)
Tenant isolation (35-route matrix), session revocation, TOTP/MFA, API-key scopes, SSRF (81 guard cases plus checker
tests), quotas and suspension, body limits and CSP, webhook signing, encryption-key rotation, and alert delivery during a
Redis outage. Details and counts: `TEST_REPORT.md`.

## 6. Findings fixed during this audit
| Finding | Severity | Fix |
|---|---|---|
| Alerts silently suppressed while Redis is unavailable | High (availability of core function) | Courtesy throttle fails open; regression IT |
| Second `Content-Security-Policy` header overriding the main policy | Medium | Duplicate and report-only headers removed |
| Inline comments in the production env template read as values, so preflight passed missing `DOMAIN`/`PULSE_VERSION` | Medium | `env_get` strips comments; tested on bash 3.2 |
| Postgres connection exhaustion with 5 workers | Medium (availability) | Per-role pools and a documented budget |
| Alarm SNS topic unencrypted (Terraform) | Low | Customer-managed KMS key |
| `make security` failed without an NVD key (empty key sent) | Low (tooling) | Key passed only when set; OWASP reports now written to `security-reports/<ts>/owasp` |
| Stalled DB could pin threads indefinitely | Medium (availability) | JDBC socket timeout |
| OTLP metric push to localhost by default (error log noise in production) | Low | Opt-in |
| Restore could drop an earlier `pulse_previous` safety copy | Low (data safety) | Refuses instead |
| GitHub Actions pinned by mutable tags | Low (supply chain) | Pinned to commit SHAs |

## 7. Open items
External penetration test; nonce-based CSP; Prometheus/Grafana upstream fixes; Caddy exception
review before 2026-12-25; S3 customer-managed keys if compliance requires them.
