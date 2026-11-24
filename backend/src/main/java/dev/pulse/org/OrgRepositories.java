package dev.pulse.org;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public final class OrgRepositories {
    private OrgRepositories() {}

    public interface OrganizationRepository extends JpaRepository<Organization, UUID> {
        boolean existsBySlug(String slug);

        @Query("""
            select o from Organization o where o.id in
              (select m.organizationId from OrganizationMember m where m.userId = ?1 and m.membershipStatus = 'ACTIVE')
            order by o.name""")
        List<Organization> findForUser(UUID userId);

        List<Organization> findByOwnerId(UUID ownerId);
    }

    public interface MemberRepository extends JpaRepository<OrganizationMember, UUID> {
        Optional<OrganizationMember> findByOrganizationIdAndUserId(UUID orgId, UUID userId);
        List<OrganizationMember> findByOrganizationIdOrderByJoinedAt(UUID orgId);
        Optional<OrganizationMember> findByIdAndOrganizationId(UUID id, UUID orgId);
        long countByOrganizationIdAndMembershipStatus(UUID orgId, String status);
    }

    public interface InvitationRepository extends JpaRepository<Invitation, UUID> {
        Optional<Invitation> findByTokenHash(String hash);
        List<Invitation> findByOrganizationIdAndStatusOrderByCreatedAtDesc(UUID orgId, String status);
        Optional<Invitation> findByIdAndOrganizationId(UUID id, UUID orgId);
        long countByOrganizationIdAndStatus(UUID orgId, String status);
    }
}
