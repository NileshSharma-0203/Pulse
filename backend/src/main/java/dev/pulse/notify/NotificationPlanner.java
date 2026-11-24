package dev.pulse.notify;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.pulse.config.PulseProperties;
import dev.pulse.messaging.Messages.NotificationTask;
import dev.pulse.messaging.OutboxService;
import dev.pulse.messaging.Queues;
import dev.pulse.monitor.Monitor;
import dev.pulse.org.Plan;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Fans a notification event out to delivery rows (one per channel) inside the caller's
 * transaction. The unique idempotency key makes re-processing the same event a no-op.
 */
@Service
public class NotificationPlanner {
    private final JdbcTemplate jdbc;
    private final OutboxService outbox;
    private final ObjectMapper mapper;
    private final PulseProperties props;

    public NotificationPlanner(JdbcTemplate jdbc, OutboxService outbox, ObjectMapper mapper, PulseProperties props) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.mapper = mapper;
        this.props = props;
    }

    public enum Event {
        MONITOR_DOWN, MONITOR_RECOVERED, LATENCY_HIGH, LATENCY_RECOVERED, SSL_EXPIRING, INCIDENT_CREATED,
        INCIDENT_ACKNOWLEDGED, INCIDENT_RESOLVED, MAINTENANCE_STARTED, MAINTENANCE_ENDED, TEST
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void plan(UUID orgId, Plan plan, Monitor monitor, UUID incidentId, Event event, String title, String message,
                     String severity) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("event", event.name());
        payload.put("title", title);
        payload.put("message", message);
        payload.put("severity", severity);
        payload.put("incidentId", incidentId);
        payload.put("monitorId", monitor == null ? null : monitor.getId());
        payload.put("monitorName", monitor == null ? null : monitor.getName());
        payload.put("target", monitor == null ? null : monitor.getTargetUrl());
        payload.put("url", incidentId == null ? props.publicBaseUrl() + "/app" : props.publicBaseUrl() + "/app/incidents/" + incidentId);
        payload.put("occurredAt", Instant.now().toString());

        jdbc.update("INSERT INTO in_app_notifications (organization_id, title, body, incident_id) VALUES (?, ?, ?, ?)",
                orgId, title, message, incidentId);

        List<UUID> scoped = monitor == null ? List.of() : monitor.getNotificationChannelIds();
        List<Map<String, Object>> channels = jdbc.queryForList(
                "SELECT id, channel_type FROM notification_channels WHERE organization_id = ? AND is_active", orgId);
        String json;
        try {
            json = mapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        for (Map<String, Object> ch : channels) {
            UUID channelId = (UUID) ch.get("id");
            if (!scoped.isEmpty() && !scoped.contains(channelId)) continue;
            if (!plan.channelTypes.contains((String) ch.get("channel_type"))) continue;
            String key = (incidentId == null ? UUID.randomUUID() : incidentId) + ":" + event + ":" + channelId;
            UUID deliveryId = jdbc.query("""
                    INSERT INTO notification_deliveries (organization_id, incident_id, channel_id, event_type, payload, idempotency_key)
                    VALUES (?, ?, ?, ?, ?::jsonb, ?) ON CONFLICT (idempotency_key) DO NOTHING RETURNING id""",
                    rs -> rs.next() ? rs.getObject(1, UUID.class) : null, orgId, incidentId, channelId, event.name(), json, key);
            if (deliveryId != null) {
                outbox.enqueue(Queues.EXCHANGE, Queues.RK_NOTIFICATION, "NOTIFICATION_REQUESTED", new NotificationTask(deliveryId, 1));
            }
        }
        outbox.uiEvent(orgId, "NOTIFICATION", Map.of("title", title, "event", event.name()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueDelivery(UUID deliveryId) {
        outbox.enqueue(Queues.EXCHANGE, Queues.RK_NOTIFICATION, "NOTIFICATION_REQUESTED", new NotificationTask(deliveryId, 1));
    }
}
