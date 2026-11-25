package dev.pulse.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import dev.pulse.TestProps;
import dev.pulse.audit.AuditService;
import dev.pulse.auth.AuthDtos.*;
import dev.pulse.auth.AuthRepositories.UserRepository;
import dev.pulse.common.ApiException;
import dev.pulse.common.Crypto;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** Branch-level tests of TOTP enrolment, disabling, recovery codes and the login challenge (mocked storage, real TOTP/crypto). */
class MfaServiceTest {
    UserRepository users = mock(UserRepository.class);
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    Crypto crypto = new Crypto(TestProps.props(false));
    BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    AuthService auth = mock(AuthService.class);
    AuditService audit = mock(AuditService.class);
    RateLimiter limiter = mock(RateLimiter.class);
    MfaService mfa;
    User user = new User();
    String secret = Totp.newSecret();

    @BeforeEach
    void setUp() {
        mfa = new MfaService(users, jdbc, crypto, encoder, auth, audit, limiter, mock(SessionGuard.class));
        user.setId(UUID.randomUUID());
        user.setEmail("u@example.com");
        user.setPasswordHash(encoder.encode("pw-correct"));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(limiter.tryAcquire(anyString(), anyInt(), any())).thenReturn(true);
    }

    String now() {
        return Totp.code(secret, Totp.step(Instant.now()));
    }

    void enrolled() {
        user.setTotpSecretEncrypted(crypto.encrypt(secret));
        user.setTotpEnabledAt(Instant.now());
    }

    int status(Runnable r) {
        try {
            r.run();
            return 200;
        } catch (ApiException e) {
            return e.status().value();
        }
    }

    // ───────────── enrolment ─────────────

    @Test
    void setupStoresEncryptedSecretAndRefusesWhenAlreadyEnabled() {
        MfaSetupResponse r = mfa.beginSetup(user.getId());
        assertThat(crypto.decrypt(user.getTotpSecretEncrypted())).isEqualTo(r.secret());
        assertThat(r.otpauthUri()).startsWith("otpauth://totp/").contains("secret=" + r.secret());
        user.setTotpEnabledAt(Instant.now());
        assertThat(status(() -> mfa.beginSetup(user.getId()))).isEqualTo(409);
    }

    @Test
    void enableRequiresSetupAndAValidCodeThenIssuesTenHashedRecoveryCodes() {
        assertThat(status(() -> mfa.enable(user.getId(), "123456"))).as("no setup").isEqualTo(400);
        user.setTotpSecretEncrypted(crypto.encrypt(secret));
        assertThat(status(() -> mfa.enable(user.getId(), "000000".equals(now()) ? "111111" : "000000"))).isEqualTo(400);
        assertThat(user.isTotpEnabled()).isFalse();

        List<String> codes = mfa.enable(user.getId(), now()).recoveryCodes();
        assertThat(user.isTotpEnabled()).isTrue();
        assertThat(user.getTotpLastUsedStep()).isNotNull();
        assertThat(codes).hasSize(10).allMatch(c -> c.matches("[a-z0-9]{5}-[a-z0-9]{5}")).doesNotHaveDuplicates();
        // Only hashes are stored, never the codes themselves.
        verify(jdbc).update(eq("INSERT INTO user_recovery_codes (user_id, code_hash) VALUES (?, ?)"), eq(user.getId()), eq(Crypto.sha256Hex(codes.get(0))));
        verify(jdbc, never()).update(anyString(), any(), eq(codes.get(0)));
        assertThat(status(() -> mfa.enable(user.getId(), now()))).as("already enabled").isEqualTo(409);
    }

    // ───────────── disable / regenerate ─────────────

    @Test
    void disableIsANoOpWhenNotEnabled() {
        mfa.disable(user.getId(), new MfaCodeRequest(null, null, null));
        verifyNoInteractions(jdbc);
    }

    @Test
    void disableNeedsThePasswordAndASecondFactor() {
        enrolled();
        assertThat(status(() -> mfa.disable(user.getId(), new MfaCodeRequest(now(), null, null)))).as("missing password").isEqualTo(400);
        assertThat(status(() -> mfa.disable(user.getId(), new MfaCodeRequest(now(), null, "wrong")))).as("wrong password").isEqualTo(400);
        assertThat(status(() -> mfa.disable(user.getId(), new MfaCodeRequest(null, null, "pw-correct")))).as("no factor").isEqualTo(400);
        assertThat(user.isTotpEnabled()).isTrue();

        mfa.disable(user.getId(), new MfaCodeRequest(now(), null, "pw-correct"));
        assertThat(user.isTotpEnabled()).isFalse();
        assertThat(user.getTotpSecretEncrypted()).isNull();
        verify(jdbc).update("DELETE FROM user_recovery_codes WHERE user_id = ?", user.getId());
    }

    @Test
    void oauthOnlyAccountCanDisableWithARecoveryCode() {
        enrolled();
        user.setPasswordHash(null);
        when(jdbc.update(startsWith("UPDATE user_recovery_codes"), eq(user.getId()), eq(Crypto.sha256Hex("abcde-12345")))).thenReturn(1);
        mfa.disable(user.getId(), new MfaCodeRequest(null, "  ABCDE-12345 ", null));
        assertThat(user.isTotpEnabled()).isFalse();
        verify(audit).recordForUser(null, user.getId(), "user.mfa_recovery_code_used", Map.of());
    }

    @Test
    void usedOrUnknownRecoveryCodeIsRejected() {
        enrolled();
        when(jdbc.update(startsWith("UPDATE user_recovery_codes"), any(), any())).thenReturn(0);
        assertThat(mfa.checkSecondFactor(user, null, "zzzzz-zzzzz")).isFalse();
        assertThat(mfa.checkSecondFactor(user, " ", " ")).isFalse();
    }

    @Test
    void aTotpCodeCannotBeReplayed() {
        enrolled();
        String code = now();
        assertThat(mfa.checkSecondFactor(user, code, null)).isTrue();
        assertThat(mfa.checkSecondFactor(user, code, null)).as("same step again").isFalse();
    }

    @Test
    void newRecoveryCodesRequireEnabledMfaAndAFreshCode() {
        assertThat(status(() -> mfa.newRecoveryCodes(user.getId(), "123456"))).isEqualTo(400);
        enrolled();
        assertThat(status(() -> mfa.newRecoveryCodes(user.getId(), "abc"))).isEqualTo(400);
        assertThat(mfa.newRecoveryCodes(user.getId(), now()).recoveryCodes()).hasSize(10);
        verify(jdbc).update("DELETE FROM user_recovery_codes WHERE user_id = ?", user.getId());
    }

    // ───────────── login challenge ─────────────

    void challengeRow(int attempts) {
        when(jdbc.queryForList(contains("FROM mfa_challenges"), anyString()))
                .thenReturn(List.of(Map.of("id", UUID.randomUUID(), "user_id", user.getId(), "attempts", attempts)));
    }

    @Test
    void challengeIsStoredHashed() {
        String token = mfa.createChallenge(user.getId());
        verify(jdbc).update(startsWith("INSERT INTO mfa_challenges"), eq(user.getId()), eq(Crypto.sha256Hex(token)), any());
    }

    @Test
    void challengeIsRateLimitedPerIp() {
        when(limiter.tryAcquire(eq("mfa-ip:1.2.3.4"), anyInt(), any())).thenReturn(false);
        assertThat(status(() -> mfa.verifyChallenge(new MfaVerifyRequest("t", "1", null), "1.2.3.4", "ua"))).isEqualTo(429);
    }

    @Test
    void unknownOrExpiredChallengeIs401() {
        when(jdbc.queryForList(anyString(), anyString())).thenReturn(List.of());
        assertThat(status(() -> mfa.verifyChallenge(new MfaVerifyRequest("t", now(), null), "ip", "ua"))).isEqualTo(401);
    }

    @Test
    void challengeIsBurnedAfterFiveFailedAttempts() {
        enrolled();
        challengeRow(5);
        assertThat(status(() -> mfa.verifyChallenge(new MfaVerifyRequest("t", now(), null), "ip", "ua"))).isEqualTo(401);
        verify(jdbc).update(eq("UPDATE mfa_challenges SET used_at = now() WHERE id = ?"), any(UUID.class));
        verify(auth, never()).startSession(any(), any(), any(), any());
    }

    @Test
    void wrongCodeCountsAnAttempt() {
        enrolled();
        challengeRow(0);
        assertThat(status(() -> mfa.verifyChallenge(new MfaVerifyRequest("t", "nope", null), "ip", "ua"))).isEqualTo(401);
        verify(jdbc).update(eq("UPDATE mfa_challenges SET attempts = attempts + 1 WHERE id = ?"), any(UUID.class));
    }

    @Test
    void suspendedOrDeletedUserCannotCompleteChallenge() {
        enrolled();
        challengeRow(0);
        user.setSuspendedAt(Instant.now());
        assertThat(status(() -> mfa.verifyChallenge(new MfaVerifyRequest("t", now(), null), "ip", "ua"))).isEqualTo(403);
        when(users.findById(user.getId())).thenReturn(Optional.empty());
        assertThat(status(() -> mfa.verifyChallenge(new MfaVerifyRequest("t", now(), null), "ip", "ua"))).isEqualTo(401);
    }

    @Test
    void validCodeConsumesChallengeAndStartsSession() {
        enrolled();
        challengeRow(2);
        var session = new AuthService.Session(null, "refresh");
        when(auth.startSession(user, "ip", "ua", "password+totp")).thenReturn(session);
        assertThat(mfa.verifyChallenge(new MfaVerifyRequest("t", now(), null), "ip", "ua")).isSameAs(session);
        verify(jdbc).update(eq("UPDATE mfa_challenges SET used_at = now() WHERE id = ?"), any(UUID.class));
    }

    @Test
    void cleanupDeletesOldChallenges() {
        mfa.cleanup();
        verify(jdbc).update(startsWith("DELETE FROM mfa_challenges"));
    }
}
