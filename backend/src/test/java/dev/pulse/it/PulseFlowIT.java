package dev.pulse.it;

import org.springframework.test.annotation.DirtiesContext;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import dev.pulse.messaging.Messages.CheckResult;
import dev.pulse.messaging.Queues;
import dev.pulse.scheduler.MonitorScheduler;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.junit.jupiter.api.*;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * End-to-end test of the distributed pipeline against real PostgreSQL, RabbitMQ and Redis:
 * API → scheduler → outbox → RabbitMQ → worker → result processor → incidents → notifications.
 */
@Testcontainers
// Each suite closes its context so cached contexts never keep consuming queues or running jobs
// against the shared broker/database while the next suite runs.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "pulse.monitoring.allow-private-targets=true",
        "pulse.monitoring.global-monitor-limit=3",
        "pulse.default-plan=TEAM",
        "pulse.scheduler.poll-ms=200",
        "pulse.outbox.poll-ms=100",
        "pulse.security.jwt-secret=integration-test-secret-that-is-long-enough-123"
})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PulseFlowIT {
    @Container @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");
    @Container @ServiceConnection
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:4.2-management-alpine");
    @Container @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static WireMockServer target = new WireMockServer(0);

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        if (!target.isRunning()) target.start();
    }

    @AfterAll
    static void stop() {
        target.stop();
    }

    @MockitoBean JavaMailSender mailSender;
    @Autowired JdbcTemplate jdbc;
    @Autowired RabbitTemplate rabbitTemplate;
    @Autowired MonitorScheduler scheduler;
    @Autowired ObjectMapper mapper;
    @LocalServerPort int port;

    static String ownerToken;
    static UUID orgId;
    static UUID monitorId;

    RestClient http() {
        return RestClient.builder()
                .messageConverters(converters -> {
                    converters.add(0,
                        new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter(mapper));
                    converters.add(0,
                        new org.springframework.http.converter.StringHttpMessageConverter(
                            java.nio.charset.StandardCharsets.UTF_8));
                })
                .baseUrl("http://localhost:" + port + "/api/v1")
                .defaultStatusHandler(HttpStatusCode::isError, (req, res) -> {}).build();
    }

    String signup(String email) {
        http().post().uri("/auth/register").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("email", email, "password", "correct-horse-battery", "fullName", "Test " + email)).retrieve().toBodilessEntity();
        jdbc.update("UPDATE users SET email_verified = true WHERE email = ?", email);
        JsonNode res = http().post().uri("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("email", email, "password", "correct-horse-battery")).retrieve().body(JsonNode.class);
        return res.get("accessToken").asText();
    }

    JsonNode call(String method, String uri, String token, Object body, int expectStatus) {
        var spec = http().method(org.springframework.http.HttpMethod.valueOf(method)).uri(uri)
                .header("Authorization", "Bearer " + token);
        if (body != null) spec = spec.contentType(MediaType.APPLICATION_JSON).body(body);
        var entity = spec.retrieve().toEntity(JsonNode.class);
        assertThat(entity.getStatusCode().value()).as(method + " " + uri + " -> " + entity.getBody()).isEqualTo(expectStatus);
        return entity.getBody();
    }

    @Test @Order(1)
    void unauthenticatedRequestsAreRejected() {
        var res = http().get().uri("/organizations").retrieve().toEntity(String.class);
        assertThat(res.getStatusCode().value()).isEqualTo(401);
    }

    @Test @Order(2)
    void loginRequiresCorrectPasswordAndDoesNotEnumerate() {
        var unknown = http().post().uri("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("email", "nobody@example.com", "password", "whatever-123")).retrieve().toEntity(JsonNode.class);
        assertThat(unknown.getStatusCode().value()).isEqualTo(401);
        assertThat(unknown.getBody().get("code").asText()).isEqualTo("invalid_credentials");
    }

    @Test @Order(3)
    void ownerCreatesOrganizationAndMonitor() {
        ownerToken = signup("owner@example.com");
        orgId = UUID.fromString(call("POST", "/organizations", ownerToken, Map.of("name", "Acme"), 201).get("id").asText());
        target.stubFor(get("/health").willReturn(okJson("{\"ok\":true}")));
        JsonNode m = call("POST", "/organizations/" + orgId + "/monitors", ownerToken, Map.of(
                "name", "Acme API", "targetUrl", "http://localhost:" + target.port() + "/health",
                "intervalSeconds", 30, "failureThreshold", 2, "recoveryThreshold", 1), 201);
        monitorId = UUID.fromString(m.get("id").asText());
        assertThat(m.get("currentStatus").asText()).isEqualTo("PENDING");
    }

    @Test @Order(4)
    void rejectsMutatingMethodsWithoutAuthorizationConfirmation() {
        call("POST", "/organizations/" + orgId + "/monitors", ownerToken, Map.of(
                "name", "Danger", "targetUrl", "http://localhost:" + target.port() + "/x", "httpMethod", "DELETE",
                "intervalSeconds", 60), 400);
    }

    @Test @Order(5)
    void scheduledCheckMakesMonitorOperational() {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            JsonNode m = call("GET", "/organizations/" + orgId + "/monitors/" + monitorId, ownerToken, null, 200);
            assertThat(m.get("currentStatus").asText()).isEqualTo("OPERATIONAL");
        });
        JsonNode checks = call("GET", "/organizations/" + orgId + "/monitors/" + monitorId + "/checks", ownerToken, null, 200);
        assertThat(checks.get(0).get("successful").asBoolean()).isTrue();
    }

    @Test @Order(6)
    void otherTenantsCannotSeeTheOrganization() {
        String eve = signup("eve@example.com");
        call("GET", "/organizations/" + orgId, eve, null, 404);
        call("GET", "/organizations/" + orgId + "/monitors/" + monitorId, eve, null, 404);
        call("DELETE", "/organizations/" + orgId + "/monitors/" + monitorId, eve, null, 404);
        call("GET", "/organizations/" + orgId + "/incidents", eve, null, 404);
    }

    @Test @Order(7)
    void viewersAreReadOnly() {
        String viewer = signup("viewer@example.com");
        UUID viewerId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'viewer@example.com'", UUID.class);
        jdbc.update("INSERT INTO organization_members (organization_id, user_id, role) VALUES (?, ?, 'VIEWER')", orgId, viewerId);
        call("GET", "/organizations/" + orgId + "/monitors", viewer, null, 200);
        call("POST", "/organizations/" + orgId + "/monitors/" + monitorId + "/pause", viewer, null, 403);
        call("POST", "/organizations/" + orgId + "/api-keys", viewer, Map.of("name", "k", "scopes", List.of("monitors:read")), 403);
    }

    @Test @Order(8)
    void failuresOpenIncidentAndRecoveryResolvesIt() {
        target.stubFor(get("/health").willReturn(serverError()));
        for (int i = 0; i < 2; i++) {
            call("POST", "/organizations/" + orgId + "/monitors/" + monitorId + "/check", ownerToken, null, 202);
            int expected = i + 1;
            await().atMost(Duration.ofSeconds(15)).until(() -> jdbc.queryForObject(
                    "SELECT count(*) FROM health_checks WHERE monitor_id = ? AND NOT is_successful", Integer.class, monitorId) >= expected);
            jdbc.execute("SELECT 1");
            redisFlushCheckNowLimit();
        }
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            JsonNode inc = call("GET", "/organizations/" + orgId + "/incidents?active=true", ownerToken, null, 200);
            assertThat(inc.get("totalItems").asInt()).isEqualTo(1);
            assertThat(inc.get("items").get(0).get("severity").asText()).isEqualTo("CRITICAL");
        });
        assertThat(call("GET", "/organizations/" + orgId + "/monitors/" + monitorId, ownerToken, null, 200)
                .get("currentStatus").asText()).isEqualTo("DOWN");

        target.stubFor(get("/health").willReturn(okJson("{\"ok\":true}")));
        call("POST", "/organizations/" + orgId + "/monitors/" + monitorId + "/check", ownerToken, null, 202);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            JsonNode inc = call("GET", "/organizations/" + orgId + "/incidents", ownerToken, null, 200);
            assertThat(inc.get("items").get(0).get("status").asText()).isEqualTo("RESOLVED");
        });
        Integer open = jdbc.queryForObject("SELECT count(*) FROM incidents WHERE monitor_id = ? AND status <> 'RESOLVED'", Integer.class, monitorId);
        assertThat(open).isZero();
    }

    private void redisFlushCheckNowLimit() {
        // the immediate-check endpoint is rate limited to 1 per 10 s per monitor
        try {
            Thread.sleep(10_500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test @Order(9)
    void duplicateResultMessagesAreProcessedOnce() {
        UUID execId = jdbc.queryForObject("""
                INSERT INTO monitor_executions (monitor_id, scheduled_at, execution_status) VALUES (?, now() + interval '1 hour', 'RUNNING') RETURNING id""",
                UUID.class, monitorId);
        CheckResult r = new CheckResult(execId, monitorId, orgId, Instant.now(), Instant.now(), true, 42, 200,
                1, null, null, 40, 10L, null, null, "test", null);
        rabbitTemplate.convertAndSend(Queues.EXCHANGE, Queues.RK_RESULT, r);
        rabbitTemplate.convertAndSend(Queues.EXCHANGE, Queues.RK_RESULT, r);
        rabbitTemplate.convertAndSend(Queues.EXCHANGE, Queues.RK_RESULT, r);
        await().atMost(Duration.ofSeconds(10)).until(() -> "COMPLETED".equals(jdbc.queryForObject(
                "SELECT execution_status FROM monitor_executions WHERE id = ?", String.class, execId)));
        await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("SELECT count(*) FROM health_checks WHERE execution_id = ?", Integer.class, execId)).isEqualTo(1));
    }

    @Test @Order(10)
    void concurrentSchedulersNeverDoubleSchedule() {
        jdbc.update("UPDATE monitors SET next_check_at = now() - interval '1 second' WHERE id = ?", monitorId);
        long before = jdbc.queryForObject("SELECT count(*) FROM monitor_executions WHERE monitor_id = ?", Long.class, monitorId);
        List<CompletableFuture<Integer>> runs = IntStream.range(0, 8)
                .mapToObj(i -> CompletableFuture.supplyAsync(scheduler::scheduleBatch)).toList();
        runs.forEach(CompletableFuture::join);
        long after = jdbc.queryForObject("SELECT count(*) FROM monitor_executions WHERE monitor_id = ?", Long.class, monitorId);
        assertThat(after - before).isLessThanOrEqualTo(1);
    }

    @Test @Order(11)
    void apiKeysAreScopedToOneOrganization() {
        JsonNode created = call("POST", "/organizations/" + orgId + "/api-keys", ownerToken,
                Map.of("name", "ci", "scopes", List.of("monitors:read")), 201);
        String key = created.get("secret").asText();
        assertThat(key).startsWith("pulse_");
        assertThat(jdbc.queryForObject("SELECT key_hash FROM api_keys WHERE id = ?::uuid", String.class,
                created.get("key").get("id").asText())).doesNotContain(key);
        call("GET", "/organizations/" + orgId + "/monitors", key, null, 200);
        call("POST", "/organizations/" + orgId + "/monitors", key, Map.of("name", "x"), 403);
        call("GET", "/organizations/" + orgId + "/api-keys", key, null, 403);
        call("DELETE", "/organizations/" + orgId + "/api-keys/" + created.get("key").get("id").asText(), ownerToken, null, 204);
        call("GET", "/organizations/" + orgId + "/monitors", key, null, 401);
    }

    @Test @Order(12)
    void publicStatusPageHidesInternals() {
        call("POST", "/organizations/" + orgId + "/status-pages", ownerToken, Map.of("name", "Acme Status", "slug", "acme-it",
                "components", List.of(Map.of("monitorId", monitorId.toString(), "name", "API"))), 201);
        var res = http().get().uri("/public/status/acme-it").retrieve().toEntity(String.class);
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        assertThat(res.getBody()).contains("\"API\"").doesNotContain("localhost").doesNotContain(monitorId.toString());
    }

    @Test @Order(13)
    void olderScheduledResultCannotOverwriteNewerState() {
        // Stop automatic scheduling without marking the monitor inactive.
        jdbc.update("UPDATE monitors SET next_check_at = now() + interval '2 hours' WHERE id = ?", monitorId);
        Instant newer = Instant.now().plusSeconds(600);
        Instant older = newer.minusSeconds(30);
        UUID newerId = jdbc.queryForObject("INSERT INTO monitor_executions (monitor_id, scheduled_at, execution_status) VALUES (?, ?, 'RUNNING') RETURNING id",
                UUID.class, monitorId, java.sql.Timestamp.from(newer));
        UUID olderId = jdbc.queryForObject("INSERT INTO monitor_executions (monitor_id, scheduled_at, execution_status) VALUES (?, ?, 'RUNNING') RETURNING id",
                UUID.class, monitorId, java.sql.Timestamp.from(older));
        Instant checked = Instant.now().plusSeconds(2);
        rabbitTemplate.convertAndSend(Queues.EXCHANGE, Queues.RK_RESULT, new CheckResult(newerId, monitorId, orgId,
                newer, checked, true, 43, 200, null, null, null, null, null, null, null, "test", null));
        await().atMost(Duration.ofSeconds(10)).until(() -> "COMPLETED".equals(jdbc.queryForObject(
                "SELECT execution_status FROM monitor_executions WHERE id = ?", String.class, newerId)));
        rabbitTemplate.convertAndSend(Queues.EXCHANGE, Queues.RK_RESULT, new CheckResult(olderId, monitorId, orgId,
                older, checked.plusSeconds(1), false, 999, 500, null, null, null, null, null, "HTTP_SERVER_ERROR", "test", "test", null));
        await().atMost(Duration.ofSeconds(10)).until(() -> "COMPLETED".equals(jdbc.queryForObject(
                "SELECT execution_status FROM monitor_executions WHERE id = ?", String.class, olderId)));
        assertThat(jdbc.queryForObject("SELECT last_response_time_ms FROM monitors WHERE id = ?", Integer.class, monitorId)).isEqualTo(43);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM health_checks WHERE execution_id = ?", Integer.class, olderId)).isEqualTo(1);
    }


    @Test @Order(14)
    void concurrentMonitorCreationHonorsGlobalCapacity() {
        var runs = IntStream.range(0, 4).mapToObj(i -> CompletableFuture.supplyAsync(() ->
                http().post().uri("/organizations/" + orgId + "/monitors")
                        .header("Authorization", "Bearer " + ownerToken).contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("name", "capacity-" + i, "targetUrl", "http://localhost:" + target.port() + "/health", "intervalSeconds", 60))
                        .retrieve().toEntity(JsonNode.class).getStatusCode().value())).toList();
        var statuses = runs.stream().map(CompletableFuture::join).toList();
        assertThat(statuses).containsExactlyInAnyOrder(201, 201, 503, 503);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM monitors", Long.class)).isEqualTo(3L);
    }

}
