package dev.pulse.security;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.apache.hc.client5.http.DnsResolver;

/**
 * Apache HttpClient DNS hook: resolution goes through {@link SsrfGuard#resolve}, so the client can
 * only ever open sockets to validated public addresses. Records resolution time for metrics.
 */
public class SafeDnsResolver implements DnsResolver {
    private final SsrfGuard guard;
    private final ThreadLocal<Long> lastDnsMillis = new ThreadLocal<>();

    public SafeDnsResolver(SsrfGuard guard) {
        this.guard = guard;
    }

    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
        long start = System.nanoTime();
        try {
            return guard.resolve(host);
        } finally {
            lastDnsMillis.set((System.nanoTime() - start) / 1_000_000);
        }
    }

    @Override
    public String resolveCanonicalHostname(String host) throws UnknownHostException {
        return resolve(host)[0].getCanonicalHostName();
    }

    /** DNS time of the most recent resolution on this thread, then cleared. */
    public Long takeDnsMillis() {
        Long v = lastDnsMillis.get();
        lastDnsMillis.remove();
        return v;
    }
}
