package dev.pulse.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.pulse.TestProps;
import dev.pulse.config.PulseProperties;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JwtServiceTest {
    static final String SECRET = "x".repeat(40);

    static JwtService jwt(String secret, Duration ttl) {
        PulseProperties p = TestProps.props(false);
        var s = p.security();
        var sec = new PulseProperties.Security(secret, ttl, s.refreshTokenTtl(), s.cookieSecure(), s.encryptionKey(), null);
        return new JwtService(new PulseProperties(p.roles(), p.publicBaseUrl(), p.allowedOrigins(), p.region(), p.defaultPlan(), sec, p.oauth(),
                p.mail(), p.rateLimit(), p.monitoring(), p.retention(), p.abuse(), p.platformAdminEmails()));
    }

    @Test
    void issuesAndParsesWithMillisecondIssuedAt() {
        JwtService j = jwt(SECRET, Duration.ofMinutes(15));
        UUID id = UUID.randomUUID();
        Instant before = Instant.now();
        PulsePrincipal p = j.parse(j.issueAccessToken(id, "a@b.c")).orElseThrow();
        assertThat(p.userId()).isEqualTo(id);
        assertThat(p.email()).isEqualTo("a@b.c");
        assertThat(p.isApiKey()).isFalse();
        assertThat(p.issuedAt()).isBetween(before.minusMillis(1), Instant.now().plusMillis(1));
        assertThat(j.accessTokenTtlSeconds()).isEqualTo(900);
    }

    @Test
    void rejectsExpiredForeignAndTamperedTokens() {
        JwtService j = jwt(SECRET, Duration.ofMinutes(15));
        assertThat(jwt(SECRET, Duration.ofSeconds(-60)).parse(jwt(SECRET, Duration.ofSeconds(-60)).issueAccessToken(UUID.randomUUID(), "e"))).isEmpty();
        assertThat(j.parse(jwt("y".repeat(40), Duration.ofMinutes(5)).issueAccessToken(UUID.randomUUID(), "e"))).as("other key").isEmpty();
        String t = j.issueAccessToken(UUID.randomUUID(), "e");
        assertThat(j.parse(t.substring(0, t.length() - 2) + "AA")).isEmpty();
        assertThat(j.parse("garbage")).isEmpty();
    }

    @Test
    void rejectsWrongIssuerOrAudienceEvenWithValidSignature() {
        var key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
        Date exp = Date.from(Instant.now().plusSeconds(600));
        String wrongIssuer = Jwts.builder().issuer("evil").subject(UUID.randomUUID().toString()).audience().add("pulse-api").and()
                .issuedAt(new Date()).expiration(exp).signWith(key).compact();
        String noAudience = Jwts.builder().issuer("pulse").subject(UUID.randomUUID().toString())
                .issuedAt(new Date()).expiration(exp).signWith(key).compact();
        JwtService j = jwt(SECRET, Duration.ofMinutes(15));
        assertThat(j.parse(wrongIssuer)).isEmpty();
        assertThat(j.parse(noAudience)).isEmpty();
    }

    @Test
    void shortSecretIsRefused() {
        assertThatThrownBy(() -> jwt("short", Duration.ofMinutes(1))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void missingSecretFallsBackToAnEphemeralKey() {
        JwtService a = jwt(null, Duration.ofMinutes(5)), b = jwt(" ", Duration.ofMinutes(5));
        String t = a.issueAccessToken(UUID.randomUUID(), "e");
        assertThat(a.parse(t)).isPresent();
        assertThat(b.parse(t)).as("each process gets its own random key").isEmpty();
    }

    @Test
    void tokensWithoutExpiryOrIssuedAtAreRejectedAndLegacyTokensUseIat() {
        var key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
        Date exp = Date.from(Instant.now().plusSeconds(600));
        Date iat = Date.from(Instant.now().minusSeconds(5));
        JwtService j = jwt(SECRET, Duration.ofMinutes(15));
        String noExp = Jwts.builder().issuer("pulse").audience().add("pulse-api").and().subject(UUID.randomUUID().toString())
                .issuedAt(iat).signWith(key).compact();
        String noIat = Jwts.builder().issuer("pulse").audience().add("pulse-api").and().subject(UUID.randomUUID().toString())
                .expiration(exp).signWith(key).compact();
        String legacy = Jwts.builder().issuer("pulse").audience().add("pulse-api").and().subject(UUID.randomUUID().toString())
                .issuedAt(iat).expiration(exp).signWith(key).compact();
        assertThat(j.parse(noExp)).isEmpty();
        assertThat(j.parse(noIat)).isEmpty();
        assertThat(j.parse(legacy).orElseThrow().issuedAt()).isEqualTo(iat.toInstant().truncatedTo(java.time.temporal.ChronoUnit.SECONDS)); // JWT iat has second precision
    }
}
