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
        Retention retention,
        Abuse abuse,
        List<String> platformAdminEmails) {

    public record Security(String jwtSecret, Duration accessTokenTtl, Duration refreshTokenTtl,
                           boolean cookieSecure, String encryptionKey,
                           String encryptionKeyPrevious) {}

    public record OAuth(String googleClientId, String googleClientSecret,
                        String githubClientId, String githubClientSecret) {}

    public record Mail(String from) {}

    public record RateLimit(int loginPerMinute, int apiPerMinute) {}

    public record Monitoring(boolean allowPrivateTargets, Set<Integer> allowedPorts, int maxRedirects,
                             long maxResponseBytes, int workerConcurrency, int perHostConcurrency,
                             int schedulerBatchSize) {}

    public record Retention(int rawDays) {}

    /** Platform-wide abuse and overload limits (on top of per-plan limits). */
    /** Per-user / per-destination quotas and scheduler backpressure. (The global monitor cap and
     *  global/destination check rates live under pulse.monitoring.) */
    public record Abuse(int maxMonitorsPerUser, int maxMonitorsPerDestinationPerOrg, int maxExecutionQueueDepth) {}

    public boolean isPlatformAdmin(String email) {
        return email != null && platformAdminEmails != null
                && platformAdminEmails.stream().anyMatch(a -> a.trim().equalsIgnoreCase(email));
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }
}
