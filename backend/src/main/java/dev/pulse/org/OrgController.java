package dev.pulse.org;

import dev.pulse.auth.CurrentUser;
import dev.pulse.org.OrgDtos.*;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class OrgController {
    private final OrgService service;
    private final OrgAccess access;

    public OrgController(OrgService service, OrgAccess access) {
        this.service = service;
        this.access = access;
    }

    @PostMapping("/organizations")
    @ResponseStatus(HttpStatus.CREATED)
    public OrgResponse create(@Valid @RequestBody CreateOrgRequest req) {
        return service.create(CurrentUser.userId(), req.name());
    }

    @GetMapping("/organizations")
    public List<OrgResponse> list() {
        return service.listForUser(CurrentUser.userId());
    }

    @GetMapping("/organizations/{orgId}")
    public OrgResponse get(@PathVariable UUID orgId) {
        var ctx = access.require(orgId, Permission.ORG_READ);
        return OrgService.toResponse(ctx.org(), ctx.role());
    }

    @PatchMapping("/organizations/{orgId}")
    public OrgResponse update(@PathVariable UUID orgId, @Valid @RequestBody UpdateOrgRequest req) {
        return service.rename(access.require(orgId, Permission.ORG_MANAGE), req.name());
    }

    @DeleteMapping("/organizations/{orgId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId) {
        service.delete(access.require(orgId, Permission.ORG_DELETE));
    }

    @GetMapping("/organizations/{orgId}/members")
    public List<MemberResponse> members(@PathVariable UUID orgId) {
        access.require(orgId, Permission.ORG_READ);
        return service.listMembers(orgId);
    }

    @PatchMapping("/organizations/{orgId}/members/{memberId}")
    public MemberResponse updateMember(@PathVariable UUID orgId, @PathVariable UUID memberId,
                                       @RequestBody UpdateMemberRequest req) {
        return service.updateMember(access.require(orgId, Permission.MEMBERS_MANAGE), memberId, req);
    }

    @DeleteMapping("/organizations/{orgId}/members/{memberId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(@PathVariable UUID orgId, @PathVariable UUID memberId) {
        service.removeMember(access.require(orgId, Permission.ORG_READ), memberId);
    }

    @PostMapping("/organizations/{orgId}/invitations")
    @ResponseStatus(HttpStatus.CREATED)
    public InvitationResponse invite(@PathVariable UUID orgId, @Valid @RequestBody InviteRequest req) {
        return service.invite(access.require(orgId, Permission.MEMBERS_MANAGE), req);
    }

    @GetMapping("/organizations/{orgId}/invitations")
    public List<InvitationResponse> invitations(@PathVariable UUID orgId) {
        access.require(orgId, Permission.MEMBERS_MANAGE);
        return service.pendingInvitations(orgId);
    }

    @DeleteMapping("/organizations/{orgId}/invitations/{invitationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable UUID orgId, @PathVariable UUID invitationId) {
        service.revokeInvitation(access.require(orgId, Permission.MEMBERS_MANAGE), invitationId);
    }

    @GetMapping("/invitations/{token}")
    public InvitationPreview preview(@PathVariable String token) {
        return service.preview(token);
    }

    @PostMapping("/invitations/{token}/accept")
    public OrgResponse accept(@PathVariable String token) {
        return service.accept(CurrentUser.userId(), token);
    }

    @PostMapping("/invitations/{token}/decline")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void decline(@PathVariable String token) {
        service.decline(CurrentUser.userId(), token);
    }
}
