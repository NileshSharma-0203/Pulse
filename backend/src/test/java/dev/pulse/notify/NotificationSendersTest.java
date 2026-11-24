package dev.pulse.notify;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import dev.pulse.TestProps;
import dev.pulse.auth.MailService;
import dev.pulse.common.Crypto;
import dev.pulse.security.SafeHttpClient;
import dev.pulse.security.SsrfGuard;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.*;

class NotificationSendersTest {
    static WireMockServer wm = new WireMockServer(0);
    static NotificationSenders senders;
    static NotificationSenders strictSenders;
    static MailService mail = mock(MailService.class);

    @BeforeAll
    static void start() {
        wm.start();
        var props = TestProps.props(true);
        var guard = new SsrfGuard(props);
        senders = new NotificationSenders(mail, new SafeHttpClient(guard, props), guard, new ObjectMapper());
        var strictProps = TestProps.props(false);
        var strict = new SsrfGuard(strictProps);
        strictSenders = new NotificationSenders(mail, new SafeHttpClient(strict, strictProps), strict, new ObjectMapper());
    }

    @AfterAll
    static void stop() {
        wm.stop();
    }

    @BeforeEach
    void resetAll() {
        wm.resetAll();
        reset(mail);
    }

    Map<String, Object> payload() {
        return Map.of("event", "MONITOR_DOWN", "title", "API is down", "message", "Failed twice", "url", "https://pulse.example/app");
    }

    String url(String path) {
        return "http://localhost:" + wm.port() + path;
    }

    @Test
    void successfulWebhookIsNotReportedAsFailure_regression() throws Exception {
        // Regression: closing an aborted 2xx response threw, turning every delivered webhook into a
        // retry (6 duplicate deliveries) that finally ended as FAILED.
        wm.stubFor(post("/ok").willReturn(ok("x".repeat(200_000))));
        senders.send("WEBHOOK", Map.of("url", url("/ok")), payload());
        wm.verify(1, postRequestedFor(urlEqualTo("/ok")));
    }

    @Test
    void webhookIsSignedWithHmacOverTimestampAndBody() throws Exception {
        wm.stubFor(post("/signed").willReturn(noContent()));
        senders.send("WEBHOOK", Map.of("url", url("/signed"), "secret", "s3cret"), payload());
        var req = wm.findAll(postRequestedFor(urlEqualTo("/signed"))).get(0);
        String ts = req.getHeader("X-Pulse-Timestamp");
        String expected = "sha256=" + Crypto.hmacSha256Hex("s3cret", ts + "." + req.getBodyAsString());
        assertThat(req.getHeader("X-Pulse-Signature")).isEqualTo(expected);
        assertThat(Long.parseLong(ts)).isCloseTo(System.currentTimeMillis() / 1000, org.assertj.core.data.Offset.offset(5L));
    }

    @Test
    void unsignedWebhookHasNoSignatureHeader() throws Exception {
        wm.stubFor(post("/plain").willReturn(ok()));
        senders.send("WEBHOOK", Map.of("url", url("/plain")), payload());
        assertThat(wm.findAll(postRequestedFor(urlEqualTo("/plain"))).get(0).containsHeader("X-Pulse-Signature")).isFalse();
    }

    @Test
    void serverErrorsAndThrottlingAreRetryableClientErrorsAreNot() {
        wm.stubFor(post("/500").willReturn(serverError()));
        wm.stubFor(post("/429").willReturn(aResponse().withStatus(429)));
        wm.stubFor(post("/404").willReturn(notFound()));
        assertThatThrownBy(() -> senders.send("WEBHOOK", Map.of("url", url("/500")), payload()))
                .isInstanceOfSatisfying(NotificationSenders.DeliveryException.class, e -> assertThat(e.retryable).isTrue());
        assertThatThrownBy(() -> senders.send("WEBHOOK", Map.of("url", url("/429")), payload()))
                .isInstanceOfSatisfying(NotificationSenders.DeliveryException.class, e -> assertThat(e.retryable).isTrue());
        assertThatThrownBy(() -> senders.send("WEBHOOK", Map.of("url", url("/404")), payload()))
                .isInstanceOfSatisfying(NotificationSenders.DeliveryException.class, e -> assertThat(e.retryable).isFalse());
    }

    @Test
    void connectionFailureIsRetryable() {
        assertThatThrownBy(() -> senders.send("WEBHOOK", Map.of("url", "http://localhost:1/x"), payload()))
                .isInstanceOfSatisfying(NotificationSenders.DeliveryException.class, e -> assertThat(e.retryable).isTrue());
    }

    @Test
    void privateDestinationsAreRejectedPermanentlyInStrictMode() {
        assertThatThrownBy(() -> strictSenders.send("WEBHOOK", Map.of("url", "http://169.254.169.254/latest"), payload()))
                .isInstanceOfSatisfying(NotificationSenders.DeliveryException.class, e -> assertThat(e.retryable).isFalse());
        assertThatThrownBy(() -> strictSenders.send("SLACK", Map.of("webhookUrl", "http://127.0.0.1:8080/x"), payload()))
                .isInstanceOf(NotificationSenders.DeliveryException.class);
    }

    @Test
    void slackAndDiscordPayloadShapes() throws Exception {
        wm.stubFor(post("/slack").willReturn(ok()));
        wm.stubFor(post("/discord").willReturn(noContent()));
        senders.send("SLACK", Map.of("webhookUrl", url("/slack")), payload());
        senders.send("DISCORD", Map.of("webhookUrl", url("/discord")), payload());
        assertThat(wm.findAll(postRequestedFor(urlEqualTo("/slack"))).get(0).getBodyAsString()).contains("\"text\"").contains("API is down");
        assertThat(wm.findAll(postRequestedFor(urlEqualTo("/discord"))).get(0).getBodyAsString()).contains("\"embeds\"");
    }

    @Test
    void emailGoesToEveryRecipientAndSmtpFailureIsRetryable() throws Exception {
        senders.send("EMAIL", Map.of("recipients", List.of("a@example.com", "b@example.com")), payload());
        verify(mail).send(eq("a@example.com"), contains("API is down"), anyString());
        verify(mail).send(eq("b@example.com"), anyString(), anyString());
        doThrow(new RuntimeException("smtp down")).when(mail).send(anyString(), anyString(), anyString());
        assertThatThrownBy(() -> senders.send("EMAIL", Map.of("recipients", List.of("a@example.com")), payload()))
                .isInstanceOfSatisfying(NotificationSenders.DeliveryException.class, e -> assertThat(e.retryable).isTrue());
    }

    @Test
    void unknownChannelTypeIsPermanentFailure() {
        assertThatThrownBy(() -> senders.send("PIGEON", Map.of(), payload()))
                .isInstanceOfSatisfying(NotificationSenders.DeliveryException.class, e -> assertThat(e.retryable).isFalse());
    }
}
