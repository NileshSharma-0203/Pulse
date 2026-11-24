package dev.pulse.auth;

import dev.pulse.auth.AuthRepositories.OAuthIdentityRepository;
import dev.pulse.auth.AuthRepositories.UserRepository;
import dev.pulse.config.PulseProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

/**
 * Completes Google/GitHub sign-in: finds or creates the local user, links identities by
 * provider-verified email only, sets the refresh cookie and redirects to the SPA, which then calls
 * /auth/refresh to obtain an access token. The server-side OAuth session is discarded.
 */
@Component
public class OAuthLoginHandler implements AuthenticationSuccessHandler {
    private final UserRepository users;
    private final OAuthIdentityRepository identities;
    private final AuthService auth;
    private final AuthController authController;
    private final PulseProperties props;
    private final TransactionTemplate tx;
    private final AuthRepositories.RefreshTokenRepository refreshTokens;
    private final SessionGuard sessionGuard;
    private final MfaService mfa;
    private final dev.pulse.audit.AuditService audit;

    public OAuthLoginHandler(UserRepository users, OAuthIdentityRepository identities, AuthService auth,
                             AuthController authController, PulseProperties props, TransactionTemplate tx,
                             AuthRepositories.RefreshTokenRepository refreshTokens, SessionGuard sessionGuard,
                             @org.springframework.context.annotation.Lazy MfaService mfa, dev.pulse.audit.AuditService audit) {
        this.users = users;
        this.identities = identities;
        this.auth = auth;
        this.authController = authController;
        this.props = props;
        this.tx = tx;
        this.refreshTokens = refreshTokens;
        this.sessionGuard = sessionGuard;
        this.mfa = mfa;
        this.audit = audit;
    }

    record Profile(String provider, String providerId, String email, boolean emailVerified, String name, String avatar) {}

    static Profile extract(String provider, OAuth2User u) {
        Map<String, Object> a = u.getAttributes();
        if ("google".equals(provider)) {
            return new Profile(provider, String.valueOf(a.get("sub")), (String) a.get("email"),
                    Boolean.TRUE.equals(a.get("email_verified")), (String) a.get("name"), (String) a.get("picture"));
        }
        String name = a.get("name") != null ? (String) a.get("name") : (String) a.get("login");
        return new Profile(provider, String.valueOf(a.get("id")), (String) a.get("email"),
                Boolean.TRUE.equals(a.get("pulse_email_verified")), name, (String) a.get("avatar_url"));
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest req, HttpServletResponse res, Authentication authentication)
            throws IOException {
        var token = (OAuth2AuthenticationToken) authentication;
        Profile p = extract(token.getAuthorizedClientRegistrationId(), token.getPrincipal());
        if (p.email() == null || !p.emailVerified()) {
            res.sendRedirect(props.publicBaseUrl() + "/login?error=oauth_email_unverified");
            return;
        }
        record Outcome(AuthService.Session session, String mfaToken, boolean suspended) {}
        Outcome outcome = tx.execute(s -> {
            User user = identities.findByProviderAndProviderUserId(p.provider(), p.providerId())
                    .flatMap(i -> users.findById(i.getUserId()))
                    .orElseGet(() -> {
                        User u = users.findByEmail(p.email()).orElseGet(() -> {
                            User n = new User();
                            n.setEmail(p.email().toLowerCase());
                            n.setFullName(p.name() == null ? p.email() : p.name());
                            n.setAvatarUrl(p.avatar());
                            return users.save(n);
                        });
                        if (!u.isEmailVerified() && u.getPasswordHash() != null) {
                            // Pre-account-takeover defence: someone may have registered this address with
                            // a password without ever proving they own the inbox. The provider has now
                            // proven ownership, so that unverified password must not keep working.
                            u.setPasswordHash(null);
                            refreshTokens.revokeAllForUser(u.getId());
                            sessionGuard.revokeAll(u.getId());
                            audit.recordForUser(null, u.getId(), "user.unverified_password_cleared", Map.of("provider", p.provider()));
                        }
                        u.setEmailVerified(true);
                        OAuthIdentity id = new OAuthIdentity();
                        id.setUserId(u.getId());
                        id.setProvider(p.provider());
                        id.setProviderUserId(p.providerId());
                        identities.save(id);
                        return u;
                    });
            if (user.isSuspended()) return new Outcome(null, null, true);
            if (user.isTotpEnabled()) return new Outcome(null, mfa.createChallenge(user.getId()), false);
            return new Outcome(auth.startSession(user, req.getRemoteAddr(), req.getHeader(HttpHeaders.USER_AGENT), p.provider()), null, false);
        });
        var httpSession = req.getSession(false);
        if (httpSession != null) httpSession.invalidate();
        if (outcome.suspended()) {
            res.sendRedirect(props.publicBaseUrl() + "/login?error=suspended");
            return;
        }
        if (outcome.mfaToken() != null) {
            // Token travels in the URL fragment so it never reaches server logs or Referer headers.
            res.sendRedirect(props.publicBaseUrl() + "/login#mfa=" + outcome.mfaToken());
            return;
        }
        authController.setRefreshCookie(res, outcome.session().refreshToken(), props.security().refreshTokenTtl());
        res.sendRedirect(props.publicBaseUrl() + "/auth/callback");
    }

    /** GitHub may hide the email in the profile; fetch the verified primary address explicitly. */
    @Component
    public static class GitHubAwareUserService extends DefaultOAuth2UserService {
        private final RestClient rest = RestClient.create();

        @Override
        public OAuth2User loadUser(OAuth2UserRequest request) {
            OAuth2User user = super.loadUser(request);
            if (!"github".equals(request.getClientRegistration().getRegistrationId())) return user;
            List<Map<String, Object>> emails = rest.get().uri("https://api.github.com/user/emails")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + request.getAccessToken().getTokenValue())
                    .header(HttpHeaders.ACCEPT, "application/vnd.github+json")
                    .retrieve().body(new org.springframework.core.ParameterizedTypeReference<>() {});
            var attrs = new java.util.HashMap<>(user.getAttributes());
            if (emails != null) {
                emails.stream().filter(e -> Boolean.TRUE.equals(e.get("primary")) && Boolean.TRUE.equals(e.get("verified")))
                        .findFirst().ifPresent(e -> {
                            attrs.put("email", e.get("email"));
                            attrs.put("pulse_email_verified", true);
                        });
            }
            return new DefaultOAuth2User(user.getAuthorities(), attrs, "id");
        }
    }
}
