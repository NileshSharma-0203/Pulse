package dev.pulse.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.pulse.TestProps;
import dev.pulse.config.PulseProperties;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class CryptoTest {
    static String key() {
        return Crypto.randomBase64Key();
    }

    static Crypto crypto(String current, String previous) {
        PulseProperties p = TestProps.props(false);
        var s = p.security();
        var sec = new PulseProperties.Security(s.jwtSecret(), s.accessTokenTtl(), s.refreshTokenTtl(), s.cookieSecure(), current, previous);
        return new Crypto(new PulseProperties(p.roles(), p.publicBaseUrl(), p.allowedOrigins(), p.region(), p.defaultPlan(), sec, p.oauth(),
                p.mail(), p.rateLimit(), p.monitoring(), p.retention(), p.abuse(), p.platformAdminEmails()));
    }

    @Test
    void roundTripUsesFreshIvAndDetectsTampering() {
        Crypto c = crypto(key(), null);
        byte[] a = c.encrypt("secret header"), b = c.encrypt("secret header");
        assertThat(a).isNotEqualTo(b);
        assertThat(c.decrypt(a)).isEqualTo("secret header");
        a[a.length - 1] ^= 1;
        byte[] tampered = a;
        assertThatThrownBy(() -> c.decrypt(tampered)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rotationDecryptsWithPreviousKeyAndReportsWhichKeyWasUsed() {
        String oldKey = key(), newKey = key();
        byte[] legacy = crypto(oldKey, null).encrypt("legacy");
        Crypto rotated = crypto(newKey, oldKey);
        assertThat(rotated.decrypt(legacy)).isEqualTo("legacy");
        assertThat(rotated.isCurrentKey(legacy)).isFalse();
        assertThat(rotated.isCurrentKey(rotated.encrypt("new"))).isTrue();
        assertThatThrownBy(() -> crypto(newKey, null).decrypt(legacy)).as("without the previous key data is unreadable")
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsWrongKeyLengths() {
        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);
        assertThatThrownBy(() -> crypto(shortKey, null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> crypto(key(), shortKey)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void helpers() {
        assertThat(Crypto.sha256Hex("abc")).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(Crypto.hmacSha256Hex("key", "The quick brown fox jumps over the lazy dog"))
                .isEqualTo("f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8");
        assertThat(Crypto.constantTimeEquals("a", "a")).isTrue();
        assertThat(Crypto.constantTimeEquals("a", "b")).isFalse();
        assertThat(Crypto.randomToken(32)).hasSize(43);
    }
}
