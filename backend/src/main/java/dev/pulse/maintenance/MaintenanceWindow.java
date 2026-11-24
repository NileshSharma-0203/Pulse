package dev.pulse.maintenance;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "maintenance_windows")
@Getter @Setter
public class MaintenanceWindow {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID organizationId;
    private String title;
    private String description;
    private Instant startsAt;
    private Instant endsAt;
    /** {"frequency": "DAILY"|"WEEKLY", "until": "2026-12-31T00:00:00Z"} or null for one-off. */
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> recurrenceConfig;
    private boolean excludeFromUptime = true;
    private UUID createdBy;
    private Instant createdAt = Instant.now();

    @ElementCollection
    @CollectionTable(name = "maintenance_window_monitors", joinColumns = @JoinColumn(name = "maintenance_window_id"))
    @Column(name = "monitor_id")
    private Set<UUID> monitorIds = new HashSet<>();
}
