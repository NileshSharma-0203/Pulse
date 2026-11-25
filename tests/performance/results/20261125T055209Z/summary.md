# Pulse local benchmark 2026-11-25T05:52:39Z

Host: Linux x86_64, 4 CPUs; Docker memory: 15.7 GiB
Image: pulse-server:1.0.0-rc; checks per round: 3000; worker concurrency: 32 per replica; per-host concurrency: 4 per replica

| workers | drain time (s) | checks/s | enqueue→done p50 (s) | p95 (s) | max (s) | failed checks | API p50 (ms) | API p95 (ms) | API p99 (ms) | API errors |
|---|---|---|---|---|---|---|---|---|---|---|
| 1 | 27 | 111.1 | 18.27 | 23.41 | 24.16 | 0 | 71.1 | 992.2 | 1365.7 | 0.00% |
| 3 | 21 | 142.9 | 11.54 | 17.26 | 17.87 | 0 | 67.9 | 672.9 | 1049.9 | 0.00% |
| 5 | 19 | 157.9 | 14.16 | 16.24 | 16.42 | 0 | 67.5 | 1351.0 | 1856.0 | 0.00% |

Raw k6 output and JSON summaries are in this folder. Drain time is measured by polling every 2 s (±2 s).

## Idle API baseline (same stack, 1 worker, no check burst, 45 s at 8 req/s)
p50 8.8 ms · p95 13.3 ms · p99 21.2 ms · 0 errors (`k6-idle-baseline.txt`).

## Reading these numbers
- Every container (Postgres, RabbitMQ, Redis, 4 fixed roles, 1-5 workers, the frontend), the check target and k6 share
  **4 vCPUs**, so adding workers adds contention as well as capacity. Throughput still rises (111 → 143 → 158
  checks/s), but sublinearly.
- The API latency target (p95 < 500 ms) **is not met during a 3,000-check burst** on this host (p95 0.7-1.4 s).
  p50 is unaffected (~70 ms), and the idle p95 is 13 ms. The tail comes from CPU contention with the burst. Run the
  benchmark on hardware sized like production before drawing capacity conclusions.
- No check failed in any round, and no API request failed.
- The destination throttle was raised for the benchmark only (see `compose.bench.yml`). With the production
  default (120 checks/min per hostname), the same burst of 3,000 checks to 16 hostnames is capped at 1,920 per minute,
  and the rest are skipped until their next interval.
