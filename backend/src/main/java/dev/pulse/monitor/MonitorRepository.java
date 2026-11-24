package dev.pulse.monitor;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import jakarta.persistence.LockModeType;

public interface MonitorRepository extends JpaRepository<Monitor, UUID> {
    List<Monitor> findByOrganizationIdOrderByName(UUID orgId);
    Optional<Monitor> findByIdAndOrganizationId(UUID id, UUID orgId);
    long countByOrganizationId(UUID orgId);
    Optional<Monitor> findByHeartbeatToken(String token);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Monitor m where m.id = ?1")
    Optional<Monitor> lockById(UUID id);
}
