package dev.pulse.statuspage;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "status_pages")
@Getter @Setter
public class StatusPage {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID organizationId;
    private String name;
    private String slug;
    private String customDomain;
    private String description;
    private String announcement;
    /** {"logoUrl": "...", "accentColor": "#4f46e5", "websiteUrl": "..."} */
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> brandingConfig = new HashMap<>();
    private boolean isPublic = true;
    private Instant createdAt = Instant.now();
    private Instant updatedAt = Instant.now();
}
