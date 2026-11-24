package dev.pulse.admin;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Platform-wide emergency switches stored in {@code platform_settings} and cached for a few
 * seconds per instance, so every scheduler/worker replica converges quickly without a DB read
 * per message.
 */
@Component
public class PlatformControls {
    public static final String SCHEDULING_PAUSED = "scheduling_paused";
    public static final String CHECKS_PAUSED = "checks_paused";
    static final Duration TTL = Duration.ofSeconds(5);

    private record Cached(String value, Instant at) {}

    private final JdbcTemplate jdbc;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    public PlatformControls(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean schedulingPaused() {
        return flag(SCHEDULING_PAUSED);
    }

    public boolean checksPaused() {
        return flag(CHECKS_PAUSED);
    }

    boolean flag(String key) {
        Cached c = cache.get(key);
        if (c == null || c.at().plus(TTL).isBefore(Instant.now())) {
            String v;
            try {
                v = jdbc.query("SELECT setting_value FROM platform_settings WHERE setting_key = ?",
                        rs -> rs.next() ? rs.getString(1) : "false", key);
            } catch (Exception e) {
                v = c == null ? "false" : c.value(); // keep last known value if the DB blips
            }
            c = new Cached(v, Instant.now());
            cache.put(key, c);
        }
        return "true".equalsIgnoreCase(c.value());
    }

    public void set(String key, boolean value, java.util.UUID adminId) {
        jdbc.update("""
                INSERT INTO platform_settings (setting_key, setting_value, updated_by, updated_at) VALUES (?, ?, ?, now())
                ON CONFLICT (setting_key) DO UPDATE SET setting_value = EXCLUDED.setting_value,
                  updated_by = EXCLUDED.updated_by, updated_at = now()""", key, String.valueOf(value), adminId);
        cache.remove(key);
    }

    public Map<String, Object> snapshot() {
        return Map.of(SCHEDULING_PAUSED, flag(SCHEDULING_PAUSED), CHECKS_PAUSED, flag(CHECKS_PAUSED));
    }
}
