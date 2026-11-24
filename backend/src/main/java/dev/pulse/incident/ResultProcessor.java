package dev.pulse.incident;

import dev.pulse.config.Roles;
import dev.pulse.incident.MonitorStateMachine.*;
import dev.pulse.messaging.Messages.CheckResult;
import dev.pulse.messaging.Messages.IncidentLifecycleEvent;
import dev.pulse.messaging.OutboxService;
import dev.pulse.messaging.Queues;
import dev.pulse.maintenance.MaintenanceService;
import dev.pulse.monitor.Monitor;
import dev.pulse.monitor.MonitorRepository;
import dev.pulse.monitor.MonitorStatus;
import dev.pulse.notify.NotificationPlanner;
import dev.pulse.notify.NotificationPlanner.Event;
import dev.pulse.org.OrgRepositories.OrganizationRepository;
import dev.pulse.org.Plan;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Incident processing service. For each result, in one transaction:
 * <ol>
 *   <li>Complete the execution row — if it was already completed this is a duplicate; stop.</li>
 *   <li>Lock the monitor row (serializes concurrent results for the same monitor).</li>
 *   <li>Store the raw health check.</li>
 *   <li>Ignore stale results (older than the last applied one) for state purposes.</li>
 *   <li>Run the state machine; open/resolve incidents; plan notifications; emit UI events.</li>
 * </ol>
 */
@Component
@Roles("incident")
public class ResultProcessor {
    private static final Logger log = LoggerFactory.getLogger(ResultProcessor.class);
    private final JdbcTemplate jdbc;
    private final MonitorRepository monitors;
    private final OrganizationRepository orgs;
    private final MaintenanceService maintenance;
    private final IncidentService incidents;
    private final NotificationPlanner notifications;
    private final OutboxService outbox;
    private final MeterRegistry meters;
    private final dev.pulse.statuspage.StatusSubscriptionService subscriptions;

    public ResultProcessor(JdbcTemplate jdbc, MonitorRepository monitors, OrganizationRepository orgs,
                           MaintenanceService maintenance, IncidentService incidents, NotificationPlanner notifications,
                           OutboxService outbox, MeterRegistry meters,
                           dev.pulse.statuspage.StatusSubscriptionService subscriptions) {
        this.jdbc = jdbc;
        this.monitors = monitors;
        this.orgs = orgs;
        this.maintenance = maintenance;
        this.incidents = incidents;
        this.notifications = notifications;
        this.outbox = outbox;
        this.meters = meters;
        this.subscriptions = subscriptions;
    }

    @RabbitListener(queues = Queues.MONITOR_RESULT, concurrency = "4-8")
    @Transactional
    public void onResult(CheckResult r) {
        process(r);
    }

    /** Must run inside a transaction (the listener method opens it). */
    void process(CheckResult r) {
        int claimed = jdbc.update("""
                UPDATE monitor_executions SET execution_status = 'COMPLETED', completed_at = now()
                WHERE id = ? AND monitor_id = ? AND execution_status IN ('RUNNING', 'PENDING')
                  AND lease_token IS NOT DISTINCT FROM ?""", r.executionId(), r.monitorId(), r.leaseToken());
        if (claimed == 0) {
            meters.counter("pulse.results.duplicates_skipped").increment();
            return;
        }
        Monitor m = monitors.lockById(r.monitorId()).orElse(null);
        if (m == null) return;

        boolean inMaintenance = maintenance.inMaintenance(m.getId(), r.checkedAt());
        jdbc.update("""
                INSERT INTO health_checks (execution_id, monitor_id, organization_id, checked_at, response_time_ms,
                    http_status_code, dns_time_ms, connection_time_ms, tls_time_ms, ttfb_ms, response_size_bytes,
                    is_successful, error_type, sanitized_error_message, monitoring_region, in_maintenance)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING""",
                r.executionId(), m.getId(), m.getOrganizationId(), Timestamp.from(r.checkedAt()), r.responseTimeMs(),
                r.httpStatusCode(), r.dnsTimeMs(), r.connectionTimeMs(), r.tlsTimeMs(), r.ttfbMs(), r.responseSizeBytes(),
                r.successful(), r.errorType(), r.errorMessage(), r.region(), inMaintenance);
        meters.counter("pulse.results.processed").increment();

        if ((m.getLastProcessedScheduledAt() != null && !r.scheduledAt().isAfter(m.getLastProcessedScheduledAt()))
                || (m.getLastCheckedAt() != null && !r.checkedAt().isAfter(m.getLastCheckedAt()))) {
            meters.counter("pulse.results.out_of_order").increment();
            return; // stored for history; does not move state backwards
        }
        m.setLastProcessedScheduledAt(r.scheduledAt());
        if (!m.isActive()) {
            m.setLastCheckedAt(r.checkedAt());
            m.setLastResponseTimeMs(r.responseTimeMs());
            return;
        }

        State prev = new State(m.getCurrentStatus(), m.getConsecutiveFailures(), m.getConsecutiveSuccesses(), m.getConsecutiveSlow());
        Decision d = MonitorStateMachine.evaluate(prev,
                new Config(m.getFailureThreshold(), m.getRecoveryThreshold(), m.getLatencyThresholdMs()),
                new Observation(r.successful(), r.responseTimeMs(), r.errorType(), inMaintenance));

        m.setCurrentStatus(d.next().status());
        m.setConsecutiveFailures(d.next().failures());
        m.setConsecutiveSuccesses(d.next().successes());
        m.setConsecutiveSlow(d.next().slow());
        m.setLastCheckedAt(r.checkedAt());
        m.setLastResponseTimeMs(r.responseTimeMs());

        Plan plan = orgs.findById(m.getOrganizationId()).map(o -> o.getPlan()).orElse(Plan.FREE);
        for (Action a : d.actions()) {
            if (a instanceof Open open) openIncident(m, plan, open, r);
            if (a instanceof Resolve res) resolveIncident(m, plan, res.type(), r.checkedAt());
        }

        Map<String, Object> ui = new HashMap<>();
        ui.put("monitorId", m.getId());
        ui.put("status", m.getCurrentStatus().name());
        ui.put("successful", r.successful());
        ui.put("responseTimeMs", r.responseTimeMs());
        ui.put("checkedAt", r.checkedAt().toString());
        outbox.uiEvent(m.getOrganizationId(), d.statusChanged(prev) ? "MONITOR_STATUS_CHANGED" : "HEALTH_CHECK_COMPLETED", ui);
    }

    private void openIncident(Monitor m, Plan plan, Open open, CheckResult r) {
        boolean latency = open.type() == IncidentType.LATENCY;
        String title = latency ? m.getName() + " is responding slowly" : m.getName() + " is down";
        String description = latency
                ? "Response time " + r.responseTimeMs() + " ms exceeded the " + m.getLatencyThresholdMs() + " ms threshold for "
                    + m.getFailureThreshold() + " consecutive checks."
                : "Failed " + m.getFailureThreshold() + " consecutive checks. Last error: "
                    + (r.errorType() == null ? "unknown" : r.errorType()) + (r.errorMessage() == null ? "" : " — " + r.errorMessage());
        UUID id = incidents.openAutomatic(m, open.type().name(), open.severity().name(), title, description, r.checkedAt());
        if (id == null) return; // deduplicated: an incident of this type is already open
        Event event = latency ? Event.LATENCY_HIGH : "CERTIFICATE_EXPIRING".equals(r.errorType()) ? Event.SSL_EXPIRING : Event.MONITOR_DOWN;
        notifications.plan(m.getOrganizationId(), plan, m, id, event, title, description, open.severity().name());
        if (!latency) subscriptions.enqueueForMonitor(m.getId(), id, "INCIDENT_CREATED", "inc:" + id + ":created", false);
        outbox.enqueue(Queues.EXCHANGE, Queues.RK_INCIDENT, "INCIDENT_CREATED",
                new IncidentLifecycleEvent("INCIDENT_CREATED", id, m.getOrganizationId(), m.getId(), Instant.now()));
        outbox.uiEvent(m.getOrganizationId(), "INCIDENT_CREATED", Map.of("incidentId", id, "monitorId", m.getId()));
        log.info("Incident {} opened for monitor {} ({})", id, m.getId(), open.type());
    }

    private void resolveIncident(Monitor m, Plan plan, IncidentType type, Instant at) {
        Incident inc = incidents.resolveAutomatic(m.getId(), type.name(), at);
        if (inc == null) return;
        String title = type == IncidentType.LATENCY ? m.getName() + " latency is back to normal" : m.getName() + " has recovered";
        String msg = "Resolved after " + human(Duration.ofSeconds(inc.getDurationSeconds())) + ".";
        notifications.plan(m.getOrganizationId(), plan, m, inc.getId(),
                type == IncidentType.LATENCY ? Event.LATENCY_RECOVERED : Event.MONITOR_RECOVERED, title, msg, inc.getSeverity());
        if (type == IncidentType.DOWNTIME) subscriptions.enqueueForMonitor(m.getId(), inc.getId(), "INCIDENT_RESOLVED", "inc:" + inc.getId() + ":resolved", false);
        outbox.enqueue(Queues.EXCHANGE, Queues.RK_INCIDENT, "INCIDENT_RESOLVED",
                new IncidentLifecycleEvent("INCIDENT_RESOLVED", inc.getId(), m.getOrganizationId(), m.getId(), Instant.now()));
        outbox.uiEvent(m.getOrganizationId(), "INCIDENT_RESOLVED", Map.of("incidentId", inc.getId(), "monitorId", m.getId()));
    }

    static String human(Duration d) {
        long s = d.getSeconds();
        if (s < 60) return s + "s";
        if (s < 3600) return (s / 60) + "m " + (s % 60) + "s";
        return (s / 3600) + "h " + ((s % 3600) / 60) + "m";
    }
}
