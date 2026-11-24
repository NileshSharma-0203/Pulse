package dev.pulse.auth;

import java.util.Set;
import java.util.UUID;

/**
 * Authenticated caller. Either a user (JWT) or an API key bound to exactly one organization.
 */
public record PulsePrincipal(UUID userId, String email, UUID apiKeyId, UUID apiKeyOrgId, Set<String> scopes) {
    public static PulsePrincipal user(UUID userId, String email) {
        return new PulsePrincipal(userId, email, null, null, Set.of());
    }

    public static PulsePrincipal apiKey(UUID keyId, UUID orgId, Set<String> scopes) {
        return new PulsePrincipal(null, null, keyId, orgId, scopes);
    }

    public boolean isApiKey() {
        return apiKeyId != null;
    }
}
