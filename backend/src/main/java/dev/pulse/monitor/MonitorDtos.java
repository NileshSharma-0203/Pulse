package dev.pulse.monitor;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class MonitorDtos {
    private MonitorDtos() {}

    /** Used for create (all required fields) and PATCH (nulls mean "unchanged"). */
    public record MonitorRequest(
            @Size(min = 1, max = 120) String name,
            MonitorType monitorType,
            @Size(max = 2048) String targetUrl,
            @Pattern(regexp = "GET|HEAD|POST|PUT|PATCH|DELETE") String httpMethod,
            @Size(max = 20) Map<@Size(max = 100) String, @Size(max = 2000) String> requestHeaders,
            @Size(max = 10000) String requestBody,
            @Size(max = 20) List<@Min(100) @Max(599) Integer> expectedStatusCodes,
            @Size(max = 20) List<@Valid Assertion> responseAssertions,
            Integer intervalSeconds,
            @Min(500) @Max(30000) Integer timeoutMs,
            @Min(1) @Max(10) Integer failureThreshold,
            @Min(1) @Max(10) Integer recoveryThreshold,
            @Min(0) @Max(60000) Integer latencyThresholdMs, // 0 disables the latency alert
            Boolean followRedirects,
            @Min(1) @Max(90) Integer sslExpiryDays,
            Boolean targetAuthorized,
            @Size(max = 20) List<UUID> notificationChannelIds,
            @Size(max = 10) List<@Size(max = 40) String> tags) {}

    public record MonitorResponse(UUID id, String name, MonitorType monitorType, String targetUrl, String httpMethod,
                                  Map<String, String> requestHeaders, String requestBody,
                                  List<Integer> expectedStatusCodes, List<Assertion> responseAssertions,
                                  int intervalSeconds, int timeoutMs, int failureThreshold, int recoveryThreshold,
                                  Integer latencyThresholdMs, boolean followRedirects, int sslExpiryDays,
                                  String heartbeatUrl, String monitoringRegion, List<String> tags, List<UUID> notificationChannelIds,
                                  boolean targetAuthorized,
                                  MonitorStatus currentStatus, boolean active, Instant lastCheckedAt,
                                  Integer lastResponseTimeMs, Instant nextCheckAt, Instant createdAt, Instant updatedAt) {}

    public record HealthCheckResponse(UUID id, Instant checkedAt, boolean successful, Integer responseTimeMs,
                                      Integer httpStatusCode, Integer dnsTimeMs, Integer connectionTimeMs, Integer tlsTimeMs,
                                      Integer ttfbMs, Long responseSizeBytes,
                                      String errorType, String errorMessage, String region, boolean inMaintenance) {}

    public record CheckQueuedResponse(UUID executionId, Instant scheduledAt) {}
}
