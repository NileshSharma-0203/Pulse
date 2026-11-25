# Test report: 1.0.0 deployment candidate

All results below come from runs on 2026-11-25 in the Linux/amd64 sandbox at the release commit. They have not
yet been reproduced on macOS/arm64 (see `docs/LOCAL_MAC_VERIFICATION.md`).

## Summary
| Suite | Command | Result |
|---|---|---|
| Backend unit (JUnit 5, Mockito, WireMock) | `mvn verify` (surefire) | **223 run, 0 failures, 0 errors, 0 skipped** |
| Backend integration (Testcontainers: Postgres 16, RabbitMQ 4.2, Redis 7) | `mvn verify` (failsafe) | **41 run, 0 failures, 0 errors, 0 skipped** |
| Frontend lint and types | `npm run lint`, `tsc --noEmit` | clean |
| Frontend unit (Vitest, Testing Library) | `npm test` | **30 passed** (5 files) |
| Frontend production build | `next build` (inside the image build) | success |
| Browser E2E (Playwright, Chromium) against the Docker Compose stack | `npx playwright test` | **3 passed**: `verification/e2e.txt` |
| Deployment checks | `scripts/verify-deployment.sh` | all ok: `verification/verify-deployment.txt` |
| Backup / disposable restore / live restore | `scripts/backup.sh`, `restore.sh --verify`, `--live` | ok: `verification/restore-*.txt` |
| Upgrade from the clean baseline; RabbitMQ 3.13 → 4.2 | see file | ok: `verification/upgrade-test.txt` |
| Observability (Prometheus targets and rules, OTLP traces) | see file | ok: `verification/observability.txt` |
| Terraform fmt + validate | `terraform validate` | ok: `verification/terraform-validate.txt` |
| Benchmarks (1, 3, 5 workers) | `tests/performance/run-local-benchmarks.sh` | see `docs/benchmarks/README.md` (API p95 target **not met** under burst) |

## Mac verification (owner's MacBook Pro M2, arm64, 2026-11-25)
Full checklist run on the Mac (`verification/mac-2026-11-25-summary.txt`): `make verify` 31 ok; backup and restore
verified; **223 unit + 41 integration tests, 0 failures** (JDK 21), critical branches 81.2% (738/909); frontend 30/30
and build; **E2E 3 passed**; `make security` passing, with 0 HIGH/CRITICAL in all images and OWASP finding 0 vulnerable of 118.

**Flaky test found and fixed there:** `SecurityIT.statusSubscriptionDoubleOptInAndIncidentDelivery` failed 2 of 3 runs on
the Mac. The test sent two failing results back to back. Results are consumed concurrently, and the processor
correctly discards an older result once a newer one was handled, so sometimes only one failure counted and no
incident opened. The test now waits for each result to be processed before sending the next; assertions and timeouts
are unchanged. (The earlier sandbox failure of this test was the same race; isolating IT contexts made it rarer
but was not the root cause.) After the fix: 3/3 runs pass on the Mac and 3/3 in the sandbox.

## Integration scenarios (what the 41 cover)
- **PulseFlowIT (14):** unauthenticated rejection, login without account enumeration, org and monitor creation, CSRF-style confirmation for mutating methods, scheduled check → operational, tenant visibility, read-only viewers, failure → incident → recovery, duplicate result messages processed once, concurrent schedulers never double-schedule, API keys scoped to one org, public status page hides internals, older results cannot overwrite newer state, concurrent creation honours the global cap.
- **SecurityIT (11):** 35-route cross-tenant matrix, forged and foreign tokens, logout-all, full TOTP flow, MFA lockout, admin surface (404 for non-admins), suspension, API-key scopes, per-destination quota, 413 and security headers, status-subscription double opt-in and delivery.
- **ReliabilityIT (16):** concurrent lease claims, stale fencing token rejected, lease reaper recovery and give-up, worker crash after request, exactly one incident, scheduler restart, stale expiry, outbox across a broker restart, outbox replay, short DB outage, long DB outage to DLQ, Redis fail-closed for writes, webhook retry and DLQ, kill switch, **alert delivery during a Redis outage** (fails on the old code).

## Regression tests that failed before their fix (demonstrated)
| Test | Bug |
|---|---|
| `NotificationSendersTest.successfulWebhookIsNotReportedAsFailure_regression` | 2xx webhooks retried 6× and marked FAILED |
| `ReliabilityIT.alertsAreStillDeliveredWhileRedisIsDown_regression` | Alerts SUPPRESSED during a Redis outage |
| `ReliabilityIT.longDatabaseOutageDeadLettersResultsInsteadOfDroppingThem` | Hung forever without a JDBC socket timeout (failed in a full run before the fix) |

## Coverage (JaCoCo, unit + integration merged)
**Critical-path aggregate: 81.1% branches (737/909)**, which meets the ≥ 80% target. **Overall: 72.3% lines, 57.8%
branches**, which does not meet 80%. Weakest critical classes: `OAuthLoginHandler` 50%, `HealthCheckWorker` 56%,
`OutboxRelay` 60%. Weakest packages: monitor, org, maintenance, events (see below).

```
OVERALL  lines  72.3% (2689/3717)  branches  57.8% (1112/1925)

Per package:
  dev.pulse                    lines  33.3%  branches   n/a
  dev.pulse.admin              lines  80.4%  branches  60.7%
  dev.pulse.analytics          lines  43.7%  branches  30.1%
  dev.pulse.apikey             lines  90.5%  branches 100.0%
  dev.pulse.audit              lines  91.1%  branches  50.0%
  dev.pulse.auth               lines  90.8%  branches  87.5%
  dev.pulse.common             lines  85.7%  branches  77.6%
  dev.pulse.config             lines  88.1%  branches  75.0%
  dev.pulse.events             lines  23.5%  branches  12.5%
  dev.pulse.faultlens          lines  91.5%  branches  96.0%
  dev.pulse.incident           lines  76.8%  branches  59.6%
  dev.pulse.maintenance        lines  34.8%  branches  33.3%
  dev.pulse.messaging          lines  92.7%  branches  60.0%
  dev.pulse.monitor            lines  53.2%  branches  26.2%
  dev.pulse.notify             lines  71.0%  branches  43.2%
  dev.pulse.org                lines  47.0%  branches  28.2%
  dev.pulse.scheduler          lines  93.0%  branches  68.8%
  dev.pulse.security           lines  90.8%  branches  81.0%
  dev.pulse.statuspage         lines  67.0%  branches  37.1%
  dev.pulse.worker             lines  73.8%  branches  70.8%

Critical security/reliability classes (incl. nested classes):
  SsrfGuard                    lines  91.6%  branches  83.5% (162/194)
  SafeHttpClient               lines  93.0%  branches   n/a (0/0)
  HttpChecker                  lines  97.8%  branches  80.6% (125/155)
  OrgAccess                    lines 100.0%  branches  94.4% (17/18)
  ApiKeyService                lines  97.9%  branches 100.0% (14/14)
  TokenAuthenticationFilter    lines 100.0%  branches  92.3% (24/26)
  SessionGuard                 lines  95.2%  branches  81.2% (13/16)
  Totp                         lines  95.7%  branches 100.0% (24/24)
  MfaService                   lines 100.0%  branches 100.0% (48/48)
  JwtService                   lines 100.0%  branches 100.0% (12/12)
  Crypto                       lines  87.1%  branches  94.4% (17/18)
  RequestGuardFilter           lines  89.7%  branches  78.1% (25/32)
  MonitorStateMachine          lines  96.2%  branches  94.9% (37/39)
  ResultProcessor              lines  92.3%  branches  65.4% (34/52)
  HealthCheckWorker            lines  75.5%  branches  55.6% (25/45)
  MonitorScheduler             lines  93.0%  branches  68.8% (22/32)
  OutboxRelay                  lines  90.2%  branches  60.0% (6/10)
  NotificationWorker           lines  85.2%  branches  65.0% (13/20)
  NotificationSenders          lines  89.6%  branches  63.9% (23/36)
  RateLimiter                  lines 100.0%  branches  81.8% (18/22)
  OAuthLoginHandler            lines  70.9%  branches  50.0% (16/32)
  AuthService                  lines 100.0%  branches  96.9% (62/64)

CRITICAL AGGREGATE branches  81.1% (737/909)
```

## Test classes and counts (final run)
| Class | Tests |
|---|---|
| `analytics.LatencyHistogramTest` | 7 |
| `apikey.ApiKeyServiceTest` | 6 |
| `auth.AuthServiceTest` | 18 |
| `auth.JwtServiceTest` | 6 |
| `auth.MfaServiceTest` | 16 |
| `auth.OAuthLoginHandlerTest` | 4 |
| `auth.RateLimiterTest` | 4 |
| `auth.TotpTest` | 5 |
| `common.CryptoTest` | 4 |
| `common.RequestGuardFilterTest` | 3 |
| `config.StartupChecksTest` | 2 |
| `faultlens.FaultLensTest` | 9 |
| `incident.MonitorStateMachineTest` | 10 |
| `it.PulseFlowIT` | 14 |
| `it.ReliabilityIT` | 16 |
| `it.SecurityIT` | 11 |
| `maintenance.MaintenanceWindowTest` | 3 |
| `maintenance.OccurrenceStartTest` | 1 |
| `notify.NotificationSendersTest` | 9 |
| `org.OrgAccessTest` | 7 |
| `security.SsrfGuardEdgeCasesTest` | 33 |
| `security.SsrfGuardTest` | 48 |
| `worker.CheckOutcomeTest` | 2 |
| `worker.HttpCheckerBranchesTest` | 10 |
| `worker.HttpCheckerTest` | 16 |

## Reproduce
`make test-backend`, `make test-frontend`, `make dev && make e2e`. The coverage summary comes from `scripts/coverage-summary.py`.
