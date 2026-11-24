package dev.pulse.config;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "pulse")
public record PulseProperties(
        Set<String> roles,
        String publicBaseUrl,
        List<String> allowedOrigins,
        String region,
        String defaultPlan,
        Security security,
        OAuth oauth,
        Mail mail,
        RateLimit rateLimit,
        Monitoring monitoring,
        Retention retention) {

    public record Security(String jwtSecret, Duration accessTokenTtl, Duration refreshTokenTtl,
                           boolean cookieSecure, String encryptionKey) {}

    public record OAuth(String googleClientId, String googleClientSecret,
                        String githubClientId, String githubClientSecret) {}

    public record Mail(String from) {}

    public record RateLimit(int loginPerMinute, int apiPerMinute) {}

    public record Monitoring(boolean allowPrivateTargets, Set<Integer> allowedPorts, int maxRedirects,
                             long maxResponseBytes, int workerConcurrency, int perHostConcurrency,
                             int schedulerBatchSize) {}

    public record Retention(int rawDays) {}

    public boolean hasRole(String role) {
        return roles.contains(role);
    }
}
