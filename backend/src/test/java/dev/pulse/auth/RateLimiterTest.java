package dev.pulse.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

class RateLimiterTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final RateLimiter limiter = new RateLimiter(redis);
    private final Duration window = Duration.ofMinutes(1);

    @Test void respectsLimitAndUsesAtomicScript() {
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenReturn(1L, 2L, 3L);
        assertThat(limiter.tryAcquire("register:test", 2, window)).isTrue();
        assertThat(limiter.tryAcquire("register:test", 2, window)).isTrue();
        assertThat(limiter.tryAcquire("register:test", 2, window)).isFalse();
        verify(redis, times(3)).execute(any(RedisScript.class), anyList(), eq("61000"));
    }

    @Test void redisFailureDoesNotBypassSensitiveLimits() {
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenThrow(new IllegalStateException());
        for (String bucket : new String[]{"register:x", "login-ip:x", "login-email:x", "forgot:x", "verify-resend:x", "check-now:x"}) {
            assertThat(limiter.tryAcquire(bucket, 2, window)).isFalse();
        }
        assertThat(limiter.tryAcquire("user:x", 2, window)).isFalse();
        assertThat(limiter.tryAcquire("user:x", 2, window, true)).isTrue();
        assertThat(limiter.tryAcquire("api-key:x", 2, window)).isFalse();
        assertThat(limiter.tryAcquire("api-key:x", 2, window, true)).isTrue();
        assertThat(limiter.tryAcquire("notify:x", 2, window)).isFalse();
        assertThat(limiter.tryAcquire("monitor-global", 2, window)).isFalse();
        assertThat(limiter.tryAcquire("monitor-destination:example.com", 2, window)).isFalse();
    }

    @Test void courtesyLimitsStillLimitButAllowWhenRedisIsDown_regression() {
        // Regression: alert throttling used the fail-closed path, so a Redis outage marked alerts SUPPRESSED.
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenReturn(1L, 2L, 3L);
        assertThat(limiter.tryAcquireCourtesy("notify:c", 2, window)).isTrue();
        assertThat(limiter.tryAcquireCourtesy("notify:c", 2, window)).isTrue();
        assertThat(limiter.tryAcquireCourtesy("notify:c", 2, window)).as("limit still enforced").isFalse();
        reset(redis);
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenThrow(new IllegalStateException("redis down"));
        assertThat(limiter.tryAcquireCourtesy("notify:c", 2, window)).isTrue();
        assertThatThrownBy(() -> limiter.tryAcquireCourtesy("x", 0, window)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void rejectsInvalidLimits() {
        assertThatThrownBy(() -> limiter.tryAcquire("x", 0, window)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> limiter.tryAcquire("x", 1, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
    }
}
