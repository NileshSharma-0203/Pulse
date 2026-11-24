package dev.pulse.statuspage;

import dev.pulse.auth.MailService;
import dev.pulse.auth.RateLimiter;
import dev.pulse.common.ApiException;
import dev.pulse.common.Crypto;
import dev.pulse.config.PulseProperties;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Status page email subscriptions with double opt-in. Abuse controls: confirmation required
 * before any notification is sent, responses never reveal whether an address is subscribed,
 * per-IP and per-page subscribe rate limits, a cap on subscribers per page, and a per-subscriber
 * daily email cap.
 */
@Service
public class StatusSubscriptionService {
    private static final Logger log = LoggerFactory.getLogger(StatusSubscriptionService.class);
    static final int MAX_SUBSCRIBERS_PER_PAGE = 10_000;
    static final int MAX_EMAILS_PER_SUBSCRIBER_PER_DAY = 20;
    static final int MAX_ATTEMPTS = 5;

    public record Preferences(String email, String statusPageName, String statusPageSlug, boolean notifyIncidents,
                              boolean notifyMaintenance, boolean confirmed, boolean unsubscribed) {}

    private final JdbcTemplate jdbc;
    private final Crypto crypto;
    private final MailService mail;
    private final RateLimiter rateLimiter;
    private final PulseProperties props;

    public StatusSubscriptionService(JdbcTemplate jdbc, Crypto crypto, MailService mail, RateLimiter rateLimiter, PulseProperties props) {
        this.jdbc = jdbc;
        this.crypto = crypto;
        this.mail = mail;
        this.rateLimiter = rateLimiter;
        this.props = props;
    }

    @Transactional
    public void subscribe(String slug, String rawEmail, String ip) {
        String email = rawEmail == null ? "" : rawEmail.trim().toLowerCase();
        if (!email.matches("^[^@\\s]{1,64}@[^@\\s]+\\.[^@\\s]{2,}$") || email.length() > 320) throw ApiException.badRequest("Enter a valid email address");
        if (!rateLimiter.tryAcquire("sub-ip:" + ip, 5, Duration.ofMinutes(10))) throw ApiException.tooManyRequests();
        var page = jdbc.queryForList("SELECT id, name FROM status_pages WHERE slug = ? AND is_public", slug);
        if (page.isEmpty()) throw ApiException.notFound("Status page");
        UUID pageId = (UUID) page.get(0).get("id");
        String pageName = (String) page.get(0).get("name");
        if (!rateLimiter.tryAcquire("sub-page:" + pageId, 200, Duration.ofHours(1))) throw ApiException.tooManyRequests();
        Long count = jdbc.queryForObject("SELECT count(*) FROM status_page_subscribers WHERE status_page_id = ?", Long.class, pageId);
        var existing = jdbc.queryForList("SELECT id, confirmed_at, unsubscribed_at FROM status_page_subscribers WHERE status_page_id = ? AND email = ?", pageId, email);
        if (existing.isEmpty() && count != null && count >= MAX_SUBSCRIBERS_PER_PAGE) {
            log.warn("Status page {} reached its subscriber cap", pageId);
            return; // same response as success: no information leak
        }
        boolean active = !existing.isEmpty() && existing.get(0).get("confirmed_at") != null && existing.get(0).get("unsubscribed_at") == null;
        if (active) return; // already subscribed: say nothing, send nothing
        String confirm = Crypto.randomToken(32);
        String manage = Crypto.randomToken(32);
        if (existing.isEmpty()) {
            jdbc.update("""
                    INSERT INTO status_page_subscribers (status_page_id, email, confirm_token_hash, manage_token_hash, manage_token_encrypted)
                    VALUES (?, ?, ?, ?, ?)""", pageId, email, Crypto.sha256Hex(confirm), Crypto.sha256Hex(manage), crypto.encrypt(manage));
        } else {
            jdbc.update("""
                    UPDATE status_page_subscribers SET confirm_token_hash = ?, manage_token_hash = ?, manage_token_encrypted = ?,
                      confirmed_at = NULL, unsubscribed_at = NULL WHERE id = ?""",
                    Crypto.sha256Hex(confirm), Crypto.sha256Hex(manage), crypto.encrypt(manage), existing.get(0).get("id"));
        }
        mail.sendQuietly(email, "Confirm your subscription to " + pageName + " status",
                "Someone (hopefully you) asked to receive status updates for " + pageName + ".\n\nConfirm: "
                        + props.publicBaseUrl() + "/status/" + slug + "/subscription?confirm=" + confirm
                        + "\n\nIf you didn't request this, ignore this email - you won't be subscribed.");
    }

    @Transactional
    public Preferences confirm(String token) {
        var rows = jdbc.queryForList("SELECT id FROM status_page_subscribers WHERE confirm_token_hash = ? AND unsubscribed_at IS NULL", Crypto.sha256Hex(token));
        if (rows.isEmpty()) throw ApiException.notFound("Subscription");
        UUID id = (UUID) rows.get(0).get("id");
        jdbc.update("UPDATE status_page_subscribers SET confirmed_at = COALESCE(confirmed_at, now()), confirm_token_hash = NULL WHERE id = ?", id);
        return byId(id);
    }

    private UUID idForManage(String token) {
        var rows = jdbc.queryForList("SELECT id FROM status_page_subscribers WHERE manage_token_hash = ?", Crypto.sha256Hex(token));
        if (rows.isEmpty()) throw ApiException.notFound("Subscription");
        return (UUID) rows.get(0).get("id");
    }

    private Preferences byId(UUID id) {
        return jdbc.queryForObject("""
                SELECT s.email, p.name, p.slug, s.notify_incidents, s.notify_maintenance, s.confirmed_at IS NOT NULL, s.unsubscribed_at IS NOT NULL
                FROM status_page_subscribers s JOIN status_pages p ON p.id = s.status_page_id WHERE s.id = ?""",
                (rs, i) -> new Preferences(mask(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getBoolean(5),
                        rs.getBoolean(6), rs.getBoolean(7)), id);
    }

    static String mask(String email) {
        int at = email.indexOf('@');
        return at <= 1 ? "***" + email.substring(Math.max(at, 0)) : email.charAt(0) + "***" + email.substring(at);
    }

    @Transactional(readOnly = true)
    public Preferences preferences(String manageToken) {
        return byId(idForManage(manageToken));
    }

    @Transactional
    public Preferences update(String manageToken, Boolean incidents, Boolean maintenance) {
        UUID id = idForManage(manageToken);
        if (incidents != null) jdbc.update("UPDATE status_page_subscribers SET notify_incidents = ? WHERE id = ?", incidents, id);
        if (maintenance != null) jdbc.update("UPDATE status_page_subscribers SET notify_maintenance = ? WHERE id = ?", maintenance, id);
        return byId(id);
    }

    @Transactional
    public Preferences unsubscribe(String manageToken) {
        UUID id = idForManage(manageToken);
        jdbc.update("UPDATE status_page_subscribers SET unsubscribed_at = COALESCE(unsubscribed_at, now()) WHERE id = ?", id);
        return byId(id);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> stats(UUID orgId, UUID pageId) {
        return jdbc.queryForMap("""
                SELECT count(*) FILTER (WHERE s.confirmed_at IS NOT NULL AND s.unsubscribed_at IS NULL) AS active,
                       count(*) FILTER (WHERE s.confirmed_at IS NULL AND s.unsubscribed_at IS NULL) AS pending,
                       count(*) FILTER (WHERE s.unsubscribed_at IS NOT NULL) AS unsubscribed
                FROM status_pages p LEFT JOIN status_page_subscribers s ON s.status_page_id = p.id
                WHERE p.id = ? AND p.organization_id = ?""", pageId, orgId);
    }

    // ───────────── Fan-out (called inside the incident transaction) ─────────────

    /**
     * Queues an email for every confirmed subscriber of every public page that shows this monitor.
     * Idempotent per (subscriber, key).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int enqueueForMonitor(UUID monitorId, UUID incidentId, String eventType, String dedupeKey, boolean maintenance) {
        return jdbc.update("""
                INSERT INTO status_subscriber_deliveries (subscriber_id, incident_id, event_type, idempotency_key)
                SELECT DISTINCT s.id, ?::uuid, ?, s.id || ':' || ?
                FROM status_page_components c
                JOIN status_pages p ON p.id = c.status_page_id AND p.is_public
                JOIN status_page_subscribers s ON s.status_page_id = p.id
                WHERE c.monitor_id = ? AND s.confirmed_at IS NOT NULL AND s.unsubscribed_at IS NULL
                  AND (CASE WHEN ? THEN s.notify_maintenance ELSE s.notify_incidents END)
                ON CONFLICT (idempotency_key) DO NOTHING""", incidentId, eventType, dedupeKey, monitorId, maintenance);
    }

    // ───────────── Delivery ─────────────

    record Pending(UUID id, UUID subscriberId, String email, String eventType, UUID incidentId, String pageName, String slug,
                   byte[] manageTokenEncrypted, int attempts) {}

    /** Sends up to {@code batch} pending emails. Called by the notifier role on a schedule. */
    @Transactional
    public int deliverBatch(int batch) {
        List<Pending> rows = jdbc.query("""
                SELECT d.id, s.id, s.email, d.event_type, d.incident_id, p.name, p.slug, s.manage_token_encrypted, d.attempt_count
                FROM status_subscriber_deliveries d
                JOIN status_page_subscribers s ON s.id = d.subscriber_id
                JOIN status_pages p ON p.id = s.status_page_id
                WHERE d.delivery_status IN ('PENDING', 'RETRYING')
                  AND (d.delivery_status = 'PENDING' OR d.created_at < now() - (d.attempt_count * interval '1 minute'))
                ORDER BY d.created_at LIMIT ? FOR UPDATE OF d SKIP LOCKED""",
                (rs, i) -> new Pending(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                        rs.getObject(5, UUID.class), rs.getString(6), rs.getString(7), rs.getBytes(8), rs.getInt(9)), batch);
        for (Pending p : rows) {
            if (!rateLimiter.tryAcquire("sub-mail:" + p.subscriberId(), MAX_EMAILS_PER_SUBSCRIBER_PER_DAY, Duration.ofDays(1))) {
                jdbc.update("UPDATE status_subscriber_deliveries SET delivery_status = 'SUPPRESSED', last_error = 'daily cap' WHERE id = ?", p.id());
                continue;
            }
            String manageUrl = props.publicBaseUrl() + "/status/" + p.slug() + "/subscription?manage=" + crypto.decrypt(p.manageTokenEncrypted());
            String subject = switch (p.eventType()) {
                case "INCIDENT_CREATED" -> "[" + p.pageName() + "] Service disruption";
                case "INCIDENT_RESOLVED" -> "[" + p.pageName() + "] Resolved";
                case "MAINTENANCE_STARTED" -> "[" + p.pageName() + "] Scheduled maintenance in progress";
                default -> "[" + p.pageName() + "] Status update";
            };
            String body = switch (p.eventType()) {
                case "INCIDENT_CREATED" -> "We are investigating an issue affecting " + p.pageName() + ".";
                case "INCIDENT_RESOLVED" -> "The issue affecting " + p.pageName() + " has been resolved.";
                case "MAINTENANCE_STARTED" -> "Scheduled maintenance for " + p.pageName() + " has started.";
                default -> "There is a status update for " + p.pageName() + ".";
            } + "\n\nCurrent status: " + props.publicBaseUrl() + "/status/" + p.slug()
                    + "\n\nManage or unsubscribe: " + manageUrl + "\n";
            try {
                mail.send(p.email(), subject, body);
                jdbc.update("UPDATE status_subscriber_deliveries SET delivery_status = 'DELIVERED', delivered_at = now(), attempt_count = attempt_count + 1 WHERE id = ?", p.id());
            } catch (Exception e) {
                String err = e.getClass().getSimpleName();
                jdbc.update("UPDATE status_subscriber_deliveries SET delivery_status = ?, attempt_count = attempt_count + 1, last_error = ? WHERE id = ?",
                        p.attempts() + 1 >= MAX_ATTEMPTS ? "FAILED" : "RETRYING", err, p.id());
            }
        }
        return rows.size();
    }
}
