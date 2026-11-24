package dev.pulse.worker;

import dev.pulse.config.PulseProperties;
import dev.pulse.config.Roles;
import dev.pulse.messaging.Messages.CheckResult;
import dev.pulse.messaging.Messages.CheckTask;
import dev.pulse.messaging.Queues;
import dev.pulse.monitor.Monitor;
import dev.pulse.monitor.MonitorRepository;
import dev.pulse.monitor.MonitorService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.net.URI;
import java.time.Instant;
import java.time.Duration;
import dev.pulse.auth.RateLimiter;
import org.springframework.beans.factory.annotation.Value;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Consumes check tasks, executes them and publishes results. Idempotency: an execution row can
 * only be claimed while PENDING/RUNNING (RUNNING covers redelivery after a worker crash); completed
 * executions are skipped. Infrastructure failures (not target failures) are retried with backoff
 * through the retry queue and finally dead-lettered.
 */
@Component
@Roles("worker")
public class HealthCheckWorker {
    private static final Logger log = LoggerFactory.getLogger(HealthCheckWorker.class);
    private static final int MAX_ATTEMPTS = 3;
    @org.springframework.beans.factory.annotation.Value("${pulse.worker.retry-base-ms:5000}")
    long retryBaseMs = 5_000L;

    private final JdbcTemplate jdbc;
    private final MonitorRepository monitors;
    private final MonitorService monitorService;
    private final HttpChecker http;
    private final NetworkCheckers net;
    private final RabbitTemplate rabbit;
    private final PulseProperties props;
    private final MeterRegistry meters;
    // Bounded stripes prevent unbounded heap growth from arbitrary host names.
    private final Semaphore[] perHost = new Semaphore[1024];
    private final RateLimiter rateLimiter;
    private final dev.pulse.admin.PlatformControls controls;
    @Value("${pulse.monitoring.global-checks-per-minute:6000}")
    private int globalChecksPerMinute = 6000;
    @Value("${pulse.monitoring.destination-checks-per-minute:120}")
    private int destinationChecksPerMinute = 120;

    public HealthCheckWorker(JdbcTemplate jdbc, MonitorRepository monitors, MonitorService monitorService, HttpChecker http,
                             NetworkCheckers net, RabbitTemplate rabbit, PulseProperties props, MeterRegistry meters, RateLimiter rateLimiter,
                             dev.pulse.admin.PlatformControls controls) {
        this.jdbc = jdbc;
        this.monitors = monitors;
        this.monitorService = monitorService;
        this.http = http;
        this.net = net;
        this.rabbit = rabbit;
        this.props = props;
        this.meters = meters;
        this.rateLimiter = rateLimiter;
        java.util.Arrays.setAll(perHost, i -> new Semaphore(props.monitoring().perHostConcurrency()));
        this.controls = controls;
    }

    @RabbitListener(queues = Queues.MONITOR_EXECUTION, containerFactory = "workerContainerFactory")
    public void onTask(CheckTask task) {
        try {
            process(task);
        } catch (Exception e) {
            log.warn("Check task {} failed (attempt {}): {}", task.executionId(), task.attempt(), e.toString());
            if (task.attempt() < MAX_ATTEMPTS) {
                long delay = retryBaseMs * (1L << (task.attempt() - 1));
                publish(Queues.EXCHANGE, Queues.RK_EXECUTION_RETRY, task.nextAttempt(), delay);
            } else {
                jdbc.update("UPDATE monitor_executions SET execution_status = 'FAILED' WHERE id = ?", task.executionId());
                publish(Queues.DLX, Queues.RK_EXECUTION_DEAD, task, null);
                meters.counter("pulse.worker.dead_lettered").increment();
            }
        }
    }

    void process(CheckTask task) {
        if (controls.checksPaused()) {
            // Emergency stop: drop the task without contacting the target; recorded as a gap.
            jdbc.update("UPDATE monitor_executions SET execution_status = 'CANCELLED', completed_at = now() WHERE id = ? AND execution_status <> 'COMPLETED'",
                    task.executionId());
            meters.counter("pulse.worker.skipped", "reason", "kill_switch").increment();
            return;
        }
        Monitor m = monitors.findById(task.monitorId()).orElse(null);
        long leaseMs = leaseDurationMs(m);
        Lease lease = claim(task, leaseMs);
        if (lease == null) return; // duplicate, terminal, or re-queued until the current lease expires
        if (m == null || (!m.isActive() && !task.manual())) {
            jdbc.update("UPDATE monitor_executions SET execution_status = 'CANCELLED', completed_at = now() WHERE id = ?", task.executionId());
            return;
        }
        String host = hostKey(m);
        if (!rateLimiter.tryAcquire("monitor-global", globalChecksPerMinute, Duration.ofMinutes(1))
                || (m.getMonitorType() != dev.pulse.monitor.MonitorType.HEARTBEAT
                    && !rateLimiter.tryAcquire("monitor-destination:" + host, destinationChecksPerMinute, Duration.ofMinutes(1)))) {
            // Infrastructure throttling is not evidence that the customer's endpoint is down.
            jdbc.update("UPDATE monitor_executions SET execution_status = 'FAILED', completed_at = now() WHERE id = ? AND execution_status = 'RUNNING'", task.executionId());
            meters.counter("pulse.worker.throttled").increment();
            return;
        }
        Semaphore sem = perHost[Math.floorMod(host.hashCode(), perHost.length)];
        boolean acquired = false;
        try {
            acquired = sem.tryAcquire(m.getTimeoutMs(), TimeUnit.MILLISECONDS);
            if (!acquired) throw new IllegalStateException("Per-host concurrency limit for " + host);
            // Renew right before contacting the target; if the lease was lost (expired and taken
            // over by another worker) do NOT send the request: the new owner will.
            if (!renew(task, lease, leaseMs)) {
                meters.counter("pulse.worker.lease_lost").increment();
                return;
            }
            Timer.Sample sample = Timer.start(meters);
            CheckOutcome o = execute(m);
            sample.stop(meters.timer("pulse.worker.check.duration", "type", m.getMonitorType().name(),
                    "success", String.valueOf(o.successful())));
            CheckResult result = new CheckResult(task.executionId(), m.getId(), m.getOrganizationId(), task.scheduledAt(),
                    Instant.now(), o.successful(), o.responseTimeMs(), o.httpStatusCode(), o.dnsTimeMs(), o.connectionTimeMs(),
                    o.tlsTimeMs(), o.ttfbMs(), o.responseSizeBytes(), o.errorType() == null ? null : o.errorType().name(),
                    o.errorMessage(), props.region(), lease.token());
            publish(Queues.EXCHANGE, Queues.RK_RESULT, result, null);
            meters.counter("pulse.worker.checks", "result", o.successful() ? "success" : "failure").increment();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        } finally {
            if (acquired) sem.release();
        }
    }

    /** Worker identity recorded as lease owner (diagnostics only; correctness relies on the token). */
    static final String WORKER_ID = System.getenv().getOrDefault("HOSTNAME", "worker") + "-" + UUID.randomUUID().toString().substring(0, 8);

    public record Lease(long token, int attempt) {}

    /** Long enough for per-host queueing (≤ timeout) plus the check itself (≤ timeout) plus slack. */
    static long leaseDurationMs(Monitor m) {
        int timeout = m == null ? 30_000 : m.getTimeoutMs();
        return 2L * timeout + 15_000L;
    }

    /**
     * Atomically claims the execution: PENDING, or RUNNING with an EXPIRED lease (crashed worker),
     * becomes RUNNING under a fresh fencing token. A copy that arrives while another worker holds a
     * live lease is dropped: if that worker dies, MonitorScheduler#recoverExpiredLeases re-issues
     * the task once the lease has expired, so two copies never run concurrently.
     */
    public Lease claim(CheckTask task, long leaseMs) {
        Lease lease = jdbc.query("""
                UPDATE monitor_executions SET execution_status = 'RUNNING', attempt_count = attempt_count + 1,
                       lease_owner = ?, lease_token = nextval('execution_fencing_seq'),
                       lease_expires_at = clock_timestamp() + (? * interval '1 millisecond')
                WHERE id = ? AND monitor_id = ?
                  AND (execution_status = 'PENDING'
                       OR (execution_status = 'RUNNING' AND (lease_expires_at IS NULL OR lease_expires_at < clock_timestamp())))
                RETURNING lease_token, attempt_count""",
                rs -> rs.next() ? new Lease(rs.getLong(1), rs.getInt(2)) : null,
                WORKER_ID, leaseMs, task.executionId(), task.monitorId());
        if (lease != null) return lease;
        meters.counter("pulse.worker.duplicates_skipped").increment();
        return null;
    }

    public boolean renew(CheckTask task, Lease lease, long leaseMs) {
        return jdbc.update("""
                UPDATE monitor_executions SET lease_expires_at = clock_timestamp() + (? * interval '1 millisecond')
                WHERE id = ? AND execution_status = 'RUNNING' AND lease_token = ?""",
                leaseMs, task.executionId(), lease.token()) == 1;
    }

    CheckOutcome execute(Monitor m) {
        return switch (m.getMonitorType()) {
            case HTTP, KEYWORD, JSON -> http.check(m, monitorService.decryptHeaders(m));
            case TCP -> net.tcp(m);
            case DNS -> net.dns(m);
            case SSL -> net.ssl(m);
            case HEARTBEAT -> net.heartbeat(m);
        };
    }

    private static String hostKey(Monitor m) {
        try {
            String h = URI.create(m.getTargetUrl()).getHost();
            return h == null ? m.getTargetUrl().toLowerCase(java.util.Locale.ROOT) : h.toLowerCase(java.util.Locale.ROOT).replaceFirst("\\.$", "");
        } catch (Exception e) {
            return m.getTargetUrl();
        }
    }

    /** Publishes with a broker confirm so the task is only acked once the result is safely stored. */
    private void publish(String exchange, String rk, Object payload, Long expirationMs) {
        rabbit.invoke(ops -> {
            ops.convertAndSend(exchange, rk, payload, msg -> {
                msg.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                msg.getMessageProperties().setMessageId(UUID.randomUUID().toString());
                if (expirationMs != null) msg.getMessageProperties().setExpiration(String.valueOf(expirationMs));
                return msg;
            });
            ops.waitForConfirmsOrDie(10_000);
            return null;
        });
    }
}
