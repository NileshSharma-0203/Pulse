package dev.pulse.auth;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "users")
@Getter @Setter
public class User {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private String email;
    private String passwordHash;
    private String fullName;
    private String avatarUrl;
    private boolean emailVerified;
    private Instant createdAt = Instant.now();
    private Instant updatedAt = Instant.now();
    private Instant lastLoginAt;
    /** Access tokens issued before this instant are rejected (logout-all, password change, suspension). */
    private Instant sessionsValidAfter = Instant.EPOCH;
    private Instant suspendedAt;
    private String suspensionReason;
    private byte[] totpSecretEncrypted;
    private Instant totpEnabledAt;
    private Long totpLastUsedStep;

    public boolean isSuspended() {
        return suspendedAt != null;
    }

    public boolean isTotpEnabled() {
        return totpEnabledAt != null;
    }
}
