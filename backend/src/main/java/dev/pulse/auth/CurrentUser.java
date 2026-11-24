package dev.pulse.auth;

import dev.pulse.common.ApiException;
import java.util.UUID;
import org.springframework.security.core.context.SecurityContextHolder;

public final class CurrentUser {
    private CurrentUser() {}

    public static PulsePrincipal principal() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof PulsePrincipal p) return p;
        throw ApiException.unauthorized("Authentication required");
    }

    /** The user id, failing for API-key callers on user-only endpoints. */
    public static UUID userId() {
        PulsePrincipal p = principal();
        if (p.isApiKey()) throw ApiException.forbidden("This endpoint requires a user session");
        return p.userId();
    }
}
