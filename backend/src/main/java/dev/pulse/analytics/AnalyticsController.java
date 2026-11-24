package dev.pulse.analytics;

import dev.pulse.analytics.AnalyticsService.*;
import dev.pulse.monitor.Monitor;
import dev.pulse.monitor.MonitorService;
import dev.pulse.org.OrgAccess;
import dev.pulse.org.Permission;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}")
public class AnalyticsController {
    private final AnalyticsService analytics;
    private final MonitorService monitors;
    private final OrgAccess access;

    public AnalyticsController(AnalyticsService analytics, MonitorService monitors, OrgAccess access) {
        this.analytics = analytics;
        this.monitors = monitors;
        this.access = access;
    }

    private Range range(OrgAccess.Context ctx, String range, Instant from, Instant to) {
        return AnalyticsService.range(range, from, to, ctx.org().getPlan().retentionDays);
    }

    @GetMapping("/analytics/overview")
    public Overview overview(@PathVariable UUID orgId) {
        access.require(orgId, Permission.ANALYTICS_READ);
        return analytics.overview(orgId);
    }

    @GetMapping("/analytics/uptime")
    public List<UptimeSummary> uptime(@PathVariable UUID orgId, @RequestParam(required = false) UUID monitorId,
                                      @RequestParam(required = false) String range, @RequestParam(required = false) Instant from,
                                      @RequestParam(required = false) Instant to) {
        var ctx = access.require(orgId, Permission.ANALYTICS_READ);
        Range r = range(ctx, range, from, to);
        List<Monitor> ms = monitorId == null ? monitorsOf(orgId) : List.of(monitors.load(orgId, monitorId));
        return ms.stream().map(m -> analytics.uptime(m, r)).toList();
    }

    @GetMapping("/monitors/{monitorId}/uptime/daily")
    public List<DailyUptime> daily(@PathVariable UUID orgId, @PathVariable UUID monitorId, @RequestParam(defaultValue = "90") int days) {
        var ctx = access.require(orgId, Permission.ANALYTICS_READ);
        return analytics.dailyUptime(monitors.load(orgId, monitorId), Math.min(Math.max(days, 1), Math.min(90, ctx.org().getPlan().retentionDays)));
    }

    @GetMapping("/analytics/latency")
    public LatencyReport latency(@PathVariable UUID orgId, @RequestParam UUID monitorId,
                                 @RequestParam(required = false) String range, @RequestParam(required = false) Instant from,
                                 @RequestParam(required = false) Instant to) {
        var ctx = access.require(orgId, Permission.ANALYTICS_READ);
        return analytics.latency(monitors.load(orgId, monitorId), range(ctx, range, from, to));
    }

    @GetMapping("/monitors/{monitorId}/metrics")
    public LatencyReport monitorMetrics(@PathVariable UUID orgId, @PathVariable UUID monitorId,
                                        @RequestParam(required = false) String range) {
        return latency(orgId, monitorId, range, null, null);
    }

    @GetMapping("/analytics/errors")
    public List<ErrorBreakdown> errors(@PathVariable UUID orgId, @RequestParam(required = false) UUID monitorId,
                                       @RequestParam(required = false) String range, @RequestParam(required = false) Instant from,
                                       @RequestParam(required = false) Instant to) {
        var ctx = access.require(orgId, Permission.ANALYTICS_READ);
        if (monitorId != null) monitors.load(orgId, monitorId);
        return analytics.errors(orgId, monitorId, range(ctx, range, from, to));
    }

    @GetMapping("/analytics/export")
    public void export(@PathVariable UUID orgId, @RequestParam UUID monitorId, @RequestParam(required = false) String range,
                       @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to,
                       HttpServletResponse res) throws IOException {
        var ctx = access.require(orgId, Permission.ANALYTICS_READ);
        Monitor m = monitors.load(orgId, monitorId);
        Range r = range(ctx, range, from, to);
        res.setContentType("text/csv; charset=utf-8");
        res.setHeader("Content-Disposition", "attachment; filename=\"pulse-" + m.getId() + "-checks.csv\"");
        analytics.exportCsv(m, r, res.getWriter());
    }

    private List<Monitor> monitorsOf(UUID orgId) {
        return monitors.list(orgId, null, null, null).stream().map(x -> monitors.load(orgId, x.id())).toList();
    }
}
