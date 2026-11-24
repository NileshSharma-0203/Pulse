package dev.pulse.org;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "organization_members")
@Getter @Setter
public class OrganizationMember {
    public static final String ACTIVE = "ACTIVE";
    public static final String DEACTIVATED = "DEACTIVATED";

    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID organizationId;
    private UUID userId;
    @Enumerated(EnumType.STRING)
    private Role role;
    private String membershipStatus = ACTIVE;
    private Instant joinedAt = Instant.now();
}
