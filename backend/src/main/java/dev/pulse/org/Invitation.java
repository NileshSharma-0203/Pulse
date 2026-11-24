package dev.pulse.org;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "invitations")
@Getter @Setter
public class Invitation {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID organizationId;
    private String email;
    @Enumerated(EnumType.STRING)
    private Role role;
    private String tokenHash;
    private UUID invitedBy;
    private String status = "PENDING";
    private Instant expiresAt;
    private Instant createdAt = Instant.now();
    private Instant respondedAt;
}
