# Load tests (k6)

Targets in the project brief are *goals to validate*, not claims. Run these against a staging
environment (never production or third-party systems) and record results in `docs/benchmarks/`.

```bash
# 1. Seed: a user with a verified email and an organization (e.g. via the UI), then export:
export BASE_URL=https://staging.pulse.example.com EMAIL=load@example.com PASSWORD=... ORG_ID=...
# 2. Dashboard/API read path (target: p95 < 500 ms at 100 concurrent users)
k6 run tests/load/dashboard.js
# 3. Ingestion throughput: creates N monitors at 30 s against a target you control
export TARGET_URL=https://your-own-echo-service.example.com/health MONITORS=200
k6 run tests/load/ingestion.js
```

Watch the Grafana "Pulse overview" dashboard during runs: scheduler lag, outbox backlog,
queue depth, worker check rate and DB connection usage.
