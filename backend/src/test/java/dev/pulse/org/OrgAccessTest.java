package dev.pulse.org;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import dev.pulse.auth.PulsePrincipal;
import dev.pulse.common.ApiException;
import dev.pulse.org.OrgRepositories.MemberRepository;
import dev.pulse.org.OrgRepositories.OrganizationRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class OrgAccessTest {
    MemberRepository members = mock(MemberRepository.class);
    OrganizationRepository orgs = mock(OrganizationRepository.class);
    OrgAccess access = new OrgAccess(members, orgs);
    UUID orgId = UUID.randomUUID(), userId = UUID.randomUUID();
    Organization org = new Organization();

    @BeforeEach
    void setUp() {
        org.setId(orgId);
        when(orgs.findById(orgId)).thenReturn(Optional.of(org));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    void as(PulsePrincipal p) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(p, null, java.util.List.of()));
    }

    void member(Role role, String status) {
        OrganizationMember m = new OrganizationMember();
        m.setRole(role);
        m.setMembershipStatus(status);
        when(members.findByOrganizationIdAndUserId(orgId, userId)).thenReturn(Optional.of(m));
    }

    int status(Runnable r) {
        try {
            r.run();
            return 200;
        } catch (ApiException e) {
            return e.status().value();
        }
    }

    @Test
    void unauthenticatedIsRejected() {
        assertThatThrownBy(() -> access.require(orgId, Permission.ORG_READ)).isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).status().value()).isEqualTo(401);
    }

    @Test
    void unknownOrganizationAndNonMembersGet404() {
        as(PulsePrincipal.user(userId, "u@x"));
        assertThat(status(() -> access.require(UUID.randomUUID(), Permission.ORG_READ))).isEqualTo(404);
        when(members.findByOrganizationIdAndUserId(orgId, userId)).thenReturn(Optional.empty());
        assertThat(status(() -> access.require(orgId, Permission.ORG_READ))).isEqualTo(404);
    }

    @Test
    void deactivatedMembersAreTreatedAsNonMembers() {
        as(PulsePrincipal.user(userId, "u@x"));
        member(Role.OWNER, OrganizationMember.DEACTIVATED);
        assertThat(status(() -> access.require(orgId, Permission.ORG_READ))).isEqualTo(404);
    }

    @Test
    void roleHierarchyIsEnforcedForEveryPermission() {
        as(PulsePrincipal.user(userId, "u@x"));
        for (Role role : Role.values()) {
            member(role, OrganizationMember.ACTIVE);
            for (Permission p : Permission.values()) {
                int expected = role.atLeast(p.minRole) ? 200 : 403;
                assertThat(status(() -> access.require(orgId, p))).as(role + " -> " + p).isEqualTo(expected);
            }
        }
    }

    @Test
    void apiKeysNeedTheExactScopeAndTheirOwnOrganization() {
        as(PulsePrincipal.apiKey(UUID.randomUUID(), orgId, Set.of("monitors:read")));
        assertThat(status(() -> access.require(orgId, Permission.MONITORS_READ))).isEqualTo(200);
        assertThat(status(() -> access.require(orgId, Permission.MONITORS_WRITE))).isEqualTo(403);
        assertThat(status(() -> access.require(orgId, Permission.MEMBERS_MANAGE))).as("no scope can grant this").isEqualTo(403);
        UUID other = UUID.randomUUID();
        Organization o2 = new Organization();
        o2.setId(other);
        when(orgs.findById(other)).thenReturn(Optional.of(o2));
        assertThat(status(() -> access.require(other, Permission.MONITORS_READ))).isEqualTo(404);
    }

    @Test
    void suspendedOrganizationsAreReadOnly() {
        as(PulsePrincipal.user(userId, "u@x"));
        member(Role.OWNER, OrganizationMember.ACTIVE);
        org.setSuspendedAt(Instant.now());
        org.setSuspensionReason("abuse");
        assertThat(status(() -> access.require(orgId, Permission.MONITORS_READ))).isEqualTo(200);
        assertThatThrownBy(() -> access.require(orgId, Permission.MONITORS_WRITE)).isInstanceOf(ApiException.class)
                .hasMessageContaining("suspended").hasMessageContaining("abuse");
    }

    @Test
    void contextExposesOrgAndUser() {
        as(PulsePrincipal.user(userId, "u@x"));
        member(Role.ADMIN, OrganizationMember.ACTIVE);
        var ctx = access.require(orgId, Permission.ORG_MANAGE);
        assertThat(ctx.orgId()).isEqualTo(orgId);
        assertThat(ctx.userId()).isEqualTo(userId);
        assertThat(ctx.role()).isEqualTo(Role.ADMIN);
    }
}
