package dev.pulse.messaging;

import dev.pulse.config.Roles;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Relays committed outbox rows to RabbitMQ with publisher confirms, then marks them published.
 * Safe to run on several instances concurrently thanks to FOR UPDATE SKIP LOCKED. Consumers are
 * idempotent, so the rare duplicate after a crash between confirm and commit is harmless.
 */
@Component
@Roles("scheduler")
public class OutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private final JdbcTemplate jdbc;
    private final RabbitTemplate rabbit;
    private final TransactionTemplate tx;
    private final Counter published;

    public OutboxRelay(JdbcTemplate jdbc, RabbitTemplate rabbit, TransactionTemplate tx, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.rabbit = rabbit;
        this.tx = tx;
        this.published = Counter.builder("pulse.outbox.published").register(meters);
        meters.gauge("pulse.outbox.backlog", this, r -> r.backlog());
    }

    private double backlog() {
        try {
            Long n = jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE published_at IS NULL", Long.class);
            return n == null ? 0 : n;
        } catch (Exception e) {
            return -1;
        }
    }

    record Row(long id, String exchange, String routingKey, String eventType, String payload) {}

    @Scheduled(fixedDelayString = "${pulse.outbox.poll-ms:250}")
    public void relay() {
        try {
            int n;
            do {
                n = relayBatch();
            } while (n == 200);
        } catch (Exception e) {
            log.warn("Outbox relay failed: {}", e.getMessage());
        }
    }

    int relayBatch() {
        Integer count = tx.execute(status -> {
            List<Row> rows = jdbc.query("""
                    SELECT id, exchange, routing_key, event_type, payload::text FROM outbox_events
                    WHERE published_at IS NULL ORDER BY id LIMIT 200 FOR UPDATE SKIP LOCKED""",
                    (rs, i) -> new Row(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)));
            if (rows.isEmpty()) return 0;
            rabbit.invoke(ops -> {
                for (Row r : rows) {
                    MessageProperties p = new MessageProperties();
                    p.setContentType(MessageProperties.CONTENT_TYPE_JSON);
                    p.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                    p.setMessageId("outbox-" + r.id());
                    p.setType(r.eventType());
                    ops.send(r.exchange(), r.routingKey(), new Message(r.payload().getBytes(StandardCharsets.UTF_8), p));
                }
                ops.waitForConfirmsOrDie(TimeUnit.SECONDS.toMillis(10));
                return null;
            });
            jdbc.batchUpdate("UPDATE outbox_events SET published_at = now(), attempts = attempts + 1 WHERE id = ?",
                    rows.stream().map(r -> new Object[]{r.id()}).toList());
            published.increment(rows.size());
            return rows.size();
        });
        return count == null ? 0 : count;
    }

    /** Housekeeping: published rows are only needed briefly for debugging. */
    @Scheduled(cron = "0 17 * * * *")
    public void purge() {
        jdbc.update("DELETE FROM outbox_events WHERE published_at < now() - interval '2 days'");
    }
}
