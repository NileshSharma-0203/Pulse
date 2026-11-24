package dev.pulse.org;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class OrgDtos {
    private OrgDtos() {}

    public record CreateOrgRequest(@NotBlank @Size(max = 120) String name) {}
    public record UpdateOrgRequest(@NotBlank @Size(max = 120) String name) {}

    public record OrgResponse(UUID id, String name, String slug, Plan plan, Role role, Instant createdAt,
                              PlanLimits limits) {}

    public record PlanLimits(int maxMonitors, int minIntervalSeconds, int retentionDays, int maxStatusPages,
                             int maxMembers, boolean apiAccess, java.util.Set<String> channelTypes) {
        static PlanLimits of(Plan p) {
            return new PlanLimits(p.maxMonitors, p.minIntervalSeconds, p.retentionDays, p.maxStatusPages,
                    p.maxMembers, p.apiAccess, p.channelTypes);
        }
    }

    public record MemberResponse(UUID id, UUID userId, String email, String fullName, String avatarUrl, Role role,
                                 String status, Instant joinedAt) {}

    public record UpdateMemberRequest(Role role, String membershipStatus) {}

    public record InviteRequest(@NotBlank @Email String email, @NotNull Role role) {}

    public record InvitationResponse(UUID id, String email, Role role, String status, Instant expiresAt,
                                     Instant createdAt) {}

    public record InvitationPreview(String organizationName, String email, Role role, String status) {}
}
