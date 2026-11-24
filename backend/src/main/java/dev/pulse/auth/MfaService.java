package dev.pulse.auth;

import dev.pulse.audit.AuditService;
import dev.pulse.auth.AuthDtos.*;
import dev.pulse.auth.AuthRepositories.UserRepository;
import dev.pulse.common.ApiException;
import dev.pulse.common.Crypto;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * TOTP two-factor authentication: enrolment, recovery codes, and the login challenge that sits
 * between a correct password (or OAuth login) and an issued session.
 */
@Service
public class MfaService {
    static final Duration CHALLENGE_TTL = Duration.ofMinutes(5);
    static final int MAX_CHALLENGE_ATTEMPTS = 5;
    static final int RECOVERY_CODES = 10;

    private final UserRepository users;
    private final JdbcTemplate jdbc;
    private final Crypto crypto;
    private final PasswordEncoder encoder;
    private final AuthService auth;
    private final AuditService audit;
    private final RateLimiter rateLimiter;
    private final SessionGuard sessionGuard;

    public MfaService(UserRepository users, JdbcTemplate jdbc, Crypto crypto, PasswordEncoder encoder, AuthService auth,
                      AuditService audit, RateLimiter rateLimiter, SessionGuard sessionGuard) {
        this.users = users;
        this.jdbc = jdbc;
        this.crypto = crypto;
        this.encoder = encoder;
        this.auth = auth;
        this.audit = audit;
        this.rateLimiter = rateLimiter;
        this.sessionGuard = sessionGuard;
    }

    // ───────────── Enrolment ─────────────

    @Transactional
    public MfaSetupResponse beginSetup(UUID userId) {
        User u = users.findById(userId).orElseThrow();
        if (u.isTotpEnabled()) throw ApiException.conflict("Two-factor authentication is already enabled");
        String secret = Totp.newSecret();
        u.setTotpSecretEncrypted(crypto.encrypt(secret));
        u.setTotpLastUsedStep(null);
        return new MfaSetupResponse(secret, Totp.otpauthUri("Pulse", u.getEmail(), secret));
    }

    @Transactional
    public RecoveryCodesResponse enable(UUID userId, String code) {
        User u = users.findById(userId).orElseThrow();
        if (u.isTotpEnabled()) throw ApiException.conflict("Two-factor authentication is already enabled");
        if (u.getTotpSecretEncrypted() == null) throw ApiException.badRequest("Start setup first");
        OptionalLong step = Totp.verify(crypto.decrypt(u.getTotpSecretEncrypted()), code, Instant.now(), null);
        if (step.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_code", "That code is not valid");
        u.setTotpLastUsedStep(step.getAsLong());
        u.setTotpEnabledAt(Instant.now());
        List<String> codes = regenerateCodes(userId);
        audit.recordForUser(null, userId, "user.mfa_enabled", Map.of());
        return new RecoveryCodesResponse(codes);
    }

    @Transactional
    public void disable(UUID userId, MfaCodeRequest req) {
        User u = users.findById(userId).orElseThrow();
        if (!u.isTotpEnabled()) return;
        if (u.getPasswordHash() != null && (req.password() == null || !encoder.matches(req.password(), u.getPasswordHash()))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_credentials", "Password is incorrect");
        }
        if (!checkSecondFactor(u, req.code(), req.recoveryCode())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_code", "That code is not valid");
        }
        u.setTotpEnabledAt(null);
        u.setTotpSecretEncrypted(null);
        u.setTotpLastUsedStep(null);
        jdbc.update("DELETE FROM user_recovery_codes WHERE user_id = ?", userId);
        audit.recordForUser(null, userId, "user.mfa_disabled", Map.of());
    }

    @Transactional
    public RecoveryCodesResponse newRecoveryCodes(UUID userId, String code) {
        User u = users.findById(userId).orElseThrow();
        if (!u.isTotpEnabled()) throw ApiException.badRequest("Two-factor authentication is not enabled");
        if (!checkSecondFactor(u, code, null)) throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_code", "That code is not valid");
        audit.recordForUser(null, userId, "user.mfa_recovery_codes_regenerated", Map.of());
        return new RecoveryCodesResponse(regenerateCodes(userId));
    }

    private List<String> regenerateCodes(UUID userId) {
        jdbc.update("DELETE FROM user_recovery_codes WHERE user_id = ?", userId);
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < RECOVERY_CODES; i++) {
            String c = Crypto.randomToken(8).replaceAll("[^A-Za-z0-9]", "").toLowerCase();
            c = (c + "0000000000").substring(0, 10);
            String formatted = c.substring(0, 5) + "-" + c.substring(5);
            codes.add(formatted);
            jdbc.update("INSERT INTO user_recovery_codes (user_id, code_hash) VALUES (?, ?)", userId, Crypto.sha256Hex(formatted));
        }
        return codes;
    }

    /** Verifies a TOTP code (with replay protection) or consumes a single-use recovery code. */
    boolean checkSecondFactor(User u, String code, String recoveryCode) {
        if (code != null && !code.isBlank()) {
            OptionalLong step = Totp.verify(crypto.decrypt(u.getTotpSecretEncrypted()), code, Instant.now(), u.getTotpLastUsedStep());
            if (step.isPresent()) {
                u.setTotpLastUsedStep(step.getAsLong());
                return true;
            }
            return false;
        }
        if (recoveryCode != null && !recoveryCode.isBlank()) {
            int used = jdbc.update("UPDATE user_recovery_codes SET used_at = now() WHERE user_id = ? AND code_hash = ? AND used_at IS NULL",
                    u.getId(), Crypto.sha256Hex(recoveryCode.trim().toLowerCase()));
            if (used == 1) audit.recordForUser(null, u.getId(), "user.mfa_recovery_code_used", Map.of());
            return used == 1;
        }
        return false;
    }

    // ───────────── Login challenge ─────────────

    @Transactional
    public String createChallenge(UUID userId) {
        String token = Crypto.randomToken(32);
        jdbc.update("INSERT INTO mfa_challenges (user_id, token_hash, expires_at) VALUES (?, ?, ?)",
                userId, Crypto.sha256Hex(token), Timestamp.from(Instant.now().plus(CHALLENGE_TTL)));
        return token;
    }

    @Transactional(noRollbackFor = ApiException.class)
    public AuthService.Session verifyChallenge(MfaVerifyRequest req, String ip, String userAgent) {
        if (!rateLimiter.tryAcquire("mfa-ip:" + ip, 30, Duration.ofMinutes(5))) throw ApiException.tooManyRequests();
        var rows = jdbc.queryForList("""
                SELECT id, user_id, attempts FROM mfa_challenges
                WHERE token_hash = ? AND used_at IS NULL AND expires_at > now() FOR UPDATE""", Crypto.sha256Hex(req.mfaToken()));
        if (rows.isEmpty()) throw new ApiException(HttpStatus.UNAUTHORIZED, "mfa_expired", "Sign-in expired, please start again");
        var row = rows.get(0);
        UUID challengeId = (UUID) row.get("id");
        if (((Number) row.get("attempts")).intValue() >= MAX_CHALLENGE_ATTEMPTS) {
            jdbc.update("UPDATE mfa_challenges SET used_at = now() WHERE id = ?", challengeId);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "mfa_expired", "Too many attempts, please sign in again");
        }
        User u = users.findById((UUID) row.get("user_id")).orElseThrow(() -> ApiException.unauthorized("Invalid session"));
        if (u.isSuspended()) throw new ApiException(HttpStatus.FORBIDDEN, "account_suspended", "This account has been suspended");
        if (!checkSecondFactor(u, req.code(), req.recoveryCode())) {
            jdbc.update("UPDATE mfa_challenges SET attempts = attempts + 1 WHERE id = ?", challengeId);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_code", "That code is not valid");
        }
        jdbc.update("UPDATE mfa_challenges SET used_at = now() WHERE id = ?", challengeId);
        return auth.startSession(u, ip, userAgent, "password+totp");
    }

    @org.springframework.scheduling.annotation.Scheduled(cron = "0 41 * * * *")
    public void cleanup() {
        jdbc.update("DELETE FROM mfa_challenges WHERE expires_at < now() - interval '1 day'");
    }
}
