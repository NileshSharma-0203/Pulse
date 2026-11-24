package dev.pulse.auth;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Server-side check that makes short-lived access tokens revocable: tokens issued before
 * {@code users.sessions_valid_after}, or belonging to suspended / deleted users, are rejected.
 * Results are cached per instance for {@link #TTL}; {@link #invalidate} clears the local entry
 * immediately, other API replicas converge within the TTL (documented limitation).
 */
@Component
public class SessionGuard {
    static final Duration TTL = Duration.ofSeconds(15);

    private record Entry(Instant validAfter, boolean suspended, boolean exists, Instant loadedAt) {}

    private final JdbcTemplate jdbc;
    private final Map<UUID, Entry> cache = new ConcurrentHashMap<>();

    public SessionGuard(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean accepts(UUID userId, Instant issuedAt) {
        if (issuedAt == null) return false;
        Entry e = cache.get(userId);
        if (e == null || e.loadedAt().plus(TTL).isBefore(Instant.now())) {
            e = load(userId);
            cache.put(userId, e);
        }
        return e.exists() && !e.suspended() && !issuedAt.isBefore(e.validAfter());
    }

    private Entry load(UUID userId) {
        return jdbc.query("SELECT sessions_valid_after, suspended_at FROM users WHERE id = ?", rs -> rs.next()
                ? new Entry(rs.getTimestamp(1).toInstant(), rs.getTimestamp(2) != null, true, Instant.now())
                : new Entry(Instant.EPOCH, false, false, Instant.now()), userId);
    }

    /** Revokes every access token issued so far for this user. */
    public void revokeAll(UUID userId) {
        // Millisecond precision on both sides (tokens carry an iat_ms claim), so tokens issued
        // before the revocation are rejected and tokens issued right after it are accepted.
        jdbc.update("UPDATE users SET sessions_valid_after = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MILLIS)), userId);
        invalidate(userId);
    }

    public void invalidate(UUID userId) {
        cache.remove(userId);
    }
}
