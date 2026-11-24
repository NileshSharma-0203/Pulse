package dev.pulse.org;

import dev.pulse.audit.AuditService;
import dev.pulse.auth.AuthRepositories.UserRepository;
import dev.pulse.auth.MailService;
import dev.pulse.auth.User;
import dev.pulse.common.ApiException;
import dev.pulse.common.Crypto;
import dev.pulse.common.Slugs;
import dev.pulse.config.PulseProperties;
import dev.pulse.org.OrgDtos.*;
import dev.pulse.org.OrgRepositories.*;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrgService {
    private final OrganizationRepository orgs;
    private final MemberRepository members;
    private final InvitationRepository invitations;
    private final UserRepository users;
    private final AuditService audit;
    private final MailService mail;
    private final PulseProperties props;

    public OrgService(OrganizationRepository orgs, MemberRepository members, InvitationRepository invitations,
                      UserRepository users, AuditService audit, MailService mail, PulseProperties props) {
        this.orgs = orgs;
        this.members = members;
        this.invitations = invitations;
        this.users = users;
        this.audit = audit;
        this.mail = mail;
        this.props = props;
    }

    static OrgResponse toResponse(Organization o, Role role) {
        return new OrgResponse(o.getId(), o.getName(), o.getSlug(), o.getPlan(), role, o.getCreatedAt(),
                PlanLimits.of(o.getPlan()));
    }

    @Transactional
    public OrgResponse create(UUID userId, String name) {
        Organization o = new Organization();
        o.setName(name.trim());
        o.setOwnerId(userId);
        o.setPlan(Plan.valueOf(props.defaultPlan().toUpperCase()));
        String base = Slugs.slugify(name);
        String slug = base;
        for (int i = 0; orgs.existsBySlug(slug); i++) {
            slug = base + "-" + Crypto.randomToken(3).toLowerCase().replaceAll("[^a-z0-9]", "x");
            if (i > 10) throw ApiException.conflict("Could not allocate a unique slug");
        }
        o.setSlug(slug);
        orgs.save(o);
        OrganizationMember m = new OrganizationMember();
        m.setOrganizationId(o.getId());
        m.setUserId(userId);
        m.setRole(Role.OWNER);
        members.save(m);
        audit.record(o.getId(), "organization.created", "organization", o.getId(), Map.of("name", o.getName()));
        return toResponse(o, Role.OWNER);
    }

    @Transactional(readOnly = true)
    public List<OrgResponse> listForUser(UUID userId) {
        return orgs.findForUser(userId).stream().map(o -> toResponse(o,
                members.findByOrganizationIdAndUserId(o.getId(), userId).map(OrganizationMember::getRole).orElse(null))).toList();
    }

    @Transactional
    public OrgResponse rename(OrgAccess.Context ctx, String name) {
        Organization o = ctx.org();
        o.setName(name.trim());
        o.setUpdatedAt(Instant.now());
        orgs.save(o);
        audit.record(o.getId(), "organization.updated", "organization", o.getId(), Map.of("name", name));
        return toResponse(o, ctx.role());
    }

    @Transactional
    public void delete(OrgAccess.Context ctx) {
        audit.recordForUser(null, ctx.userId(), "organization.deleted", Map.of("organizationId", ctx.orgId().toString()));
        orgs.delete(ctx.org());
    }

    @Transactional(readOnly = true)
    public List<MemberResponse> listMembers(UUID orgId) {
        return members.findByOrganizationIdOrderByJoinedAt(orgId).stream().map(m -> {
            User u = users.findById(m.getUserId()).orElse(null);
            return new MemberResponse(m.getId(), m.getUserId(), u == null ? null : u.getEmail(),
                    u == null ? null : u.getFullName(), u == null ? null : u.getAvatarUrl(), m.getRole(),
                    m.getMembershipStatus(), m.getJoinedAt());
        }).toList();
    }

    @Transactional
    public MemberResponse updateMember(OrgAccess.Context ctx, UUID memberId, UpdateMemberRequest req) {
        OrganizationMember m = members.findByIdAndOrganizationId(memberId, ctx.orgId())
                .orElseThrow(() -> ApiException.notFound("Member"));
        if (m.getRole() == Role.OWNER) throw ApiException.forbidden("The owner's membership cannot be changed");
        if (m.getUserId().equals(ctx.userId())) throw ApiException.forbidden("You cannot change your own membership");
        if (req.role() != null) {
            if (req.role() == Role.OWNER) throw ApiException.badRequest("Ownership transfer is not supported via this endpoint");
            if (!ctx.role().atLeast(req.role()) || !ctx.role().atLeast(m.getRole())) {
                throw ApiException.forbidden("You cannot grant or modify a role above your own");
            }
            audit.record(ctx.orgId(), "member.role_changed", "member", m.getId(),
                    Map.of("from", m.getRole().name(), "to", req.role().name(), "userId", m.getUserId().toString()));
            m.setRole(req.role());
        }
        if (req.membershipStatus() != null) {
            if (!List.of(OrganizationMember.ACTIVE, OrganizationMember.DEACTIVATED).contains(req.membershipStatus())) {
                throw ApiException.badRequest("Invalid membership status");
            }
            m.setMembershipStatus(req.membershipStatus());
            audit.record(ctx.orgId(), "member.status_changed", "member", m.getId(), Map.of("status", req.membershipStatus()));
        }
        members.save(m);
        return listMembers(ctx.orgId()).stream().filter(x -> x.id().equals(m.getId())).findFirst().orElseThrow();
    }

    @Transactional
    public void removeMember(OrgAccess.Context ctx, UUID memberId) {
        OrganizationMember m = members.findByIdAndOrganizationId(memberId, ctx.orgId())
                .orElseThrow(() -> ApiException.notFound("Member"));
        boolean self = m.getUserId().equals(ctx.userId());
        if (m.getRole() == Role.OWNER) throw ApiException.forbidden("The owner cannot be removed");
        if (!self && !ctx.role().atLeast(Role.ADMIN)) throw ApiException.forbidden("Requires ADMIN");
        members.delete(m);
        audit.record(ctx.orgId(), self ? "member.left" : "member.removed", "member", m.getId(),
                Map.of("userId", m.getUserId().toString()));
    }

    @Transactional
    public InvitationResponse invite(OrgAccess.Context ctx, InviteRequest req) {
        if (req.role() == Role.OWNER) throw ApiException.badRequest("Cannot invite an owner");
        if (!ctx.role().atLeast(req.role())) throw ApiException.forbidden("Cannot invite with a role above your own");
        long seats = members.countByOrganizationIdAndMembershipStatus(ctx.orgId(), OrganizationMember.ACTIVE)
                + invitations.countByOrganizationIdAndStatus(ctx.orgId(), "PENDING");
        if (seats >= ctx.org().getPlan().maxMembers) {
            throw ApiException.planLimit("Your plan allows " + ctx.org().getPlan().maxMembers + " members");
        }
        String email = req.email().trim().toLowerCase();
        users.findByEmail(email).flatMap(u -> members.findByOrganizationIdAndUserId(ctx.orgId(), u.getId()))
                .ifPresent(x -> { throw ApiException.conflict("User is already a member"); });
        String token = Crypto.randomToken(32);
        Invitation inv = new Invitation();
        inv.setOrganizationId(ctx.orgId());
        inv.setEmail(email);
        inv.setRole(req.role());
        inv.setTokenHash(Crypto.sha256Hex(token));
        inv.setInvitedBy(ctx.userId());
        inv.setExpiresAt(Instant.now().plus(Duration.ofDays(7)));
        invitations.save(inv);
        mail.sendQuietly(email, "You're invited to " + ctx.org().getName() + " on Pulse",
                "You've been invited to join " + ctx.org().getName() + " on Pulse as " + req.role() + ".\n\n"
                        + "Accept the invitation: " + props.publicBaseUrl() + "/invitations/" + token + "\n\n"
                        + "This link expires in 7 days.");
        audit.record(ctx.orgId(), "member.invited", "invitation", inv.getId(), Map.of("email", email, "role", req.role().name()));
        return toInvitation(inv);
    }

    static InvitationResponse toInvitation(Invitation i) {
        return new InvitationResponse(i.getId(), i.getEmail(), i.getRole(), i.getStatus(), i.getExpiresAt(), i.getCreatedAt());
    }

    @Transactional(readOnly = true)
    public List<InvitationResponse> pendingInvitations(UUID orgId) {
        return invitations.findByOrganizationIdAndStatusOrderByCreatedAtDesc(orgId, "PENDING").stream()
                .map(OrgService::toInvitation).toList();
    }

    @Transactional
    public void revokeInvitation(OrgAccess.Context ctx, UUID invitationId) {
        Invitation inv = invitations.findByIdAndOrganizationId(invitationId, ctx.orgId())
                .orElseThrow(() -> ApiException.notFound("Invitation"));
        inv.setStatus("REVOKED");
        inv.setRespondedAt(Instant.now());
        audit.record(ctx.orgId(), "invitation.revoked", "invitation", inv.getId(), Map.of());
    }

    private Invitation pendingByToken(String token) {
        Invitation inv = invitations.findByTokenHash(Crypto.sha256Hex(token))
                .orElseThrow(() -> ApiException.notFound("Invitation"));
        if (!"PENDING".equals(inv.getStatus()) || inv.getExpiresAt().isBefore(Instant.now())) {
            throw new ApiException(org.springframework.http.HttpStatus.GONE, "invitation_expired",
                    "This invitation is no longer valid");
        }
        return inv;
    }

    @Transactional(readOnly = true)
    public InvitationPreview preview(String token) {
        Invitation inv = invitations.findByTokenHash(Crypto.sha256Hex(token))
                .orElseThrow(() -> ApiException.notFound("Invitation"));
        String orgName = orgs.findById(inv.getOrganizationId()).map(Organization::getName).orElse("");
        String status = inv.getExpiresAt().isBefore(Instant.now()) && "PENDING".equals(inv.getStatus()) ? "EXPIRED" : inv.getStatus();
        return new InvitationPreview(orgName, inv.getEmail(), inv.getRole(), status);
    }

    @Transactional
    public OrgResponse accept(UUID userId, String token) {
        Invitation inv = pendingByToken(token);
        User u = users.findById(userId).orElseThrow(() -> ApiException.unauthorized("Unknown user"));
        if (!u.isEmailVerified() || !u.getEmail().equalsIgnoreCase(inv.getEmail())) {
            throw ApiException.forbidden("This invitation was sent to a different email address");
        }
        if (members.findByOrganizationIdAndUserId(inv.getOrganizationId(), userId).isEmpty()) {
            OrganizationMember m = new OrganizationMember();
            m.setOrganizationId(inv.getOrganizationId());
            m.setUserId(userId);
            m.setRole(inv.getRole());
            members.save(m);
        }
        inv.setStatus("ACCEPTED");
        inv.setRespondedAt(Instant.now());
        audit.recordForUser(inv.getOrganizationId(), userId, "invitation.accepted", Map.of("role", inv.getRole().name()));
        Organization o = orgs.findById(inv.getOrganizationId()).orElseThrow();
        return toResponse(o, inv.getRole());
    }

    @Transactional
    public void decline(UUID userId, String token) {
        Invitation inv = pendingByToken(token);
        User u = users.findById(userId).orElseThrow(() -> ApiException.unauthorized("Unknown user"));
        if (!u.getEmail().equalsIgnoreCase(inv.getEmail())) throw ApiException.forbidden("Not your invitation");
        inv.setStatus("DECLINED");
        inv.setRespondedAt(Instant.now());
    }
}
