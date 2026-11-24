package dev.pulse.notify;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "notification_channels")
@Getter @Setter
public class NotificationChannel {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID organizationId;
    private String channelType;
    private String channelName;
    private byte[] encryptedConfiguration;
    /** Non-secret hint shown in the UI, e.g. "hooks.slack.com/…/abcd" or "ops@example.com". */
    private String configPreview;
    private boolean isActive = true;
    private Instant createdAt = Instant.now();
    private Instant updatedAt = Instant.now();
}
