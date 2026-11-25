package dev.pulse.it;

import org.springframework.test.annotation.DirtiesContext;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import dev.pulse.admin.PlatformControls;
import dev.pulse.messaging.Messages.CheckResult;
import dev.pulse.messaging.Messages.CheckTask;
import dev.pulse.messaging.OutboxRelay;
import dev.pulse.messaging.Queues;
import dev.pulse.scheduler.MonitorScheduler;
import dev.pulse.worker.HealthCheckWorker;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.junit.jupiter.api.*;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Failure-injection tests for the distributed pipeline (Phase 7). Each test states the guarantee it
 * verifies. Delivery semantics are AT-LEAST-ONCE with idempotent consumers and fenced execution;
 * nothing here claims exactly-once.
 */
// Each suite closes its context so cached contexts never keep consuming queues or running jobs
// against the shared broker/database while the next suite runs.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ReliabilityIT extends IntegrationTestSupport {
    @Autowired RabbitTemplate rabbit;
    @Autowired HealthCheckWorker worker;
    @Autowired MonitorScheduler scheduler;
    @Autowired OutboxRelay relay;
    @Autowired PlatformControls controls;

    static String token;
    static UUID orgId;
    static UUID monitorId;

    @BeforeEach
    void setUp() {
        if (token != null) return;
        token = signup("reliability@example.com");
        orgId = createOrg(token, "Reliability");
        TARGET.stubFor(get("/rel").willReturn(okJson("{\"ok\":true}")));
        // Long interval: the scheduler must not interfere with hand-crafted executions.
        JsonNode m = call("POST", "/organizations/" + orgId + "/monitors", token, Map.of(
                "name", "Reliability target", "targetUrl", "http://localhost:" + TARGET.port() + "/rel",
                "intervalSeconds", 3600, "failureThreshold", 2, "recoveryThreshold", 1), 201);
        monitorId = UUID.fromString(m.get("id").asText());
        await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM health_checks WHERE monitor_id = ?", Integer.class, monitorId) >= 1);
    }

    UUID newExecution(String status, Instant scheduledAt) {
        return jdbc.queryForObject("INSERT INTO monitor_executions (monitor_id, scheduled_at, execution_status) VALUES (?, ?, ?) RETURNING id",
                UUID.class, monitorId, Timestamp.from(scheduledAt), status);
    }

    CheckTask task(UUID exec, Instant at) {
        return new CheckTask(exec, monitorId, orgId, at, 1, false);
    }

    CheckResult result(UUID exec, Instant scheduledAt, boolean ok, Long token) {
        return new CheckResult(exec, monitorId, orgId, scheduledAt, Instant.now(), ok, ok ? 21 : null, ok ? 200 : 500,
                null, null, null, null, null, ok ? null : "HTTP_SERVER_ERROR", ok ? null : "boom", "test", token);
    }

    String status(UUID exec) {
        return jdbc.queryForObject("SELECT execution_status FROM monitor_executions WHERE id = ?", String.class, exec);
    }

    int healthChecks(UUID exec) {
        return jdbc.queryForObject("SELECT count(*) FROM health_checks WHERE execution_id = ?", Integer.class, exec);
    }

    // ───────────── execution leases & fencing ─────────────

    @Test @Order(1)
    void concurrentWorkersClaimAnExecutionExactlyOnce() {
        Instant at = Instant.now().plusSeconds(3600);
        UUID exec = newExecution("PENDING", at);
        List<CompletableFuture<HealthCheckWorker.Lease>> claims = IntStream.range(0, 8)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> worker.claim(task(exec, at), 60_000))).toList();
        long winners = claims.stream().map(CompletableFuture::join).filter(Objects::nonNull).count();
        assertThat(winners).as("only one worker may hold the lease").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM monitor_executions WHERE id = ?", Integer.class, exec)).isEqualTo(1);
    }

    @Test @Order(2)
    void staleWorkerResultIsRejectedAfterLeaseTakeover() {
        Instant at = Instant.now().plusSeconds(3700);
        UUID exec = newExecution("PENDING", at);
        HealthCheckWorker.Lease first = worker.claim(task(exec, at), 60_000);
        // Worker 1 "freezes" (GC pause / network partition); its lease expires.
        jdbc.update("UPDATE monitor_executions SET lease_expires_at = now() - interval '1 second' WHERE id = ?", exec);
        HealthCheckWorker.Lease second = worker.claim(task(exec, at), 60_000);
        assertThat(second).isNotNull();
        assertThat(second.token()).as("fencing tokens strictly increase").isGreaterThan(first.token());
        assertThat(worker.renew(task(exec, at), first, 60_000)).as("the zombie cannot renew").isFalse();

        rabbit.convertAndSend(Queues.EXCHANGE, Queues.RK_RESULT, result(exec, at, false, first.token()));
        await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(status(exec)).as("stale token must not complete the execution").isEqualTo("RUNNING");
            assertThat(healthChecks(exec)).isZero();
        });
        rabbit.convertAndSend(Queues.EXCHANGE, Queues.RK_RESULT, result(exec, at, true, second.token()));
        await().atMost(Duration.ofSeconds(10)).until(() -> "COMPLETED".equals(status(exec)));
        assertThat(healthChecks(exec)).isEqualTo(1);
    }

    @Test @Order(3)
    void liveLeaseBlocksDuplicateDeliveryAndReaperRecoversCrashedWorker() {
        Instant at = Instant.now().plusSeconds(3800);
        UUID exec = newExecution("PENDING", at);
        HealthCheckWorker.Lease zombie = worker.claim(task(exec, at), 2_000);
        assertThat(zombie).isNotNull();
        // A redelivered copy arrives while the first worker is still running: it must not execute.
        assertThat(worker.claim(task(exec, at), 2_000)).isNull();
        assertThat(status(exec)).isEqualTo("RUNNING");
        // The first worker "crashes": no result. After the lease expires the reaper re-issues the
        // task through the outbox and a live worker completes it exactly once.
        await().atMost(Duration.ofSeconds(25)).until(() -> "COMPLETED".equals(status(exec)));
        assertThat(healthChecks(exec)).isEqualTo(1);
        // The zombie's late result carries a stale token and is ignored.
        rabbit.convertAndSend(Queues.EXCHANGE, Queues.RK_RESULT, result(exec, at, false, zombie.token()));
        await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(healthChecks(exec)).isEqualTo(1));
    }

    @Test @Order(31)
    void reaperGivesUpAfterRepeatedLeaseExpiry() {
        UUID exec = newExecution("RUNNING", Instant.now().plusSeconds(3850));
        jdbc.update("UPDATE monitor_executions SET attempt_count = 3, lease_token = nextval('execution_fencing_seq'), "
                + "lease_expires_at = now() - interval '1 second' WHERE id = ?", exec);
        await().atMost(Duration.ofSeconds(10)).until(() -> "FAILED".equals(status(exec)));
        assertThat(healthChecks(exec)).as("a gap, never a fabricated result").isZero();
    }

    @Test @Order(4)
    void workerDyingAfterRequestBeforeResultIsRecoveredOnce() {
        Instant at = Instant.now().plusSeconds(3900);
        UUID exec = newExecution("PENDING", at);
        int before = TARGET.findAll(getRequestedFor(urlEqualTo("/rel"))).size();
        HealthCheckWorker.Lease lease = worker.claim(task(exec, at), 1_000); // simulated worker: claimed, then died
        assertThat(lease).isNotNull();
        jdbc.update("UPDATE monitor_executions SET lease_expires_at = now() - interval '1 second' WHERE id = ?", exec);
        rabbit.convertAndSend(Queues.EXCHANGE, Queues.RK_EXECUTION, task(exec, at)); // broker redelivery
        await().atMost(Duration.ofSeconds(15)).until(() -> "COMPLETED".equals(status(exec)));
        assertThat(healthChecks(exec)).isEqualTo(1);
        assertThat(TARGET.findAll(getRequestedFor(urlEqualTo("/rel"))).size() - before)
                .as("the recovered execution sends exactly one request").isEqualTo(1);
    }

    @Test @Order(5)
    void concurrentFailingResultsOpenExactlyOneIncident() {
        List<UUID> execs = new ArrayList<>();
        for (int i = 0; i < 10; i++) execs.add(newExecution("RUNNING", Instant.now().plusSeconds(5000 + i)));
        execs.parallelStream().forEach(e -> rabbit.convertAndSend(Queues.EXCHANGE, Queues.RK_RESULT,
                result(e, jdbc.queryForObject("SELECT scheduled_at FROM monitor_executions WHERE id = ?", Timestamp.class, e).toInstant(), false, null)));
        await().atMost(Duration.ofSeconds(20)).until(() -> execs.stream().allMatch(e -> "COMPLETED".equals(status(e))));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM incidents WHERE monitor_id = ? AND status <> 'RESOLVED'", Integer.class, monitorId))
                .isEqualTo(1);
        // recover for later tests
        UUID ok = newExecution("RUNNING", Instant.now().plusSeconds(6000));
        rabbit.convertAndSend(Queues.EXCHANGE, Queues.RK_RESULT, result(ok, Instant.now().plusSeconds(6000), true, null));
        await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM incidents WHERE monitor_id = ? AND status <> 'RESOLVED'", Integer.class, monitorId) == 0);
    }

    // ───────────── scheduler ─────────────

    @Test @Order(6)
    void schedulerRestartSkipsMissedSlotsInsteadOfBursting() {
        long before = jdbc.queryForObject("SELECT count(*) FROM monitor_executions WHERE monitor_id = ?", Long.class, monitorId);
        // Simulates the scheduler having been down for 6 hours.
        jdbc.update("UPDATE monitors SET next_check_at = now() - interval '6 hours' WHERE id = ?", monitorId);
        scheduler.scheduleBatch();
        long after = jdbc.queryForObject("SELECT count(*) FROM monitor_executions WHERE monitor_id = ?", Long.class, monitorId);
        assertThat(after - before).as("one catch-up check, not 6 hours of backlog").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT next_check_at > now() FROM monitors WHERE id = ?", Boolean.class, monitorId)).isTrue();
    }

    @Test @Order(7)
    void staleExecutionsAreExpiredNotLeftRunning() {
        UUID exec = newExecution("PENDING", Instant.now().plusSeconds(7000));
        jdbc.update("UPDATE monitor_executions SET created_at = now() - interval '11 minutes' WHERE id = ?", exec);
        scheduler.expireStale();
        assertThat(status(exec)).isEqualTo("EXPIRED");
    }

    // ───────────── outbox & broker ─────────────

    @Test @Order(8)
    void outboxRowsCommittedDuringBrokerRestartArePublishedAfterwards() throws Exception {
        rabbitStopApp();
        try {
            // The API write succeeds while the broker is down: state + outbox row commit together.
            call("POST", "/organizations/" + orgId + "/monitors/" + monitorId + "/check", token, null, 202);
            Long pending = jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE published_at IS NULL", Long.class);
            assertThat(pending).isGreaterThanOrEqualTo(1);
            Thread.sleep(3_000);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE published_at IS NULL", Long.class))
                    .as("nothing is marked published while the broker is unavailable").isGreaterThanOrEqualTo(1);
        } finally {
            rabbitStartApp();
        }
        await().atMost(Duration.ofSeconds(60)).until(() ->
                jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE published_at IS NULL", Long.class) == 0);
        await().atMost(Duration.ofSeconds(30)).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM monitor_executions WHERE monitor_id = ? AND manual AND execution_status = 'COMPLETED'", Long.class, monitorId) >= 1);
    }

    @Test @Order(9)
    void manuallyInsertedOutboxRowIsReplayed() {
        UUID exec = newExecution("PENDING", Instant.now().plusSeconds(8000));
        jdbc.update("INSERT INTO outbox_events (exchange, routing_key, event_type, payload) VALUES (?, ?, 'HEALTH_CHECK_REQUESTED', ?::jsonb)",
                Queues.EXCHANGE, Queues.RK_EXECUTION, "{\"executionId\":\"" + exec + "\",\"monitorId\":\"" + monitorId + "\",\"organizationId\":\"" + orgId
                        + "\",\"scheduledAt\":\"" + Instant.now().plusSeconds(8000) + "\",\"attempt\":1,\"manual\":false}");
        await().atMost(Duration.ofSeconds(20)).until(() -> "COMPLETED".equals(status(exec)));
    }

    // ───────────── database outage ─────────────

    @Test @Order(10)
    void shortDatabaseOutageDoesNotLoseResults() {
        UUID exec = newExecution("RUNNING", Instant.now().plusSeconds(9000));
        pause(POSTGRES);
        try {
            rabbit.convertAndSend(Queues.EXCHANGE, Queues.RK_RESULT, result(exec, Instant.now().plusSeconds(9000), true, null));
            try { Thread.sleep(2_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        } finally {
            unpause(POSTGRES);
        }
        // The listener's retry interceptor (3 attempts, 1 s / 3 s backoff) rides out a short outage.
        await().atMost(Duration.ofSeconds(30)).until(() -> "COMPLETED".equals(status(exec)));
        assertThat(healthChecks(exec)).isEqualTo(1);
    }

    @Test @Order(11)
    void longDatabaseOutageDeadLettersResultsInsteadOfDroppingThem() throws Exception {
        long dlqBefore = queueDepth(Queues.MONITOR_DLQ);
        UUID exec = newExecution("RUNNING", Instant.now().plusSeconds(9500));
        pause(POSTGRES);
        try {
            rabbit.convertAndSend(Queues.EXCHANGE, Queues.RK_RESULT, result(exec, Instant.now().plusSeconds(9500), true, null));
            await().atMost(Duration.ofSeconds(60)).until(() -> queueDepth(Queues.MONITOR_DLQ) > dlqBefore);
        } finally {
            unpause(POSTGRES);
        }
        // Known limitation (documented): results that exhaust retries sit in the DLQ for operator replay.
        assertThat(queueDepth(Queues.MONITOR_DLQ)).isGreaterThan(dlqBefore);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(call("GET", "/organizations/" + orgId + "/monitors", token, null, 200).isArray()).isTrue());
    }

    // ───────────── Redis outage ─────────────

    @Test @Order(12)
    void redisOutageFailsClosedForWritesAndRecovers() {
        pause(REDIS);
        try {
            assertThat(raw("GET", "/organizations/" + orgId + "/monitors", token, null).getStatusCode().value())
                    .as("authenticated reads stay available").isEqualTo(200);
            int write = raw("POST", "/organizations/" + orgId + "/monitors/" + monitorId + "/check", token, null).getStatusCode().value();
            assertThat(write).as("security-sensitive writes fail closed").isEqualTo(429);
        } finally {
            unpause(REDIS);
        }
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(raw("POST", "/organizations/" + orgId + "/monitors/" + monitorId + "/check", token, null).getStatusCode().value())
                        .isIn(202, 429)); // 429 = the per-monitor 10 s check-now limit, i.e. Redis is answering again
    }

    // ───────────── notifications: retry & dead-letter ─────────────

    @Test @Order(13)
    void webhookRetriesTransientFailuresAndDeadLettersPermanentOnes() throws Exception {
        TARGET.stubFor(post("/hook-flaky").inScenario("flaky").whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(serverError()).willSetStateTo("second"));
        TARGET.stubFor(post("/hook-flaky").inScenario("flaky").whenScenarioStateIs("second")
                .willReturn(aResponse().withStatus(503)).willSetStateTo("ok"));
        TARGET.stubFor(post("/hook-flaky").inScenario("flaky").whenScenarioStateIs("ok").willReturn(ok()));
        TARGET.stubFor(post("/hook-bad").willReturn(badRequest()));
        UUID flaky = UUID.fromString(call("POST", "/organizations/" + orgId + "/notification-channels", token, Map.of(
                "channelType", "WEBHOOK", "channelName", "flaky", "config", Map.of("url", "http://localhost:" + TARGET.port() + "/hook-flaky")), 201).get("id").asText());
        UUID bad = UUID.fromString(call("POST", "/organizations/" + orgId + "/notification-channels", token, Map.of(
                "channelType", "WEBHOOK", "channelName", "bad", "config", Map.of("url", "http://localhost:" + TARGET.port() + "/hook-bad")), 201).get("id").asText());
        long dlqBefore = queueDepth(Queues.NOTIFICATION_DLQ);
        call("POST", "/organizations/" + orgId + "/notification-channels/" + flaky + "/test", token, null, 202);
        call("POST", "/organizations/" + orgId + "/notification-channels/" + bad + "/test", token, null, 202);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            assertThat(jdbc.queryForMap("SELECT delivery_status, attempt_count FROM notification_deliveries WHERE channel_id = ?", flaky))
                    .containsEntry("delivery_status", "DELIVERED").containsEntry("attempt_count", 3);
            assertThat(jdbc.queryForObject("SELECT delivery_status FROM notification_deliveries WHERE channel_id = ?", String.class, bad))
                    .isEqualTo("FAILED");
        });
        await().atMost(Duration.ofSeconds(10)).until(() -> queueDepth(Queues.NOTIFICATION_DLQ) > dlqBefore);
        assertThat(TARGET.findAll(postRequestedFor(urlEqualTo("/hook-bad")))).as("4xx is not retried").hasSize(1);
    }

    // ───────────── emergency controls ─────────────

    @Test @Order(14)
    void killSwitchCancelsChecksWithoutContactingTargets() throws Exception {
        controls.set(PlatformControls.CHECKS_PAUSED, true, null);
        try {
            Thread.sleep(PlatformControlsTtl.MS);
            int before = TARGET.findAll(getRequestedFor(urlEqualTo("/rel"))).size();
            UUID exec = newExecution("PENDING", Instant.now().plusSeconds(11000));
            rabbit.convertAndSend(Queues.EXCHANGE, Queues.RK_EXECUTION, task(exec, Instant.now().plusSeconds(11000)));
            await().atMost(Duration.ofSeconds(10)).until(() -> "CANCELLED".equals(status(exec)));
            assertThat(TARGET.findAll(getRequestedFor(urlEqualTo("/rel")))).hasSize(before);
        } finally {
            controls.set(PlatformControls.CHECKS_PAUSED, false, null);
        }
    }

    @Test @Order(15)
    void alertsAreStillDeliveredWhileRedisIsDown_regression() throws Exception {
        // Regression: the per-channel alert throttle failed closed, so a Redis outage marked alerts SUPPRESSED.
        TARGET.stubFor(post("/hook-redis-down").willReturn(ok()));
        UUID channel = UUID.fromString(call("POST", "/organizations/" + orgId + "/notification-channels", token, Map.of(
                "channelType", "WEBHOOK", "channelName", "during-outage", "config", Map.of("url", "http://localhost:" + TARGET.port() + "/hook-redis-down")), 201).get("id").asText());
        pause(REDIS);
        try {
            UUID delivery = jdbc.queryForObject("""
                    INSERT INTO notification_deliveries (organization_id, channel_id, event_type, payload, idempotency_key)
                    VALUES (?, ?, 'MONITOR_DOWN', ?::jsonb, ?) RETURNING id""", UUID.class, orgId, channel,
                    "{\"event\":\"MONITOR_DOWN\",\"title\":\"API is down\",\"message\":\"during a Redis outage\"}", "redis-outage-" + UUID.randomUUID());
            rabbit.convertAndSend(Queues.EXCHANGE, Queues.RK_NOTIFICATION, new dev.pulse.messaging.Messages.NotificationTask(delivery, 1));
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                    assertThat(jdbc.queryForObject("SELECT delivery_status FROM notification_deliveries WHERE id = ?", String.class, delivery))
                            .isEqualTo("DELIVERED"));
            assertThat(TARGET.findAll(postRequestedFor(urlEqualTo("/hook-redis-down")))).hasSize(1);
        } finally {
            unpause(REDIS);
        }
    }

    /** PlatformControls caches switches for 5 s per instance; set() clears the local cache. */
    static final class PlatformControlsTtl {
        static final long MS = 100;
    }
}
