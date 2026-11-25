# FaultLens v1 — EXPERIMENTAL

FaultLens gives a short, evidence-backed hint about **where** a monitor is failing or slowing down.
It is deliberately narrow and labelled *Experimental* in the API (`"experimental": true`) and the UI.

**What it is:** deterministic rules over the monitor's own recent checks. There is no machine learning, no
cross-customer data, and no dependency graph. It never claims a root cause; it says which network
phase the evidence points to, with the counts behind it.

## API
`GET /api/v1/organizations/{orgId}/monitors/{monitorId}/faultlens?hours=24` (2–72 h; requires
`monitors:read`; returns 404 for monitors outside the organization). It reads at most 2,000 checks and excludes checks
taken during maintenance windows.

## Rules
| Finding | Rule |
|---|---|
| `FAILURE_LOCATION` | Failed checks are grouped by phase (DNS, connection, TLS, server, response, configuration, heartbeat) from their error type. Reported when one phase accounts for at least half of the failures; includes per-phase counts, HTTP statuses and the time of the last failure. |
| `MIXED_FAILURES` | No phase accounts for half of the failures. |
| `INTERMITTENT` | At least 4 success/failure alternations in the window. |
| `LATENCY_REGRESSION` | Per phase (DNS, connect, TLS, time to first byte, successful checks only): the median over the last hour is at least 2× the median of the rest of the window and at least 50 ms higher. Needs at least 5 samples on each side. |

**Confidence** reflects sample size only: HIGH (≥ 20 supporting samples), MEDIUM (≥ 5), LOW (< 5).

## Limitations
- Runs from a single region, so it cannot tell a regional network problem from a global one.
- It knows nothing about your infrastructure (deploys, dependencies) beyond what the checks observe.
- Phase timings exist only for HTTP-family checks; TCP/DNS/heartbeat monitors get failure-location findings only.
- The thresholds are fixed starting points, not tuned against real incidents.

Tests: `backend/src/test/java/dev/pulse/faultlens/FaultLensTest.java` (rules); `SecurityIT` (tenant isolation);
`frontend/tests/security-ui.test.tsx` (rendering).
