package dev.pulse.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import dev.pulse.TestProps;
import dev.pulse.audit.AuditService;
import dev.pulse.auth.AuthDtos.*;
import dev.pulse.auth.AuthRepositories.*;
import dev.pulse.common.ApiException;
import dev.pulse.common.Crypto;
import dev.pulse.org.OrgRepositories.MemberRepository;
import dev.pulse.org.OrgRepositories.OrganizationRepository;
import dev.pulse.org.Organization;
import dev.pulse.org.OrganizationMember;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** Branch-level tests of account, login and refresh-token rules (real BCrypt and JWT, mocked storage). */
class AuthServiceTest {
    UserRepository users = mock(UserRepository.class);
    RefreshTokenRepository refreshTokens = mock(RefreshTokenRepository.class);
    UserTokenRepository userTokens = mock(UserTokenRepository.class);
    OrganizationRepository orgs = mock(OrganizationRepository.class);
    MemberRepository members = mock(MemberRepository.class);
    MailService mail = mock(MailService.class);
    RateLimiter limiter = mock(RateLimiter.class);
    SessionGuard guard = mock(SessionGuard.class);
    MfaService mfa = mock(MfaService.class);
    BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    AuthService auth;
    User user = new User();

    @BeforeEach
    void setUp() {
        auth = new AuthService(users, refreshTokens, userTokens, orgs, members, encoder, new JwtService(TestProps.props(false)), mail, limiter,
                mock(AuditService.class), TestProps.props(false), guard);
        auth.setMfa(mfa);
        when(limiter.tryAcquire(anyString(), anyInt(), any())).thenReturn(true);
        user.setId(UUID.randomUUID());
        user.setEmail("user@example.com");
        user.setFullName("User");
        user.setPasswordHash(encoder.encode("correct-horse-battery"));
        user.setEmailVerified(true);
        when(users.findByEmail("user@example.com")).thenReturn(Optional.of(user));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(users.save(any())).thenAnswer(i -> i.getArgument(0));
        when(refreshTokens.save(any())).thenAnswer(i -> i.getArgument(0));
        when(userTokens.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    int status(Runnable r) {
        try {
            r.run();
            return 200;
        } catch (ApiException e) {
            return e.status().value();
        }
    }

    // ───────────── registration ─────────────

    @Test
    void registrationNeverRevealsWhetherAnAccountExists() {
        var known = auth.register(new RegisterRequest("USER@example.com", "long-password-1", "X"), "1.1.1.1");
        var fresh = auth.register(new RegisterRequest("new@example.com", "long-password-1", "New"), "1.1.1.1");
        assertThat(known).isEqualTo(fresh);
        verify(mail).sendQuietly(eq("user@example.com"), eq("Pulse sign-up attempt"), anyString());
        verify(mail).sendQuietly(eq("new@example.com"), eq("Verify your Pulse email"), anyString());
        verify(users, times(1)).save(argThat(u -> u.getEmail().equals("new@example.com") && !u.isEmailVerified()));
    }

    @Test
    void registrationAndResendAreRateLimited() {
        when(limiter.tryAcquire(startsWith("register:"), anyInt(), any())).thenReturn(false);
        when(limiter.tryAcquire(startsWith("verify-resend:"), anyInt(), any())).thenReturn(false);
        assertThat(status(() -> auth.register(new RegisterRequest("a@b.co", "long-password-1", "A"), "9.9.9.9"))).isEqualTo(429);
        assertThat(status(() -> auth.resendVerification("a@b.co", "9.9.9.9"))).isEqualTo(429);
    }

    @Test
    void resendOnlyMailsUnverifiedAccounts() {
        auth.resendVerification("user@example.com", "1.1.1.1");
        verify(mail, never()).sendQuietly(anyString(), anyString(), anyString());
        user.setEmailVerified(false);
        auth.resendVerification("user@example.com", "1.1.1.1");
        verify(mail).sendQuietly(eq("user@example.com"), eq("Verify your Pulse email"), anyString());
    }

    @Test
    void verificationTokensAreSingleUseAndExpire() {
        UserToken t = new UserToken();
        t.setUserId(user.getId());
        t.setExpiresAt(Instant.now().plusSeconds(60));
        when(userTokens.findByTokenHashAndTokenType(Crypto.sha256Hex("good"), UserToken.EMAIL_VERIFICATION)).thenReturn(Optional.of(t));
        user.setEmailVerified(false);
        auth.verifyEmail("good");
        assertThat(user.isEmailVerified()).isTrue();
        assertThat(status(() -> auth.verifyEmail("good"))).as("already used").isEqualTo(400);
        t.setUsedAt(null);
        t.setExpiresAt(Instant.now().minusSeconds(1));
        assertThat(status(() -> auth.verifyEmail("good"))).as("expired").isEqualTo(400);
        assertThat(status(() -> auth.verifyEmail("unknown"))).isEqualTo(400);
    }

    // ───────────── login ─────────────

    @Test
    void loginOutcomes() {
        assertThat(auth.login(new LoginRequest("user@example.com", "correct-horse-battery"), "1.1.1.1", "UA").refreshToken()).isNotNull();
        assertThat(status(() -> auth.login(new LoginRequest("user@example.com", "wrong-password"), "1.1.1.1", "UA"))).isEqualTo(401);
        assertThat(status(() -> auth.login(new LoginRequest("ghost@example.com", "whatever"), "1.1.1.1", null))).isEqualTo(401);
        user.setEmailVerified(false);
        assertThat(status(() -> auth.login(new LoginRequest("user@example.com", "correct-horse-battery"), "1.1.1.1", null))).isEqualTo(403);
        user.setEmailVerified(true);
        user.setSuspendedAt(Instant.now());
        assertThat(status(() -> auth.login(new LoginRequest("user@example.com", "correct-horse-battery"), "1.1.1.1", null))).isEqualTo(403);
        user.setSuspendedAt(null);
        user.setPasswordHash(null); // OAuth-only account
        assertThat(status(() -> auth.login(new LoginRequest("user@example.com", "correct-horse-battery"), "1.1.1.1", null))).isEqualTo(401);
    }

    @Test
    void loginWithTwoFactorReturnsAChallengeAndNoSession() {
        user.setTotpEnabledAt(Instant.now());
        when(mfa.createChallenge(user.getId())).thenReturn("challenge");
        var s = auth.login(new LoginRequest("user@example.com", "correct-horse-battery"), "1.1.1.1", null);
        assertThat(s.refreshToken()).isNull();
        assertThat(s.body().mfaRequired()).isTrue();
        assertThat(s.body().accessToken()).isNull();
        assertThat(s.body().mfaToken()).isEqualTo("challenge");
    }

    @Test
    void loginIsRateLimitedPerIpAndPerEmail() {
        when(limiter.tryAcquire(startsWith("login-email:"), anyInt(), any())).thenReturn(false);
        assertThat(status(() -> auth.login(new LoginRequest("user@example.com", "correct-horse-battery"), "1.1.1.1", null))).isEqualTo(429);
    }

    @Test
    void longUserAgentsAreTruncated() {
        auth.startSession(user, "1.1.1.1", "x".repeat(1000), "password");
        verify(refreshTokens).save(argThat(rt -> rt.getUserAgent().length() == 300));
    }

    // ───────────── refresh-token rotation ─────────────

    RefreshToken stored(String raw) {
        RefreshToken rt = new RefreshToken();
        rt.setUserId(user.getId());
        rt.setFamilyId(UUID.randomUUID());
        rt.setTokenHash(Crypto.sha256Hex(raw));
        rt.setExpiresAt(Instant.now().plusSeconds(3600));
        when(refreshTokens.findByTokenHash(Crypto.sha256Hex(raw))).thenReturn(Optional.of(rt));
        return rt;
    }

    @Test
    void refreshRotatesAndKeepsTheFamily() {
        RefreshToken rt = stored("r1");
        var s = auth.refresh("r1", "1.1.1.1", "UA");
        assertThat(s.refreshToken()).isNotEqualTo("r1");
        assertThat(rt.getRotatedAt()).isNotNull();
        verify(refreshTokens).save(argThat(n -> n.getFamilyId().equals(rt.getFamilyId()) && n != rt));
    }

    @Test
    void reuseOfARotatedTokenRevokesTheWholeFamily() {
        RefreshToken rt = stored("r2");
        rt.setRotatedAt(Instant.now().minusSeconds(60));
        assertThat(status(() -> auth.refresh("r2", "1.1.1.1", null))).isEqualTo(401);
        verify(refreshTokens).revokeFamily(rt.getFamilyId());
    }

    @Test
    void concurrentTabsWithinGraceWindowDoNotTriggerTheftDetection() {
        RefreshToken rt = stored("r3");
        rt.setRotatedAt(Instant.now().minusSeconds(2));
        assertThat(status(() -> auth.refresh("r3", "1.1.1.1", null))).isEqualTo(401);
        verify(refreshTokens, never()).revokeFamily(any());
    }

    @Test
    void refreshRejectsMissingRevokedExpiredUnknownAndSuspended() {
        assertThat(status(() -> auth.refresh(null, "1", null))).isEqualTo(401);
        assertThat(status(() -> auth.refresh(" ", "1", null))).isEqualTo(401);
        assertThat(status(() -> auth.refresh("nope", "1", null))).isEqualTo(401);
        RefreshToken revoked = stored("rv");
        revoked.setRevokedAt(Instant.now());
        assertThat(status(() -> auth.refresh("rv", "1", null))).isEqualTo(401);
        RefreshToken expired = stored("ex");
        expired.setExpiresAt(Instant.now().minusSeconds(1));
        assertThat(status(() -> auth.refresh("ex", "1", null))).isEqualTo(401);
        RefreshToken sus = stored("su");
        user.setSuspendedAt(Instant.now());
        assertThat(status(() -> auth.refresh("su", "1", null))).isEqualTo(401);
        verify(refreshTokens).revokeFamily(sus.getFamilyId());
    }

    @Test
    void logoutRevokesTheFamilyAndIgnoresMissingCookies() {
        RefreshToken rt = stored("lo");
        auth.logout(null);
        auth.logout("lo");
        verify(refreshTokens).revokeFamily(rt.getFamilyId());
        auth.logoutEverywhere(user.getId());
        verify(refreshTokens).revokeAllForUser(user.getId());
        verify(guard).revokeAll(user.getId());
    }

    // ───────────── password reset / change ─────────────

    @Test
    void forgotPasswordIsSilentForUnknownEmailsAndRateLimited() {
        var a = auth.forgotPassword("ghost@example.com", "1.1.1.1");
        var b = auth.forgotPassword("user@example.com", "1.1.1.1");
        assertThat(a).isEqualTo(b);
        verify(mail, times(1)).sendQuietly(eq("user@example.com"), eq("Reset your Pulse password"), anyString());
        when(limiter.tryAcquire(startsWith("forgot:"), anyInt(), any())).thenReturn(false);
        assertThat(status(() -> auth.forgotPassword("user@example.com", "1.1.1.1"))).isEqualTo(429);
    }

    @Test
    void resetPasswordChangesHashAndRevokesEverySession() {
        UserToken t = new UserToken();
        t.setUserId(user.getId());
        t.setExpiresAt(Instant.now().plusSeconds(60));
        when(userTokens.findByTokenHashAndTokenType(Crypto.sha256Hex("rt"), UserToken.PASSWORD_RESET)).thenReturn(Optional.of(t));
        auth.resetPassword(new ResetPasswordRequest("rt", "brand-new-password"));
        assertThat(encoder.matches("brand-new-password", user.getPasswordHash())).isTrue();
        verify(refreshTokens).revokeAllForUser(user.getId());
        verify(guard).revokeAll(user.getId());
    }

    @Test
    void changePasswordRequiresTheCurrentOneUnlessNoneIsSet() {
        assertThat(status(() -> auth.changePassword(user.getId(), new ChangePasswordRequest("wrong", "another-password")))).isEqualTo(400);
        assertThat(status(() -> auth.changePassword(user.getId(), new ChangePasswordRequest(null, "another-password")))).isEqualTo(400);
        auth.changePassword(user.getId(), new ChangePasswordRequest("correct-horse-battery", "another-password"));
        assertThat(encoder.matches("another-password", user.getPasswordHash())).isTrue();
        user.setPasswordHash(null);
        auth.changePassword(user.getId(), new ChangePasswordRequest(null, "first-password-1"));
        assertThat(encoder.matches("first-password-1", user.getPasswordHash())).isTrue();
        verify(guard, times(2)).revokeAll(user.getId());
    }

    // ───────────── profile / deletion ─────────────

    @Test
    void deletingAnAccountRemovesSoleOwnedOrganizationsButRefusesSharedOnes() {
        Organization solo = new Organization();
        solo.setId(UUID.randomUUID());
        solo.setName("Solo");
        Organization shared = new Organization();
        shared.setId(UUID.randomUUID());
        shared.setName("Shared");
        OrganizationMember me = new OrganizationMember();
        me.setUserId(user.getId());
        OrganizationMember other = new OrganizationMember();
        other.setUserId(UUID.randomUUID());
        when(members.findByOrganizationIdOrderByJoinedAt(solo.getId())).thenReturn(List.of(me));
        when(members.findByOrganizationIdOrderByJoinedAt(shared.getId())).thenReturn(List.of(me, other));

        when(orgs.findByOwnerId(user.getId())).thenReturn(List.of(solo));
        auth.deleteAccount(user.getId());
        verify(orgs).delete(solo);
        verify(users).deleteById(user.getId());
        verify(guard).invalidate(user.getId());

        when(orgs.findByOwnerId(user.getId())).thenReturn(List.of(shared));
        assertThat(status(() -> auth.deleteAccount(user.getId()))).isEqualTo(409);
    }

    @Test
    void profileUpdatesTrimNames() {
        assertThat(auth.updateProfile(user.getId(), new UpdateProfileRequest("  New Name ")).fullName()).isEqualTo("New Name");
        assertThat(auth.me(user.getId()).email()).isEqualTo("user@example.com");
        assertThat(status(() -> auth.me(UUID.randomUUID()))).isEqualTo(401);
    }
}
