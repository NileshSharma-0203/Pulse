package dev.pulse.messaging;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Message contracts exchanged over RabbitMQ (serialized as JSON). */
public final class Messages {
    private Messages() {}

    /** HEALTH_CHECK_REQUESTED: published by the scheduler (via outbox), consumed by workers. */
    public record CheckTask(UUID executionId, UUID monitorId, UUID organizationId, Instant scheduledAt,
                            int attempt, boolean manual) {
        public CheckTask nextAttempt() {
            return new CheckTask(executionId, monitorId, organizationId, scheduledAt, attempt + 1, manual);
        }
    }

    /** HEALTH_CHECK_COMPLETED / HEALTH_CHECK_FAILED: published by workers, consumed by the incident processor. */
    public record CheckResult(UUID executionId, UUID monitorId, UUID organizationId, Instant scheduledAt,
                              Instant checkedAt, boolean successful, Integer responseTimeMs, Integer httpStatusCode,
                              Integer dnsTimeMs, Integer connectionTimeMs, Integer tlsTimeMs, Integer ttfbMs,
                              Long responseSizeBytes, String errorType, String errorMessage, String region,
                              Long leaseToken) {}

    /** NOTIFICATION_REQUESTED: one message per delivery row. */
    public record NotificationTask(UUID deliveryId, int attempt) {}

    /** Real-time UI events broadcast to API instances (SSE). */
    public record UiEvent(UUID organizationId, String type, Map<String, Object> data, Instant at) {}

    /** Lifecycle events (INCIDENT_CREATED, ...) for downstream consumers/integrations. */
    public record IncidentLifecycleEvent(String type, UUID incidentId, UUID organizationId, UUID monitorId, Instant at) {}
}
