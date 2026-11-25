package dev.pulse.faultlens;

import dev.pulse.monitor.MonitorService;
import dev.pulse.org.OrgAccess;
import dev.pulse.org.Permission;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

/** FaultLens v1 - EXPERIMENTAL. Read-only, tenant-scoped like every other monitor endpoint. */
@RestController
@RequestMapping("/api/v1/organizations/{orgId}/monitors/{monitorId}/faultlens")
public class FaultLensController {
    static final int MAX_SAMPLES = 2000;
    private final OrgAccess access;
    private final MonitorService monitors;
    private final JdbcTemplate jdbc;

    public FaultLensController(OrgAccess access, MonitorService monitors, JdbcTemplate jdbc) {
        this.access = access;
        this.monitors = monitors;
        this.jdbc = jdbc;
    }

    @GetMapping
    public FaultLens.Report analyze(@PathVariable UUID orgId, @PathVariable UUID monitorId,
                                    @RequestParam(defaultValue = "24") int hours) {
        access.require(orgId, Permission.MONITORS_READ);
        monitors.load(orgId, monitorId); // 404 for monitors outside the organization
        int h = Math.min(Math.max(hours, 2), 72);
        var samples = jdbc.query("""
                SELECT checked_at, is_successful, error_type, http_status_code, dns_time_ms, connection_time_ms, tls_time_ms, ttfb_ms
                FROM health_checks
                WHERE monitor_id = ? AND organization_id = ? AND checked_at >= ? AND NOT in_maintenance
                ORDER BY checked_at DESC LIMIT ?""",
                (rs, i) -> new FaultLens.Sample(rs.getTimestamp(1).toInstant(), rs.getBoolean(2), rs.getString(3),
                        (Integer) rs.getObject(4), (Integer) rs.getObject(5), (Integer) rs.getObject(6),
                        (Integer) rs.getObject(7), (Integer) rs.getObject(8)),
                monitorId, orgId, Timestamp.from(Instant.now().minus(Duration.ofHours(h))), MAX_SAMPLES);
        return FaultLens.analyze(samples);
    }
}
