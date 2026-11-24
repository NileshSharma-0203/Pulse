package dev.pulse.auth;

import dev.pulse.auth.AuthDtos.*;
import dev.pulse.common.ApiException;
import dev.pulse.config.PulseProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;

/**
 * Access tokens are returned in the body and kept in memory by the SPA. The refresh token lives
 * only in an HttpOnly, SameSite=Lax cookie scoped to /api/v1/auth. Cookie-authenticated endpoints
 * (refresh/logout) additionally require the custom X-Pulse-Client header, which a cross-site form
 * cannot send without a CORS preflight — this is the CSRF defence.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    public static final String REFRESH_COOKIE = "pulse_rt";
    public static final String CLIENT_HEADER = "X-Pulse-Client";

    private final AuthService auth;
    private final PulseProperties props;

    public AuthController(AuthService auth, PulseProperties props) {
        this.auth = auth;
        this.props = props;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public MessageResponse register(@Valid @RequestBody RegisterRequest req, HttpServletRequest http) {
        return auth.register(req, http.getRemoteAddr());
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest req, HttpServletRequest http, HttpServletResponse res) {
        var session = auth.login(req, http.getRemoteAddr(), http.getHeader(HttpHeaders.USER_AGENT));
        if (session.refreshToken() != null) setRefreshCookie(res, session.refreshToken(), props.security().refreshTokenTtl());
        return session.body();
    }

    @PostMapping("/refresh")
    public AuthResponse refresh(@CookieValue(name = REFRESH_COOKIE, required = false) String token,
                                HttpServletRequest http, HttpServletResponse res) {
        requireClientHeader(http);
        try {
            var session = auth.refresh(token, http.getRemoteAddr(), http.getHeader(HttpHeaders.USER_AGENT));
            setRefreshCookie(res, session.refreshToken(), props.security().refreshTokenTtl());
            return session.body();
        } catch (ApiException e) {
            if (e.status() == HttpStatus.UNAUTHORIZED) setRefreshCookie(res, "", Duration.ZERO);
            throw e;
        }
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@CookieValue(name = REFRESH_COOKIE, required = false) String token,
                       HttpServletRequest http, HttpServletResponse res) {
        requireClientHeader(http);
        auth.logout(token);
        setRefreshCookie(res, "", Duration.ZERO);
    }

    @PostMapping("/logout-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logoutAll(HttpServletResponse res) {
        auth.logoutEverywhere(CurrentUser.userId());
        setRefreshCookie(res, "", Duration.ZERO);
    }

    @PostMapping("/verify-email")
    public MessageResponse verify(@Valid @RequestBody TokenRequest req) {
        return auth.verifyEmail(req.token());
    }

    @PostMapping("/resend-verification")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public MessageResponse resend(@Valid @RequestBody EmailRequest req, HttpServletRequest http) {
        return auth.resendVerification(req.email(), http.getRemoteAddr());
    }

    @PostMapping("/forgot-password")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public MessageResponse forgot(@Valid @RequestBody EmailRequest req, HttpServletRequest http) {
        return auth.forgotPassword(req.email(), http.getRemoteAddr());
    }

    @PostMapping("/reset-password")
    public MessageResponse reset(@Valid @RequestBody ResetPasswordRequest req) {
        return auth.resetPassword(req);
    }

    @PostMapping("/change-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@Valid @RequestBody ChangePasswordRequest req) {
        auth.changePassword(CurrentUser.userId(), req);
    }

    @GetMapping("/me")
    public UserResponse me() {
        return auth.me(CurrentUser.userId());
    }

    @PatchMapping("/me")
    public UserResponse updateMe(@Valid @RequestBody UpdateProfileRequest req) {
        return auth.updateProfile(CurrentUser.userId(), req);
    }

    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMe(HttpServletResponse res) {
        auth.deleteAccount(CurrentUser.userId());
        setRefreshCookie(res, "", Duration.ZERO);
    }

    private static void requireClientHeader(HttpServletRequest http) {
        if (http.getHeader(CLIENT_HEADER) == null) throw ApiException.forbidden("Missing " + CLIENT_HEADER + " header");
    }

    void setRefreshCookie(HttpServletResponse res, String value, Duration maxAge) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE, value)
                .httpOnly(true)
                .secure(props.security().cookieSecure())
                .sameSite("Lax")
                .path("/api/v1/auth")
                .maxAge(maxAge)
                .build();
        res.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}
