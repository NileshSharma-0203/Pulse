package dev.pulse.auth;

import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/** Distributed fixed window. Counter and expiry are atomic; sensitive operations fail closed. */
@Component
public class RateLimiter {
    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);
    private static final DefaultRedisScript<Long> ACQUIRE = new DefaultRedisScript<>("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 or redis.call('PTTL', KEYS[1]) < 0 then
                redis.call('PEXPIRE', KEYS[1], ARGV[1])
            end
            return count
            """, Long.class);
    private final StringRedisTemplate redis;

    public RateLimiter(StringRedisTemplate redis) { this.redis = redis; }

    public boolean tryAcquire(String bucket, int limit, Duration window) {
        return tryAcquire(bucket, limit, window, false);
    }

    /** Only explicitly read-only callers may opt into degraded availability. */
    public boolean tryAcquire(String bucket, int limit, Duration window, boolean allowReadWhenUnavailable) {
        if (limit <= 0 || window.toMillis() <= 0) throw new IllegalArgumentException("Invalid rate limit");
        long windowId = System.currentTimeMillis() / window.toMillis();
        String key = "rl:" + bucket + ":" + windowId;
        try {
            Long count = redis.execute(ACQUIRE, List.of(key), Long.toString(window.plusSeconds(1).toMillis()));
            return count != null && count <= limit;
        } catch (Exception e) {
            // Keep ordinary authenticated reads available, but do not bypass sensitive limits.
            boolean failOpen = allowReadWhenUnavailable && (bucket.startsWith("user:") || bucket.startsWith("api-key:"));
            log.warn("Rate limiter unavailable; rate-limit fail-open: {}", failOpen);
            return failOpen;
        }
    }

    /**
     * For courtesy limits where delivering beats limiting, i.e. per-channel alert throttling: when Redis cannot
     * decide, allow. A Redis outage during an incident must not silently drop the alerts it is meant to pace.
     * Never use this for security limits (login, registration, checks against third parties).
     */
    public boolean tryAcquireCourtesy(String bucket, int limit, Duration window) {
        if (limit <= 0 || window.toMillis() <= 0) throw new IllegalArgumentException("Invalid rate limit");
        String key = "rl:" + bucket + ":" + (System.currentTimeMillis() / window.toMillis());
        try {
            Long count = redis.execute(ACQUIRE, List.of(key), Long.toString(window.plusSeconds(1).toMillis()));
            return count != null && count <= limit;
        } catch (Exception e) {
            log.warn("Rate limiter unavailable for courtesy limit {}: allowing", bucket.replaceAll(":.*", ":*"));
            return true;
        }
    }
}
