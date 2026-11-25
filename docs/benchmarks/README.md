# Benchmark report

## Local pipeline benchmark: 1, 3 and 5 workers (run 2026-11-25)

**Harness:** `tests/performance/run-local-benchmarks.sh` (k6 script `tests/performance/api-latency.js`).
**Raw results:** `tests/performance/results/20261125T055209Z/` (summary, k6 text and JSON for every round, idle baseline).

**Environment:** Linux x86_64 sandbox, **4 vCPUs**, Docker with 15.7 GiB. The whole dev stack ran on that host:
image `pulse-server:1.0.0-rc`, worker concurrency 32 and per-host concurrency 4 per replica, DB pools sized
per role. This is **not** representative hardware for production, and not your Mac.

**Method:** 3,000 HTTP monitors spread over 16 hostnames (aliases of the local test container) were made due at
the same instant, and each was checked once. Drain time is measured until every result is stored, with ±2 s
polling. The enqueue→done latency is measured from execution creation to completion. During each round, k6 reads
the API at a constant 8 requests/s (below the per-user API rate limit) for 60 s.

| Workers | Drain (s) | Checks/s | Enqueue→done p50 / p95 / max (s) | Failed checks | API p50 / p95 / p99 (ms) | API errors |
|---|---|---|---|---|---|---|
| 1 | 27 | 111 | 18.3 / 23.4 / 24.2 | 0 | 71 / 992 / 1366 | 0 % |
| 3 | 21 | 143 | 11.5 / 17.3 / 17.9 | 0 | 68 / 673 / 1050 | 0 % |
| 5 | 19 | 158 | 14.2 / 16.2 / 16.4 | 0 | 68 / 1351 / 1856 | 0 % |
| idle (no burst) | — | — | — | — | 8.8 / 13.3 / 21.2 | 0 % |

**Findings**
- Throughput grows with workers but sublinearly (+29% at 3, +42% at 5). All services share 4 vCPUs, so this
  measures the host as much as Pulse. A per-replica ceiling cannot be derived from it.
- **The API p95 target of < 500 ms was not met during the burst** (it was met at idle: 13 ms). Treat this as an open
  item: re-measure on production-like hardware with the API on its own CPU budget (as in the ECS layout).
- Zero failed checks and zero failed API requests in every round.
- Two capacity bugs were found and fixed while building this benchmark:
  1. 5 workers × the default pool of 15 exceeded Postgres' 100 connections. Pools are now sized per role
     (10/5/8/8/5), with the connection budget documented in compose and Terraform.
  2. The worker's destination throttle (120 checks/min per hostname) silently skips excess checks. That is intended
     abuse protection and is documented, but it means a burst above the cap is not deferred, only skipped until the
     next interval. The benchmark raises the cap in its own override only.

**On your Mac (8 GB, ~3.8 GiB for Docker):** run `CHECKS=1000 tests/performance/run-local-benchmarks.sh 1 3`.
5 workers plus the stack need about 5.5 GiB of Docker memory.

## Not yet measured
Sustained load over hours, notification fan-out under incident storms, status-page traffic, and anything on AWS.
