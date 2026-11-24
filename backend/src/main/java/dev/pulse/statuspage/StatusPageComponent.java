package dev.pulse.statuspage;

import jakarta.persistence.*;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "status_page_components")
@Getter @Setter
public class StatusPageComponent {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID statusPageId;
    private UUID monitorId;
    private String componentName;
    private String componentDescription;
    private int displayOrder;
}
