package dev.pulse.scheduler;

import dev.pulse.config.PulseProperties;
import dev.pulse.config.Roles;
import dev.pulse.messaging.Messages.CheckTask;
import dev.pulse.messaging.OutboxService;
import dev.pulse.messaging.Queues;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Claims due monitors with {@code FOR UPDATE SKIP LOCKED}, so any number of scheduler instances
 * can run without double-scheduling. For each due monitor it inserts an execution row (unique on
 * monitor_id + scheduled_at — a second guard against duplicates), writes the task to the outbox and
 * advances next_check_at, all in one transaction.
 */
@Component
@Roles("scheduler")
public class MonitorScheduler {
    private static final Logger log = LoggerFactory.getLogger(MonitorScheduler.class);
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final OutboxService outbox;
    private final int batchSize;
    private final AtomicLong lagMs = new AtomicLong();
    private final MeterRegistry meters;
    private final dev.pulse.admin.PlatformControls controls;
    private final org.springframework.amqp.core.AmqpAdmin amqpAdmin;
    private final int maxQueueDepth;
    private final java.util.concurrent.atomic.AtomicLong queueDepth = new java.util.concurrent.atomic.AtomicLong();

    public MonitorScheduler(JdbcTemplate jdbc, TransactionTemplate tx, OutboxService outbox, PulseProperties props,
                            MeterRegistry meters, dev.pulse.admin.PlatformControls controls,
                            org.springframework.amqp.core.AmqpAdmin amqpAdmin) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.outbox = outbox;
        this.batchSize = props.monitoring().schedulerBatchSize();
        this.meters = meters;
        meters.gauge("pulse.scheduler.lag_ms", lagMs);
        meters.gauge("pulse.scheduler.execution_queue_depth", queueDepth);
        this.controls = controls;
        this.amqpAdmin = amqpAdmin;
        this.maxQueueDepth = props.abuse().maxExecutionQueueDepth();
    }

    record Due(UUID id, UUID orgId, Instant nextCheckAt, int intervalSeconds) {}

    @Scheduled(fixedDelayString = "${pulse.scheduler.poll-ms:1000}")
    public void tick() {
        if (controls.schedulingPaused()) {
            meters.counter("pulse.scheduler.skipped", "reason", "kill_switch").increment();
            return;
        }
        if (overloaded()) {
            meters.counter("pulse.scheduler.skipped", "reason", "backpressure").increment();
            return; // due monitors stay due; they are picked up once workers catch up
        }
        try {
            int n;
            do {
                n = scheduleBatch();
            } while (n == batchSize);
        } catch (Exception e) {
            log.error("Scheduler tick failed", e);
        }
    }

    /** Backpressure: stop enqueuing while the execution queue is deeper than the configured limit. */
    boolean overloaded() {
        try {
            var info = amqpAdmin.getQueueInfo(dev.pulse.messaging.Queues.MONITOR_EXECUTION);
            long depth = info == null ? 0 : info.getMessageCount();
            queueDepth.set(depth);
            if (depth >= maxQueueDepth) {
                log.warn("Execution queue depth {} >= {}: pausing scheduling (backpressure)", depth, maxQueueDepth);
                return true;
            }
        } catch (Exception e) {
            log.debug("Queue depth unavailable: {}", e.getMessage());
        }
        return false;
    }

    public int scheduleBatch() {
        Integer n = tx.execute(status -> {
            List<Due> due = jdbc.query("""
                    SELECT id, organization_id, next_check_at, interval_seconds FROM monitors
                    WHERE is_active AND next_check_at <= now()
                      AND organization_id NOT IN (SELECT id FROM organizations WHERE suspended_at IS NOT NULL)
                    ORDER BY next_check_at LIMIT ? FOR UPDATE SKIP LOCKED""",
                    (rs, i) -> new Due(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                            rs.getTimestamp(3).toInstant(), rs.getInt(4)), batchSize);
            if (due.isEmpty()) {
                lagMs.set(0);
                return 0;
            }
            Instant now = Instant.now();
            lagMs.set(Math.max(0, now.toEpochMilli() - due.get(0).nextCheckAt().toEpochMilli()));
            List<Object[]> updates = new ArrayList<>(due.size());
            for (Due d : due) {
                Instant scheduledAt = d.nextCheckAt().truncatedTo(ChronoUnit.SECONDS);
                UUID executionId = jdbc.query("""
                        INSERT INTO monitor_executions (monitor_id, scheduled_at) VALUES (?, ?)
                        ON CONFLICT (monitor_id, scheduled_at) DO NOTHING RETURNING id""",
                        rs -> rs.next() ? rs.getObject(1, UUID.class) : null, d.id(), Timestamp.from(scheduledAt));
                if (executionId != null) {
                    outbox.enqueue(Queues.EXCHANGE, Queues.RK_EXECUTION, "HEALTH_CHECK_REQUESTED",
                            new CheckTask(executionId, d.id(), d.orgId(), scheduledAt, 1, false));
                }
                Instant next = scheduledAt.plusSeconds(d.intervalSeconds());
                // If we fell behind (outage/restart), skip missed slots instead of bursting a backlog.
                if (!next.isAfter(now)) next = now.plusSeconds(d.intervalSeconds()).truncatedTo(ChronoUnit.SECONDS);
                updates.add(new Object[]{Timestamp.from(next), d.id()});
            }
            jdbc.batchUpdate("UPDATE monitors SET next_check_at = ? WHERE id = ?", updates);
            meters.counter("pulse.scheduler.scheduled").increment(due.size());
            return due.size();
        });
        return n == null ? 0 : n;
    }

    /** Executions that never completed (lost messages, dead-lettered) are marked so gaps are visible. */
    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
    public void expireStale() {
        int n = jdbc.update("""
                UPDATE monitor_executions SET execution_status = 'EXPIRED', completed_at = now()
                WHERE execution_status IN ('PENDING', 'RUNNING') AND created_at < now() - interval '10 minutes'""");
        if (n > 0) log.warn("Expired {} stale executions", n);
        jdbc.update("DELETE FROM monitor_executions WHERE created_at < now() - interval '3 days'");
    }
}
