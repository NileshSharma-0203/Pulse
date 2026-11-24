package dev.pulse.security;

/**
 * Per-thread measurements captured by {@link SafeHttpClient}'s socket factory and TLS strategy.
 * Apache HttpClient's classic API establishes connections on the calling thread, so the values
 * belong to the request that thread is executing. Values stay null when a phase did not happen
 * (e.g. TLS for plain HTTP) - nothing is estimated.
 */
public final class ConnectionTimings {
    private static final ThreadLocal<long[]> CURRENT = new ThreadLocal<>();
    private static final int CONNECT = 0, TLS = 1;

    private ConnectionTimings() {}

    public static void reset() {
        CURRENT.set(new long[]{-1, -1});
    }

    static void recordConnect(long nanos) {
        long[] t = CURRENT.get();
        if (t != null && t[CONNECT] < 0) t[CONNECT] = nanos;
    }

    static void recordTls(long nanos) {
        long[] t = CURRENT.get();
        if (t != null && t[TLS] < 0) t[TLS] = nanos;
    }

    public static Integer connectMillis() {
        long[] t = CURRENT.get();
        return t == null || t[CONNECT] < 0 ? null : (int) (t[CONNECT] / 1_000_000);
    }

    public static Integer tlsMillis() {
        long[] t = CURRENT.get();
        return t == null || t[TLS] < 0 ? null : (int) (t[TLS] / 1_000_000);
    }

    public static void clear() {
        CURRENT.remove();
    }
}
