package dev.pulse.incident;

import dev.pulse.audit.AuditService;
import dev.pulse.auth.AuthRepositories.UserRepository;
import dev.pulse.common.ApiException;
import dev.pulse.common.PageResponse;
import dev.pulse.incident.IncidentRepositories.*;
import dev.pulse.messaging.Messages.IncidentLifecycleEvent;
import dev.pulse.messaging.OutboxService;
import dev.pulse.messaging.Queues;
import dev.pulse.monitor.Monitor;
import dev.pulse.monitor.MonitorRepository;
import dev.pulse.notify.NotificationPlanner;
import dev.pulse.notify.NotificationPlanner.Event;
import dev.pulse.org.OrgAccess;
import dev.pulse.org.OrgRepositories.MemberRepository;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IncidentService {
    public record CreateIncidentRequest(@NotBlank @Size(max = 200) String title, @Size(max = 10000) String description,
                                        @NotBlank @Pattern(regexp = "INFORMATIONAL|WARNING|MAJOR|CRITICAL") String severity,
                                        UUID monitorId) {}

    public record UpdateIncidentRequest(@Size(max = 200) String title, @Size(max = 10000) String description,
                                        @Pattern(regexp = "INFORMATIONAL|WARNING|MAJOR|CRITICAL") String severity,
                                        UUID assignedTo, Boolean unassign) {}

    public record NoteRequest(@NotBlank @Size(max = 5000) String note) {}

    public record EventResponse(UUID id, String eventType, String description, UUID userId, String userName, Instant createdAt) {}

    public record IncidentResponse(UUID id, UUID monitorId, String monitorName, String incidentType, String title,
                                   String description, String severity, String status, UUID assignedTo,
                                   String assignedToName, Instant startedAt, Instant acknowledgedAt, Instant resolvedAt,
                                   Long durationSeconds, List<EventResponse> timeline) {}

    private final IncidentRepository repo;
    private final IncidentEventRepository events;
    private final MonitorRepository monitors;
    private final UserRepository users;
    private final MemberRepository members;
    private final AuditService audit;
    private final NotificationPlanner notifications;
    private final OutboxService outbox;
    private final JdbcTemplate jdbc;

    public IncidentService(IncidentRepository repo, IncidentEventRepository events, MonitorRepository monitors,
                           UserRepository users, MemberRepository members, AuditService audit,
                           NotificationPlanner notifications, OutboxService outbox, JdbcTemplate jdbc) {
        this.repo = repo;
        this.events = events;
        this.monitors = monitors;
        this.users = users;
        this.members = members;
        this.audit = audit;
        this.notifications = notifications;
        this.outbox = outbox;
        this.jdbc = jdbc;
    }

    // ───────────── Automatic lifecycle (called by ResultProcessor) ─────────────

    /** Returns the new incident id, or null if one of this type is already open (dedup by partial unique index). */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID openAutomatic(Monitor m, String type, String severity, String title, String description, Instant at) {
        UUID id = jdbc.query("""
                INSERT INTO incidents (organization_id, monitor_id, incident_type, title, description, severity, status, started_at)
                VALUES (?, ?, ?, ?, ?, ?, 'OPEN', ?)
                ON CONFLICT (monitor_id, incident_type) WHERE status <> 'RESOLVED' AND monitor_id IS NOT NULL DO NOTHING
                RETURNING id""", rs -> rs.next() ? rs.getObject(1, UUID.class) : null,
                m.getOrganizationId(), m.getId(), type, title, description, severity, Timestamp.from(at));
        if (id != null) addEvent(id, "CREATED", description, null);
        return id;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Incident resolveAutomatic(UUID monitorId, String type, Instant at) {
        return repo.findFirstByMonitorIdAndIncidentTypeAndStatusNot(monitorId, type, Incident.RESOLVED).map(i -> {
            markResolved(i, at);
            addEvent(i.getId(), "RESOLVED", "Automatically resolved: monitor recovered", null);
            return i;
        }).orElse(null);
    }

    private static void markResolved(Incident i, Instant at) {
        i.setStatus(Incident.RESOLVED);
        i.setResolvedAt(at);
        i.setDurationSeconds(Math.max(0, Duration.between(i.getStartedAt(), at).getSeconds()));
        i.setUpdatedAt(Instant.now());
    }

    private void addEvent(UUID incidentId, String type, String description, UUID userId) {
        IncidentEvent e = new IncidentEvent();
        e.setIncidentId(incidentId);
        e.setEventType(type);
        e.setEventDescription(description);
        e.setUserId(userId);
        events.save(e);
    }

    // ───────────── API ─────────────

    @Transactional(readOnly = true)
    public PageResponse<IncidentResponse> list(UUID orgId, String status, UUID monitorId, String severity, boolean active,
                                               int page, int size) {
        var p = repo.search(orgId, status, monitorId, severity, active,
                PageRequest.of(page, Math.min(Math.max(size, 1), 100), Sort.by(Sort.Direction.DESC, "startedAt")));
        Map<UUID, String> names = new HashMap<>();
        return PageResponse.of(p, i -> toResponse(i, names, false));
    }

    @Transactional(readOnly = true)
    public IncidentResponse get(UUID orgId, UUID id) {
        return toResponse(load(orgId, id), new HashMap<>(), true);
    }

    private Incident load(UUID orgId, UUID id) {
        return repo.findByIdAndOrganizationId(id, orgId).orElseThrow(() -> ApiException.notFound("Incident"));
    }

    private IncidentResponse toResponse(Incident i, Map<UUID, String> cache, boolean withTimeline) {
        String monitorName = i.getMonitorId() == null ? null
                : cache.computeIfAbsent(i.getMonitorId(), id -> monitors.findById(id).map(Monitor::getName).orElse(null));
        List<EventResponse> timeline = withTimeline ? events.findByIncidentIdOrderByCreatedAt(i.getId()).stream()
                .map(e -> new EventResponse(e.getId(), e.getEventType(), e.getEventDescription(), e.getUserId(),
                        userName(e.getUserId()), e.getCreatedAt())).toList() : null;
        Long duration = i.getDurationSeconds() != null ? i.getDurationSeconds()
                : Duration.between(i.getStartedAt(), Instant.now()).getSeconds();
        return new IncidentResponse(i.getId(), i.getMonitorId(), monitorName, i.getIncidentType(), i.getTitle(),
                i.getDescription(), i.getSeverity(), i.getStatus(), i.getAssignedTo(), userName(i.getAssignedTo()),
                i.getStartedAt(), i.getAcknowledgedAt(), i.getResolvedAt(), duration, timeline);
    }

    private String userName(UUID userId) {
        return userId == null ? null : users.findById(userId).map(u -> u.getFullName()).orElse(null);
    }

    @Transactional
    public IncidentResponse create(OrgAccess.Context ctx, CreateIncidentRequest req) {
        if (req.monitorId() != null) {
            monitors.findByIdAndOrganizationId(req.monitorId(), ctx.orgId()).orElseThrow(() -> ApiException.badRequest("Unknown monitor"));
        }
        Incident i = new Incident();
        i.setOrganizationId(ctx.orgId());
        i.setMonitorId(null); // manual incidents are not tied to the automatic dedup slot
        i.setIncidentType("MANUAL");
        i.setTitle(req.title().trim());
        i.setDescription(req.description());
        i.setSeverity(req.severity());
        i.setStatus(Incident.OPEN);
        i.setStartedAt(Instant.now());
        repo.saveAndFlush(i); // flush: notification rows below reference this id via JDBC (FK)
        addEvent(i.getId(), "CREATED", "Incident declared manually", ctx.userId());
        audit.record(ctx.orgId(), "incident.created", "incident", i.getId(), Map.of("title", i.getTitle()));
        notifications.plan(ctx.orgId(), ctx.org().getPlan(), req.monitorId() == null ? null : monitors.findById(req.monitorId()).orElse(null),
                i.getId(), Event.INCIDENT_CREATED, i.getTitle(), req.description() == null ? "" : req.description(), i.getSeverity());
        outbox.uiEvent(ctx.orgId(), "INCIDENT_CREATED", Map.of("incidentId", i.getId()));
        return get(ctx.orgId(), i.getId());
    }

    @Transactional
    public IncidentResponse update(OrgAccess.Context ctx, UUID id, UpdateIncidentRequest req) {
        Incident i = load(ctx.orgId(), id);
        if (req.title() != null) i.setTitle(req.title().trim());
        if (req.description() != null) i.setDescription(req.description());
        if (req.severity() != null && !req.severity().equals(i.getSeverity())) {
            addEvent(i.getId(), "SEVERITY_CHANGED", i.getSeverity() + " → " + req.severity(), ctx.userId());
            i.setSeverity(req.severity());
        }
        if (Boolean.TRUE.equals(req.unassign())) {
            i.setAssignedTo(null);
            addEvent(i.getId(), "UNASSIGNED", null, ctx.userId());
        } else if (req.assignedTo() != null) {
            members.findByOrganizationIdAndUserId(ctx.orgId(), req.assignedTo())
                    .orElseThrow(() -> ApiException.badRequest("Assignee must be an organization member"));
            i.setAssignedTo(req.assignedTo());
            addEvent(i.getId(), "ASSIGNED", "Assigned to " + userName(req.assignedTo()), ctx.userId());
        }
        i.setUpdatedAt(Instant.now());
        audit.record(ctx.orgId(), "incident.updated", "incident", i.getId(), Map.of());
        outbox.uiEvent(ctx.orgId(), "INCIDENT_UPDATED", Map.of("incidentId", i.getId()));
        return get(ctx.orgId(), id);
    }

    @Transactional
    public IncidentResponse acknowledge(OrgAccess.Context ctx, UUID id) {
        Incident i = load(ctx.orgId(), id);
        if (!Incident.OPEN.equals(i.getStatus())) throw ApiException.conflict("Only open incidents can be acknowledged");
        i.setStatus(Incident.ACKNOWLEDGED);
        i.setAcknowledgedAt(Instant.now());
        i.setAcknowledgedBy(ctx.userId());
        if (i.getAssignedTo() == null && ctx.userId() != null) i.setAssignedTo(ctx.userId());
        i.setUpdatedAt(Instant.now());
        addEvent(i.getId(), "ACKNOWLEDGED", null, ctx.userId());
        audit.record(ctx.orgId(), "incident.acknowledged", "incident", i.getId(), Map.of());
        Monitor m = i.getMonitorId() == null ? null : monitors.findById(i.getMonitorId()).orElse(null);
        String who = ctx.userId() == null ? "API key" : userName(ctx.userId());
        notifications.plan(ctx.orgId(), ctx.org().getPlan(), m, i.getId(), Event.INCIDENT_ACKNOWLEDGED,
                "Acknowledged: " + i.getTitle(), who + " acknowledged the incident.", i.getSeverity());
        outbox.enqueue(Queues.EXCHANGE, Queues.RK_INCIDENT, "INCIDENT_ACKNOWLEDGED",
                new IncidentLifecycleEvent("INCIDENT_ACKNOWLEDGED", i.getId(), ctx.orgId(), i.getMonitorId(), Instant.now()));
        outbox.uiEvent(ctx.orgId(), "INCIDENT_UPDATED", Map.of("incidentId", i.getId()));
        return get(ctx.orgId(), id);
    }

    @Transactional
    public IncidentResponse resolve(OrgAccess.Context ctx, UUID id, String note) {
        Incident i = load(ctx.orgId(), id);
        if (Incident.RESOLVED.equals(i.getStatus())) throw ApiException.conflict("Incident is already resolved");
        markResolved(i, Instant.now());
        addEvent(i.getId(), "RESOLVED", note == null ? "Resolved manually" : note, ctx.userId());
        audit.record(ctx.orgId(), "incident.resolved", "incident", i.getId(), Map.of());
        Monitor m = i.getMonitorId() == null ? null : monitors.findById(i.getMonitorId()).orElse(null);
        notifications.plan(ctx.orgId(), ctx.org().getPlan(), m, i.getId(), Event.INCIDENT_RESOLVED,
                "Resolved: " + i.getTitle(), note == null ? "The incident was resolved manually." : note, i.getSeverity());
        outbox.uiEvent(ctx.orgId(), "INCIDENT_RESOLVED", Map.of("incidentId", i.getId()));
        return get(ctx.orgId(), id);
    }

    @Transactional
    public IncidentResponse addNote(OrgAccess.Context ctx, UUID id, String note) {
        Incident i = load(ctx.orgId(), id);
        addEvent(i.getId(), "NOTE", note, ctx.userId());
        i.setUpdatedAt(Instant.now());
        outbox.uiEvent(ctx.orgId(), "INCIDENT_UPDATED", Map.of("incidentId", i.getId()));
        return get(ctx.orgId(), id);
    }
}
