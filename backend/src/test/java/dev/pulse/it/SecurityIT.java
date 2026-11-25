package dev.pulse.it;

import org.springframework.test.annotation.DirtiesContext;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.JsonNode;
import dev.pulse.auth.Totp;
import dev.pulse.messaging.Messages.CheckResult;
import dev.pulse.messaging.Queues;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mail.SimpleMailMessage;

/** Authentication, MFA, session revocation, tenant isolation, admin controls and abuse limits. */
// Each suite closes its context so cached contexts never keep consuming queues or running jobs
// against the shared broker/database while the next suite runs.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SecurityIT extends IntegrationTestSupport {
    @Autowired RabbitTemplate rabbit;

    static String alice, eve, admin;
    static UUID aliceOrg, eveOrg, aliceMonitor, alicePage, aliceChannel, aliceIncident;

    @BeforeEach
    void setUp() {
        if (alice != null) return;
        alice = signup("alice@security.test");
        eve = signup("eve@security.test");
        admin = signup("admin@pulse.test");
        aliceOrg = createOrg(alice, "Alice Co");
        eveOrg = createOrg(eve, "Eve Co");
        TARGET.stubFor(get("/sec").willReturn(okJson("{\"ok\":true}")));
        aliceMonitor = UUID.fromString(call("POST", "/organizations/" + aliceOrg + "/monitors", alice, Map.of(
                "name", "Alice API", "targetUrl", "http://localhost:" + TARGET.port() + "/sec", "intervalSeconds", 3600), 201).get("id").asText());
        alicePage = UUID.fromString(call("POST", "/organizations/" + aliceOrg + "/status-pages", alice, Map.of(
                "name", "Alice Status", "slug", "alice-status", "components", List.of(Map.of("monitorId", aliceMonitor.toString(), "name", "API"))), 201)
                .get("id").asText());
        aliceChannel = UUID.fromString(call("POST", "/organizations/" + aliceOrg + "/notification-channels", alice, Map.of(
                "channelType", "WEBHOOK", "channelName", "hook", "config", Map.of("url", "http://localhost:" + TARGET.port() + "/hook")), 201)
                .get("id").asText());
        aliceIncident = UUID.fromString(call("POST", "/organizations/" + aliceOrg + "/incidents", alice, Map.of(
                "title", "Manual", "severity", "MAJOR"), 201).get("id").asText());
    }

    // ───────────── tenant isolation (BOLA / IDOR) ─────────────

    @Test @Order(1)
    void anotherTenantGets404OnEveryOrganizationScopedRoute() {
        String o = "/organizations/" + aliceOrg;
        List<String[]> routes = List.of(
                new String[]{"GET", o}, new String[]{"PATCH", o}, new String[]{"DELETE", o},
                new String[]{"GET", o + "/members"}, new String[]{"GET", o + "/invitations"},
                new String[]{"GET", o + "/monitors"}, new String[]{"POST", o + "/monitors"},
                new String[]{"GET", o + "/monitors/" + aliceMonitor}, new String[]{"PATCH", o + "/monitors/" + aliceMonitor},
                new String[]{"DELETE", o + "/monitors/" + aliceMonitor}, new String[]{"POST", o + "/monitors/" + aliceMonitor + "/pause"},
                new String[]{"POST", o + "/monitors/" + aliceMonitor + "/check"}, new String[]{"GET", o + "/monitors/" + aliceMonitor + "/checks"},
                new String[]{"GET", o + "/monitors/" + aliceMonitor + "/uptime/daily"}, new String[]{"GET", o + "/monitors/" + aliceMonitor + "/faultlens"},
                new String[]{"GET", o + "/analytics/overview"}, new String[]{"GET", o + "/analytics/uptime"},
                new String[]{"GET", o + "/analytics/latency?monitorId=" + aliceMonitor}, new String[]{"GET", o + "/analytics/errors"},
                new String[]{"GET", o + "/analytics/export?monitorId=" + aliceMonitor},
                new String[]{"GET", o + "/incidents"}, new String[]{"GET", o + "/incidents/" + aliceIncident},
                new String[]{"POST", o + "/incidents/" + aliceIncident + "/acknowledge"}, new String[]{"POST", o + "/incidents/" + aliceIncident + "/notes"},
                new String[]{"GET", o + "/notification-channels"}, new String[]{"POST", o + "/notification-channels/" + aliceChannel + "/test"},
                new String[]{"GET", o + "/notification-deliveries"}, new String[]{"GET", o + "/notifications"},
                new String[]{"GET", o + "/api-keys"}, new String[]{"GET", o + "/status-pages"},
                new String[]{"GET", o + "/status-pages/" + alicePage}, new String[]{"GET", o + "/status-pages/" + alicePage + "/subscribers"},
                new String[]{"GET", o + "/maintenance-windows"}, new String[]{"GET", o + "/audit-logs"},
                new String[]{"GET", o + "/events/stream"});
        for (String[] r : routes) {
            Object body = r[0].equals("GET") || r[0].equals("DELETE") ? null : Map.of("note", "x", "name", "x");
            assertThat(raw(r[0], r[1], eve, body).getStatusCode().value()).as(r[0] + " " + r[1]).isEqualTo(404);
        }
        // Eve also cannot reach Alice's objects through her OWN organization id.
        String e = "/organizations/" + eveOrg;
        assertThat(raw("GET", e + "/monitors/" + aliceMonitor, eve, null).getStatusCode().value()).isEqualTo(404);
        assertThat(raw("GET", e + "/monitors/" + aliceMonitor + "/faultlens", eve, null).getStatusCode().value()).isEqualTo(404);
        assertThat(raw("GET", e + "/incidents/" + aliceIncident, eve, null).getStatusCode().value()).isEqualTo(404);
        assertThat(raw("GET", e + "/status-pages/" + alicePage, eve, null).getStatusCode().value()).isEqualTo(404);
        assertThat(raw("DELETE", e + "/notification-channels/" + aliceChannel, eve, null).getStatusCode().value()).isEqualTo(404);
        assertThat(raw("GET", e + "/analytics/export?monitorId=" + aliceMonitor, eve, null).getStatusCode().value()).isEqualTo(404);
        // Nothing was changed.
        assertThat(jdbc.queryForObject("SELECT name FROM organizations WHERE id = ?", String.class, aliceOrg)).isEqualTo("Alice Co");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM monitors WHERE id = ?", Integer.class, aliceMonitor)).isEqualTo(1);
    }

    @Test @Order(2)
    void unauthenticatedAndForgedTokensAreRejected() {
        assertThat(raw("GET", "/organizations/" + aliceOrg + "/monitors", null, null).getStatusCode().value()).isEqualTo(401);
        assertThat(raw("GET", "/auth/me", "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ4In0.forged", null).getStatusCode().value()).isEqualTo(401);
        assertThat(raw("GET", "/auth/me", "pulse_abcdef_notarealkey", null).getStatusCode().value()).isEqualTo(401);
        String[] parts = alice.split("\\.");
        String tampered = parts[0] + "." + parts[1] + "." + new StringBuilder(parts[2]).reverse();
        assertThat(raw("GET", "/auth/me", tampered, null).getStatusCode().value()).isEqualTo(401);
    }

    // ───────────── sessions & MFA ─────────────

    @Test @Order(3)
    void logoutEverywhereRevokesExistingAccessTokensImmediately() {
        String t = signup("sessions@security.test");
        call("GET", "/auth/me", t, null, 200);
        call("POST", "/auth/logout-all", t, null, 204);
        assertThat(raw("GET", "/auth/me", t, null).getStatusCode().value()).isEqualTo(401);
        String fresh = login("sessions@security.test", "correct-horse-battery").get("accessToken").asText();
        call("GET", "/auth/me", fresh, null, 200);
    }

    @Test @Order(4)
    void totpEnrolmentLoginReplayAndRecoveryCodes() throws Exception {
        String email = "mfa@security.test";
        String t = signup(email);
        JsonNode setup = call("POST", "/auth/mfa/setup", t, null, 200);
        String secret = setup.get("secret").asText();
        assertThat(setup.get("otpauthUri").asText()).startsWith("otpauth://totp/Pulse").contains("secret=" + secret);
        assertThat(jdbc.queryForObject("SELECT totp_secret_encrypted IS NOT NULL AND position(convert_to(?, 'UTF8') in totp_secret_encrypted) = 0 FROM users WHERE email = ?",
                Boolean.class, secret, email)).as("secret stored encrypted, not in clear").isTrue();
        call("POST", "/auth/mfa/enable", t, Map.of("code", "000000"), 400);
        JsonNode enabled = call("POST", "/auth/mfa/enable", t, Map.of("code", Totp.code(secret, Totp.step(Instant.now()))), 200);
        List<String> codes = new ArrayList<>();
        enabled.get("recoveryCodes").forEach(c -> codes.add(c.asText()));
        assertThat(codes).hasSize(10).doesNotHaveDuplicates();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_recovery_codes rc JOIN users u ON u.id = rc.user_id WHERE u.email = ? AND rc.code_hash = ?",
                Integer.class, email, codes.get(0))).as("recovery codes are stored hashed").isZero();

        JsonNode challenge = login(email, "correct-horse-battery");
        assertThat(challenge.get("mfaRequired").asBoolean()).isTrue();
        assertThat(challenge.get("accessToken").isNull()).isTrue();
        String mfaToken = challenge.get("mfaToken").asText();
        // The code used for enrolment cannot be replayed.
        String usedCode = Totp.code(secret, Totp.step(Instant.now()));
        assertThat(raw("POST", "/auth/mfa/verify", null, Map.of("mfaToken", mfaToken, "code", usedCode)).getStatusCode().value()).isEqualTo(401);
        JsonNode session = call("POST", "/auth/mfa/verify", null, Map.of("mfaToken", mfaToken, "recoveryCode", codes.get(0)), 200);
        call("GET", "/auth/me", session.get("accessToken").asText(), null, 200);
        assertThat(call("GET", "/auth/me", session.get("accessToken").asText(), null, 200).get("twoFactorEnabled").asBoolean()).isTrue();
        // Recovery codes are single-use; challenge tokens are single-use.
        String m2 = login(email, "correct-horse-battery").get("mfaToken").asText();
        assertThat(raw("POST", "/auth/mfa/verify", null, Map.of("mfaToken", m2, "recoveryCode", codes.get(0))).getStatusCode().value()).isEqualTo(401);
        assertThat(raw("POST", "/auth/mfa/verify", null, Map.of("mfaToken", mfaToken, "recoveryCode", codes.get(1))).getStatusCode().value()).isEqualTo(401);
        // Disabling requires the password AND a second factor.
        String st = session.get("accessToken").asText();
        call("POST", "/auth/mfa/disable", st, Map.of("password", "wrong-password", "recoveryCode", codes.get(2)), 400);
        call("POST", "/auth/mfa/disable", st, Map.of("password", "correct-horse-battery"), 400);
        call("POST", "/auth/mfa/disable", st, Map.of("password", "correct-horse-battery", "recoveryCode", codes.get(2)), 204);
        assertThat(login(email, "correct-horse-battery").get("accessToken").isNull()).isFalse();
    }

    @Test @Order(5)
    void mfaChallengeLocksAfterFiveWrongCodes() throws Exception {
        String email = "mfa-brute@security.test";
        String t = signup(email);
        String secret = call("POST", "/auth/mfa/setup", t, null, 200).get("secret").asText();
        call("POST", "/auth/mfa/enable", t, Map.of("code", Totp.code(secret, Totp.step(Instant.now()))), 200);
        String mfaToken = login(email, "correct-horse-battery").get("mfaToken").asText();
        for (int i = 0; i < 5; i++) {
            assertThat(raw("POST", "/auth/mfa/verify", null, Map.of("mfaToken", mfaToken, "code", "12345" + i)).getStatusCode().value()).isEqualTo(401);
        }
        // Even a valid code is refused once the challenge is burned.
        String next = Totp.code(secret, Totp.step(Instant.now()) + 1);
        JsonNode r = raw("POST", "/auth/mfa/verify", null, Map.of("mfaToken", mfaToken, "code", next)).getBody();
        assertThat(r.get("code").asText()).isEqualTo("mfa_expired");
    }

    // ───────────── admin controls & suspension ─────────────

    @Test @Order(6)
    void adminSurfaceIsInvisibleToOrdinaryUsers() {
        assertThat(raw("GET", "/admin/usage", alice, null).getStatusCode().value()).isEqualTo(404);
        assertThat(raw("POST", "/admin/controls", alice, Map.of("key", "checks_paused", "value", true, "reason", "x")).getStatusCode().value()).isEqualTo(404);
        call("GET", "/admin/usage", admin, null, 200);
        call("POST", "/admin/controls", admin, Map.of("key", "checks_paused", "value", true), 400); // reason required
    }

    @Test @Order(7)
    void suspendedUserLosesAccessAndSuspendedOrgIsReadOnly() {
        String t = signup("suspend@security.test");
        UUID org = createOrg(t, "Suspend Co");
        UUID uid = UUID.fromString(call("GET", "/auth/me", t, null, 200).get("id").asText());
        call("POST", "/admin/organizations/" + org + "/suspend", admin, Map.of("reason", "abuse report"), 204);
        call("GET", "/organizations/" + org + "/monitors", t, null, 200);
        JsonNode denied = call("POST", "/organizations/" + org + "/monitors", t, Map.of("name", "x", "targetUrl", "http://example.com", "intervalSeconds", 3600), 403);
        assertThat(denied.get("code").asText()).isEqualTo("organization_suspended");

        call("POST", "/admin/users/" + uid + "/suspend", admin, Map.of("reason", "abuse"), 204);
        assertThat(raw("GET", "/auth/me", t, null).getStatusCode().value()).isEqualTo(401);
        assertThat(raw("POST", "/auth/login", null, Map.of("email", "suspend@security.test", "password", "correct-horse-battery")).getBody()
                .get("code").asText()).isEqualTo("account_suspended");
        call("POST", "/admin/users/" + uid + "/unsuspend", admin, null, 204);
        assertThat(login("suspend@security.test", "correct-horse-battery").get("accessToken").isNull()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM platform_audit_logs WHERE target_id = ?", Integer.class, uid.toString())).isEqualTo(2);
    }

    // ───────────── API keys ─────────────

    @Test @Order(8)
    void apiKeysAreScopedAndBoundToOneOrganization() {
        JsonNode created = call("POST", "/organizations/" + aliceOrg + "/api-keys", alice, Map.of("name", "ro", "scopes", List.of("monitors:read")), 201);
        String key = created.get("secret").asText();
        call("GET", "/organizations/" + aliceOrg + "/monitors", key, null, 200);
        call("PATCH", "/organizations/" + aliceOrg + "/monitors/" + aliceMonitor, key, Map.of("name", "pwned"), 403);
        call("GET", "/organizations/" + aliceOrg + "/incidents", key, null, 403);
        call("GET", "/organizations/" + eveOrg + "/monitors", key, null, 404);
        call("GET", "/organizations/" + aliceOrg + "/api-keys", key, null, 403);
        call("POST", "/auth/logout-all", key, null, 403); // user-only endpoint
        call("POST", "/organizations/" + aliceOrg + "/api-keys", alice, Map.of("name", "bad", "scopes", List.of("admin:everything")), 400);
    }

    // ───────────── abuse limits & request hygiene ─────────────

    @Test @Order(9)
    void perDestinationQuotaPreventsAmplificationAgainstOneHost() {
        String t = signup("quota@security.test");
        UUID org = createOrg(t, "Quota Co");
        int created = 0, status = 0;
        for (int i = 0; i < 12; i++) {
            status = raw("POST", "/organizations/" + org + "/monitors", t, Map.of("name", "q" + i,
                    "targetUrl", "http://localhost:" + TARGET.port() + "/sec?i=" + i, "intervalSeconds", 3600)).getStatusCode().value();
            if (status == 201) created++;
            else break;
        }
        assertThat(created).isLessThanOrEqualTo(10);
        assertThat(status).isIn(402, 503); // destination quota, or the global cap of this shared test JVM
    }

    @Test @Order(10)
    void oversizedBodiesAreRejectedAndSecurityHeadersAreSet() {
        var res = http().post().uri("/auth/forgot-password").contentType(MediaType.APPLICATION_JSON)
                .body("{\"email\":\"" + "a".repeat(300_000) + "@x.com\"}").retrieve().toEntity(String.class);
        assertThat(res.getStatusCode().value()).isEqualTo(413);
        var api = raw("GET", "/organizations", alice, null);
        assertThat(api.getHeaders().getFirst("Content-Security-Policy")).contains("default-src 'none'").contains("frame-ancestors 'none'");
        assertThat(api.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
    }

    // ───────────── public status page subscriptions ─────────────

    @Test @Order(11)
    void statusSubscriptionDoubleOptInAndIncidentDelivery() {
        var first = call("POST", "/public/status/alice-status/subscribe", null, Map.of("email", "subscriber@example.com"), 202);
        var again = call("POST", "/public/status/alice-status/subscribe", null, Map.of("email", "subscriber@example.com"), 202);
        assertThat(again).as("no enumeration of existing subscribers").isEqualTo(first);
        ArgumentCaptor<SimpleMailMessage> mail = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, atLeastOnce()).send(mail.capture());
        String confirmMail = mail.getAllValues().stream().map(SimpleMailMessage::getText).filter(x -> x.contains("subscription?confirm="))
                .reduce((a, b) -> b).orElseThrow();
        String confirm = confirmMail.replaceAll("(?s).*subscription\\?confirm=(\\S+).*", "$1");
        JsonNode prefs = call("POST", "/public/status/subscriptions/confirm", null, Map.of("token", confirm), 200);
        assertThat(prefs.get("confirmed").asBoolean()).isTrue();
        assertThat(prefs.get("email").asText()).isEqualTo("s***@example.com");

        // An automatic downtime incident on the component's monitor reaches the subscriber.
        for (int i = 0; i < 2; i++) {
            UUID exec = jdbc.queryForObject("INSERT INTO monitor_executions (monitor_id, scheduled_at, execution_status) VALUES (?, ?, 'RUNNING') RETURNING id",
                    UUID.class, aliceMonitor, java.sql.Timestamp.from(Instant.now().plusSeconds(20000 + i)));
            rabbit.convertAndSend(Queues.EXCHANGE, Queues.RK_RESULT, new CheckResult(exec, aliceMonitor, aliceOrg, Instant.now().plusSeconds(20000 + i),
                    Instant.now(), false, null, 500, null, null, null, null, null, "HTTP_SERVER_ERROR", "boom", "test", null));
            // Results are consumed concurrently and an older result is (correctly) discarded once a newer one was
            // processed, so wait for each before sending the next; otherwise only one failure may count.
            await().atMost(Duration.ofSeconds(20)).until(() -> "COMPLETED".equals(jdbc.queryForObject(
                    "SELECT execution_status FROM monitor_executions WHERE id = ?", String.class, exec)));
        }
        await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM status_subscriber_deliveries d JOIN status_page_subscribers s ON s.id = d.subscriber_id "
                        + "WHERE s.email = 'subscriber@example.com' AND d.delivery_status = 'DELIVERED' AND d.event_type = 'INCIDENT_CREATED'", Integer.class) == 1);
        verify(mailSender, atLeastOnce()).send(any(SimpleMailMessage.class));
        String manageLink = mailSenderTexts().stream().filter(x -> x.contains("Service disruption") || x.contains("investigating"))
                .findFirst().orElseThrow();
        String manage = manageLink.replaceAll("(?s).*subscription\\?manage=(\\S+).*", "$1");
        call("POST", "/public/status/subscriptions/" + manage + "/unsubscribe", null, null, 200);
        assertThat(jdbc.queryForObject("SELECT unsubscribed_at IS NOT NULL FROM status_page_subscribers WHERE email = 'subscriber@example.com'", Boolean.class)).isTrue();
        assertThat(raw("GET", "/public/status/subscriptions/not-a-token", null, null).getStatusCode().value()).isEqualTo(404);
    }

    List<String> mailSenderTexts() {
        ArgumentCaptor<SimpleMailMessage> c = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, atLeastOnce()).send(c.capture());
        return c.getAllValues().stream().map(SimpleMailMessage::getText).toList();
    }
}
