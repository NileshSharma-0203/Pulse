package dev.pulse.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import dev.pulse.TestProps;
import dev.pulse.audit.AuditService;
import dev.pulse.auth.AuthDtos.AuthResponse;
import dev.pulse.auth.AuthRepositories.OAuthIdentityRepository;
import dev.pulse.auth.AuthRepositories.RefreshTokenRepository;
import dev.pulse.auth.AuthRepositories.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class OAuthLoginHandlerTest {
    UserRepository users = mock(UserRepository.class);
    OAuthIdentityRepository identities = mock(OAuthIdentityRepository.class);
    AuthService auth = mock(AuthService.class);
    AuthController controller = mock(AuthController.class);
    TransactionTemplate tx = mock(TransactionTemplate.class);
    RefreshTokenRepository refresh = mock(RefreshTokenRepository.class);
    SessionGuard guard = mock(SessionGuard.class);
    MfaService mfa = mock(MfaService.class);
    OAuthLoginHandler handler = new OAuthLoginHandler(users, identities, auth, controller, TestProps.props(false), tx, refresh, guard, mfa,
            mock(AuditService.class));
    User existing = new User();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(tx.execute(any())).thenAnswer(inv -> ((TransactionCallback<Object>) inv.getArgument(0)).doInTransaction(null));
        existing.setId(UUID.randomUUID());
        existing.setEmail("victim@example.com");
        when(identities.findByProviderAndProviderUserId(anyString(), anyString())).thenReturn(Optional.empty());
        when(users.findByEmail("victim@example.com")).thenReturn(Optional.of(existing));
        when(auth.startSession(any(), any(), any(), any()))
                .thenReturn(new AuthService.Session(AuthResponse.session("at", 900, null), "rt"));
    }

    MockHttpServletResponse login(Map<String, Object> attrs) throws Exception {
        var token = new OAuth2AuthenticationToken(new DefaultOAuth2User(List.of(new SimpleGrantedAuthority("USER")), attrs, "sub"),
                List.of(), "google");
        var res = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(new MockHttpServletRequest(), res, token);
        return res;
    }

    Map<String, Object> google(boolean verified) {
        return Map.of("sub", "g-123", "email", "victim@example.com", "email_verified", verified, "name", "Victim");
    }

    @Test
    void preRegisteredUnverifiedPasswordIsClearedWhenOwnerSignsInWithProvider_regression() throws Exception {
        existing.setPasswordHash("$2a$12$attackerChosenPasswordHash");
        existing.setEmailVerified(false);
        var res = login(google(true));
        assertThat(existing.getPasswordHash()).as("attacker's password must stop working").isNull();
        assertThat(existing.isEmailVerified()).isTrue();
        verify(refresh).revokeAllForUser(existing.getId());
        verify(guard).revokeAll(existing.getId());
        verify(identities).save(any());
        assertThat(res.getRedirectedUrl()).endsWith("/auth/callback");
    }

    @Test
    void verifiedAccountKeepsItsPassword() throws Exception {
        existing.setPasswordHash("$2a$12$ownersHash");
        existing.setEmailVerified(true);
        login(google(true));
        assertThat(existing.getPasswordHash()).isEqualTo("$2a$12$ownersHash");
        verify(guard, never()).revokeAll(any());
    }

    @Test
    void unverifiedProviderEmailIsRefused() throws Exception {
        var res = login(google(false));
        assertThat(res.getRedirectedUrl()).contains("error=oauth_email_unverified");
        verifyNoInteractions(auth);
    }

    @Test
    void suspendedUsersAreRedirectedAndMfaUsersGetAChallenge() throws Exception {
        existing.setEmailVerified(true);
        existing.setSuspendedAt(Instant.now());
        assertThat(login(google(true)).getRedirectedUrl()).contains("error=suspended");
        existing.setSuspendedAt(null);
        existing.setTotpEnabledAt(Instant.now());
        when(mfa.createChallenge(existing.getId())).thenReturn("challenge-token");
        var res = login(google(true));
        assertThat(res.getRedirectedUrl()).endsWith("/login#mfa=challenge-token");
        verify(auth, never()).startSession(any(), any(), any(), any());
    }
}
