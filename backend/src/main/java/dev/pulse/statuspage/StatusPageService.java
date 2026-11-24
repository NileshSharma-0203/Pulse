package dev.pulse.statuspage;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.pulse.analytics.AnalyticsService;
import dev.pulse.analytics.AnalyticsService.DailyUptime;
import dev.pulse.audit.AuditService;
import dev.pulse.common.ApiException;
import dev.pulse.common.Slugs;
import dev.pulse.incident.Incident;
import dev.pulse.incident.IncidentRepositories.IncidentEventRepository;
import dev.pulse.maintenance.MaintenanceService;
import dev.pulse.monitor.Monitor;
import dev.pulse.monitor.MonitorRepository;
import dev.pulse.monitor.MonitorStatus;
import dev.pulse.org.OrgAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StatusPageService {
    private static final Logger log = LoggerFactory.getLogger(StatusPageService.class);
    private static final Duration CACHE_TTL = Duration.ofSeconds(30);

    public interface StatusPageRepository extends JpaRepository<StatusPage, UUID> {
        List<StatusPage> findByOrganizationIdOrderByName(UUID orgId);
        Optional<StatusPage> findByIdAndOrganizationId(UUID id, UUID orgId);
        Optional<StatusPage> findBySlug(String slug);
        Optional<StatusPage> findByCustomDomain(String domain);
        boolean existsBySlug(String slug);
        long countByOrganizationId(UUID orgId);
    }

    public interface ComponentRepository extends JpaRepository<StatusPageComponent, UUID> {
        List<StatusPageComponent> findByStatusPageIdOrderByDisplayOrder(UUID pageId);

        @Modifying
        @Query("delete from StatusPageComponent c where c.statusPageId = ?1")
        void deleteByPage(UUID pageId);
    }

    public record ComponentRequest(@NotNull UUID monitorId, @NotBlank @Size(max = 120) String name,
                                   @Size(max = 500) String description) {}

    public record PageRequest(@Size(min = 1, max = 120) String name,
                              @Pattern(regexp = "^[a-z0-9](?:[a-z0-9-]{0,78}[a-z0-9])?$", message = "lowercase letters, digits and dashes") String slug,
                              @Size(max = 253) @Pattern(regexp = "^$|^(?=.{1,253}$)([a-z0-9-]{1,63}\\.)+[a-z]{2,63}$", message = "must be a valid domain") String customDomain,
                              @Size(max = 2000) String description, @Size(max = 2000) String announcement,
                              Map<String, Object> branding, Boolean isPublic, @Size(max = 50) List<@Valid ComponentRequest> components) {}

    public record ComponentResponse(UUID id, UUID monitorId, String name, String description, int displayOrder) {}

    public record PageResponse(UUID id, String name, String slug, String customDomain, String description,
                               String announcement, Map<String, Object> branding, boolean isPublic,
                               List<ComponentResponse> components, Instant createdAt, Instant updatedAt) {}

    // Public view (no internal identifiers or URLs are exposed).
    public record PublicComponent(String name, String description, String status, Double uptime90d, List<DailyUptime> daily) {}
    public record PublicUpdate(String type, String message, Instant at) {}
    public record PublicIncident(String title, String severity, String status, String component, Instant startedAt,
                                 Instant resolvedAt, List<PublicUpdate> updates) {}
    public record PublicMaintenance(String title, String description, Instant startsAt, Instant endsAt, String status) {}
    public record PublicStatus(String name, String description, String announcement, Map<String, Object> branding,
                               String overallStatus, List<PublicComponent> components, List<PublicIncident> activeIncidents,
                               List<PublicIncident> recentIncidents, List<PublicMaintenance> maintenance, Instant generatedAt) {}

    private final StatusPageRepository pages;
    private final ComponentRepository components;
    private final MonitorRepository monitors;
    private final AnalyticsService analytics;
    private final MaintenanceService maintenance;
    private final IncidentEventRepository incidentEvents;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;

    public StatusPageService(StatusPageRepository pages, ComponentRepository components, MonitorRepository monitors,
                             AnalyticsService analytics, MaintenanceService maintenance, IncidentEventRepository incidentEvents,
                             AuditService audit, JdbcTemplate jdbc, StringRedisTemplate redis, ObjectMapper mapper) {
        this.pages = pages;
        this.components = components;
        this.monitors = monitors;
        this.analytics = analytics;
        this.maintenance = maintenance;
        this.incidentEvents = incidentEvents;
        this.audit = audit;
        this.jdbc = jdbc;
        this.redis = redis;
        this.mapper = mapper;
    }

    PageResponse toResponse(StatusPage p) {
        return new PageResponse(p.getId(), p.getName(), p.getSlug(), p.getCustomDomain(), p.getDescription(),
                p.getAnnouncement(), p.getBrandingConfig(), p.isPublic(),
                components.findByStatusPageIdOrderByDisplayOrder(p.getId()).stream()
                        .map(c -> new ComponentResponse(c.getId(), c.getMonitorId(), c.getComponentName(), c.getComponentDescription(), c.getDisplayOrder()))
                        .toList(), p.getCreatedAt(), p.getUpdatedAt());
    }

    @Transactional(readOnly = true)
    public List<PageResponse> list(UUID orgId) {
        return pages.findByOrganizationIdOrderByName(orgId).stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public PageResponse get(UUID orgId, UUID id) {
        return toResponse(load(orgId, id));
    }

    private StatusPage load(UUID orgId, UUID id) {
        return pages.findByIdAndOrganizationId(id, orgId).orElseThrow(() -> ApiException.notFound("Status page"));
    }

    @Transactional
    public PageResponse create(OrgAccess.Context ctx, PageRequest req) {
        if (req.name() == null) throw ApiException.badRequest("name is required");
        if (pages.countByOrganizationId(ctx.orgId()) >= ctx.org().getPlan().maxStatusPages) {
            throw ApiException.planLimit("Your plan allows " + ctx.org().getPlan().maxStatusPages + " status page(s)");
        }
        StatusPage p = new StatusPage();
        p.setOrganizationId(ctx.orgId());
        String slug = req.slug() != null ? req.slug() : Slugs.slugify(req.name());
        if (pages.existsBySlug(slug)) {
            if (req.slug() != null) throw ApiException.conflict("Slug is already taken");
            slug = slug + "-" + UUID.randomUUID().toString().substring(0, 6);
        }
        p.setSlug(slug);
        apply(ctx, p, req);
        pages.save(p);
        if (req.components() != null) replaceComponents(ctx, p, req.components());
        audit.record(ctx.orgId(), "status_page.created", "status_page", p.getId(), Map.of("slug", p.getSlug()));
        return toResponse(p);
    }

    @Transactional
    public PageResponse update(OrgAccess.Context ctx, UUID id, PageRequest req) {
        StatusPage p = load(ctx.orgId(), id);
        if (req.slug() != null && !req.slug().equals(p.getSlug())) {
            if (pages.existsBySlug(req.slug())) throw ApiException.conflict("Slug is already taken");
            evict(p.getSlug());
            p.setSlug(req.slug());
        }
        apply(ctx, p, req);
        if (req.components() != null) replaceComponents(ctx, p, req.components());
        p.setUpdatedAt(Instant.now());
        evict(p.getSlug());
        audit.record(ctx.orgId(), "status_page.updated", "status_page", p.getId(), Map.of("slug", p.getSlug()));
        return toResponse(p);
    }

    private void apply(OrgAccess.Context ctx, StatusPage p, PageRequest req) {
        if (req.name() != null) p.setName(req.name().trim());
        if (req.description() != null) p.setDescription(req.description());
        if (req.announcement() != null) p.setAnnouncement(req.announcement().isBlank() ? null : req.announcement());
        if (req.isPublic() != null) p.setPublic(req.isPublic());
        if (req.customDomain() != null) {
            String d = req.customDomain().isBlank() ? null : req.customDomain().toLowerCase();
            if (d != null) pages.findByCustomDomain(d).filter(o -> !o.getId().equals(p.getId()))
                    .ifPresent(o -> { throw ApiException.conflict("Domain already in use"); });
            p.setCustomDomain(d);
        }
        if (req.branding() != null) {
            Map<String, Object> b = new HashMap<>();
            Object logo = req.branding().get("logoUrl");
            if (logo != null && !String.valueOf(logo).isBlank()) {
                if (!String.valueOf(logo).startsWith("https://")) throw ApiException.badRequest("logoUrl must be https");
                b.put("logoUrl", String.valueOf(logo));
            }
            Object color = req.branding().get("accentColor");
            if (color != null && !String.valueOf(color).isBlank()) {
                if (!String.valueOf(color).matches("^#[0-9a-fA-F]{6}$")) throw ApiException.badRequest("accentColor must be #RRGGBB");
                b.put("accentColor", String.valueOf(color));
            }
            Object site = req.branding().get("websiteUrl");
            if (site != null && !String.valueOf(site).isBlank()) {
                if (!String.valueOf(site).matches("^https?://.+")) throw ApiException.badRequest("websiteUrl must be http(s)");
                b.put("websiteUrl", String.valueOf(site));
            }
            p.setBrandingConfig(b);
        }
    }

    private void replaceComponents(OrgAccess.Context ctx, StatusPage p, List<ComponentRequest> reqs) {
        components.deleteByPage(p.getId());
        components.flush();
        int order = 0;
        for (ComponentRequest r : reqs) {
            monitors.findByIdAndOrganizationId(r.monitorId(), ctx.orgId()).orElseThrow(() -> ApiException.badRequest("Unknown monitor " + r.monitorId()));
            StatusPageComponent c = new StatusPageComponent();
            c.setStatusPageId(p.getId());
            c.setMonitorId(r.monitorId());
            c.setComponentName(r.name().trim());
            c.setComponentDescription(r.description());
            c.setDisplayOrder(order++);
            components.save(c);
        }
    }

    @Transactional
    public PageResponse addComponent(OrgAccess.Context ctx, UUID pageId, ComponentRequest req) {
        StatusPage p = load(ctx.orgId(), pageId);
        monitors.findByIdAndOrganizationId(req.monitorId(), ctx.orgId()).orElseThrow(() -> ApiException.badRequest("Unknown monitor"));
        StatusPageComponent c = new StatusPageComponent();
        c.setStatusPageId(p.getId());
        c.setMonitorId(req.monitorId());
        c.setComponentName(req.name().trim());
        c.setComponentDescription(req.description());
        c.setDisplayOrder(components.findByStatusPageIdOrderByDisplayOrder(p.getId()).size());
        components.save(c);
        evict(p.getSlug());
        return toResponse(p);
    }

    @Transactional
    public void delete(OrgAccess.Context ctx, UUID id) {
        StatusPage p = load(ctx.orgId(), id);
        pages.delete(p);
        evict(p.getSlug());
        audit.record(ctx.orgId(), "status_page.deleted", "status_page", id, Map.of("slug", p.getSlug()));
    }

    // ───────────── Public ─────────────

    private void evict(String slug) {
        try {
            redis.delete("status-page:" + slug);
        } catch (Exception ignored) {
            // cache is best-effort
        }
    }

    @Transactional(readOnly = true)
    public PublicStatus publicStatusByDomain(String domain) {
        StatusPage p = pages.findByCustomDomain(domain.toLowerCase()).filter(StatusPage::isPublic)
                .orElseThrow(() -> ApiException.notFound("Status page"));
        return publicStatus(p.getSlug());
    }

    /** Cached in Redis for 30 seconds: public pages can receive heavy traffic during an outage. */
    @Transactional(readOnly = true)
    public PublicStatus publicStatus(String slug) {
        String key = "status-page:" + slug;
        try {
            String cached = redis.opsForValue().get(key);
            if (cached != null) return mapper.readValue(cached, PublicStatus.class);
        } catch (Exception e) {
            log.debug("Status page cache read failed: {}", e.getMessage());
        }
        PublicStatus s = buildPublic(slug);
        try {
            redis.opsForValue().set(key, mapper.writeValueAsString(s), CACHE_TTL);
        } catch (Exception e) {
            log.debug("Status page cache write failed: {}", e.getMessage());
        }
        return s;
    }

    private PublicStatus buildPublic(String slug) {
        StatusPage p = pages.findBySlug(slug).filter(StatusPage::isPublic).orElseThrow(() -> ApiException.notFound("Status page"));
        List<StatusPageComponent> comps = components.findByStatusPageIdOrderByDisplayOrder(p.getId());
        Map<UUID, String> componentByMonitor = new HashMap<>();
        List<PublicComponent> out = new ArrayList<>();
        String overall = "OPERATIONAL";
        for (StatusPageComponent c : comps) {
            Monitor m = monitors.findById(c.getMonitorId()).orElse(null);
            if (m == null) continue;
            componentByMonitor.put(m.getId(), c.getComponentName());
            List<DailyUptime> daily = analytics.dailyUptime(m, 90);
            double sum = 0;
            int n = 0;
            for (DailyUptime d : daily) if (d.uptimePercentage() != null) { sum += d.uptimePercentage(); n++; }
            String status = publicStatus(m.getCurrentStatus());
            overall = worst(overall, status);
            out.add(new PublicComponent(c.getComponentName(), c.getComponentDescription(), status,
                    n == 0 ? null : Math.round(sum / n * 1000) / 1000.0, daily));
        }
        Set<UUID> monitorIds = componentByMonitor.keySet();
        List<PublicIncident> active = new ArrayList<>();
        List<PublicIncident> recent = new ArrayList<>();
        if (!monitorIds.isEmpty()) {
            List<Incident> incs = jdbc.query("""
                    SELECT id, monitor_id, title, severity, status, started_at, resolved_at FROM incidents
                    WHERE monitor_id = ANY(?) AND (status <> 'RESOLVED' OR resolved_at > now() - interval '14 days')
                    ORDER BY started_at DESC LIMIT 50""", (rs, i) -> {
                Incident x = new Incident();
                x.setId(rs.getObject(1, UUID.class));
                x.setMonitorId(rs.getObject(2, UUID.class));
                x.setTitle(rs.getString(3));
                x.setSeverity(rs.getString(4));
                x.setStatus(rs.getString(5));
                x.setStartedAt(rs.getTimestamp(6).toInstant());
                x.setResolvedAt(rs.getTimestamp(7) == null ? null : rs.getTimestamp(7).toInstant());
                return x;
            }, (Object) monitorIds.toArray(new UUID[0]));
            for (Incident i : incs) {
                String component = componentByMonitor.get(i.getMonitorId());
                List<PublicUpdate> updates = incidentEvents.findByIncidentIdOrderByCreatedAt(i.getId()).stream()
                        .filter(e -> Set.of("CREATED", "ACKNOWLEDGED", "RESOLVED").contains(e.getEventType()))
                        .map(e -> new PublicUpdate(e.getEventType(), publicMessage(e.getEventType(), component), e.getCreatedAt()))
                        .toList();
                // Public titles use the component name, never internal monitor names or error details.
                String title = (i.getTitle().endsWith("slowly") ? "Degraded performance: " : "Service disruption: ") + component;
                PublicIncident pi = new PublicIncident(title, i.getSeverity(), i.getStatus(), component, i.getStartedAt(), i.getResolvedAt(), updates);
                if (Incident.RESOLVED.equals(i.getStatus())) recent.add(pi); else active.add(pi);
            }
        }
        List<PublicMaintenance> maint = new ArrayList<>();
        if (!monitorIds.isEmpty()) {
            jdbc.query("""
                    SELECT DISTINCT w.title, w.description, w.starts_at, w.ends_at FROM maintenance_windows w
                    JOIN maintenance_window_monitors wm ON wm.maintenance_window_id = w.id
                    WHERE wm.monitor_id = ANY(?) AND w.ends_at > now() - interval '1 day' AND w.starts_at < now() + interval '14 days'
                    ORDER BY w.starts_at""", rs -> {
                Instant s = rs.getTimestamp(3).toInstant(), e = rs.getTimestamp(4).toInstant();
                Instant now = Instant.now();
                maint.add(new PublicMaintenance(rs.getString(1), rs.getString(2), s, e,
                        now.isBefore(s) ? "SCHEDULED" : now.isBefore(e) ? "IN_PROGRESS" : "COMPLETED"));
            }, (Object) monitorIds.toArray(new UUID[0]));
        }
        return new PublicStatus(p.getName(), p.getDescription(), p.getAnnouncement(), p.getBrandingConfig(), overall, out,
                active, recent, maint, Instant.now());
    }

    private static String publicMessage(String type, String component) {
        return switch (type) {
            case "CREATED" -> "We are investigating an issue affecting " + component + ".";
            case "ACKNOWLEDGED" -> "The issue has been identified and our team is working on it.";
            case "RESOLVED" -> "This incident has been resolved.";
            default -> "";
        };
    }

    static String publicStatus(MonitorStatus s) {
        return switch (s) {
            case DOWN -> "MAJOR_OUTAGE";
            case DEGRADED -> "DEGRADED_PERFORMANCE";
            case MAINTENANCE -> "UNDER_MAINTENANCE";
            case PAUSED, PENDING, UNKNOWN -> "UNKNOWN";
            default -> "OPERATIONAL";
        };
    }

    static String worst(String a, String b) {
        List<String> order = List.of("OPERATIONAL", "UNKNOWN", "UNDER_MAINTENANCE", "DEGRADED_PERFORMANCE", "MAJOR_OUTAGE");
        return order.indexOf(a) >= order.indexOf(b) ? a : b;
    }
}
