package dev.pulse.notify;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.pulse.auth.RateLimiter;
import dev.pulse.common.Crypto;
import dev.pulse.config.Roles;
import dev.pulse.messaging.Messages.NotificationTask;
import dev.pulse.messaging.Queues;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Delivers notifications. Idempotent (terminal deliveries are skipped), throttled per channel,
 * retried with exponential backoff (10s, 20s, 40s, 80s, 160s) via the TTL retry queue, then
 * dead-lettered and marked FAILED.
 */
@Component
@Roles("notifier")
public class NotificationWorker {
    private static final Logger log = LoggerFactory.getLogger(NotificationWorker.class);
    static final int MAX_ATTEMPTS = 6;
    private static final int THROTTLE_PER_10_MIN = 30;

    private final JdbcTemplate jdbc;
    private final NotificationSenders senders;
    private final Crypto crypto;
    private final ObjectMapper mapper;
    private final RabbitTemplate rabbit;
    private final RateLimiter rateLimiter;
    private final MeterRegistry meters;
    @org.springframework.beans.factory.annotation.Value("${pulse.notifications.retry-base-ms:10000}")
    long retryBaseMs = 10_000L;

    public NotificationWorker(JdbcTemplate jdbc, NotificationSenders senders, Crypto crypto, ObjectMapper mapper,
                              RabbitTemplate rabbit, RateLimiter rateLimiter, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.senders = senders;
        this.crypto = crypto;
        this.mapper = mapper;
        this.rabbit = rabbit;
        this.rateLimiter = rateLimiter;
        this.meters = meters;
    }

    record Row(UUID id, String status, String channelType, byte[] config, boolean channelActive, String payload, UUID channelId) {}

    @RabbitListener(queues = Queues.NOTIFICATION_DELIVERY, concurrency = "2-8")
    public void onTask(NotificationTask task) {
        List<Row> rows = jdbc.query("""
                SELECT d.id, d.delivery_status, c.channel_type, c.encrypted_configuration, c.is_active, d.payload::text, c.id
                FROM notification_deliveries d JOIN notification_channels c ON c.id = d.channel_id WHERE d.id = ?""",
                (rs, i) -> new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getBytes(4),
                        rs.getBoolean(5), rs.getString(6), rs.getObject(7, UUID.class)), task.deliveryId());
        if (rows.isEmpty()) return;
        Row r = rows.get(0);
        if (List.of("DELIVERED", "FAILED", "SUPPRESSED").contains(r.status())) return; // idempotent
        if (!r.channelActive()) {
            finish(r.id(), "SUPPRESSED", "Channel disabled");
            return;
        }
        // Courtesy throttle: if Redis is down the alert is still delivered (see RateLimiter#tryAcquireCourtesy).
        if (task.attempt() == 1 && !rateLimiter.tryAcquireCourtesy("notify:" + r.channelId(), THROTTLE_PER_10_MIN, Duration.ofMinutes(10))) {
            finish(r.id(), "SUPPRESSED", "Throttled: too many notifications for this channel");
            meters.counter("pulse.notifications", "result", "throttled").increment();
            return;
        }
        long started = System.nanoTime();
        try {
            Map<String, Object> config = mapper.readValue(crypto.decrypt(r.config()), new TypeReference<>() {});
            Map<String, Object> payload = mapper.readValue(r.payload(), new TypeReference<>() {});
            senders.send(r.channelType(), config, payload);
            jdbc.update("""
                    UPDATE notification_deliveries SET delivery_status = 'DELIVERED', delivered_at = now(), last_attempt_at = now(),
                      attempt_count = ?, sanitized_error_message = NULL WHERE id = ?""", task.attempt(), r.id());
            meters.counter("pulse.notifications", "result", "delivered", "channel", r.channelType()).increment();
            meters.timer("pulse.notifications.latency", "channel", r.channelType()).record(Duration.ofNanos(System.nanoTime() - started));
        } catch (NotificationSenders.DeliveryException e) {
            handleFailure(task, r, e.getMessage(), e.retryable);
        } catch (Exception e) {
            handleFailure(task, r, e.getClass().getSimpleName(), true);
        }
    }

    private void handleFailure(NotificationTask task, Row r, String error, boolean retryable) {
        String msg = error == null ? "unknown error" : error.length() > 300 ? error.substring(0, 300) : error;
        meters.counter("pulse.notifications", "result", "failed_attempt", "channel", r.channelType()).increment();
        if (retryable && task.attempt() < MAX_ATTEMPTS) {
            jdbc.update("""
                    UPDATE notification_deliveries SET delivery_status = 'RETRYING', attempt_count = ?, last_attempt_at = now(),
                      sanitized_error_message = ? WHERE id = ?""", task.attempt(), msg, r.id());
            long delay = retryBaseMs * (1L << (task.attempt() - 1));
            send(Queues.EXCHANGE, Queues.RK_NOTIFICATION_RETRY, new NotificationTask(r.id(), task.attempt() + 1), delay);
        } else {
            jdbc.update("""
                    UPDATE notification_deliveries SET delivery_status = 'FAILED', attempt_count = ?, last_attempt_at = now(),
                      sanitized_error_message = ? WHERE id = ?""", task.attempt(), msg, r.id());
            send(Queues.DLX, Queues.RK_NOTIFICATION_DEAD, task, null);
            log.warn("Notification {} failed permanently: {}", r.id(), msg);
        }
    }

    private void finish(UUID id, String status, String message) {
        jdbc.update("UPDATE notification_deliveries SET delivery_status = ?, sanitized_error_message = ?, last_attempt_at = now() WHERE id = ?",
                status, message, id);
    }

    private void send(String exchange, String rk, Object payload, Long expirationMs) {
        rabbit.convertAndSend(exchange, rk, payload, m -> {
            m.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
            if (expirationMs != null) m.getMessageProperties().setExpiration(String.valueOf(expirationMs));
            return m;
        });
    }
}
