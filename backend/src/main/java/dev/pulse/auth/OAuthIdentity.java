package dev.pulse.auth;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "oauth_identities")
@Getter @Setter
public class OAuthIdentity {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID userId;
    private String provider;
    private String providerUserId;
    private Instant createdAt = Instant.now();
}
