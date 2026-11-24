package dev.pulse.incident;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "incidents")
@Getter @Setter
public class Incident {
    public static final String OPEN = "OPEN";
    public static final String ACKNOWLEDGED = "ACKNOWLEDGED";
    public static final String RESOLVED = "RESOLVED";

    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID organizationId;
    private UUID monitorId;
    private String incidentType;
    private String title;
    private String description;
    private String severity;
    private String status;
    private UUID assignedTo;
    private Instant startedAt;
    private Instant acknowledgedAt;
    private UUID acknowledgedBy;
    private Instant resolvedAt;
    private Long durationSeconds;
    private Instant createdAt = Instant.now();
    private Instant updatedAt = Instant.now();
}
