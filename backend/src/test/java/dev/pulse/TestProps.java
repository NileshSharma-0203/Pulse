package dev.pulse;

import dev.pulse.config.PulseProperties;
import java.time.Duration;
import java.util.List;
import java.util.Set;

public final class TestProps {
    private TestProps() {}

    public static PulseProperties props(boolean allowPrivate) {
        return new PulseProperties(Set.of("api"), "http://localhost:3000", List.of("http://localhost:3000"), "test", "FREE",
                new PulseProperties.Security("x".repeat(40), Duration.ofMinutes(15), Duration.ofDays(30), false, null, null),
                new PulseProperties.OAuth(null, null, null, null), new PulseProperties.Mail("test@pulse.local"),
                new PulseProperties.RateLimit(10, 600),
                new PulseProperties.Monitoring(allowPrivate, Set.of(80, 443, 8080, 8443), 5, 1_048_576, 4, 4, 100),
                new PulseProperties.Retention(35),
                new PulseProperties.Abuse(200, 20000, 10, 120, 20000), List.of("admin@pulse.test"));
    }
}
