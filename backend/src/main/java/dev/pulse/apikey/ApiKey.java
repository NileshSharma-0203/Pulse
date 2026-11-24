package dev.pulse.apikey;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "api_keys")
@Getter @Setter
public class ApiKey {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID organizationId;
    private UUID createdBy;
    private String name;
    private String keyPrefix;
    private String keyHash;
    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> scopes;
    private Instant lastUsedAt;
    private long usageCount;
    private Instant expiresAt;
    private Instant revokedAt;
    private Instant createdAt = Instant.now();

    public boolean isUsable(Instant now) {
        return revokedAt == null && (expiresAt == null || expiresAt.isAfter(now));
    }
}
