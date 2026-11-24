package dev.pulse.auth;

import dev.pulse.auth.AuthDtos.*;
import dev.pulse.config.PulseProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth/mfa")
public class MfaController {
    private final MfaService mfa;
    private final AuthController authController;
    private final PulseProperties props;

    public MfaController(MfaService mfa, AuthController authController, PulseProperties props) {
        this.mfa = mfa;
        this.authController = authController;
        this.props = props;
    }

    /** Completes a password/OAuth sign-in for users with 2FA (unauthenticated: the mfaToken is the credential). */
    @PostMapping("/verify")
    public AuthResponse verify(@Valid @RequestBody MfaVerifyRequest req, HttpServletRequest http, HttpServletResponse res) {
        var session = mfa.verifyChallenge(req, http.getRemoteAddr(), http.getHeader(HttpHeaders.USER_AGENT));
        authController.setRefreshCookie(res, session.refreshToken(), props.security().refreshTokenTtl());
        return session.body();
    }

    @PostMapping("/setup")
    public MfaSetupResponse setup() {
        return mfa.beginSetup(CurrentUser.userId());
    }

    @PostMapping("/enable")
    public RecoveryCodesResponse enable(@RequestBody Map<String, String> body) {
        return mfa.enable(CurrentUser.userId(), body.get("code"));
    }

    @PostMapping("/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disable(@RequestBody MfaCodeRequest req) {
        mfa.disable(CurrentUser.userId(), req);
    }

    @PostMapping("/recovery-codes")
    public RecoveryCodesResponse recoveryCodes(@RequestBody Map<String, String> body) {
        return mfa.newRecoveryCodes(CurrentUser.userId(), body.get("code"));
    }
}
