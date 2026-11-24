package dev.pulse.monitor;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.pulse.audit.AuditService;
import dev.pulse.auth.RateLimiter;
import dev.pulse.common.ApiException;
import dev.pulse.common.Crypto;
import dev.pulse.config.PulseProperties;
import dev.pulse.messaging.Messages.CheckTask;
import dev.pulse.messaging.OutboxService;
import dev.pulse.messaging.Queues;
import dev.pulse.monitor.MonitorDtos.*;
import dev.pulse.org.OrgAccess;
import dev.pulse.org.Plan;
import dev.pulse.security.SsrfGuard;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MonitorService {
    public static final Set<Integer> ALLOWED_INTERVALS = Set.of(30, 60, 300, 600, 900, 1800, 3600);
    private static final String MASK = "••••••••";

    private final MonitorRepository repo;
    private final SsrfGuard ssrf;
    private final Crypto crypto;
    private final ObjectMapper mapper;
    private final AuditService audit;
    private final OutboxService outbox;
    private final JdbcTemplate jdbc;
    private final RateLimiter rateLimiter;
    private final PulseProperties props;

    public MonitorService(MonitorRepository repo, SsrfGuard ssrf, Crypto crypto, ObjectMapper mapper, AuditService audit,
                          OutboxService outbox, JdbcTemplate jdbc, RateLimiter rateLimiter, PulseProperties props) {
        this.repo = repo;
        this.ssrf = ssrf;
        this.crypto = crypto;
        this.mapper = mapper;
        this.audit = audit;
        this.outbox = outbox;
        this.jdbc = jdbc;
        this.rateLimiter = rateLimiter;
        this.props = props;
    }

    // ───────────── Mapping ─────────────

    public MonitorResponse toResponse(Monitor m) {
        Map<String, String> headers = new LinkedHashMap<>();
        m.getRequestHeaderNames().forEach(h -> headers.put(h, MASK));
        String heartbeatUrl = m.getMonitorType() == MonitorType.HEARTBEAT
                ? props.publicBaseUrl() + "/api/v1/heartbeat/" + m.getHeartbeatToken() : null;
        return new MonitorResponse(m.getId(), m.getName(), m.getMonitorType(), m.getTargetUrl(), m.getHttpMethod(),
                headers, m.getRequestBody(), m.getExpectedStatusCodes(), m.getResponseAssertions(), m.getIntervalSeconds(),
                m.getTimeoutMs(), m.getFailureThreshold(), m.getRecoveryThreshold(), m.getLatencyThresholdMs(),
                m.isFollowRedirects(), m.getSslExpiryDays(), heartbeatUrl, m.getMonitoringRegion(), m.getTags(), m.getNotificationChannelIds(), m.isTargetAuthorized(),
                m.getCurrentStatus(), m.isActive(), m.getLastCheckedAt(), m.getLastResponseTimeMs(), m.getNextCheckAt(),
                m.getCreatedAt(), m.getUpdatedAt());
    }

    public Map<String, String> decryptHeaders(Monitor m) {
        if (m.getEncryptedSecretConfig() == null) return Map.of();
        try {
            return mapper.readValue(crypto.decrypt(m.getEncryptedSecretConfig()), new TypeReference<LinkedHashMap<String, String>>() {});
        } catch (Exception e) {
            throw new IllegalStateException("Unable to decrypt monitor headers", e);
        }
    }

    // ───────────── Queries ─────────────

    @Transactional(readOnly = true)
    public List<MonitorResponse> list(UUID orgId, String search, MonitorStatus status, String tag) {
        return repo.findByOrganizationIdOrderByName(orgId).stream()
                .filter(m -> search == null || search.isBlank()
                        || m.getName().toLowerCase().contains(search.toLowerCase())
                        || m.getTargetUrl().toLowerCase().contains(search.toLowerCase()))
                .filter(m -> status == null || m.getCurrentStatus() == status)
                .filter(m -> tag == null || tag.isBlank() || m.getTags().contains(tag))
                .map(this::toResponse).toList();
    }

    public Monitor load(UUID orgId, UUID monitorId) {
        return repo.findByIdAndOrganizationId(monitorId, orgId).orElseThrow(() -> ApiException.notFound("Monitor"));
    }

    @Transactional(readOnly = true)
    public List<HealthCheckResponse> healthChecks(UUID orgId, UUID monitorId, Instant before, int limit, Boolean failedOnly,
                                                  int retentionDays) {
        load(orgId, monitorId);
        Instant floor = Instant.now().minus(Duration.ofDays(retentionDays));
        Instant upper = before == null ? Instant.now().plusSeconds(60) : before;
        String sql = """
                SELECT id, checked_at, is_successful, response_time_ms, http_status_code, dns_time_ms, ttfb_ms,
                       response_size_bytes, error_type, sanitized_error_message, monitoring_region, in_maintenance,
                       connection_time_ms, tls_time_ms
                FROM health_checks
                WHERE monitor_id = ? AND organization_id = ? AND checked_at < ? AND checked_at >= ?
                """ + (Boolean.TRUE.equals(failedOnly) ? " AND NOT is_successful " : "") + """
                ORDER BY checked_at DESC LIMIT ?""";
        return jdbc.query(sql, (rs, i) -> new HealthCheckResponse(
                rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant(), rs.getBoolean(3),
                (Integer) rs.getObject(4), (Integer) rs.getObject(5), (Integer) rs.getObject(6),
                (Integer) rs.getObject(13), (Integer) rs.getObject(14), (Integer) rs.getObject(7),
                (Long) rs.getObject(8), rs.getString(9), rs.getString(10), rs.getString(11), rs.getBoolean(12)),
                monitorId, orgId, java.sql.Timestamp.from(upper), java.sql.Timestamp.from(floor), Math.min(Math.max(limit, 1), 500));
    }

    // Serialize monitor creation across tenants, including concurrent requests on different API replicas.
    @org.springframework.beans.factory.annotation.Value("${pulse.monitoring.global-monitor-limit:1000}")
    private int globalMonitorLimit = 1000;

    private void enforceCreationCapacity() {
        jdbc.query("SELECT pg_advisory_xact_lock(7620192401)", (org.springframework.jdbc.core.ResultSetExtractor<Void>) rs -> { rs.next(); return null; });
        if (repo.count() >= globalMonitorLimit) {
            throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "monitor_capacity", "Monitoring capacity reached; try again later");
        }
    }

    // ───────────── Commands ─────────────

    @Transactional
    public MonitorResponse create(OrgAccess.Context ctx, MonitorRequest req) {
        enforceCreationCapacity();
        Plan plan = ctx.org().getPlan();
        if (repo.countByOrganizationId(ctx.orgId()) >= plan.maxMonitors) {
            throw ApiException.planLimit("Your " + plan + " plan allows up to " + plan.maxMonitors + " monitors");
        }
        if (req.name() == null || req.intervalSeconds() == null) throw ApiException.badRequest("name and intervalSeconds are required");
        Monitor m = new Monitor();
        m.setOrganizationId(ctx.orgId());
        m.setCreatedBy(ctx.userId());
        m.setMonitorType(req.monitorType() == null ? MonitorType.HTTP : req.monitorType());
        m.setMonitoringRegion(props.region());
        if (m.getMonitorType() == MonitorType.HEARTBEAT) {
            m.setHeartbeatToken(Crypto.randomToken(24));
            m.setTargetUrl("heartbeat");
        } else if (req.targetUrl() == null) {
            throw ApiException.badRequest("targetUrl is required");
        }
        apply(m, req, plan);
        enforcePlatformQuotas(ctx, m, true);
        m.setNextCheckAt(m.getMonitorType() == MonitorType.HEARTBEAT
                ? Instant.now().plusSeconds(m.getIntervalSeconds()) : Instant.now());
        repo.save(m);
        audit.record(ctx.orgId(), "monitor.created", "monitor", m.getId(), Map.of("name", m.getName(), "type", m.getMonitorType().name()));
        outbox.uiEvent(ctx.orgId(), "MONITOR_CREATED", Map.of("monitorId", m.getId()));
        return toResponse(m);
    }

    @Transactional
    public MonitorResponse update(OrgAccess.Context ctx, UUID monitorId, MonitorRequest req) {
        Monitor m = load(ctx.orgId(), monitorId);
        if (req.monitorType() != null && req.monitorType() != m.getMonitorType()) {
            throw ApiException.badRequest("Monitor type cannot be changed; create a new monitor instead");
        }
        int oldInterval = m.getIntervalSeconds();
        String oldHost = m.getTargetHost();
        apply(m, req, ctx.org().getPlan());
        if (m.getTargetHost() != null && !m.getTargetHost().equals(oldHost)) enforcePlatformQuotas(ctx, m, false);
        if (oldInterval != m.getIntervalSeconds() && m.isActive() && m.getMonitorType() != MonitorType.HEARTBEAT) {
            m.setNextCheckAt(Instant.now());
        }
        m.setUpdatedAt(Instant.now());
        audit.record(ctx.orgId(), "monitor.updated", "monitor", m.getId(), Map.of("name", m.getName()));
        outbox.uiEvent(ctx.orgId(), "MONITOR_UPDATED", Map.of("monitorId", m.getId()));
        return toResponse(m);
    }

    private void apply(Monitor m, MonitorRequest r, Plan plan) {
        if (r.name() != null) m.setName(r.name().trim());
        if (r.httpMethod() != null) m.setHttpMethod(r.httpMethod());
        if (r.targetAuthorized() != null) m.setTargetAuthorized(r.targetAuthorized());
        if (r.targetUrl() != null && m.getMonitorType() != MonitorType.HEARTBEAT) {
            m.setTargetUrl(validateTarget(m.getMonitorType(), r.targetUrl()));
            m.setTargetHost(hostOf(m.getMonitorType(), m.getTargetUrl()));
        }
        if (r.requestBody() != null) m.setRequestBody(r.requestBody().isEmpty() ? null : r.requestBody());
        if (r.expectedStatusCodes() != null) {
            if (r.expectedStatusCodes().isEmpty()) throw ApiException.badRequest("expectedStatusCodes cannot be empty");
            m.setExpectedStatusCodes(new ArrayList<>(new TreeSet<>(r.expectedStatusCodes())));
        }
        if (r.responseAssertions() != null) m.setResponseAssertions(new ArrayList<>(r.responseAssertions()));
        if (r.intervalSeconds() != null) {
            if (!ALLOWED_INTERVALS.contains(r.intervalSeconds())) {
                throw ApiException.badRequest("intervalSeconds must be one of " + new TreeSet<>(ALLOWED_INTERVALS));
            }
            if (r.intervalSeconds() < plan.minIntervalSeconds) {
                throw ApiException.planLimit("Your " + plan + " plan's minimum interval is " + plan.minIntervalSeconds + "s");
            }
            m.setIntervalSeconds(r.intervalSeconds());
        }
        if (r.timeoutMs() != null) m.setTimeoutMs(r.timeoutMs());
        if (m.getTimeoutMs() >= m.getIntervalSeconds() * 1000) throw ApiException.badRequest("timeoutMs must be shorter than the interval");
        if (r.failureThreshold() != null) m.setFailureThreshold(r.failureThreshold());
        if (r.recoveryThreshold() != null) m.setRecoveryThreshold(r.recoveryThreshold());
        if (r.latencyThresholdMs() != null) m.setLatencyThresholdMs(r.latencyThresholdMs() <= 0 ? null : r.latencyThresholdMs());
        if (r.followRedirects() != null) m.setFollowRedirects(r.followRedirects());
        if (r.sslExpiryDays() != null) m.setSslExpiryDays(r.sslExpiryDays());
        if (r.tags() != null) m.setTags(new ArrayList<>(new LinkedHashSet<>(r.tags().stream().map(String::trim).filter(t -> !t.isEmpty()).toList())));
        if (r.requestHeaders() != null) applyHeaders(m, r.requestHeaders());
        if (r.notificationChannelIds() != null) m.setNotificationChannelIds(new ArrayList<>(new LinkedHashSet<>(r.notificationChannelIds())));

        boolean httpLike = Set.of(MonitorType.HTTP, MonitorType.KEYWORD, MonitorType.JSON).contains(m.getMonitorType());
        if (httpLike && !Set.of("GET", "HEAD").contains(m.getHttpMethod()) && !m.isTargetAuthorized()) {
            throw ApiException.badRequest("Methods that can modify data (" + m.getHttpMethod()
                    + ") require targetAuthorized=true, confirming you are authorized to send these requests to the target");
        }
        if (m.getMonitorType() == MonitorType.KEYWORD && m.getResponseAssertions().stream()
                .noneMatch(a -> a.type() == Assertion.Type.BODY_CONTAINS || a.type() == Assertion.Type.BODY_NOT_CONTAINS)) {
            throw ApiException.badRequest("Keyword monitors need at least one BODY_CONTAINS or BODY_NOT_CONTAINS assertion");
        }
        if (m.getMonitorType() == MonitorType.JSON && m.getResponseAssertions().stream()
                .noneMatch(a -> a.type().name().startsWith("JSON_"))) {
            throw ApiException.badRequest("JSON monitors need at least one JSON_PATH assertion");
        }
        for (Assertion a : m.getResponseAssertions()) {
            if (a.type().name().startsWith("JSON_") || a.type() == Assertion.Type.HEADER_CONTAINS) {
                if (a.path() == null || a.path().isBlank()) throw ApiException.badRequest(a.type() + " requires a path");
            } else if (a.value() == null || a.value().isEmpty()) {
                throw ApiException.badRequest(a.type() + " requires a value");
            }
        }
    }

    private void applyHeaders(Monitor m, Map<String, String> requested) {
        Map<String, String> existing = decryptHeaders(m);
        Map<String, String> merged = new LinkedHashMap<>();
        for (var e : requested.entrySet()) {
            String name = e.getKey().trim();
            if (!name.matches("[A-Za-z0-9-]{1,100}")) throw ApiException.badRequest("Invalid header name: " + name);
            if (Set.of("host", "content-length", "transfer-encoding", "connection").contains(name.toLowerCase())) {
                throw ApiException.badRequest("Header " + name + " cannot be set");
            }
            String value = MASK.equals(e.getValue()) ? existing.get(name) : e.getValue();
            if (value == null || value.contains("\r") || value.contains("\n")) throw ApiException.badRequest("Invalid value for header " + name);
            merged.put(name, value);
        }
        try {
            m.setEncryptedSecretConfig(merged.isEmpty() ? null : crypto.encrypt(mapper.writeValueAsString(merged)));
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
        m.setRequestHeaderNames(new ArrayList<>(merged.keySet()));
    }

    /** Normalizes and SSRF-validates a target for its monitor type. */
    String validateTarget(MonitorType type, String raw) {
        String t = raw.trim();
        try {
            switch (type) {
                case HTTP, KEYWORD, JSON -> {
                    return ssrf.validateUrl(t).toString();
                }
                case SSL -> {
                    URI u = URI.create(t.contains("://") ? t : "https://" + t);
                    if (!"https".equalsIgnoreCase(u.getScheme())) throw new IllegalArgumentException("SSL monitors need an https URL or hostname");
                    int port = u.getPort() == -1 ? 443 : u.getPort();
                    if (port < 1 || port > 65535 || SsrfGuard.TCP_BLOCKED_PORTS.contains(port)) throw new IllegalArgumentException("Port is not allowed");
                    ssrf.validateHostName(u.getHost());
                    return "https://" + u.getHost() + (port == 443 ? "" : ":" + port);
                }
                case TCP -> {
                    URI u = URI.create(t.startsWith("tcp://") ? t : "tcp://" + t);
                    if (u.getHost() == null || u.getPort() < 1 || u.getPort() > 65535) throw new IllegalArgumentException("TCP target must be host:port");
                    if (SsrfGuard.TCP_BLOCKED_PORTS.contains(u.getPort())) throw new IllegalArgumentException("Port " + u.getPort() + " is not allowed");
                    ssrf.validateHostName(u.getHost());
                    return "tcp://" + u.getHost() + ":" + u.getPort();
                }
                case DNS -> {
                    String host = t.replaceFirst("^dns://", "");
                    if (!host.matches("[A-Za-z0-9.-]{1,253}")) throw new IllegalArgumentException("DNS target must be a hostname");
                    ssrf.validateHostName(host);
                    return host.toLowerCase(Locale.ROOT);
                }
                default -> throw new IllegalArgumentException("Unsupported monitor type");
            }
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        }
    }

    /** Lower-cased destination host for quotas and abuse reporting (null for heartbeat monitors). */
    static String hostOf(MonitorType type, String normalizedTarget) {
        if (type == MonitorType.HEARTBEAT) return null;
        if (type == MonitorType.DNS) return normalizedTarget.toLowerCase();
        String h = URI.create(normalizedTarget).getHost();
        return h == null ? null : h.toLowerCase().replaceAll("^\\[|\\]$", "");
    }

    /**
     * Platform-wide abuse limits on top of plan limits: monitors per user (across organizations),
     * total active monitors, and monitors per destination host per organization (prevents using
     * Pulse to multiply traffic at a third party).
     */
    void enforcePlatformQuotas(OrgAccess.Context ctx, Monitor m, boolean creating) {
        var abuse = props.abuse();
        if (creating && ctx.userId() != null) {
            Long mine = jdbc.queryForObject("SELECT count(*) FROM monitors WHERE created_by = ?", Long.class, ctx.userId());
            if (mine != null && mine >= abuse.maxMonitorsPerUser()) {
                throw ApiException.planLimit("You have reached the limit of " + abuse.maxMonitorsPerUser() + " monitors per user");
            }
        }
        if (creating) {
            Long active = jdbc.queryForObject("SELECT count(*) FROM monitors WHERE is_active", Long.class);
            if (active != null && active >= abuse.maxActiveMonitorsGlobal()) {
                throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "capacity",
                        "Pulse is at monitoring capacity; please try again later");
            }
        }
        if (m.getTargetHost() != null) {
            Long sameHost = jdbc.queryForObject("SELECT count(*) FROM monitors WHERE organization_id = ? AND target_host = ? AND id IS DISTINCT FROM ?::uuid",
                    Long.class, ctx.orgId(), m.getTargetHost(), m.getId());
            if (sameHost != null && sameHost >= abuse.maxMonitorsPerDestinationPerOrg()) {
                throw ApiException.planLimit("At most " + abuse.maxMonitorsPerDestinationPerOrg() + " monitors may target the same host ("
                        + m.getTargetHost() + ")");
            }
        }
    }

    @Transactional
    public void delete(OrgAccess.Context ctx, UUID monitorId) {
        Monitor m = load(ctx.orgId(), monitorId);
        repo.delete(m);
        audit.record(ctx.orgId(), "monitor.deleted", "monitor", m.getId(), Map.of("name", m.getName()));
        outbox.uiEvent(ctx.orgId(), "MONITOR_DELETED", Map.of("monitorId", m.getId()));
    }

    @Transactional
    public MonitorResponse pause(OrgAccess.Context ctx, UUID monitorId) {
        Monitor m = load(ctx.orgId(), monitorId);
        m.setActive(false);
        m.setCurrentStatus(MonitorStatus.PAUSED);
        m.setUpdatedAt(Instant.now());
        audit.record(ctx.orgId(), "monitor.paused", "monitor", m.getId(), Map.of());
        outbox.uiEvent(ctx.orgId(), "MONITOR_PAUSED", Map.of("monitorId", m.getId()));
        return toResponse(m);
    }

    @Transactional
    public MonitorResponse resume(OrgAccess.Context ctx, UUID monitorId) {
        Monitor m = load(ctx.orgId(), monitorId);
        if (!m.isActive()) {
            if (repo.countByOrganizationId(ctx.orgId()) > ctx.org().getPlan().maxMonitors) {
                throw ApiException.planLimit("Monitor limit exceeded for your plan");
            }
            Long active = jdbc.queryForObject("SELECT count(*) FROM monitors WHERE is_active", Long.class);
            if (active != null && active >= props.abuse().maxActiveMonitorsGlobal()) {
                throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "capacity",
                        "Pulse is at monitoring capacity; please try again later");
            }
            m.setActive(true);
            m.setCurrentStatus(MonitorStatus.PENDING);
            m.setConsecutiveFailures(0);
            m.setConsecutiveSuccesses(0);
            m.setConsecutiveSlow(0);
            m.setNextCheckAt(m.getMonitorType() == MonitorType.HEARTBEAT ? Instant.now().plusSeconds(m.getIntervalSeconds()) : Instant.now());
            if (m.getMonitorType() == MonitorType.HEARTBEAT) m.setLastHeartbeatAt(null);
            m.setUpdatedAt(Instant.now());
            audit.record(ctx.orgId(), "monitor.resumed", "monitor", m.getId(), Map.of());
            outbox.uiEvent(ctx.orgId(), "MONITOR_RESUMED", Map.of("monitorId", m.getId()));
        }
        return toResponse(m);
    }

    @Transactional
    public MonitorResponse duplicate(OrgAccess.Context ctx, UUID monitorId) {
        enforceCreationCapacity();
        Monitor src = load(ctx.orgId(), monitorId);
        Plan plan = ctx.org().getPlan();
        if (repo.countByOrganizationId(ctx.orgId()) >= plan.maxMonitors) throw ApiException.planLimit("Monitor limit reached");
        Monitor m = new Monitor();
        m.setOrganizationId(ctx.orgId());
        m.setCreatedBy(ctx.userId());
        m.setName((src.getName() + " (copy)").substring(0, Math.min(120, src.getName().length() + 7)));
        m.setTargetUrl(src.getTargetUrl());
        m.setTargetHost(src.getTargetHost());
        m.setMonitorType(src.getMonitorType());
        m.setHttpMethod(src.getHttpMethod());
        m.setRequestHeaderNames(new ArrayList<>(src.getRequestHeaderNames()));
        m.setEncryptedSecretConfig(src.getEncryptedSecretConfig());
        m.setRequestBody(src.getRequestBody());
        m.setExpectedStatusCodes(new ArrayList<>(src.getExpectedStatusCodes()));
        m.setResponseAssertions(new ArrayList<>(src.getResponseAssertions()));
        m.setIntervalSeconds(src.getIntervalSeconds());
        m.setTimeoutMs(src.getTimeoutMs());
        m.setFailureThreshold(src.getFailureThreshold());
        m.setRecoveryThreshold(src.getRecoveryThreshold());
        m.setLatencyThresholdMs(src.getLatencyThresholdMs());
        m.setFollowRedirects(src.isFollowRedirects());
        m.setSslExpiryDays(src.getSslExpiryDays());
        m.setTargetAuthorized(src.isTargetAuthorized());
        m.setMonitoringRegion(src.getMonitoringRegion());
        m.setTags(new ArrayList<>(src.getTags()));
        m.setNotificationChannelIds(new ArrayList<>(src.getNotificationChannelIds()));
        if (m.getMonitorType() == MonitorType.HEARTBEAT) m.setHeartbeatToken(Crypto.randomToken(24));
        enforcePlatformQuotas(ctx, m, true);
        m.setNextCheckAt(m.getMonitorType() == MonitorType.HEARTBEAT ? Instant.now().plusSeconds(m.getIntervalSeconds()) : Instant.now());
        repo.save(m);
        audit.record(ctx.orgId(), "monitor.created", "monitor", m.getId(), Map.of("duplicatedFrom", src.getId().toString()));
        return toResponse(m);
    }

    /** Immediate check: a manual execution row plus an outbox message, in one transaction. */
    @Transactional
    public CheckQueuedResponse checkNow(OrgAccess.Context ctx, UUID monitorId) {
        Monitor m = load(ctx.orgId(), monitorId);
        if (m.getMonitorType() == MonitorType.HEARTBEAT) throw ApiException.badRequest("Heartbeat monitors are passive");
        if (!rateLimiter.tryAcquire("check-now:" + monitorId, 1, Duration.ofSeconds(10))) throw ApiException.tooManyRequests();
        Instant at = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        UUID executionId = jdbc.queryForObject("""
                INSERT INTO monitor_executions (monitor_id, scheduled_at, manual) VALUES (?, ?, true)
                ON CONFLICT (monitor_id, scheduled_at) DO UPDATE SET manual = true RETURNING id""",
                UUID.class, m.getId(), java.sql.Timestamp.from(at));
        outbox.enqueue(Queues.EXCHANGE, Queues.RK_EXECUTION, "HEALTH_CHECK_REQUESTED",
                new CheckTask(executionId, m.getId(), m.getOrganizationId(), at, 1, true));
        return new CheckQueuedResponse(executionId, at);
    }

    /** Heartbeat ping from a user's cron job. Unauthenticated; the token is the credential. */
    @Transactional
    public boolean heartbeat(String token) {
        if (token == null || token.length() > 128) return false;
        if (!rateLimiter.tryAcquire("heartbeat-global", 6000, Duration.ofMinutes(1))) throw ApiException.tooManyRequests();
        return repo.findByHeartbeatToken(token).map(m -> {
            if (!rateLimiter.tryAcquire("heartbeat:" + m.getId(), 60, Duration.ofMinutes(1))) throw ApiException.tooManyRequests();
            m.setLastHeartbeatAt(Instant.now());
            return true;
        }).orElse(false);
    }
}
