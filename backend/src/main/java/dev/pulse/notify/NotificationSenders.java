package dev.pulse.notify;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.pulse.auth.MailService;
import dev.pulse.common.Crypto;
import dev.pulse.security.SafeHttpClient;
import dev.pulse.security.SsrfGuard;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.springframework.stereotype.Component;

/** Channel-specific delivery. Throws {@link DeliveryException} with a retryable flag on failure. */
@Component
public class NotificationSenders {
    private static final ScheduledExecutorService WEBHOOK_DEADLINE = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "webhook-deadline");
        t.setDaemon(true);
        return t;
    });
    public static class DeliveryException extends Exception {
        public final boolean retryable;

        public DeliveryException(String msg, boolean retryable) {
            super(msg);
            this.retryable = retryable;
        }
    }

    private final MailService mail;
    private final SafeHttpClient http;
    private final SsrfGuard guard;
    private final ObjectMapper mapper;

    public NotificationSenders(MailService mail, SafeHttpClient http, SsrfGuard guard, ObjectMapper mapper) {
        this.mail = mail;
        this.http = http;
        this.guard = guard;
        this.mapper = mapper;
    }

    @SuppressWarnings("unchecked")
    public void send(String type, Map<String, Object> config, Map<String, Object> p) throws DeliveryException {
        String title = String.valueOf(p.get("title"));
        String message = p.get("message") == null ? "" : String.valueOf(p.get("message"));
        String link = String.valueOf(p.get("url"));
        switch (type) {
            case "EMAIL" -> {
                List<String> to = (List<String>) config.get("recipients");
                String body = title + "\n\n" + message
                        + (p.get("monitorName") != null ? "\n\nMonitor: " + p.get("monitorName") + "\nTarget: " + p.get("target") : "")
                        + (p.get("severity") != null ? "\nSeverity: " + p.get("severity") : "")
                        + "\n\nView in Pulse: " + link + "\n";
                for (String addr : to) {
                    try {
                        mail.send(addr, "[Pulse] " + title, body);
                    } catch (Exception e) {
                        throw new DeliveryException("SMTP delivery failed", true);
                    }
                }
            }
            case "SLACK" -> {
                String emoji = emoji(String.valueOf(p.get("event")));
                post((String) config.get("webhookUrl"), Map.of("text", emoji + " *" + title + "*\n" + message + "\n<" + link + "|Open in Pulse>"), null);
            }
            case "DISCORD" -> post((String) config.get("webhookUrl"), Map.of(
                    "content", emoji(String.valueOf(p.get("event"))) + " **" + title + "**",
                    "embeds", List.of(Map.of("description", message, "url", link, "title", "Open in Pulse",
                            "color", color(String.valueOf(p.get("event")))))), null);
            case "WEBHOOK" -> post((String) config.get("url"), p, (String) config.get("secret"));
            default -> throw new DeliveryException("Unsupported channel type " + type, false);
        }
    }

    private void post(String url, Object body, String signingSecret) throws DeliveryException {
        URI uri;
        try {
            uri = guard.validateUrl(url);
        } catch (IllegalArgumentException e) {
            throw new DeliveryException("Destination not allowed: " + e.getMessage(), false);
        }
        try {
            String json = mapper.writeValueAsString(body);
            HttpPost req = new HttpPost(uri);
            req.setConfig(SafeHttpClient.requestConfig(10_000));
            req.setEntity(new StringEntity(json, ContentType.APPLICATION_JSON));
            if (signingSecret != null && !signingSecret.isBlank()) {
                String ts = String.valueOf(System.currentTimeMillis() / 1000);
                req.setHeader("X-Pulse-Timestamp", ts);
                req.setHeader("X-Pulse-Signature", "sha256=" + Crypto.hmacSha256Hex(signingSecret, ts + "." + json));
            }
            var deadline = WEBHOOK_DEADLINE.schedule(() -> { req.cancel(); }, 10, TimeUnit.SECONDS);
            int code;
            try {
                ClassicHttpResponse res = http.client().executeOpen(null, req, HttpClientContext.create());
                code = res.getCode();
                // We only need the status. Abort instead of draining an untrusted body; closing an
                // aborted response may throw, which must NOT turn a delivered webhook into a failure
                // (regression: every 2xx used to be retried 6 times and finally marked FAILED).
                req.cancel();
                try {
                    res.close();
                } catch (Exception ignored) {
                    // connection already aborted
                }
            } finally {
                deadline.cancel(false);
            }
            if (code >= 200 && code < 300) return;
            boolean retryable = code == 408 || code == 429 || code >= 500;
            throw new DeliveryException("HTTP " + code + " from " + uri.getHost(), retryable);
        } catch (DeliveryException e) {
            throw e;
        } catch (Exception e) {
            throw new DeliveryException("Webhook delivery failed: " + e.getClass().getSimpleName(), true);
        }
    }

    private static String emoji(String event) {
        return switch (event) {
            case "MONITOR_DOWN", "INCIDENT_CREATED" -> "🔴";
            case "LATENCY_HIGH", "SSL_EXPIRING" -> "🟠";
            case "MONITOR_RECOVERED", "LATENCY_RECOVERED", "INCIDENT_RESOLVED" -> "🟢";
            case "INCIDENT_ACKNOWLEDGED" -> "👀";
            default -> "🔔";
        };
    }

    private static int color(String event) {
        return switch (event) {
            case "MONITOR_DOWN", "INCIDENT_CREATED" -> 0xE5484D;
            case "LATENCY_HIGH", "SSL_EXPIRING" -> 0xF5A524;
            case "MONITOR_RECOVERED", "LATENCY_RECOVERED", "INCIDENT_RESOLVED" -> 0x30A46C;
            default -> 0x6E56CF;
        };
    }

    static String bodyPreview(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }
}
