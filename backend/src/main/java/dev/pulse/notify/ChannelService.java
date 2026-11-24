package dev.pulse.notify;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.pulse.audit.AuditService;
import dev.pulse.common.ApiException;
import dev.pulse.common.Crypto;
import dev.pulse.common.PageResponse;
import dev.pulse.org.OrgAccess;
import dev.pulse.security.SsrfGuard;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChannelService {
    public interface ChannelRepository extends JpaRepository<NotificationChannel, UUID> {
        List<NotificationChannel> findByOrganizationIdOrderByCreatedAt(UUID orgId);
        Optional<NotificationChannel> findByIdAndOrganizationId(UUID id, UUID orgId);
    }

    /** config keys: EMAIL {recipients: [..]}, SLACK/DISCORD {webhookUrl}, WEBHOOK {url, secret?}. */
    public record ChannelRequest(String channelType, @Size(min = 1, max = 120) String channelName,
                                 Map<String, Object> config, Boolean active) {}

    public record ChannelResponse(UUID id, String channelType, String channelName, String configPreview, boolean active,
                                  Instant createdAt, Instant updatedAt) {}

    public record DeliveryResponse(UUID id, UUID incidentId, UUID channelId, String channelName, String channelType,
                                   String eventType, String status, int attemptCount, Instant lastAttemptAt,
                                   Instant deliveredAt, String error, Instant createdAt) {}

    public record InAppNotification(UUID id, String title, String body, UUID incidentId, Instant createdAt) {}

    private final ChannelRepository repo;
    private final Crypto crypto;
    private final ObjectMapper mapper;
    private final SsrfGuard guard;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final NotificationPlanner planner;

    public ChannelService(ChannelRepository repo, Crypto crypto, ObjectMapper mapper, SsrfGuard guard, AuditService audit,
                          JdbcTemplate jdbc, NotificationPlanner planner) {
        this.repo = repo;
        this.crypto = crypto;
        this.mapper = mapper;
        this.guard = guard;
        this.audit = audit;
        this.jdbc = jdbc;
        this.planner = planner;
    }

    static ChannelResponse toResponse(NotificationChannel c) {
        return new ChannelResponse(c.getId(), c.getChannelType(), c.getChannelName(), c.getConfigPreview(), c.isActive(),
                c.getCreatedAt(), c.getUpdatedAt());
    }

    @Transactional(readOnly = true)
    public List<ChannelResponse> list(UUID orgId) {
        return repo.findByOrganizationIdOrderByCreatedAt(orgId).stream().map(ChannelService::toResponse).toList();
    }

    @Transactional
    public ChannelResponse create(OrgAccess.Context ctx, ChannelRequest req) {
        if (req.channelType() == null || req.channelName() == null || req.config() == null) {
            throw ApiException.badRequest("channelType, channelName and config are required");
        }
        String type = req.channelType().toUpperCase();
        if (!ctx.org().getPlan().channelTypes.contains(type)) {
            throw ApiException.planLimit(type + " notifications are not available on the " + ctx.org().getPlan() + " plan");
        }
        NotificationChannel c = new NotificationChannel();
        c.setOrganizationId(ctx.orgId());
        c.setChannelType(type);
        c.setChannelName(req.channelName().trim());
        applyConfig(c, req.config());
        if (req.active() != null) c.setActive(req.active());
        repo.save(c);
        audit.record(ctx.orgId(), "notification_channel.created", "notification_channel", c.getId(), Map.of("type", type, "name", c.getChannelName()));
        return toResponse(c);
    }

    @Transactional
    public ChannelResponse update(OrgAccess.Context ctx, UUID id, ChannelRequest req) {
        NotificationChannel c = repo.findByIdAndOrganizationId(id, ctx.orgId()).orElseThrow(() -> ApiException.notFound("Channel"));
        if (req.channelName() != null) c.setChannelName(req.channelName().trim());
        if (req.config() != null) applyConfig(c, req.config());
        if (req.active() != null) c.setActive(req.active());
        c.setUpdatedAt(Instant.now());
        audit.record(ctx.orgId(), "notification_channel.updated", "notification_channel", c.getId(), Map.of("name", c.getChannelName()));
        return toResponse(c);
    }

    @Transactional
    public void delete(OrgAccess.Context ctx, UUID id) {
        NotificationChannel c = repo.findByIdAndOrganizationId(id, ctx.orgId()).orElseThrow(() -> ApiException.notFound("Channel"));
        repo.delete(c);
        audit.record(ctx.orgId(), "notification_channel.deleted", "notification_channel", id, Map.of("name", c.getChannelName()));
    }

    @Transactional
    public void test(OrgAccess.Context ctx, UUID id) {
        NotificationChannel c = repo.findByIdAndOrganizationId(id, ctx.orgId()).orElseThrow(() -> ApiException.notFound("Channel"));
        // Route through the normal pipeline so the test exercises queueing, retries and delivery history.
        String key = "test:" + UUID.randomUUID() + ":" + c.getId();
        try {
            String payload = mapper.writeValueAsString(Map.of("event", "TEST", "title", "Test notification from Pulse",
                    "message", "If you can read this, the '" + c.getChannelName() + "' channel works.",
                    "url", "", "occurredAt", Instant.now().toString()));
            UUID deliveryId = jdbc.queryForObject("""
                    INSERT INTO notification_deliveries (organization_id, channel_id, event_type, payload, idempotency_key)
                    VALUES (?, ?, 'TEST', ?::jsonb, ?) RETURNING id""", UUID.class, ctx.orgId(), c.getId(), payload, key);
            planner.enqueueDelivery(deliveryId);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private void applyConfig(NotificationChannel c, Map<String, Object> config) {
        Map<String, Object> clean = new LinkedHashMap<>();
        String preview;
        switch (c.getChannelType()) {
            case "EMAIL" -> {
                Object r = config.get("recipients");
                List<String> recipients = r instanceof List<?> l ? l.stream().map(String::valueOf).map(String::trim).toList()
                        : r instanceof String s ? Arrays.stream(s.split("[,;\\s]+")).filter(x -> !x.isBlank()).toList() : List.of();
                if (recipients.isEmpty() || recipients.size() > 20) throw ApiException.badRequest("Provide 1-20 recipient emails");
                for (String e : recipients) {
                    if (!e.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) throw ApiException.badRequest("Invalid email: " + e);
                }
                clean.put("recipients", recipients);
                preview = String.join(", ", recipients);
            }
            case "SLACK", "DISCORD" -> {
                String url = String.valueOf(config.getOrDefault("webhookUrl", ""));
                URI u = validate(url);
                boolean ok = c.getChannelType().equals("SLACK")
                        ? u.getHost().equals("hooks.slack.com")
                        : (u.getHost().equals("discord.com") || u.getHost().equals("discordapp.com")) && u.getPath().startsWith("/api/webhooks/");
                if (!ok && !guard.isAllowPrivate()) throw ApiException.badRequest("Not a valid " + c.getChannelType().toLowerCase() + " webhook URL");
                clean.put("webhookUrl", url);
                preview = u.getHost() + "/…" + url.substring(Math.max(0, url.length() - 4));
            }
            case "WEBHOOK" -> {
                String url = String.valueOf(config.getOrDefault("url", ""));
                URI u = validate(url);
                clean.put("url", url);
                Object secret = config.get("secret");
                if (secret != null && !String.valueOf(secret).isBlank()) clean.put("secret", String.valueOf(secret));
                preview = u.getScheme() + "://" + u.getHost() + (u.getPath().isEmpty() ? "" : "/…");
            }
            default -> throw ApiException.badRequest("channelType must be EMAIL, SLACK, DISCORD or WEBHOOK");
        }
        try {
            c.setEncryptedConfiguration(crypto.encrypt(mapper.writeValueAsString(clean)));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        c.setConfigPreview(preview.length() > 200 ? preview.substring(0, 200) : preview);
    }

    private URI validate(String url) {
        try {
            URI u = guard.validateUrl(url);
            if (!"https".equals(u.getScheme()) && !guard.isAllowPrivate()) throw new IllegalArgumentException("Webhook URLs must use https");
            return u;
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        }
    }

    Map<String, Object> decrypt(NotificationChannel c) {
        try {
            return mapper.readValue(crypto.decrypt(c.getEncryptedConfiguration()), new TypeReference<>() {});
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional(readOnly = true)
    public PageResponse<DeliveryResponse> deliveries(UUID orgId, String status, int page, int size) {
        int sz = Math.min(Math.max(size, 1), 100);
        String filter = status == null ? "" : " AND d.delivery_status = ? ";
        List<Object> args = new ArrayList<>(List.of(orgId));
        if (status != null) args.add(status);
        Long total = jdbc.queryForObject("SELECT count(*) FROM notification_deliveries d WHERE d.organization_id = ?" + filter, Long.class, args.toArray());
        args.add(sz);
        args.add(page * sz);
        List<DeliveryResponse> items = jdbc.query("""
                SELECT d.id, d.incident_id, d.channel_id, c.channel_name, c.channel_type, d.event_type, d.delivery_status,
                       d.attempt_count, d.last_attempt_at, d.delivered_at, d.sanitized_error_message, d.created_at
                FROM notification_deliveries d JOIN notification_channels c ON c.id = d.channel_id
                WHERE d.organization_id = ?""" + filter + " ORDER BY d.created_at DESC LIMIT ? OFFSET ?",
                (rs, i) -> new DeliveryResponse(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getInt(8),
                        ts(rs.getTimestamp(9)), ts(rs.getTimestamp(10)), rs.getString(11), ts(rs.getTimestamp(12))),
                args.toArray());
        long t = total == null ? 0 : total;
        return new PageResponse<>(items, page, sz, t, (int) Math.ceil(t / (double) sz));
    }

    @Transactional(readOnly = true)
    public List<InAppNotification> inApp(UUID orgId, int limit) {
        return jdbc.query("SELECT id, title, body, incident_id, created_at FROM in_app_notifications WHERE organization_id = ? ORDER BY created_at DESC LIMIT ?",
                (rs, i) -> new InAppNotification(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getObject(4, UUID.class), ts(rs.getTimestamp(5))), orgId, Math.min(limit, 100));
    }

    private static Instant ts(java.sql.Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
