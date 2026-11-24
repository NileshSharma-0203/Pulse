package dev.pulse.auth;

import dev.pulse.common.Crypto;
import dev.pulse.config.PulseProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Short-lived HS256 access tokens. Refresh tokens are opaque and live in the database. */
@Service
public class JwtService {
    private static final Logger log = LoggerFactory.getLogger(JwtService.class);
    private static final String ISSUER = "pulse";
    private static final String AUDIENCE = "pulse-api";
    private final SecretKey key;
    private final PulseProperties props;

    public JwtService(PulseProperties props) {
        this.props = props;
        String secret = props.security().jwtSecret();
        if (secret == null || secret.isBlank()) {
            log.warn("JWT_SECRET not set: generating an ephemeral signing key (sessions reset on restart).");
            secret = Crypto.randomToken(48);
        }
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) throw new IllegalStateException("JWT_SECRET must be at least 32 bytes");
        this.key = Keys.hmacShaKeyFor(bytes);
    }

    public String issueAccessToken(UUID userId, String email) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer(ISSUER)
                .subject(userId.toString())
                .audience().add(AUDIENCE).and()
                .claim("email", email)
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(now))
                .claim("iat_ms", now.toEpochMilli()) // millisecond precision for revocation checks
                .expiration(Date.from(now.plus(props.security().accessTokenTtl())))
                .signWith(key)
                .compact();
    }

    public long accessTokenTtlSeconds() {
        return props.security().accessTokenTtl().toSeconds();
    }

    public Optional<PulsePrincipal> parse(String token) {
        try {
            Claims c = Jwts.parser().verifyWith(key).requireIssuer(ISSUER).requireAudience(AUDIENCE)
                    .clockSkewSeconds(30).build()
                    .parseSignedClaims(token).getPayload();
            if (c.getIssuedAt() == null || c.getExpiration() == null) return Optional.empty();
            Long iatMs = c.get("iat_ms", Long.class);
            java.time.Instant issued = iatMs != null ? java.time.Instant.ofEpochMilli(iatMs) : c.getIssuedAt().toInstant();
            return Optional.of(new PulsePrincipal(UUID.fromString(c.getSubject()), c.get("email", String.class),
                    null, null, java.util.Set.of(), issued));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
