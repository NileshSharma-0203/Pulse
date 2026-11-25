package dev.pulse.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

/**
 * Shared real infrastructure for the reliability and security integration suites. Containers are
 * singletons (started once per JVM) so the Spring context can be cached across test classes.
 * Fault injection uses the Docker API: {@link #pause}/{@link #unpause} make a dependency
 * unresponsive without changing its mapped ports; RabbitMQ is restarted for real via rabbitmqctl.
 */
public abstract class IntegrationTestSupport {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4.2-management-alpine");
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    static final WireMockServer TARGET = new WireMockServer(0);

    static {
        POSTGRES.start();
        RABBIT.start();
        REDIS.start();
        TARGET.start();
    }

    @DynamicPropertySource
    static void infra(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.datasource.hikari.data-source-properties.socketTimeout", () -> "8");
        // Like production, every process shares one key (test-only value, not a secret).
        r.add("pulse.security.encryption-key", () -> "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=");
        r.add("spring.rabbitmq.host", RABBIT::getHost);
        r.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        r.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        r.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
        r.add("spring.data.redis.url", () -> "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
        r.add("pulse.monitoring.allow-private-targets", () -> "true");
        r.add("pulse.default-plan", () -> "TEAM");
        r.add("pulse.scheduler.poll-ms", () -> "200");
        r.add("pulse.outbox.poll-ms", () -> "100");
        r.add("pulse.notifications.retry-base-ms", () -> "300");
        r.add("pulse.worker.retry-base-ms", () -> "300");
        r.add("pulse.subscriptions.poll-ms", () -> "300");
        r.add("pulse.scheduler.lease-reaper-ms", () -> "1000");
        r.add("pulse.security.jwt-secret", () -> "integration-test-secret-that-is-long-enough-123");
        r.add("pulse.platform-admin-emails", () -> "admin@pulse.test");
    }

    @MockitoBean JavaMailSender mailSender;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @LocalServerPort int port;

    // ───────────── fault injection ─────────────

    static void pause(GenericContainer<?> c) {
        c.getDockerClient().pauseContainerCmd(c.getContainerId()).exec();
    }

    static void unpause(GenericContainer<?> c) {
        c.getDockerClient().unpauseContainerCmd(c.getContainerId()).exec();
    }

    static void rabbitStopApp() throws Exception {
        assertThat(RABBIT.execInContainer("rabbitmqctl", "stop_app").getExitCode()).isZero();
    }

    static void rabbitStartApp() throws Exception {
        assertThat(RABBIT.execInContainer("rabbitmqctl", "start_app").getExitCode()).isZero();
    }

    static long queueDepth(String queue) throws Exception {
        var r = RABBIT.execInContainer("rabbitmqctl", "-q", "list_queues", "name", "messages");
        for (String line : r.getStdout().split("\n")) {
            String[] p = line.trim().split("\\s+");
            if (p.length == 2 && p[0].equals(queue)) return Long.parseLong(p[1]);
        }
        return -1;
    }

    // ───────────── HTTP helpers ─────────────

    RestClient http() {
        return RestClient.builder()
                .messageConverters(converters -> {
                    converters.add(0, new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter(mapper));
                    converters.add(0, new org.springframework.http.converter.StringHttpMessageConverter(java.nio.charset.StandardCharsets.UTF_8));
                })
                .baseUrl("http://localhost:" + port + "/api/v1")
                .defaultStatusHandler(HttpStatusCode::isError, (req, res) -> {}).build();
    }

    /** Each simulated user arrives from its own client IP (honoured only from trusted local proxies),
     *  so per-IP registration/login limits do not couple unrelated tests. */
    static final java.util.concurrent.atomic.AtomicInteger CLIENT_IP = new java.util.concurrent.atomic.AtomicInteger(10);

    String signup(String email) {
        String ip = "198.51.100." + CLIENT_IP.incrementAndGet();
        http().post().uri("/auth/register").header("X-Forwarded-For", ip).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("email", email, "password", "correct-horse-battery", "fullName", "Test " + email)).retrieve().toBodilessEntity();
        jdbc.update("UPDATE users SET email_verified = true WHERE email = ?", email);
        return login(email, "correct-horse-battery").get("accessToken").asText();
    }

    JsonNode login(String email, String password) {
        return http().post().uri("/auth/login").header("X-Forwarded-For", "198.51.100." + CLIENT_IP.incrementAndGet())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("email", email, "password", password)).retrieve().body(JsonNode.class);
    }

    ResponseEntity<JsonNode> raw(String method, String uri, String token, Object body) {
        var spec = http().method(org.springframework.http.HttpMethod.valueOf(method)).uri(uri);
        if (token != null) spec = spec.header("Authorization", "Bearer " + token);
        if (body != null) spec = spec.contentType(MediaType.APPLICATION_JSON).body(body);
        return spec.retrieve().toEntity(JsonNode.class);
    }

    JsonNode call(String method, String uri, String token, Object body, int expectStatus) {
        var entity = raw(method, uri, token, body);
        assertThat(entity.getStatusCode().value()).as(method + " " + uri + " -> " + entity.getBody()).isEqualTo(expectStatus);
        return entity.getBody();
    }

    java.util.UUID createOrg(String token, String name) {
        return java.util.UUID.fromString(call("POST", "/organizations", token, Map.of("name", name), 201).get("id").asText());
    }
}
