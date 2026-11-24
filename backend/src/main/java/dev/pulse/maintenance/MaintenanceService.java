package dev.pulse.maintenance;

import dev.pulse.audit.AuditService;
import dev.pulse.common.ApiException;
import dev.pulse.monitor.MonitorRepository;
import dev.pulse.org.OrgAccess;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MaintenanceService {
    public interface MaintenanceRepository extends JpaRepository<MaintenanceWindow, UUID> {
        List<MaintenanceWindow> findByOrganizationIdOrderByStartsAtDesc(UUID orgId);
        Optional<MaintenanceWindow> findByIdAndOrganizationId(UUID id, UUID orgId);

        @Query("select w from MaintenanceWindow w join w.monitorIds m where m = ?1 and w.startsAt <= ?2")
        List<MaintenanceWindow> candidatesForMonitor(UUID monitorId, Instant at);
    }

    public record WindowRequest(@NotBlank @Size(max = 200) String title, @Size(max = 5000) String description,
                                @NotNull Instant startsAt, @NotNull Instant endsAt, String frequency, Instant until,
                                Boolean excludeFromUptime, @NotNull Set<UUID> monitorIds) {}

    public record WindowResponse(UUID id, String title, String description, Instant startsAt, Instant endsAt,
                                 String frequency, Instant until, boolean excludeFromUptime, Set<UUID> monitorIds,
                                 String status, Instant createdAt) {}

    private final MaintenanceRepository repo;
    private final MonitorRepository monitors;
    private final AuditService audit;

    public MaintenanceService(MaintenanceRepository repo, MonitorRepository monitors, AuditService audit) {
        this.repo = repo;
        this.monitors = monitors;
        this.audit = audit;
    }

    /** Whether {@code at} falls into an occurrence of the window (handles DAILY/WEEKLY recurrence). */
    public static boolean covers(MaintenanceWindow w, Instant at) {
        if (at.isBefore(w.getStartsAt())) return false;
        Duration length = Duration.between(w.getStartsAt(), w.getEndsAt());
        Map<String, Object> rc = w.getRecurrenceConfig();
        String freq = rc == null ? null : (String) rc.get("frequency");
        if (freq == null) return at.isBefore(w.getEndsAt());
        Duration period = "WEEKLY".equals(freq) ? Duration.ofDays(7) : Duration.ofDays(1);
        Object until = rc.get("until");
        if (until != null && at.isAfter(Instant.parse(until.toString()))) return false;
        long k = Duration.between(w.getStartsAt(), at).toMillis() / period.toMillis();
        Instant occurrence = w.getStartsAt().plus(period.multipliedBy(k));
        return at.isBefore(occurrence.plus(length));
    }

    /** Start of the occurrence covering {@code at} (the window start for one-off windows). */
    public static Instant occurrenceStart(MaintenanceWindow w, Instant at) {
        Map<String, Object> rc = w.getRecurrenceConfig();
        String freq = rc == null ? null : (String) rc.get("frequency");
        if (freq == null || at.isBefore(w.getStartsAt())) return w.getStartsAt();
        Duration period = "WEEKLY".equals(freq) ? Duration.ofDays(7) : Duration.ofDays(1);
        long k = Duration.between(w.getStartsAt(), at).toMillis() / period.toMillis();
        return w.getStartsAt().plus(period.multipliedBy(k));
    }

    @Transactional(readOnly = true)
    public boolean inMaintenance(UUID monitorId, Instant at) {
        return repo.candidatesForMonitor(monitorId, at).stream().anyMatch(w -> covers(w, at));
    }

    static String statusOf(MaintenanceWindow w, Instant now) {
        if (covers(w, now)) return "IN_PROGRESS";
        boolean recurring = w.getRecurrenceConfig() != null && w.getRecurrenceConfig().get("frequency") != null;
        if (now.isBefore(w.getStartsAt())) return "SCHEDULED";
        if (recurring) {
            Object until = w.getRecurrenceConfig().get("until");
            return until != null && now.isAfter(Instant.parse(until.toString())) ? "COMPLETED" : "SCHEDULED";
        }
        return "COMPLETED";
    }

    WindowResponse toResponse(MaintenanceWindow w) {
        Map<String, Object> rc = w.getRecurrenceConfig();
        return new WindowResponse(w.getId(), w.getTitle(), w.getDescription(), w.getStartsAt(), w.getEndsAt(),
                rc == null ? null : (String) rc.get("frequency"),
                rc == null || rc.get("until") == null ? null : Instant.parse(rc.get("until").toString()),
                w.isExcludeFromUptime(), w.getMonitorIds(), statusOf(w, Instant.now()), w.getCreatedAt());
    }

    @Transactional(readOnly = true)
    public List<WindowResponse> list(UUID orgId) {
        return repo.findByOrganizationIdOrderByStartsAtDesc(orgId).stream().map(this::toResponse).toList();
    }

    @Transactional
    public WindowResponse create(OrgAccess.Context ctx, WindowRequest req) {
        MaintenanceWindow w = new MaintenanceWindow();
        w.setOrganizationId(ctx.orgId());
        w.setCreatedBy(ctx.userId());
        apply(ctx, w, req);
        repo.save(w);
        audit.record(ctx.orgId(), "maintenance.created", "maintenance_window", w.getId(), Map.of("title", w.getTitle()));
        return toResponse(w);
    }

    @Transactional
    public WindowResponse update(OrgAccess.Context ctx, UUID id, WindowRequest req) {
        MaintenanceWindow w = repo.findByIdAndOrganizationId(id, ctx.orgId()).orElseThrow(() -> ApiException.notFound("Maintenance window"));
        apply(ctx, w, req);
        audit.record(ctx.orgId(), "maintenance.updated", "maintenance_window", w.getId(), Map.of("title", w.getTitle()));
        return toResponse(w);
    }

    private void apply(OrgAccess.Context ctx, MaintenanceWindow w, WindowRequest req) {
        if (!req.endsAt().isAfter(req.startsAt())) throw ApiException.badRequest("endsAt must be after startsAt");
        if (req.frequency() != null && !Set.of("DAILY", "WEEKLY").contains(req.frequency())) {
            throw ApiException.badRequest("frequency must be DAILY or WEEKLY");
        }
        Duration len = Duration.between(req.startsAt(), req.endsAt());
        if (req.frequency() != null && len.compareTo("DAILY".equals(req.frequency()) ? Duration.ofDays(1) : Duration.ofDays(7)) >= 0) {
            throw ApiException.badRequest("A recurring window must be shorter than its recurrence period");
        }
        for (UUID mid : req.monitorIds()) {
            monitors.findByIdAndOrganizationId(mid, ctx.orgId()).orElseThrow(() -> ApiException.badRequest("Unknown monitor " + mid));
        }
        w.setTitle(req.title().trim());
        w.setDescription(req.description());
        w.setStartsAt(req.startsAt());
        w.setEndsAt(req.endsAt());
        if (req.frequency() == null) {
            w.setRecurrenceConfig(null);
        } else {
            Map<String, Object> rc = new HashMap<>();
            rc.put("frequency", req.frequency());
            if (req.until() != null) rc.put("until", req.until().toString());
            w.setRecurrenceConfig(rc);
        }
        if (req.excludeFromUptime() != null) w.setExcludeFromUptime(req.excludeFromUptime());
        w.setMonitorIds(new HashSet<>(req.monitorIds()));
    }

    @Transactional
    public void delete(OrgAccess.Context ctx, UUID id) {
        MaintenanceWindow w = repo.findByIdAndOrganizationId(id, ctx.orgId()).orElseThrow(() -> ApiException.notFound("Maintenance window"));
        repo.delete(w);
        audit.record(ctx.orgId(), "maintenance.deleted", "maintenance_window", id, Map.of("title", w.getTitle()));
    }
}
