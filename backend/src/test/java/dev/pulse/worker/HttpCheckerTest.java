package dev.pulse.worker;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import dev.pulse.TestProps;
import dev.pulse.monitor.Assertion;
import dev.pulse.monitor.Monitor;
import dev.pulse.monitor.MonitorType;
import dev.pulse.security.SafeHttpClient;
import dev.pulse.security.SsrfGuard;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.*;

/** Exercises the HTTP checker against WireMock (private targets allowed for the test only). */
class HttpCheckerTest {
    static WireMockServer wm;
    static HttpChecker checker;
    static HttpChecker strictChecker;

    @BeforeAll
    static void start() {
        wm = new WireMockServer(0);
        wm.start();
        var props = TestProps.props(true);
        var guard = new SsrfGuard(props);
        checker = new HttpChecker(new SafeHttpClient(guard, props), guard, new ObjectMapper(), props);
        var strictProps = TestProps.props(false);
        var strict = new SsrfGuard(strictProps);
        strictChecker = new HttpChecker(new SafeHttpClient(strict, strictProps), strict, new ObjectMapper(), strictProps);
    }

    @AfterAll
    static void stop() {
        wm.stop();
    }

    @BeforeEach
    void reset() {
        wm.resetAll();
    }

    private Monitor monitor(String path) {
        Monitor m = new Monitor();
        m.setMonitorType(MonitorType.HTTP);
        m.setTargetUrl("http://localhost:" + wm.port() + path);
        m.setIntervalSeconds(60);
        m.setTimeoutMs(1500);
        return m;
    }

    @Test
    void success() {
        wm.stubFor(get("/ok").willReturn(ok("hello")));
        CheckOutcome o = checker.check(monitor("/ok"), Map.of());
        assertThat(o.successful()).isTrue();
        assertThat(o.httpStatusCode()).isEqualTo(200);
        assertThat(o.responseSizeBytes()).isEqualTo(5);
        assertThat(o.ttfbMs()).isNotNull();
    }

    @Test
    void sendsConfiguredHeaders() {
        wm.stubFor(get("/auth").withHeader("Authorization", equalTo("Bearer abc")).willReturn(ok()));
        wm.stubFor(get("/auth").withHeader("Authorization", absent()).willReturn(unauthorized()));
        assertThat(checker.check(monitor("/auth"), Map.of("Authorization", "Bearer abc")).successful()).isTrue();
        CheckOutcome no = checker.check(monitor("/auth"), Map.of());
        assertThat(no.errorType()).isEqualTo(ErrorType.HTTP_CLIENT_ERROR);
        assertThat(no.httpStatusCode()).isEqualTo(401);
    }

    @Test
    void classifiesStatusCodes() {
        wm.stubFor(get("/404").willReturn(notFound()));
        wm.stubFor(get("/429").willReturn(aResponse().withStatus(429)));
        wm.stubFor(get("/500").willReturn(serverError()));
        assertThat(checker.check(monitor("/404"), Map.of()).errorType()).isEqualTo(ErrorType.HTTP_CLIENT_ERROR);
        assertThat(checker.check(monitor("/429"), Map.of()).errorType()).isEqualTo(ErrorType.HTTP_CLIENT_ERROR);
        assertThat(checker.check(monitor("/500"), Map.of()).errorType()).isEqualTo(ErrorType.HTTP_SERVER_ERROR);
    }

    @Test
    void customExpectedStatus() {
        wm.stubFor(get("/teapot").willReturn(aResponse().withStatus(418)));
        Monitor m = monitor("/teapot");
        m.setExpectedStatusCodes(List.of(418));
        assertThat(checker.check(m, Map.of()).successful()).isTrue();
    }

    @Test
    void timesOutSlowResponses() {
        wm.stubFor(get("/slow").willReturn(ok().withFixedDelay(3000)));
        CheckOutcome o = checker.check(monitor("/slow"), Map.of());
        assertThat(o.successful()).isFalse();
        assertThat(o.errorType()).isEqualTo(ErrorType.REQUEST_TIMEOUT);
        assertThat(o.responseTimeMs()).isLessThan(2500);
    }

    @Test
    void connectionReset() {
        wm.stubFor(get("/reset").willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
        CheckOutcome o = checker.check(monitor("/reset"), Map.of());
        assertThat(o.successful()).isFalse();
        assertThat(o.errorType()).isEqualTo(ErrorType.NETWORK_ERROR);
    }

    @Test
    void connectionRefused() {
        Monitor m = monitor("/");
        m.setTargetUrl("http://localhost:1/");
        assertThat(checker.check(m, Map.of()).errorType()).isEqualTo(ErrorType.CONNECTION_REFUSED);
    }

    @Test
    void keywordAssertions() {
        wm.stubFor(get("/page").willReturn(ok("<h1>All systems go</h1>")));
        Monitor m = monitor("/page");
        m.setResponseAssertions(List.of(new Assertion(Assertion.Type.BODY_CONTAINS, null, "systems go")));
        assertThat(checker.check(m, Map.of()).successful()).isTrue();
        m.setResponseAssertions(List.of(new Assertion(Assertion.Type.BODY_NOT_CONTAINS, null, "systems")));
        assertThat(checker.check(m, Map.of()).errorType()).isEqualTo(ErrorType.UNEXPECTED_CONTENT);
    }

    @Test
    void jsonAssertions() {
        wm.stubFor(get("/json").willReturn(okJson("{\"status\":\"up\",\"deps\":[{\"name\":\"db\",\"ok\":true}]}")));
        Monitor m = monitor("/json");
        m.setResponseAssertions(List.of(
                new Assertion(Assertion.Type.JSON_PATH_EQUALS, "$.status", "up"),
                new Assertion(Assertion.Type.JSON_PATH_EQUALS, "$.deps[0].ok", "true"),
                new Assertion(Assertion.Type.JSON_PATH_EXISTS, "deps[0].name", null)));
        assertThat(checker.check(m, Map.of()).successful()).isTrue();
        m.setResponseAssertions(List.of(new Assertion(Assertion.Type.JSON_PATH_EQUALS, "$.status", "down")));
        assertThat(checker.check(m, Map.of()).errorType()).isEqualTo(ErrorType.UNEXPECTED_CONTENT);
    }

    @Test
    void invalidJson() {
        wm.stubFor(get("/bad").willReturn(ok("<html>")));
        Monitor m = monitor("/bad");
        m.setResponseAssertions(List.of(new Assertion(Assertion.Type.JSON_PATH_EXISTS, "$.a", null)));
        assertThat(checker.check(m, Map.of()).errorType()).isEqualTo(ErrorType.INVALID_RESPONSE_FORMAT);
    }

    @Test
    void followsRedirects() {
        wm.stubFor(get("/old").willReturn(temporaryRedirect("/new")));
        wm.stubFor(get("/new").willReturn(ok("moved")));
        assertThat(checker.check(monitor("/old"), Map.of()).successful()).isTrue();
    }

    @Test
    void crossOriginRedirectCannotForwardCredentials() {
        wm.stubFor(get("/redirect-secret").willReturn(temporaryRedirect("http://127.0.0.1:" + wm.port() + "/secret-sink")));
        wm.stubFor(get("/secret-sink").willReturn(ok()));
        assertThat(checker.check(monitor("/redirect-secret"), Map.of("Authorization", "Bearer test-only"))
                .errorType()).isEqualTo(ErrorType.BLOCKED_DESTINATION);
        wm.verify(0, getRequestedFor(urlEqualTo("/secret-sink")));
    }

    @Test
    void redirectOriginIncludesSchemeAndEffectivePort() {
        assertThat(HttpChecker.sameOrigin(java.net.URI.create("https://example.com/a"), java.net.URI.create("https://EXAMPLE.com:443/b"))).isTrue();
        assertThat(HttpChecker.sameOrigin(java.net.URI.create("https://example.com"), java.net.URI.create("http://example.com"))).isFalse();
        assertThat(HttpChecker.sameOrigin(java.net.URI.create("https://example.com"), java.net.URI.create("https://example.com:8443"))).isFalse();
    }

    @Test
    void redirectLoopIsBounded() {
        wm.stubFor(get("/loop").willReturn(temporaryRedirect("/loop")));
        assertThat(checker.check(monitor("/loop"), Map.of()).errorType()).isEqualTo(ErrorType.TOO_MANY_REDIRECTS);
    }

    @Test
    void strictModeBlocksLoopbackTargets() {
        Monitor m = monitor("/ok");
        m.setTargetUrl("http://127.0.0.1:8080/");
        assertThat(strictChecker.check(m, Map.of()).errorType()).isEqualTo(ErrorType.BLOCKED_DESTINATION);
    }

    @Test
    void jsonPathHelper() throws Exception {
        var node = new ObjectMapper().readTree("{\"a\":{\"b\":[10,20]}}");
        assertThat(HttpChecker.jsonPath(node, "$.a.b[1]").asInt()).isEqualTo(20);
        assertThat(HttpChecker.jsonPath(node, "$.a.c")).isNull();
    }
}
