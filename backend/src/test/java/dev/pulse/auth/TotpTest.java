package dev.pulse.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class TotpTest {
    /** RFC 6238 Appendix B secret for HMAC-SHA1: ASCII "12345678901234567890". */
    static final String RFC_SECRET = Totp.base32Encode("12345678901234567890".getBytes(StandardCharsets.US_ASCII));

    @Test
    void matchesRfc6238TestVectors() {
        // RFC values are 8 digits; a 6-digit TOTP is the same truncation mod 10^6.
        assertThat(Totp.code(RFC_SECRET, Totp.step(Instant.ofEpochSecond(59)))).isEqualTo("287082");
        assertThat(Totp.code(RFC_SECRET, Totp.step(Instant.ofEpochSecond(1111111109)))).isEqualTo("081804");
        assertThat(Totp.code(RFC_SECRET, Totp.step(Instant.ofEpochSecond(1234567890)))).isEqualTo("005924");
        assertThat(Totp.code(RFC_SECRET, Totp.step(Instant.ofEpochSecond(2000000000)))).isEqualTo("279037");
    }

    @Test
    void base32RoundTripAndValidation() {
        byte[] data = {0, 1, 2, (byte) 250, 127, 33, 64};
        assertThat(Totp.base32Decode(Totp.base32Encode(data))).containsExactly(data);
        assertThat(Totp.newSecret()).matches("[A-Z2-7]{32}");
        assertThatThrownBy(() -> Totp.base32Decode("not base32!")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsAdjacentStepsOnlyAndRejectsReplay() {
        Instant now = Instant.ofEpochSecond(1_700_000_000);
        long s = Totp.step(now);
        assertThat(Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, s), now, null)).hasValue(s);
        assertThat(Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, s - 1), now, null)).hasValue(s - 1);
        assertThat(Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, s + 1), now, null)).hasValue(s + 1);
        assertThat(Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, s - 2), now, null)).isEmpty();
        assertThat(Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, s), now, s)).as("same step cannot be reused").isEmpty();
        assertThat(Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, s - 1), now, s)).as("older step after newer was used").isEmpty();
    }

    @Test
    void rejectsMalformedCodes() {
        Instant now = Instant.now();
        assertThat(Totp.verify(RFC_SECRET, null, now, null)).isEmpty();
        assertThat(Totp.verify(RFC_SECRET, "12345", now, null)).isEmpty();
        assertThat(Totp.verify(RFC_SECRET, "abcdef", now, null)).isEmpty();
        String c = Totp.code(RFC_SECRET, Totp.step(now));
        assertThat(Totp.verify(RFC_SECRET, c.substring(0, 3) + " " + c.substring(3), now, null)).as("spaces tolerated").isPresent();
    }

    @Test
    void otpauthUriIsEncoded() {
        assertThat(Totp.otpauthUri("Pulse", "a b@example.com", "ABC")).isEqualTo(
                "otpauth://totp/Pulse%3Aa%20b%40example.com?secret=ABC&issuer=Pulse&digits=6&period=30");
    }
}
