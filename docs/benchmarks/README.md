# Benchmarks

No benchmark has been run yet. Use `tests/load` (k6) against staging and record results here with:
the environment (task sizes and counts, RDS class), the k6 script and parameters, p50/p95/p99 per
endpoint, error rate, worker throughput (`pulse_worker_checks_total` rate), scheduler lag and DB CPU.

| Date | Scenario | Env | Result | Notes |
|---|---|---|---|---|
| — | dashboard.js, 100 VUs | staging | _not run_ | |
| — | ingestion.js, 1,000 monitors @30 s | staging | _not run_ | |
