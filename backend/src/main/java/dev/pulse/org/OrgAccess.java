package dev.pulse.org;

import dev.pulse.auth.CurrentUser;
import dev.pulse.auth.PulsePrincipal;
import dev.pulse.common.ApiException;
import dev.pulse.org.OrgRepositories.MemberRepository;
import dev.pulse.org.OrgRepositories.OrganizationRepository;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/**
 * The single choke point for tenant isolation. Every org-scoped endpoint calls {@link #require}
 * before touching data, and every repository query is additionally filtered by organization id.
 * Non-members get 404 (not 403) so organization ids cannot be probed.
 */
@Component
public class OrgAccess {
    private final MemberRepository members;
    private final OrganizationRepository orgs;

    public OrgAccess(MemberRepository members, OrganizationRepository orgs) {
        this.members = members;
        this.orgs = orgs;
    }

    public record Context(Organization org, Role role, PulsePrincipal principal) {
        public UUID orgId() { return org.getId(); }
        public UUID userId() { return principal.userId(); }
    }

    public Context require(UUID orgId, Permission permission) {
        PulsePrincipal p = CurrentUser.principal();
        Organization org = orgs.findById(orgId).orElseThrow(() -> ApiException.notFound("Organization"));
        MDC.put("orgId", orgId.toString());
        if (org.isSuspended() && !permission.name().endsWith("_READ")) {
            throw new ApiException(HttpStatus.FORBIDDEN, "organization_suspended",
                    "This organization is suspended" + (org.getSuspensionReason() == null ? "" : ": " + org.getSuspensionReason()));
        }
        if (p.isApiKey()) {
            if (!orgId.equals(p.apiKeyOrgId())) throw ApiException.notFound("Organization");
            if (permission.apiKeyScope == null || !p.scopes().contains(permission.apiKeyScope)) {
                throw ApiException.forbidden("API key lacks the required scope"
                        + (permission.apiKeyScope != null ? " '" + permission.apiKeyScope + "'" : ""));
            }
            return new Context(org, null, p);
        }
        OrganizationMember m = members.findByOrganizationIdAndUserId(orgId, p.userId())
                .filter(x -> OrganizationMember.ACTIVE.equals(x.getMembershipStatus()))
                .orElseThrow(() -> ApiException.notFound("Organization"));
        if (!m.getRole().atLeast(permission.minRole)) {
            throw ApiException.forbidden("Requires role " + permission.minRole + " or higher");
        }
        return new Context(org, m.getRole(), p);
    }
}
