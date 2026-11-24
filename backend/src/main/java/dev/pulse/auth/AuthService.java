package dev.pulse.auth;

import dev.pulse.audit.AuditService;
import dev.pulse.auth.AuthDtos.*;
import dev.pulse.auth.AuthRepositories.*;
import dev.pulse.common.ApiException;
import dev.pulse.common.Crypto;
import dev.pulse.config.PulseProperties;
import dev.pulse.org.OrgRepositories.MemberRepository;
import dev.pulse.org.OrgRepositories.OrganizationRepository;
import dev.pulse.org.Organization;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    /** Pre-computed hash used to equalize timing when the user does not exist. */
    private final String dummyHash;

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final UserTokenRepository userTokens;
    private final OrganizationRepository orgs;
    private final MemberRepository members;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final MailService mail;
    private final RateLimiter rateLimiter;
    private final AuditService audit;
    private final PulseProperties props;
    private final SessionGuard sessionGuard;
    private MfaService mfa;

    public AuthService(UserRepository users, RefreshTokenRepository refreshTokens, UserTokenRepository userTokens,
                       OrganizationRepository orgs, MemberRepository members, PasswordEncoder encoder, JwtService jwt,
                       MailService mail, RateLimiter rateLimiter, AuditService audit, PulseProperties props,
                       SessionGuard sessionGuard) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.userTokens = userTokens;
        this.orgs = orgs;
        this.members = members;
        this.encoder = encoder;
        this.jwt = jwt;
        this.mail = mail;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.props = props;
        this.sessionGuard = sessionGuard;
        this.dummyHash = encoder.encode("timing-equalizer-" + UUID.randomUUID());
    }

    @org.springframework.beans.factory.annotation.Autowired
    void setMfa(@org.springframework.context.annotation.Lazy MfaService mfa) {
        this.mfa = mfa;
    }

    /** Issued tokens: the access JWT for the response body and the opaque refresh token for the cookie. */
    public record Session(AuthResponse body, String refreshToken) {}

    // ───────────── Registration & verification ─────────────

    /**
     * Always returns the same response whether or not the email exists (no account enumeration).
     * An existing account holder gets a "someone tried to register" email instead.
     */
    @Transactional
    public MessageResponse register(RegisterRequest req, String ip) {
        if (!rateLimiter.tryAcquire("register:" + ip, 5, Duration.ofMinutes(10))) throw ApiException.tooManyRequests();
        String email = req.email().trim().toLowerCase();
        var existing = users.findByEmail(email);
        if (existing.isPresent()) {
            mail.sendQuietly(email, "Pulse sign-up attempt",
                    "Someone tried to create a Pulse account with this email address. If this was you, sign in at "
                            + props.publicBaseUrl() + "/login or reset your password at "
                            + props.publicBaseUrl() + "/forgot-password.");
        } else {
            User u = new User();
            u.setEmail(email);
            u.setFullName(req.fullName().trim());
            u.setPasswordHash(encoder.encode(req.password()));
            users.save(u);
            sendVerification(u);
        }
        return new MessageResponse("Check your inbox to verify your email address.");
    }

    private void sendVerification(User u) {
        userTokens.invalidateAll(u.getId(), UserToken.EMAIL_VERIFICATION);
        String token = issueUserToken(u.getId(), UserToken.EMAIL_VERIFICATION, Duration.ofHours(24));
        mail.sendQuietly(u.getEmail(), "Verify your Pulse email",
                "Welcome to Pulse, " + u.getFullName() + "!\n\nConfirm your email address:\n"
                        + props.publicBaseUrl() + "/verify-email?token=" + token + "\n\nThis link expires in 24 hours.");
    }

    @Transactional
    public MessageResponse resendVerification(String email, String ip) {
        if (!rateLimiter.tryAcquire("verify-resend:" + ip, 5, Duration.ofMinutes(10))) throw ApiException.tooManyRequests();
        users.findByEmail(email.trim()).filter(u -> !u.isEmailVerified()).ifPresent(this::sendVerification);
        return new MessageResponse("If the account exists and is unverified, a new link has been sent.");
    }

    @Transactional
    public MessageResponse verifyEmail(String token) {
        UserToken t = consumeUserToken(token, UserToken.EMAIL_VERIFICATION);
        User u = users.findById(t.getUserId()).orElseThrow(() -> ApiException.badRequest("Invalid token"));
        u.setEmailVerified(true);
        u.setUpdatedAt(Instant.now());
        return new MessageResponse("Email verified. You can now sign in.");
    }

    private String issueUserToken(UUID userId, String type, Duration ttl) {
        String token = Crypto.randomToken(32);
        UserToken t = new UserToken();
        t.setUserId(userId);
        t.setTokenType(type);
        t.setTokenHash(Crypto.sha256Hex(token));
        t.setExpiresAt(Instant.now().plus(ttl));
        userTokens.save(t);
        return token;
    }

    private UserToken consumeUserToken(String token, String type) {
        UserToken t = userTokens.findByTokenHashAndTokenType(Crypto.sha256Hex(token), type)
                .orElseThrow(() -> ApiException.badRequest("Invalid or expired token"));
        if (t.getUsedAt() != null || t.getExpiresAt().isBefore(Instant.now())) {
            throw ApiException.badRequest("Invalid or expired token");
        }
        t.setUsedAt(Instant.now());
        return t;
    }

    // ───────────── Login & sessions ─────────────

    @Transactional
    public Session login(LoginRequest req, String ip, String userAgent) {
        String email = req.email().trim().toLowerCase();
        int limit = props.rateLimit().loginPerMinute();
        if (!rateLimiter.tryAcquire("login-ip:" + ip, limit * 3, Duration.ofMinutes(1))
                || !rateLimiter.tryAcquire("login-email:" + email, limit, Duration.ofMinutes(5))) {
            throw ApiException.tooManyRequests();
        }
        User u = users.findByEmail(email).orElse(null);
        String hash = u != null && u.getPasswordHash() != null ? u.getPasswordHash() : dummyHash;
        boolean ok = encoder.matches(req.password(), hash);
        if (u == null || u.getPasswordHash() == null || !ok) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_credentials", "Invalid email or password");
        }
        if (!u.isEmailVerified()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "email_not_verified", "Please verify your email address first");
        }
        if (u.isSuspended()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "account_suspended", "This account has been suspended");
        }
        if (u.isTotpEnabled()) {
            return new Session(AuthResponse.challenge(mfa.createChallenge(u.getId())), null);
        }
        return startSession(u, ip, userAgent, "password");
    }

    @Transactional
    public Session startSession(User u, String ip, String userAgent, String method) {
        u.setLastLoginAt(Instant.now());
        users.save(u);
        String refresh = createRefreshToken(u.getId(), UUID.randomUUID(), ip, userAgent);
        audit.recordForUser(null, u.getId(), "user.login", Map.of("method", method));
        return new Session(AuthResponse.session(jwt.issueAccessToken(u.getId(), u.getEmail()), jwt.accessTokenTtlSeconds(),
                UserResponse.of(u)), refresh);
    }

    private String createRefreshToken(UUID userId, UUID familyId, String ip, String userAgent) {
        String token = Crypto.randomToken(32);
        RefreshToken rt = new RefreshToken();
        rt.setUserId(userId);
        rt.setFamilyId(familyId);
        rt.setTokenHash(Crypto.sha256Hex(token));
        rt.setExpiresAt(Instant.now().plus(props.security().refreshTokenTtl()));
        rt.setIpAddress(ip);
        rt.setUserAgent(userAgent == null ? null : userAgent.substring(0, Math.min(300, userAgent.length())));
        refreshTokens.save(rt);
        return token;
    }

    /**
     * Rotates a refresh token. Presenting an already-rotated token signals theft: the entire token
     * family is revoked and the user must sign in again. A short grace window tolerates concurrent
     * refreshes from multiple browser tabs.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public Session refresh(String token, String ip, String userAgent) {
        if (token == null || token.isBlank()) throw ApiException.unauthorized("No session");
        RefreshToken rt = refreshTokens.findByTokenHash(Crypto.sha256Hex(token))
                .orElseThrow(() -> ApiException.unauthorized("Invalid session"));
        Instant now = Instant.now();
        if (rt.getRevokedAt() != null || rt.getExpiresAt().isBefore(now)) throw ApiException.unauthorized("Session expired");
        if (rt.getRotatedAt() != null) {
            if (rt.getRotatedAt().isBefore(now.minusSeconds(10))) {
                refreshTokens.revokeFamily(rt.getFamilyId());
                audit.recordForUser(null, rt.getUserId(), "user.refresh_token_reuse", Map.of("ip", String.valueOf(ip)));
            }
            throw ApiException.unauthorized("Session expired");
        }
        rt.setRotatedAt(now);
        User u = users.findById(rt.getUserId()).orElseThrow(() -> ApiException.unauthorized("Invalid session"));
        if (u.isSuspended()) {
            refreshTokens.revokeFamily(rt.getFamilyId());
            throw ApiException.unauthorized("Account suspended");
        }
        String next = createRefreshToken(u.getId(), rt.getFamilyId(), ip, userAgent);
        return new Session(AuthResponse.session(jwt.issueAccessToken(u.getId(), u.getEmail()), jwt.accessTokenTtlSeconds(),
                UserResponse.of(u)), next);
    }

    @Transactional
    public void logout(String token) {
        if (token == null) return;
        refreshTokens.findByTokenHash(Crypto.sha256Hex(token)).ifPresent(rt -> refreshTokens.revokeFamily(rt.getFamilyId()));
    }

    @Transactional
    public void logoutEverywhere(UUID userId) {
        refreshTokens.revokeAllForUser(userId);
        sessionGuard.revokeAll(userId);
    }

    // ───────────── Password reset ─────────────

    @Transactional
    public MessageResponse forgotPassword(String email, String ip) {
        if (!rateLimiter.tryAcquire("forgot:" + ip, 5, Duration.ofMinutes(10))) throw ApiException.tooManyRequests();
        users.findByEmail(email.trim()).ifPresent(u -> {
            userTokens.invalidateAll(u.getId(), UserToken.PASSWORD_RESET);
            String token = issueUserToken(u.getId(), UserToken.PASSWORD_RESET, Duration.ofMinutes(30));
            mail.sendQuietly(u.getEmail(), "Reset your Pulse password",
                    "Reset your password: " + props.publicBaseUrl() + "/reset-password?token=" + token
                            + "\n\nThis link expires in 30 minutes. If you didn't request it, ignore this email.");
        });
        return new MessageResponse("If an account exists for that email, a reset link has been sent.");
    }

    @Transactional
    public MessageResponse resetPassword(ResetPasswordRequest req) {
        UserToken t = consumeUserToken(req.token(), UserToken.PASSWORD_RESET);
        User u = users.findById(t.getUserId()).orElseThrow(() -> ApiException.badRequest("Invalid token"));
        u.setPasswordHash(encoder.encode(req.password()));
        u.setEmailVerified(true); // possession of the inbox is proven
        u.setUpdatedAt(Instant.now());
        refreshTokens.revokeAllForUser(u.getId());
        users.flush();
        sessionGuard.revokeAll(u.getId());
        audit.recordForUser(null, u.getId(), "user.password_reset", Map.of());
        return new MessageResponse("Password updated. Please sign in.");
    }

    @Transactional
    public void changePassword(UUID userId, ChangePasswordRequest req) {
        User u = users.findById(userId).orElseThrow();
        if (u.getPasswordHash() != null && (req.currentPassword() == null || !encoder.matches(req.currentPassword(), u.getPasswordHash()))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_credentials", "Current password is incorrect");
        }
        u.setPasswordHash(encoder.encode(req.newPassword()));
        u.setUpdatedAt(Instant.now());
        refreshTokens.revokeAllForUser(userId);
        users.flush();
        sessionGuard.revokeAll(userId);
        audit.recordForUser(null, userId, "user.password_changed", Map.of());
    }

    // ───────────── Profile ─────────────

    @Transactional(readOnly = true)
    public UserResponse me(UUID userId) {
        return UserResponse.of(users.findById(userId).orElseThrow(() -> ApiException.unauthorized("Unknown user")));
    }

    @Transactional
    public UserResponse updateProfile(UUID userId, UpdateProfileRequest req) {
        User u = users.findById(userId).orElseThrow();
        u.setFullName(req.fullName().trim());
        u.setUpdatedAt(Instant.now());
        return UserResponse.of(u);
    }

    /**
     * Deletes the account. Organizations owned by the user are deleted only if they have no other
     * active members; otherwise ownership must be transferred first.
     */
    @Transactional
    public void deleteAccount(UUID userId) {
        for (Organization o : orgs.findByOwnerId(userId)) {
            long others = members.findByOrganizationIdOrderByJoinedAt(o.getId()).stream()
                    .filter(m -> !m.getUserId().equals(userId)).count();
            if (others > 0) {
                throw ApiException.conflict("You own '" + o.getName() + "' which has other members. Remove them or delete the organization first.");
            }
            orgs.delete(o);
        }
        audit.recordForUser(null, userId, "user.deleted", Map.of());
        users.deleteById(userId);
        sessionGuard.invalidate(userId);
    }
}
