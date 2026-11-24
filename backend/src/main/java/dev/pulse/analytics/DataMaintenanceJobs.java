package dev.pulse.analytics;

import dev.pulse.config.PulseProperties;
import dev.pulse.config.Roles;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Background data jobs: daily partition creation/retention for health_checks and hourly rollups
 * (with mergeable latency histograms). Uses a PostgreSQL advisory lock so only one instance runs
 * each job at a time.
 */
@Component
@Roles("maintenance")
public class DataMaintenanceJobs {
    private static final Logger log = LoggerFactory.getLogger(DataMaintenanceJobs.class);
    private static final DateTimeFormatter PART = DateTimeFormatter.ofPattern("yyyyMMdd");
    private final JdbcTemplate jdbc;
    private final int rawDays;

    public DataMaintenanceJobs(JdbcTemplate jdbc, PulseProperties props) {
        this.jdbc = jdbc;
        this.rawDays = props.retention().rawDays();
    }

    private boolean withLock(long key, Runnable r) {
        return Boolean.TRUE.equals(jdbc.execute((java.sql.Connection c) -> {
            try (var st = c.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
                st.setLong(1, key);
                var rs = st.executeQuery();
                rs.next();
                if (!rs.getBoolean(1)) return false;
            }
            try {
                r.run();
            } finally {
                try (var st = c.prepareStatement("SELECT pg_advisory_unlock(?)")) {
                    st.setLong(1, key);
                    st.execute();
                }
            }
            return true;
        }));
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        managePartitions();
    }

    @Scheduled(cron = "0 5 * * * *")
    public void managePartitions() {
        withLock(91_001, () -> {
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            jdbc.execute("SELECT pulse_ensure_health_check_partitions(DATE '" + today.minusDays(1) + "', 9)");
            LocalDate cutoff = today.minusDays(rawDays);
            List<String> parts = jdbc.queryForList("""
                    SELECT c.relname FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid
                    JOIN pg_class p ON p.oid = i.inhparent WHERE p.relname = 'health_checks' AND c.relname ~ '^health_checks_[0-9]{8}$'""",
                    String.class);
            for (String p : parts) {
                LocalDate d = LocalDate.parse(p.substring("health_checks_".length()), PART);
                if (d.isBefore(cutoff)) {
                    jdbc.execute("DROP TABLE IF EXISTS " + p); // name validated by the regex above
                    log.info("Dropped expired partition {}", p);
                }
            }
            jdbc.update("DELETE FROM health_checks_default WHERE checked_at < now() - make_interval(days => ?)", rawDays);
            jdbc.update("DELETE FROM aggregated_metrics WHERE period_start < now() - interval '400 days'");
        });
    }

    /** Re-aggregates the current and previous hour every 5 minutes (idempotent upsert). */
    @Scheduled(fixedDelay = 300_000, initialDelay = 20_000)
    public void rollup() {
        withLock(91_002, () -> rollupSince(Instant.now().truncatedTo(ChronoUnit.HOURS).minus(Duration.ofHours(1))));
    }

    public void rollupSince(Instant from) {
        Timestamp f = Timestamp.from(from);
        jdbc.update("""
                INSERT INTO aggregated_metrics (monitor_id, organization_id, aggregation_period, period_start, total_checks,
                    successful_checks, failed_checks, maintenance_checks, average_latency_ms, minimum_latency_ms, maximum_latency_ms,
                    p50_latency_ms, p95_latency_ms, p99_latency_ms)
                SELECT h.monitor_id, h.organization_id, 'HOUR', date_trunc('hour', h.checked_at), count(*),
                       count(*) FILTER (WHERE is_successful), count(*) FILTER (WHERE NOT is_successful),
                       count(*) FILTER (WHERE in_maintenance),
                       avg(response_time_ms) FILTER (WHERE is_successful), min(response_time_ms) FILTER (WHERE is_successful),
                       max(response_time_ms) FILTER (WHERE is_successful),
                       percentile_cont(0.5) WITHIN GROUP (ORDER BY response_time_ms) FILTER (WHERE is_successful),
                       percentile_cont(0.95) WITHIN GROUP (ORDER BY response_time_ms) FILTER (WHERE is_successful),
                       percentile_cont(0.99) WITHIN GROUP (ORDER BY response_time_ms) FILTER (WHERE is_successful)
                FROM health_checks h JOIN monitors m ON m.id = h.monitor_id
                WHERE h.checked_at >= ? GROUP BY h.monitor_id, h.organization_id, date_trunc('hour', h.checked_at)
                ON CONFLICT (monitor_id, aggregation_period, period_start) DO UPDATE SET
                    total_checks = EXCLUDED.total_checks, successful_checks = EXCLUDED.successful_checks,
                    failed_checks = EXCLUDED.failed_checks, maintenance_checks = EXCLUDED.maintenance_checks,
                    average_latency_ms = EXCLUDED.average_latency_ms, minimum_latency_ms = EXCLUDED.minimum_latency_ms,
                    maximum_latency_ms = EXCLUDED.maximum_latency_ms, p50_latency_ms = EXCLUDED.p50_latency_ms,
                    p95_latency_ms = EXCLUDED.p95_latency_ms, p99_latency_ms = EXCLUDED.p99_latency_ms""", f);

        String bounds = Arrays.toString(LatencyHistogram.BOUNDS).replace("[", "{").replace("]", "}");
        Map<String, LatencyHistogram> hists = new HashMap<>();
        jdbc.query("""
                SELECT monitor_id, date_trunc('hour', checked_at), width_bucket(response_time_ms - 1, ?::int[]), count(*)
                FROM health_checks WHERE checked_at >= ? AND is_successful AND response_time_ms IS NOT NULL
                GROUP BY 1, 2, 3""", rs -> {
            String key = rs.getObject(1, UUID.class) + "|" + rs.getTimestamp(2).toInstant();
            hists.computeIfAbsent(key, k -> new LatencyHistogram()).addBucket(rs.getInt(3), rs.getLong(4));
        }, bounds, f);
        List<Object[]> updates = new ArrayList<>();
        hists.forEach((k, h) -> {
            String[] parts = k.split("\\|");
            updates.add(new Object[]{h.toList().toString(), UUID.fromString(parts[0]), Timestamp.from(Instant.parse(parts[1]))});
        });
        jdbc.batchUpdate("UPDATE aggregated_metrics SET latency_histogram = ?::jsonb WHERE monitor_id = ? AND aggregation_period = 'HOUR' AND period_start = ?", updates);
    }
}
