package dev.pulse.monitor;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "monitors")
@Getter @Setter
public class Monitor {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID organizationId;
    private String name;
    private String targetUrl;
    /** Lower-cased destination host, used for per-destination quotas and abuse reporting. */
    private String targetHost;
    @Enumerated(EnumType.STRING)
    private MonitorType monitorType = MonitorType.HTTP;
    private String httpMethod = "GET";
    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> requestHeaderNames = new ArrayList<>();
    /** AES-GCM encrypted JSON object of request headers (values may contain credentials). */
    private byte[] encryptedSecretConfig;
    private String requestBody;
    @JdbcTypeCode(SqlTypes.JSON)
    private List<Integer> expectedStatusCodes = new ArrayList<>(List.of(200, 201, 202, 203, 204));
    @JdbcTypeCode(SqlTypes.JSON)
    private List<Assertion> responseAssertions = new ArrayList<>();
    private int intervalSeconds;
    private int timeoutMs = 10000;
    private int failureThreshold = 2;
    private int recoveryThreshold = 2;
    private Integer latencyThresholdMs;
    private boolean followRedirects = true;
    private int sslExpiryDays = 14;
    private String heartbeatToken;
    private Instant lastHeartbeatAt;
    private boolean targetAuthorized;
    /** Channels to notify; empty means every active channel in the organization. */
    @JdbcTypeCode(SqlTypes.JSON)
    private List<UUID> notificationChannelIds = new ArrayList<>();
    private String monitoringRegion;
    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> tags = new ArrayList<>();
    @Enumerated(EnumType.STRING)
    private MonitorStatus currentStatus = MonitorStatus.PENDING;
    private int consecutiveFailures;
    private int consecutiveSuccesses;
    private int consecutiveSlow;
    private boolean isActive = true;
    private Instant nextCheckAt;
    private Instant lastCheckedAt;
    private Instant lastProcessedScheduledAt;
    private Integer lastResponseTimeMs;
    private UUID createdBy;
    private Instant createdAt = Instant.now();
    private Instant updatedAt = Instant.now();
}
