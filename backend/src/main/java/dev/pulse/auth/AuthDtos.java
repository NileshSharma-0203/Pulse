package dev.pulse.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class AuthDtos {
    private AuthDtos() {}

    public record RegisterRequest(@NotBlank @Email @Size(max = 320) String email,
                                  @NotBlank @Size(min = 10, max = 128, message = "must be 10-128 characters") String password,
                                  @NotBlank @Size(max = 200) String fullName) {}

    public record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {}

    public record TokenRequest(@NotBlank String token) {}

    public record EmailRequest(@NotBlank @Email String email) {}

    public record ResetPasswordRequest(@NotBlank String token,
                                       @NotBlank @Size(min = 10, max = 128, message = "must be 10-128 characters") String password) {}

    public record ChangePasswordRequest(String currentPassword,
                                        @NotBlank @Size(min = 10, max = 128) String newPassword) {}

    public record UpdateProfileRequest(@NotBlank @Size(max = 200) String fullName) {}

    public record UserResponse(UUID id, String email, String fullName, String avatarUrl, boolean emailVerified,
                               boolean hasPassword, boolean twoFactorEnabled, Instant createdAt) {
        public static UserResponse of(User u) {
            return new UserResponse(u.getId(), u.getEmail(), u.getFullName(), u.getAvatarUrl(), u.isEmailVerified(),
                    u.getPasswordHash() != null, u.isTotpEnabled(), u.getCreatedAt());
        }
    }

    /**
     * Either a session (accessToken + user) or, when two-factor authentication is enabled, a
     * challenge ({@code mfaRequired=true}, {@code mfaToken}) to be completed at /auth/mfa/verify.
     */
    public record AuthResponse(String accessToken, long expiresIn, UserResponse user, boolean mfaRequired, String mfaToken) {
        public static AuthResponse session(String accessToken, long expiresIn, UserResponse user) {
            return new AuthResponse(accessToken, expiresIn, user, false, null);
        }

        public static AuthResponse challenge(String mfaToken) {
            return new AuthResponse(null, 0, null, true, mfaToken);
        }
    }

    public record MfaVerifyRequest(@NotBlank String mfaToken, String code, String recoveryCode) {}

    public record MfaCodeRequest(String code, String recoveryCode, String password) {}

    public record MfaSetupResponse(String secret, String otpauthUri) {}

    public record RecoveryCodesResponse(java.util.List<String> recoveryCodes) {}

    public record MessageResponse(String message) {}
}
