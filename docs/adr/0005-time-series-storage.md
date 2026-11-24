# ADR-0005: Time-series storage in PostgreSQL

**Status:** accepted

## Context
1,000 monitors at 30 s produce ~2.9 M rows/day. Options: TimescaleDB, a separate TSDB, or
plain PostgreSQL.

## Decision
Plain PostgreSQL 16 (available on RDS) with **daily range partitions** on `checked_at`, composite
indexes on `(monitor_id, checked_at DESC)` and `(organization_id, checked_at DESC)`, retention by
dropping partitions, and **hourly rollups** that store fixed-bucket latency histograms.
Queries ≤31 days use raw data (`percentile_cont`); longer ranges merge histograms. Percentiles are
never averaged across periods.

## Consequences
* ✅ One database to operate; retention is O(1) (drop table).
* ✅ Correct long-range percentiles (to bucket resolution).
* ⚠️ Histogram percentiles are approximate within a bucket (linear interpolation).
* ⚠️ At ~10× the stretch target, revisit TimescaleDB/columnar storage.
