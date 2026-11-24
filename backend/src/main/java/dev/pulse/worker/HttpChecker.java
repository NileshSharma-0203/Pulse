package dev.pulse.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.pulse.config.PulseProperties;
import dev.pulse.monitor.Assertion;
import dev.pulse.monitor.Monitor;
import dev.pulse.security.SafeHttpClient;
import dev.pulse.security.SsrfGuard;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.SSLException;
import org.apache.hc.client5.http.ConnectTimeoutException;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.springframework.stereotype.Component;

/** Executes HTTP, KEYWORD and JSON monitors. */
@Component
public class HttpChecker {
    private static final Pattern PATH_PART = Pattern.compile("([^.\\[\\]]+)|\\[(\\d+)]");
    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "check-watchdog");
        t.setDaemon(true);
        return t;
    });

    private final SafeHttpClient http;
    private final SsrfGuard guard;
    private final ObjectMapper mapper;
    private final int maxRedirects;
    private final long maxBytes;

    public HttpChecker(SafeHttpClient http, SsrfGuard guard, ObjectMapper mapper, PulseProperties props) {
        this.http = http;
        this.guard = guard;
        this.mapper = mapper;
        this.maxRedirects = props.monitoring().maxRedirects();
        this.maxBytes = props.monitoring().maxResponseBytes();
    }

    public CheckOutcome check(Monitor m, Map<String, String> headers) {
        long start = System.nanoTime();
        AtomicBoolean timedOut = new AtomicBoolean(false);
        URI uri;
        try {
            uri = guard.validateUrl(m.getTargetUrl());
        } catch (IllegalArgumentException e) {
            return CheckOutcome.failure(ErrorType.BLOCKED_DESTINATION, e.getMessage(), 0);
        }
        String method = m.getHttpMethod();
        Integer dnsMs = null;
        dev.pulse.security.ConnectionTimings.reset();
        try {
            for (int hop = 0; ; hop++) {
                HttpUriRequestBase req = new HttpUriRequestBase(method, uri);
                headers.forEach(req::setHeader);
                req.setHeader("Connection", "close");
                if (m.getRequestBody() != null && !method.equals("GET") && !method.equals("HEAD")) {
                    ContentType ct = headers.keySet().stream().anyMatch(h -> h.equalsIgnoreCase("content-type"))
                            ? null : ContentType.APPLICATION_JSON;
                    req.setEntity(ct == null ? new StringEntity(m.getRequestBody(), StandardCharsets.UTF_8)
                            : new StringEntity(m.getRequestBody(), ct));
                }
                long remaining = m.getTimeoutMs() - elapsed(start);
                if (remaining <= 0) throw new SocketTimeoutException("deadline exceeded");
                req.setConfig(SafeHttpClient.requestConfig((int) remaining));
                ScheduledFuture<?> watchdog = WATCHDOG.schedule(() -> {
                    timedOut.set(true);
                    req.cancel();
                }, remaining, TimeUnit.MILLISECONDS);
                try (ClassicHttpResponse res = http.client().executeOpen(null, req, HttpClientContext.create())) {
                    Long d = http.dns().takeDnsMillis();
                    if (d != null && dnsMs == null) dnsMs = d.intValue();
                    int ttfb = elapsed(start);
                    int status = res.getCode();
                    if (status >= 300 && status < 400 && m.isFollowRedirects() && res.getFirstHeader("Location") != null) {
                        if (hop >= maxRedirects) {
                            return new CheckOutcome(false, elapsed(start), status, dnsMs, null, null, ttfb, 0L,
                                    ErrorType.TOO_MANY_REDIRECTS, "Exceeded " + maxRedirects + " redirects");
                        }
                        URI next;
                        try {
                            next = guard.validateUrl(uri.resolve(res.getFirstHeader("Location").getValue()).toString());
                        } catch (IllegalArgumentException e) {
                            return new CheckOutcome(false, elapsed(start), status, dnsMs, null, null, ttfb, 0L,
                                    ErrorType.BLOCKED_DESTINATION, "Redirect blocked: " + e.getMessage());
                        }
                        // Never send user-supplied secrets or a request body to a different origin.
                        // Safe cross-origin GET/HEAD redirects without custom headers are allowed.
                        if (!sameOrigin(uri, next) && (!headers.isEmpty() || m.getRequestBody() != null
                                || !(method.equals("GET") || method.equals("HEAD")))) {
                            return new CheckOutcome(false, elapsed(start), status, dnsMs, null, null, ttfb, 0L,
                                    ErrorType.BLOCKED_DESTINATION, "Cross-origin redirect with credentials or request body blocked");
                        }
                        if (status == 303 || ((status == 301 || status == 302) && !method.equals("HEAD"))) method = "GET";
                        uri = next;
                        continue;
                    }
                    byte[] body = new byte[0];
                    long size = 0;
                    if (res.getEntity() != null && !method.equals("HEAD")) {
                        try (InputStream in = res.getEntity().getContent()) {
                            body = in.readNBytes((int) Math.min(maxBytes, Integer.MAX_VALUE - 8));
                            size = body.length;
                            if (in.read() != -1) size = maxBytes + 1; // truncated
                        }
                    }
                    int total = elapsed(start);
                    return withTimings(evaluate(m, res, status, body, size, dnsMs, ttfb, total));
                } finally {
                    watchdog.cancel(false);
                }
            }
        } catch (IOException | RuntimeException e) {
            Long d = http.dns().takeDnsMillis();
            if (dnsMs == null && d != null) dnsMs = d.intValue();
            int total = elapsed(start);
            CheckOutcome f = classify(e, timedOut.get(), m.getTimeoutMs());
            return withTimings(new CheckOutcome(false, total, null, dnsMs, null, null, null, null, f.errorType(), f.errorMessage()));
        }
    }

    static boolean sameOrigin(URI a, URI b) {
        return a.getScheme().equalsIgnoreCase(b.getScheme()) && a.getHost().equalsIgnoreCase(b.getHost())
                && effectivePort(a) == effectivePort(b);
    }

    private static int effectivePort(URI u) {
        return u.getPort() >= 0 ? u.getPort() : ("https".equalsIgnoreCase(u.getScheme()) ? 443 : 80);
    }

    /** Adds measured TCP-connect and TLS-handshake durations of the first connection (first hop). */
    private static CheckOutcome withTimings(CheckOutcome o) {
        Integer connect = dev.pulse.security.ConnectionTimings.connectMillis();
        Integer tls = dev.pulse.security.ConnectionTimings.tlsMillis();
        dev.pulse.security.ConnectionTimings.clear();
        return new CheckOutcome(o.successful(), o.responseTimeMs(), o.httpStatusCode(), o.dnsTimeMs(), connect, tls, o.ttfbMs(),
                o.responseSizeBytes(), o.errorType(), o.errorMessage());
    }

    private CheckOutcome evaluate(Monitor m, ClassicHttpResponse res, int status, byte[] body, long size, Integer dnsMs,
                                  int ttfb, int total) {
        if (!m.getExpectedStatusCodes().contains(status)) {
            ErrorType t = status >= 500 ? ErrorType.HTTP_SERVER_ERROR : status >= 400 ? ErrorType.HTTP_CLIENT_ERROR : ErrorType.UNEXPECTED_STATUS;
            return new CheckOutcome(false, total, status, dnsMs, null, null, ttfb, size, t,
                    "Unexpected HTTP status " + status + " (expected " + m.getExpectedStatusCodes() + ")");
        }
        String text = null;
        JsonNode json = null;
        for (Assertion a : m.getResponseAssertions()) {
            String failure;
            switch (a.type()) {
                case BODY_CONTAINS, BODY_NOT_CONTAINS -> {
                    if (text == null) text = new String(body, StandardCharsets.UTF_8);
                    boolean contains = text.contains(a.value());
                    boolean want = a.type() == Assertion.Type.BODY_CONTAINS;
                    failure = contains == want ? null : "Body " + (want ? "does not contain" : "contains") + " '" + a.value() + "'";
                }
                case HEADER_CONTAINS -> {
                    Header h = res.getFirstHeader(a.path());
                    failure = h != null && (a.value() == null || h.getValue().contains(a.value())) ? null
                            : "Header " + a.path() + " missing or does not contain expected value";
                }
                default -> {
                    if (json == null) {
                        try {
                            json = mapper.readTree(body);
                        } catch (IOException e) {
                            return new CheckOutcome(false, total, status, dnsMs, null, null, ttfb, size,
                                    ErrorType.INVALID_RESPONSE_FORMAT, "Response is not valid JSON");
                        }
                        if (json == null || json.isMissingNode()) {
                            return new CheckOutcome(false, total, status, dnsMs, null, null, ttfb, size,
                                    ErrorType.INVALID_RESPONSE_FORMAT, "Response body is empty");
                        }
                    }
                    JsonNode node = jsonPath(json, a.path());
                    failure = switch (a.type()) {
                        case JSON_PATH_EXISTS -> node == null ? "JSON path " + a.path() + " not found" : null;
                        case JSON_PATH_EQUALS -> node != null && node.asText().equals(a.value()) ? null
                                : "JSON path " + a.path() + " = " + (node == null ? "<missing>" : truncate(node.asText())) + ", expected " + a.value();
                        case JSON_PATH_NOT_EQUALS -> node != null && !node.asText().equals(a.value()) ? null
                                : "JSON path " + a.path() + " is missing or equals " + a.value();
                        default -> null;
                    };
                }
            }
            if (failure != null) {
                return new CheckOutcome(false, total, status, dnsMs, null, null, ttfb, size,
                        ErrorType.UNEXPECTED_CONTENT, CheckOutcome.sanitize(failure));
            }
        }
        return new CheckOutcome(true, total, status, dnsMs, null, null, ttfb, size, null, null);
    }

    private static String truncate(String s) {
        return s.length() > 60 ? s.substring(0, 60) + "…" : s;
    }

    /** Minimal JSONPath: {@code $.a.b[0].c}. Returns null when missing. */
    static JsonNode jsonPath(JsonNode root, String path) {
        String p = path.trim();
        if (p.startsWith("$")) p = p.substring(1);
        if (p.startsWith(".")) p = p.substring(1);
        JsonNode cur = root;
        Matcher matcher = PATH_PART.matcher(p);
        while (matcher.find()) {
            if (cur == null) return null;
            cur = matcher.group(1) != null ? cur.get(matcher.group(1)) : cur.get(Integer.parseInt(matcher.group(2)));
        }
        return cur == null || cur.isMissingNode() ? null : cur;
    }

    static CheckOutcome classify(Throwable e, boolean timedOut, int timeoutMs) {
        if (timedOut) return CheckOutcome.failure(ErrorType.REQUEST_TIMEOUT, "No complete response within " + timeoutMs + " ms", null);
        if (e instanceof dev.pulse.security.SsrfGuard.BlockedDestinationException) {
            return CheckOutcome.failure(ErrorType.BLOCKED_DESTINATION, e.getMessage(), null);
        }
        if (e instanceof UnknownHostException) return CheckOutcome.failure(ErrorType.DNS_FAILURE, "Could not resolve host " + e.getMessage(), null);
        if (e instanceof ConnectTimeoutException) return CheckOutcome.failure(ErrorType.CONNECTION_TIMEOUT, "Connection timed out", null);
        if (e instanceof SocketTimeoutException) return CheckOutcome.failure(ErrorType.REQUEST_TIMEOUT, "Timed out waiting for response", null);
        if (e instanceof ConnectException) return CheckOutcome.failure(ErrorType.CONNECTION_REFUSED, "Connection refused", null);
        if (e instanceof NoRouteToHostException) return CheckOutcome.failure(ErrorType.NETWORK_ERROR, "No route to host", null);
        if (e instanceof SSLException) return CheckOutcome.failure(ErrorType.TLS_ERROR, "TLS handshake or validation failed", null);
        if (e instanceof InterruptedIOException) return CheckOutcome.failure(ErrorType.REQUEST_TIMEOUT, "Request aborted at deadline", null);
        return CheckOutcome.failure(ErrorType.NETWORK_ERROR, e.getClass().getSimpleName(), null);
    }

    private static int elapsed(long startNanos) {
        return (int) ((System.nanoTime() - startNanos) / 1_000_000);
    }
}
