package dev.pulse.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.pulse.TestProps;
import dev.pulse.common.Crypto;
import org.junit.jupiter.api.Test;

class StartupChecksTest {
    static PulseProperties safe(String jwt, boolean cookieSecure, boolean allowPrivate, String baseUrl, String key) {
        PulseProperties p = TestProps.props(allowPrivate);
        var s = p.security();
        var sec = new PulseProperties.Security(jwt, s.accessTokenTtl(), s.refreshTokenTtl(), cookieSecure, key, null);
        return new PulseProperties(p.roles(), baseUrl, p.allowedOrigins(), p.region(), p.defaultPlan(), sec, p.oauth(),
                p.mail(), p.rateLimit(), p.monitoring(), p.retention(), p.abuse(), p.platformAdminEmails());
    }

    static final String KEY = Crypto.randomBase64Key();
    static final String JWT = "j".repeat(48);

    @Test
    void productionAndStagingRefuseEveryUnsafeSetting() {
        for (String env : new String[]{"production", "staging", "PRODUCTION"}) {
            assertThatThrownBy(() -> new StartupChecks(TestProps.props(true), env).verify()).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("ENCRYPTION_KEY").hasMessageContaining("ALLOW_PRIVATE_TARGETS")
                    .hasMessageContaining("COOKIE_SECURE").hasMessageContaining("HTTPS");
        }
        assertThatThrownBy(() -> new StartupChecks(safe("change-me-please-change-me-please-xx", true, false, "https://p.example", KEY), "production").verify())
                .hasMessageContaining("JWT_SECRET");
        assertThatThrownBy(() -> new StartupChecks(safe(JWT, true, false, "http://p.example", KEY), "production").verify())
                .hasMessageContaining("HTTPS");
        assertThatThrownBy(() -> new StartupChecks(safe(JWT, false, false, "https://p.example", KEY), "production").verify())
                .hasMessageContaining("COOKIE_SECURE");
    }

    @Test
    void safeProductionConfigStartsAndDevelopmentOnlyWarns() {
        assertThatCode(() -> new StartupChecks(safe(JWT, true, false, "https://p.example", KEY), "production").verify()).doesNotThrowAnyException();
        assertThatCode(() -> new StartupChecks(TestProps.props(true), "development").verify()).doesNotThrowAnyException();
    }
}
