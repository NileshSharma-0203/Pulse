package dev.pulse.worker;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import dev.pulse.TestProps;
import dev.pulse.monitor.Assertion;
import dev.pulse.monitor.Monitor;
import dev.pulse.monitor.MonitorType;
import dev.pulse.security.SafeHttpClient;
import dev.pulse.security.SsrfGuard;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;
import javax.net.ssl.SSLHandshakeException;
import org.apache.hc.client5.http.ConnectTimeoutException;
import org.junit.jupiter.api.*;

class HttpCheckerBranchesTest {
    static WireMockServer wm = new WireMockServer(0);
    static WireMockServer other = new WireMockServer(0);
    static HttpChecker checker;

    @BeforeAll
    static void start() {
        wm.start();
        other.start();
        var props = TestProps.props(true);
        var guard = new SsrfGuard(props);
        checker = new HttpChecker(new SafeHttpClient(guard, props), guard, new ObjectMapper(), props);
    }

    @AfterAll
    static void stop() {
        wm.stop();
        other.stop();
    }

    @BeforeEach
    void reset() {
        wm.resetAll();
        other.resetAll();
    }

    Monitor m(String method, String path) {
        Monitor m = new Monitor();
        m.setMonitorType(MonitorType.HTTP);
        m.setHttpMethod(method);
        m.setTargetUrl("http://localhost:" + wm.port() + path);
        m.setIntervalSeconds(60);
        m.setTimeoutMs(2000);
        return m;
    }

    @Test
    void postBodyDefaultsToJsonUnlessContentTypeIsConfigured() {
        wm.stubFor(post("/p").withHeader("Content-Type", containing("application/json")).withRequestBody(equalToJson("{\"a\":1}")).willReturn(ok()));
        wm.stubFor(put("/p").withHeader("Content-Type", equalTo("text/plain")).willReturn(ok()));
        Monitor post = m("POST", "/p");
        post.setRequestBody("{\"a\":1}");
        assertThat(checker.check(post, Map.of()).successful()).isTrue();
        Monitor put = m("PUT", "/p");
        put.setRequestBody("hello");
        assertThat(checker.check(put, Map.of("Content-Type", "text/plain")).successful()).isTrue();
    }

    @Test
    void headSkipsBodyAndTimingsAreMeasured() {
        wm.stubFor(head(urlEqualTo("/h")).willReturn(ok()));
        CheckOutcome o = checker.check(m("HEAD", "/h"), Map.of());
        assertThat(o.successful()).isTrue();
        assertThat(o.responseSizeBytes()).isZero();
        assertThat(o.connectionTimeMs()).as("TCP connect measured").isNotNull();
        assertThat(o.tlsTimeMs()).as("no TLS on plain HTTP: never invented").isNull();
    }

    @Test
    void oversizedBodiesAreTruncatedAtTheLimit() {
        wm.stubFor(get("/big").willReturn(ok("x".repeat(1_048_576 + 50))));
        assertThat(checker.check(m("GET", "/big"), Map.of()).responseSizeBytes()).isEqualTo(1_048_576 + 1);
    }

    @Test
    void seeOtherTurnsPostIntoGetOnTheSameOrigin() {
        wm.stubFor(post("/form").willReturn(aResponse().withStatus(303).withHeader("Location", "/done")));
        wm.stubFor(get("/done").willReturn(ok()));
        Monitor post = m("POST", "/form");
        assertThat(checker.check(post, Map.of()).successful()).isTrue();
        wm.verify(getRequestedFor(urlEqualTo("/done")));
    }

    @Test
    void crossOriginRedirectWithCredentialsIsRefused() {
        wm.stubFor(get("/leak").willReturn(temporaryRedirect("http://127.0.0.1:" + other.port() + "/steal")));
        other.stubFor(get("/steal").willReturn(ok()));
        CheckOutcome o = checker.check(m("GET", "/leak"), Map.of("Authorization", "Bearer secret"));
        assertThat(o.successful()).isFalse();
        assertThat(other.findAll(getRequestedFor(urlEqualTo("/steal")))).as("credentials never reach the other origin").isEmpty();
        // Without credentials the same redirect is fine.
        assertThat(checker.check(m("GET", "/leak"), Map.of()).successful()).isTrue();
    }

    @Test
    void redirectWithoutFollowIsJudgedByStatus() {
        wm.stubFor(get("/r").willReturn(temporaryRedirect("/x")));
        Monitor mon = m("GET", "/r");
        mon.setFollowRedirects(false);
        CheckOutcome o = checker.check(mon, Map.of());
        assertThat(o.errorType()).isEqualTo(ErrorType.UNEXPECTED_STATUS);
        mon.setExpectedStatusCodes(List.of(302));
        CheckOutcome ok = checker.check(mon, Map.of());
        assertThat(ok.successful()).as(String.valueOf(ok)).isTrue();
    }

    @Test
    void headerAndJsonNegativeAssertions() {
        wm.stubFor(get("/j").willReturn(okJson("{\"status\":\"up\",\"long\":\"" + "v".repeat(100) + "\"}").withHeader("X-Env", "prod-eu")));
        Monitor mon = m("GET", "/j");
        mon.setResponseAssertions(List.of(new Assertion(Assertion.Type.HEADER_CONTAINS, "X-Env", "prod")));
        assertThat(checker.check(mon, Map.of()).successful()).isTrue();
        mon.setResponseAssertions(List.of(new Assertion(Assertion.Type.HEADER_CONTAINS, "X-Missing", null)));
        assertThat(checker.check(mon, Map.of()).errorType()).isEqualTo(ErrorType.UNEXPECTED_CONTENT);
        mon.setResponseAssertions(List.of(new Assertion(Assertion.Type.JSON_PATH_NOT_EQUALS, "$.status", "down")));
        assertThat(checker.check(mon, Map.of()).successful()).isTrue();
        mon.setResponseAssertions(List.of(new Assertion(Assertion.Type.JSON_PATH_NOT_EQUALS, "$.status", "up")));
        assertThat(checker.check(mon, Map.of()).successful()).isFalse();
        mon.setResponseAssertions(List.of(new Assertion(Assertion.Type.JSON_PATH_EQUALS, "$.long", "short")));
        assertThat(checker.check(mon, Map.of()).errorMessage()).contains("…");
        mon.setResponseAssertions(List.of(new Assertion(Assertion.Type.JSON_PATH_EXISTS, "$.nope.deeper", null)));
        assertThat(checker.check(mon, Map.of()).errorMessage()).contains("not found");
    }

    @Test
    void emptyBodyCannotSatisfyJsonAssertions() {
        wm.stubFor(get("/empty").willReturn(ok()));
        Monitor mon = m("GET", "/empty");
        mon.setResponseAssertions(List.of(new Assertion(Assertion.Type.JSON_PATH_EXISTS, "$.a", null)));
        assertThat(checker.check(mon, Map.of()).errorType()).isEqualTo(ErrorType.INVALID_RESPONSE_FORMAT);
    }

    @Test
    void exceptionClassification() {
        assertThat(HttpChecker.classify(new java.io.IOException(), true, 1000).errorType()).isEqualTo(ErrorType.REQUEST_TIMEOUT);
        assertThat(HttpChecker.classify(new SsrfGuard.BlockedDestinationException("x"), false, 1).errorType()).isEqualTo(ErrorType.BLOCKED_DESTINATION);
        assertThat(HttpChecker.classify(new UnknownHostException("h"), false, 1).errorType()).isEqualTo(ErrorType.DNS_FAILURE);
        assertThat(HttpChecker.classify(new ConnectTimeoutException("c"), false, 1).errorType()).isEqualTo(ErrorType.CONNECTION_TIMEOUT);
        assertThat(HttpChecker.classify(new SocketTimeoutException(), false, 1).errorType()).isEqualTo(ErrorType.REQUEST_TIMEOUT);
        assertThat(HttpChecker.classify(new ConnectException(), false, 1).errorType()).isEqualTo(ErrorType.CONNECTION_REFUSED);
        assertThat(HttpChecker.classify(new NoRouteToHostException(), false, 1).errorType()).isEqualTo(ErrorType.NETWORK_ERROR);
        assertThat(HttpChecker.classify(new SSLHandshakeException("bad cert"), false, 1).errorType()).isEqualTo(ErrorType.TLS_ERROR);
        assertThat(HttpChecker.classify(new InterruptedIOException(), false, 1).errorType()).isEqualTo(ErrorType.REQUEST_TIMEOUT);
        assertThat(HttpChecker.classify(new IllegalStateException("x"), false, 1).errorType()).isEqualTo(ErrorType.NETWORK_ERROR);
    }

    @Test
    void sameOriginComparesSchemeHostAndEffectivePort() {
        assertThat(HttpChecker.sameOrigin(URI.create("http://a.com/x"), URI.create("http://A.com:80/y"))).isTrue();
        assertThat(HttpChecker.sameOrigin(URI.create("https://a.com/x"), URI.create("https://a.com:443/"))).isTrue();
        assertThat(HttpChecker.sameOrigin(URI.create("http://a.com/"), URI.create("https://a.com/"))).isFalse();
        assertThat(HttpChecker.sameOrigin(URI.create("http://a.com/"), URI.create("http://b.com/"))).isFalse();
        assertThat(HttpChecker.sameOrigin(URI.create("http://a.com:8080/"), URI.create("http://a.com/"))).isFalse();
    }
}
