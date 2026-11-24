package dev.pulse.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Fail fast on unsafe production configuration. Ephemeral keys are fine for a quick local run
 * but in production they would silently break sessions and make encrypted secrets unreadable.
 */
@Component
public class StartupChecks {
    private static final Logger log = LoggerFactory.getLogger(StartupChecks.class);
    private final PulseProperties props;
    private final String env;

    public StartupChecks(PulseProperties props, @Value("${PULSE_ENV:development}") String env) {
        this.props = props;
        this.env = env;
    }

    @EventListener(ApplicationStartedEvent.class)
    public void verify() {
        boolean prod = "production".equalsIgnoreCase(env) || "staging".equalsIgnoreCase(env);
        StringBuilder problems = new StringBuilder();
        if (blank(props.security().jwtSecret()) || props.security().jwtSecret().startsWith("change-me")) problems.append("JWT_SECRET is missing or a placeholder; ");
        if (blank(props.security().encryptionKey())) problems.append("ENCRYPTION_KEY is not set; ");
        if (props.monitoring().allowPrivateTargets()) problems.append("ALLOW_PRIVATE_TARGETS=true disables SSRF protection; ");
        if (!props.security().cookieSecure()) problems.append("COOKIE_SECURE=false; ");
        if (props.publicBaseUrl() == null || !props.publicBaseUrl().startsWith("https://")) problems.append("PUBLIC_BASE_URL must use HTTPS; ");
        if (problems.isEmpty()) return;
        if (prod) throw new IllegalStateException("Refusing to start in " + env + ": " + problems);
        log.warn("Development configuration in use: {}", problems);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
