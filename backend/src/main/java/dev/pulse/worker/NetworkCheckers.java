package dev.pulse.worker;

import dev.pulse.monitor.Monitor;
import dev.pulse.security.SsrfGuard;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import org.springframework.stereotype.Component;

/** TCP, DNS, TLS-certificate and heartbeat checks. */
@Component
public class NetworkCheckers {
    private final SsrfGuard guard;

    public NetworkCheckers(SsrfGuard guard) {
        this.guard = guard;
    }

    public CheckOutcome tcp(Monitor m) {
        URI u = URI.create(m.getTargetUrl());
        long start = System.nanoTime();
        try {
            InetAddress[] addrs = guard.resolve(u.getHost());
            int dns = ms(start);
            long c = System.nanoTime();
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(addrs[0], u.getPort()), m.getTimeoutMs());
            }
            return new CheckOutcome(true, ms(start), null, dns, ms(c), null, null, null, null, null);
        } catch (Exception e) {
            CheckOutcome f = HttpChecker.classify(e, false, m.getTimeoutMs());
            return CheckOutcome.failure(f.errorType(), f.errorMessage(), ms(start));
        }
    }

    public CheckOutcome dns(Monitor m) {
        long start = System.nanoTime();
        try {
            InetAddress[] addrs = guard.resolve(m.getTargetUrl());
            return new CheckOutcome(true, ms(start), null, ms(start), null, null, null, (long) addrs.length, null, null);
        } catch (Exception e) {
            return CheckOutcome.failure(ErrorType.DNS_FAILURE, "Could not resolve " + m.getTargetUrl(), ms(start));
        }
    }

    public CheckOutcome ssl(Monitor m) {
        URI u = URI.create(m.getTargetUrl());
        int port = u.getPort() == -1 ? 443 : u.getPort();
        long start = System.nanoTime();
        try {
            InetAddress[] addrs = guard.resolve(u.getHost());
            int dns = ms(start);
            long c = System.nanoTime();
            Socket raw = new Socket();
            raw.connect(new InetSocketAddress(addrs[0], port), m.getTimeoutMs());
            raw.setSoTimeout(m.getTimeoutMs());
            int connect = ms(c);
            long t = System.nanoTime();
            try (SSLSocket ssl = (SSLSocket) SSLContext.getDefault().getSocketFactory().createSocket(raw, u.getHost(), port, true)) {
                SSLParameters p = ssl.getSSLParameters();
                p.setServerNames(List.of(new SNIHostName(u.getHost())));
                p.setEndpointIdentificationAlgorithm("HTTPS"); // hostname verification
                ssl.setSSLParameters(p);
                ssl.startHandshake();
                int tls = ms(t);
                X509Certificate cert = (X509Certificate) ssl.getSession().getPeerCertificates()[0];
                long daysLeft = Duration.between(Instant.now(), cert.getNotAfter().toInstant()).toDays();
                if (daysLeft < m.getSslExpiryDays()) {
                    return new CheckOutcome(false, ms(start), null, dns, connect, tls, null, daysLeft, ErrorType.CERTIFICATE_EXPIRING,
                            "Certificate expires in " + daysLeft + " days (" + cert.getNotAfter().toInstant() + ")");
                }
                // responseSizeBytes carries days-until-expiry for SSL monitors (surfaced in the UI).
                return new CheckOutcome(true, ms(start), null, dns, connect, tls, null, daysLeft, null, null);
            }
        } catch (Exception e) {
            CheckOutcome f = HttpChecker.classify(e, false, m.getTimeoutMs());
            return CheckOutcome.failure(f.errorType(), f.errorMessage(), ms(start));
        }
    }

    public CheckOutcome heartbeat(Monitor m) {
        Instant baseline = m.getLastHeartbeatAt() != null ? m.getLastHeartbeatAt() : m.getUpdatedAt();
        long grace = Math.max(60, m.getIntervalSeconds() / 10);
        Instant deadline = baseline.plusSeconds(m.getIntervalSeconds() + grace);
        if (Instant.now().isAfter(deadline)) {
            return CheckOutcome.failure(ErrorType.HEARTBEAT_MISSED, m.getLastHeartbeatAt() == null
                    ? "No heartbeat received yet" : "Last heartbeat at " + m.getLastHeartbeatAt(), null);
        }
        return new CheckOutcome(true, null, null, null, null, null, null, null, null, null);
    }

    private static int ms(long startNanos) {
        return (int) ((System.nanoTime() - startNanos) / 1_000_000);
    }
}
