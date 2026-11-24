package dev.pulse.incident;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public final class IncidentRepositories {
    private IncidentRepositories() {}

    public interface IncidentRepository extends JpaRepository<Incident, UUID> {
        Optional<Incident> findByIdAndOrganizationId(UUID id, UUID orgId);

        @Query("""
            select i from Incident i where i.organizationId = :orgId
              and (:status is null or i.status = :status)
              and (:monitorId is null or i.monitorId = :monitorId)
              and (:severity is null or i.severity = :severity)
              and (:active = false or i.status <> 'RESOLVED')""")
        Page<Incident> search(UUID orgId, String status, UUID monitorId, String severity, boolean active, Pageable p);

        Optional<Incident> findFirstByMonitorIdAndIncidentTypeAndStatusNot(UUID monitorId, String type, String status);

        List<Incident> findByOrganizationIdAndStatusNot(UUID orgId, String status);
    }

    public interface IncidentEventRepository extends JpaRepository<IncidentEvent, UUID> {
        List<IncidentEvent> findByIncidentIdOrderByCreatedAt(UUID incidentId);
    }
}
