package dev.pulse.admin;

import dev.pulse.auth.AuthRepositories.RefreshTokenRepository;
import dev.pulse.auth.AuthRepositories.UserRepository;
import dev.pulse.auth.CurrentUser;
import dev.pulse.auth.SessionGuard;
import dev.pulse.auth.User;
import dev.pulse.common.ApiException;
import dev.pulse.config.PulseProperties;
import dev.pulse.monitor.MonitorStatus;
import dev.pulse.org.OrgRepositories.OrganizationRepository;
import dev.pulse.org.Organization;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Platform administration for abuse handling. Access is limited to verified users whose email is
 * listed in PLATFORM_ADMIN_EMAILS; every action is written to platform_audit_logs.
 */
@Service
public class AdminService {
    private final PulseProperties props;
    private final UserRepository users;
    private final OrganizationRepository orgs;
    private final RefreshTokenRepository refreshTokens;
    private final SessionGuard sessions;
    private final PlatformControls controls;
    private final JdbcTemplate jdbc;

    public AdminService(PulseProperties props, UserRepository users, OrganizationRepository orgs,
                        RefreshTokenRepository refreshTokens, SessionGuard sessions, PlatformControls controls, JdbcTemplate jdbc) {
        this.props = props;
        this.users = users;
        this.orgs = orgs;
        this.refreshTokens = refreshTokens;
        this.sessions = sessions;
        this.controls = controls;
        this.jdbc = jdbc;
    }

    /** Returns the acting admin, or 404 (the admin surface is not advertised to others). */
    public User requireAdmin() {
        UUID id = CurrentUser.userId();
        User u = users.findById(id).orElseThrow(() -> ApiException.notFound("Resource"));
        if (!u.isEmailVerified() || !props.isPlatformAdmin(u.getEmail())) throw ApiException.notFound("Resource");
        return u;
    }

    private void log(User admin, String action, String type, Object id, String reason) {
        jdbc.update("INSERT INTO platform_audit_logs (admin_email, action, target_type, target_id, reason) VALUES (?, ?, ?, ?, ?)",
                admin.getEmail(), action, type, id == null ? null : id.toString(), reason);
    }

    private static String reason(String r) {
        if (r == null || r.isBlank()) throw ApiException.badRequest("A reason is required");
        return r.length() > 500 ? r.substring(0, 500) : r;
    }

    @Transactional
    public void suspendUser(UUID userId, String why) {
        User admin = requireAdmin();
        if (admin.getId().equals(userId)) throw ApiException.badRequest("You cannot suspend yourself");
        User u = users.findById(userId).orElseThrow(() -> ApiException.notFound("User"));
        u.setSuspendedAt(Instant.now());
        u.setSuspensionReason(reason(why));
        refreshTokens.revokeAllForUser(userId);
        users.flush();
        sessions.revokeAll(userId);
        // Stop monitors in organizations this user solely owns.
        for (Organization o : orgs.findByOwnerId(userId)) suspendOrgInternal(o, "Owner suspended: " + why);
        log(admin, "user.suspended", "user", userId, why);
    }

    @Transactional
    public void unsuspendUser(UUID userId) {
        User admin = requireAdmin();
        User u = users.findById(userId).orElseThrow(() -> ApiException.notFound("User"));
        u.setSuspendedAt(null);
        u.setSuspensionReason(null);
        users.flush();
        sessions.invalidate(userId);
        log(admin, "user.unsuspended", "user", userId, null);
    }

    @Transactional
    public void suspendOrganization(UUID orgId, String why) {
        User admin = requireAdmin();
        Organization o = orgs.findById(orgId).orElseThrow(() -> ApiException.notFound("Organization"));
        suspendOrgInternal(o, reason(why));
        log(admin, "organization.suspended", "organization", orgId, why);
    }

    private void suspendOrgInternal(Organization o, String why) {
        o.setSuspendedAt(Instant.now());
        o.setSuspensionReason(why);
        orgs.save(o);
        jdbc.update("UPDATE monitors SET is_active = false, current_status = ? WHERE organization_id = ?",
                MonitorStatus.PAUSED.name(), o.getId());
    }

    @Transactional
    public void unsuspendOrganization(UUID orgId) {
        User admin = requireAdmin();
        Organization o = orgs.findById(orgId).orElseThrow(() -> ApiException.notFound("Organization"));
        o.setSuspendedAt(null);
        o.setSuspensionReason(null);
        orgs.save(o);
        log(admin, "organization.unsuspended", "organization", orgId, "monitors stay paused until resumed by the organization");
    }

    @Transactional
    public void pauseMonitor(UUID monitorId, String why) {
        User admin = requireAdmin();
        int n = jdbc.update("UPDATE monitors SET is_active = false, current_status = ? WHERE id = ?", MonitorStatus.PAUSED.name(), monitorId);
        if (n == 0) throw ApiException.notFound("Monitor");
        log(admin, "monitor.paused_by_admin", "monitor", monitorId, reason(why));
    }

    @Transactional
    public Map<String, Object> setControl(String key, boolean value, String why) {
        User admin = requireAdmin();
        if (!List.of(PlatformControls.SCHEDULING_PAUSED, PlatformControls.CHECKS_PAUSED).contains(key)) {
            throw ApiException.badRequest("Unknown control " + key);
        }
        controls.set(key, value, admin.getId());
        log(admin, "control." + key + "=" + value, "platform", null, reason(why));
        return controls.snapshot();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> usage() {
        requireAdmin();
        return Map.of(
                "controls", controls.snapshot(),
                "activeMonitors", jdbc.queryForObject("SELECT count(*) FROM monitors WHERE is_active", Long.class),
                "checksLastHour", jdbc.queryForObject("SELECT count(*) FROM health_checks WHERE checked_at > now() - interval '1 hour'", Long.class),
                "topOrganizations", jdbc.queryForList("""
                        SELECT o.id, o.name, o.subscription_plan AS plan, o.suspended_at,
                               (SELECT count(*) FROM monitors m WHERE m.organization_id = o.id AND m.is_active) AS active_monitors,
                               (SELECT count(*) FROM health_checks h WHERE h.organization_id = o.id AND h.checked_at > now() - interval '1 hour') AS checks_last_hour
                        FROM organizations o ORDER BY checks_last_hour DESC, active_monitors DESC LIMIT 20"""),
                "topDestinations", jdbc.queryForList("""
                        SELECT target_host, count(*) AS monitors, count(DISTINCT organization_id) AS organizations,
                               round(sum(3600.0 / interval_seconds)) AS requests_per_hour
                        FROM monitors WHERE is_active AND target_host IS NOT NULL
                        GROUP BY target_host ORDER BY requests_per_hour DESC LIMIT 20"""),
                "recentActions", jdbc.queryForList("SELECT admin_email, action, target_type, target_id, reason, created_at FROM platform_audit_logs ORDER BY created_at DESC LIMIT 20"));
    }
}
