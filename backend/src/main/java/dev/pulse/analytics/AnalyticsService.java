package dev.pulse.analytics;

import dev.pulse.common.ApiException;
import dev.pulse.monitor.Monitor;
import dev.pulse.monitor.MonitorRepository;
import dev.pulse.monitor.MonitorStatus;
import java.io.PrintWriter;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-side analytics. Uptime = (eligible − confirmed downtime) / eligible, where confirmed
 * downtime comes from MAJOR/CRITICAL downtime incidents and maintenance can be excluded. Monitoring
 * gaps are reported separately as coverage rather than counted as success.
 */
@Service
@Transactional(readOnly = true)
public class AnalyticsService {
    /** Raw data is used for ranges up to this length; longer ranges use hourly rollups. */
    static final Duration RAW_MAX = Duration.ofDays(31);

    private final JdbcTemplate jdbc;
    private final MonitorRepository monitors;

    public AnalyticsService(JdbcTemplate jdbc, MonitorRepository monitors) {
        this.jdbc = jdbc;
        this.monitors = monitors;
    }

    public record Range(Instant from, Instant to) {
        Duration length() { return Duration.between(from, to); }
        Timestamp f() { return Timestamp.from(from); }
        Timestamp t() { return Timestamp.from(to); }
    }

    /** Parses ?range=1h|24h|7d|30d|90d or ?from&to, clamped to the plan's retention. */
    public static Range range(String range, Instant from, Instant to, int retentionDays) {
        Instant now = Instant.now();
        Instant end = to == null || to.isAfter(now) ? now : to;
        Instant start;
        if (from != null) {
            start = from;
        } else {
            Duration d = switch (range == null ? "24h" : range) {
                case "1h" -> Duration.ofHours(1);
                case "24h" -> Duration.ofHours(24);
                case "7d" -> Duration.ofDays(7);
                case "30d" -> Duration.ofDays(30);
                case "90d" -> Duration.ofDays(90);
                default -> throw ApiException.badRequest("range must be one of 1h, 24h, 7d, 30d, 90d");
            };
            start = end.minus(d);
        }
        Instant floor = now.minus(Duration.ofDays(retentionDays));
        if (start.isBefore(floor)) start = floor;
        if (!start.isBefore(end)) throw ApiException.badRequest("from must be before to");
        if (Duration.between(start, end).compareTo(Duration.ofDays(366)) > 0) throw ApiException.badRequest("Range too large");
        return new Range(start, end);
    }

    static Duration bucketFor(Duration length) {
        long minutes = length.toMinutes();
        if (minutes <= 60) return Duration.ofMinutes(1);
        if (minutes <= 6 * 60) return Duration.ofMinutes(5);
        if (minutes <= 24 * 60) return Duration.ofMinutes(15);
        if (minutes <= 7 * 24 * 60) return Duration.ofHours(1);
        if (minutes <= 31 * 24 * 60) return Duration.ofHours(6);
        return Duration.ofDays(1);
    }

    // ───────────── Uptime ─────────────

    public record UptimeSummary(UUID monitorId, String monitorName, Double uptimePercentage, long eligibleSeconds,
                                long downtimeSeconds, long maintenanceSeconds, long totalChecks, long successfulChecks,
                                long failedChecks, long expectedChecks, Double coveragePercentage, long incidents) {}

    public UptimeSummary uptime(Monitor m, Range r) {
        Instant start = r.from().isBefore(m.getCreatedAt()) ? m.getCreatedAt() : r.from();
        if (!start.isBefore(r.to())) {
            return new UptimeSummary(m.getId(), m.getName(), null, 0, 0, 0, 0, 0, 0, 0, null, 0);
        }
        long window = Duration.between(start, r.to()).getSeconds();
        Long downtime = jdbc.queryForObject("""
                SELECT COALESCE(SUM(EXTRACT(EPOCH FROM (LEAST(COALESCE(resolved_at, now()), ?) - GREATEST(started_at, ?)))), 0)::bigint
                FROM incidents WHERE monitor_id = ? AND incident_type = 'DOWNTIME' AND severity IN ('MAJOR','CRITICAL')
                  AND started_at < ? AND COALESCE(resolved_at, now()) > ?""", Long.class,
                r.t(), Timestamp.from(start), m.getId(), r.t(), Timestamp.from(start));
        Map<String, Object> c = jdbc.queryForMap("""
                SELECT count(*) total, count(*) FILTER (WHERE is_successful) ok,
                       count(*) FILTER (WHERE in_maintenance) maint, count(DISTINCT id) FILTER (WHERE false) dummy
                FROM health_checks WHERE monitor_id = ? AND checked_at >= ? AND checked_at < ?""",
                m.getId(), Timestamp.from(start), r.t());
        long total = ((Number) c.get("total")).longValue();
        long ok = ((Number) c.get("ok")).longValue();
        long maint = ((Number) c.get("maint")).longValue();
        long maintenanceSeconds = Math.min(window, maint * m.getIntervalSeconds());
        long eligible = Math.max(0, window - maintenanceSeconds);
        long down = Math.min(eligible, downtime == null ? 0 : downtime);
        Long incidents = jdbc.queryForObject("SELECT count(*) FROM incidents WHERE monitor_id = ? AND started_at >= ? AND started_at < ?",
                Long.class, m.getId(), Timestamp.from(start), r.t());
        long expected = Math.max(1, window / m.getIntervalSeconds());
        Double uptime = total == 0 && down == 0 ? null : eligible == 0 ? 100.0 : round(100.0 * (eligible - down) / eligible, 4);
        return new UptimeSummary(m.getId(), m.getName(), uptime, eligible, down, maintenanceSeconds, total, ok, total - ok,
                expected, round(Math.min(100.0, 100.0 * total / expected), 2), incidents == null ? 0 : incidents);
    }

    public record DailyUptime(String date, Double uptimePercentage, long downtimeSeconds, long incidents) {}

    /** Per-day uptime for status-page bars. Days before the monitor existed or without data are null. */
    public List<DailyUptime> dailyUptime(Monitor m, int days) {
        Instant end = Instant.now();
        return jdbc.query("""
                WITH d AS (
                  SELECT gs::date AS day, GREATEST(gs, ?::timestamptz) AS s, LEAST(gs + interval '1 day', now()) AS e
                  FROM generate_series(date_trunc('day', now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC' - (? - 1) * interval '1 day',
                                       date_trunc('day', now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC', interval '1 day') gs
                )
                SELECT to_char(d.day, 'YYYY-MM-DD'), EXTRACT(EPOCH FROM (d.e - d.s))::bigint AS window_s,
                  COALESCE((SELECT SUM(EXTRACT(EPOCH FROM (LEAST(COALESCE(i.resolved_at, now()), d.e) - GREATEST(i.started_at, d.s))))
                            FROM incidents i WHERE i.monitor_id = ? AND i.incident_type = 'DOWNTIME'
                              AND i.severity IN ('MAJOR','CRITICAL') AND i.started_at < d.e AND COALESCE(i.resolved_at, now()) > d.s), 0)::bigint,
                  (SELECT count(*) FROM incidents i WHERE i.monitor_id = ? AND i.started_at >= d.s AND i.started_at < d.e)
                FROM d ORDER BY d.day""",
                (rs, i) -> {
                    long w = rs.getLong(2);
                    long down = rs.getLong(3);
                    Double pct = w <= 0 ? null : round(100.0 * Math.max(0, w - down) / w, 3);
                    return new DailyUptime(rs.getString(1), pct, down, rs.getLong(4));
                }, Timestamp.from(m.getCreatedAt()), days, m.getId(), m.getId());
    }

    // ───────────── Latency ─────────────

    public record LatencyPoint(Instant t, Double avg, Double p95, long checks, long failures) {}

    public record LatencyStats(Double min, Double avg, Double max, Double p50, Double p90, Double p95, Double p99,
                               long totalChecks, long successfulChecks, Double successRate, String source) {}

    public record HistogramBucket(String label, long count) {}

    public record LatencyReport(UUID monitorId, Instant from, Instant to, long bucketSeconds, LatencyStats stats,
                                List<LatencyPoint> series, List<HistogramBucket> distribution) {}

    public LatencyReport latency(Monitor m, Range r) {
        Duration bucket = bucketFor(r.length());
        boolean raw = r.length().compareTo(RAW_MAX) <= 0;
        List<LatencyPoint> series;
        LatencyStats stats;
        LatencyHistogram hist = new LatencyHistogram();
        if (raw) {
            series = jdbc.query("""
                    SELECT date_bin(? * interval '1 second', checked_at, TIMESTAMPTZ '2000-01-01') b,
                           avg(response_time_ms) FILTER (WHERE is_successful),
                           percentile_cont(0.95) WITHIN GROUP (ORDER BY response_time_ms) FILTER (WHERE is_successful),
                           count(*), count(*) FILTER (WHERE NOT is_successful)
                    FROM health_checks WHERE monitor_id = ? AND checked_at >= ? AND checked_at < ?
                    GROUP BY b ORDER BY b""",
                    (rs, i) -> new LatencyPoint(rs.getTimestamp(1).toInstant(), round(dbl(rs, 2), 1),
                            round(dbl(rs, 3), 1), rs.getLong(4), rs.getLong(5)),
                    bucket.getSeconds(), m.getId(), r.f(), r.t());
            stats = jdbc.queryForObject("""
                    SELECT min(response_time_ms) FILTER (WHERE is_successful), avg(response_time_ms) FILTER (WHERE is_successful),
                           max(response_time_ms) FILTER (WHERE is_successful),
                           percentile_cont(0.5) WITHIN GROUP (ORDER BY response_time_ms) FILTER (WHERE is_successful),
                           percentile_cont(0.9) WITHIN GROUP (ORDER BY response_time_ms) FILTER (WHERE is_successful),
                           percentile_cont(0.95) WITHIN GROUP (ORDER BY response_time_ms) FILTER (WHERE is_successful),
                           percentile_cont(0.99) WITHIN GROUP (ORDER BY response_time_ms) FILTER (WHERE is_successful),
                           count(*), count(*) FILTER (WHERE is_successful)
                    FROM health_checks WHERE monitor_id = ? AND checked_at >= ? AND checked_at < ?""",
                    (rs, i) -> stats(dbl(rs, 1), dbl(rs, 2), dbl(rs, 3),
                            dbl(rs, 4), dbl(rs, 5), dbl(rs, 6),
                            dbl(rs, 7), rs.getLong(8), rs.getLong(9), "raw"),
                    m.getId(), r.f(), r.t());
            jdbc.query("""
                    SELECT response_time_ms FROM health_checks WHERE monitor_id = ? AND checked_at >= ? AND checked_at < ?
                      AND is_successful AND response_time_ms IS NOT NULL""",
                    rs -> { hist.add(rs.getInt(1)); }, m.getId(), r.f(), r.t());
        } else {
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    SELECT period_start, total_checks, successful_checks, failed_checks, average_latency_ms,
                           minimum_latency_ms, maximum_latency_ms, latency_histogram::text AS h
                    FROM aggregated_metrics WHERE monitor_id = ? AND aggregation_period = 'HOUR'
                      AND period_start >= ? AND period_start < ? ORDER BY period_start""", m.getId(), r.f(), r.t());
            Map<Instant, List<Map<String, Object>>> grouped = new TreeMap<>();
            long total = 0, ok = 0;
            double weighted = 0;
            Double min = null, max = null;
            for (var row : rows) {
                Instant ps = ((Timestamp) row.get("period_start")).toInstant();
                Instant b = Instant.ofEpochSecond(ps.getEpochSecond() / bucket.getSeconds() * bucket.getSeconds());
                grouped.computeIfAbsent(b, k -> new ArrayList<>()).add(row);
                long succ = ((Number) row.get("successful_checks")).longValue();
                total += ((Number) row.get("total_checks")).longValue();
                ok += succ;
                if (row.get("average_latency_ms") != null) weighted += ((Number) row.get("average_latency_ms")).doubleValue() * succ;
                if (row.get("minimum_latency_ms") != null) min = min == null ? ((Number) row.get("minimum_latency_ms")).doubleValue() : Math.min(min, ((Number) row.get("minimum_latency_ms")).doubleValue());
                if (row.get("maximum_latency_ms") != null) max = max == null ? ((Number) row.get("maximum_latency_ms")).doubleValue() : Math.max(max, ((Number) row.get("maximum_latency_ms")).doubleValue());
                hist.merge(parseHist((String) row.get("h")));
            }
            series = new ArrayList<>();
            for (var e : grouped.entrySet()) {
                LatencyHistogram h = new LatencyHistogram();
                long t = 0, s = 0, f = 0;
                double w = 0;
                for (var row : e.getValue()) {
                    long succ = ((Number) row.get("successful_checks")).longValue();
                    t += ((Number) row.get("total_checks")).longValue();
                    f += ((Number) row.get("failed_checks")).longValue();
                    s += succ;
                    if (row.get("average_latency_ms") != null) w += ((Number) row.get("average_latency_ms")).doubleValue() * succ;
                    h.merge(parseHist((String) row.get("h")));
                }
                series.add(new LatencyPoint(e.getKey(), s == 0 ? null : round(w / s, 1), round(h.percentile(0.95), 1), t, f));
            }
            stats = stats(min, ok == 0 ? null : weighted / ok, max, hist.percentile(0.5), hist.percentile(0.9),
                    hist.percentile(0.95), hist.percentile(0.99), total, ok, "hourly-rollup");
        }
        List<HistogramBucket> dist = new ArrayList<>();
        List<Long> counts = hist.toList();
        for (int i = 0; i < counts.size(); i++) dist.add(new HistogramBucket(LatencyHistogram.label(i), counts.get(i)));
        return new LatencyReport(m.getId(), r.from(), r.to(), bucket.getSeconds(), stats, series, dist);
    }

    private static LatencyStats stats(Double min, Double avg, Double max, Double p50, Double p90, Double p95, Double p99,
                                      long total, long ok, String source) {
        return new LatencyStats(round(min, 1), round(avg, 1), round(max, 1), round(p50, 1), round(p90, 1), round(p95, 1),
                round(p99, 1), total, ok, total == 0 ? null : round(100.0 * ok / total, 3), source);
    }

    static List<Long> parseHist(String json) {
        if (json == null || json.length() < 3) return List.of();
        return Arrays.stream(json.replaceAll("[\\[\\]\\s]", "").split(",")).filter(s -> !s.isEmpty()).map(Long::parseLong).toList();
    }

    // ───────────── Errors ─────────────

    public record ErrorBreakdown(String errorType, long count, Instant lastSeen) {}

    public List<ErrorBreakdown> errors(UUID orgId, UUID monitorId, Range r) {
        return jdbc.query("""
                SELECT error_type, count(*), max(checked_at) FROM health_checks
                WHERE organization_id = ? AND (?::uuid IS NULL OR monitor_id = ?::uuid) AND checked_at >= ? AND checked_at < ?
                  AND NOT is_successful GROUP BY error_type ORDER BY count(*) DESC""",
                (rs, i) -> new ErrorBreakdown(rs.getString(1) == null ? "UNKNOWN" : rs.getString(1), rs.getLong(2),
                        rs.getTimestamp(3).toInstant()), orgId, monitorId, monitorId, r.f(), r.t());
    }

    // ───────────── Overview ─────────────

    public record Overview(int totalMonitors, int activeMonitors, Map<MonitorStatus, Long> statusCounts,
                           Double averageResponseTimeMs, Double uptimePercentage, long activeIncidents,
                           long checksLast24h, long failedChecksLast24h, List<LatencyPoint> latency24h,
                           List<UptimeSummary> monitors) {}

    public Overview overview(UUID orgId) {
        List<Monitor> all = monitors.findByOrganizationIdOrderByName(orgId);
        Range day = new Range(Instant.now().minus(Duration.ofHours(24)), Instant.now());
        Map<MonitorStatus, Long> counts = all.stream().collect(Collectors.groupingBy(Monitor::getCurrentStatus, () -> new EnumMap<>(MonitorStatus.class), Collectors.counting()));
        List<UptimeSummary> ups = all.stream().map(m -> uptime(m, day)).toList();
        double weightedUp = 0;
        long weight = 0;
        for (UptimeSummary u : ups) {
            if (u.uptimePercentage() != null && u.eligibleSeconds() > 0) {
                weightedUp += u.uptimePercentage() * u.eligibleSeconds();
                weight += u.eligibleSeconds();
            }
        }
        Map<String, Object> agg = jdbc.queryForMap("""
                SELECT avg(response_time_ms) FILTER (WHERE is_successful) avg, count(*) total, count(*) FILTER (WHERE NOT is_successful) failed
                FROM health_checks WHERE organization_id = ? AND checked_at >= ?""", orgId, day.f());
        Long active = jdbc.queryForObject("SELECT count(*) FROM incidents WHERE organization_id = ? AND status <> 'RESOLVED'", Long.class, orgId);
        List<LatencyPoint> series = jdbc.query("""
                SELECT date_bin(interval '30 minutes', checked_at, TIMESTAMPTZ '2000-01-01') b,
                       avg(response_time_ms) FILTER (WHERE is_successful),
                       percentile_cont(0.95) WITHIN GROUP (ORDER BY response_time_ms) FILTER (WHERE is_successful),
                       count(*), count(*) FILTER (WHERE NOT is_successful)
                FROM health_checks WHERE organization_id = ? AND checked_at >= ? GROUP BY b ORDER BY b""",
                (rs, i) -> new LatencyPoint(rs.getTimestamp(1).toInstant(), round(dbl(rs, 2), 1),
                        round(dbl(rs, 3), 1), rs.getLong(4), rs.getLong(5)), orgId, day.f());
        Number avg = (Number) agg.get("avg");
        return new Overview(all.size(), (int) all.stream().filter(Monitor::isActive).count(), counts,
                avg == null ? null : round(avg.doubleValue(), 1), weight == 0 ? null : round(weightedUp / weight, 3),
                active == null ? 0 : active, ((Number) agg.get("total")).longValue(), ((Number) agg.get("failed")).longValue(),
                series, ups);
    }

    // ───────────── Export ─────────────

    public void exportCsv(Monitor m, Range r, PrintWriter out) {
        if (r.length().compareTo(RAW_MAX) > 0) throw ApiException.badRequest("CSV export is limited to 31 days of raw data");
        out.println("checked_at,successful,response_time_ms,http_status,dns_ms,ttfb_ms,size_bytes,error_type,error_message,region,in_maintenance");
        jdbc.query("""
                SELECT checked_at, is_successful, response_time_ms, http_status_code, dns_time_ms, ttfb_ms, response_size_bytes,
                       error_type, sanitized_error_message, monitoring_region, in_maintenance
                FROM health_checks WHERE monitor_id = ? AND checked_at >= ? AND checked_at < ? ORDER BY checked_at""",
                rs -> {
                    out.println(String.join(",", rs.getTimestamp(1).toInstant().toString(), String.valueOf(rs.getBoolean(2)),
                            n(rs.getObject(3)), n(rs.getObject(4)), n(rs.getObject(5)), n(rs.getObject(6)), n(rs.getObject(7)),
                            csv(rs.getString(8)), csv(rs.getString(9)), csv(rs.getString(10)), String.valueOf(rs.getBoolean(11))));
                }, m.getId(), r.f(), r.t());
        out.flush();
    }

    private static Double dbl(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        Object o = rs.getObject(i);
        return o == null ? null : ((Number) o).doubleValue();
    }

    private static String n(Object o) {
        return o == null ? "" : o.toString();
    }

    /** RFC 4180 quoting plus formula-injection neutralization for spreadsheet safety. */
    static String csv(String s) {
        if (s == null) return "";
        String v = s;
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) v = "'" + v;
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }

    static Double round(Double v, int places) {
        if (v == null || v.isNaN()) return null;
        double f = Math.pow(10, places);
        return Math.round(v * f) / f;
    }

    static Instant hour(Instant t) {
        return t.truncatedTo(ChronoUnit.HOURS);
    }
}
