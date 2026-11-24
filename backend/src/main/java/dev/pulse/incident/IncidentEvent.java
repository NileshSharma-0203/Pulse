package dev.pulse.incident;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "incident_events")
@Getter @Setter
public class IncidentEvent {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID incidentId;
    private String eventType;
    private String eventDescription;
    private UUID userId;
    private Instant createdAt = Instant.now();
}
