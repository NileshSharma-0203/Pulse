package dev.pulse.org;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "organizations")
@Getter @Setter
public class Organization {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private String name;
    private String slug;
    private UUID ownerId;
    @Enumerated(EnumType.STRING)
    @Column(name = "subscription_plan")
    private Plan plan = Plan.FREE;
    private Instant createdAt = Instant.now();
    private Instant updatedAt = Instant.now();
    private Instant suspendedAt;
    private String suspensionReason;

    public boolean isSuspended() {
        return suspendedAt != null;
    }
}
