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
                               boolean hasPassword, Instant createdAt) {
        public static UserResponse of(User u) {
            return new UserResponse(u.getId(), u.getEmail(), u.getFullName(), u.getAvatarUrl(), u.isEmailVerified(),
                    u.getPasswordHash() != null, u.getCreatedAt());
        }
    }

    public record AuthResponse(String accessToken, long expiresIn, UserResponse user) {}

    public record MessageResponse(String message) {}
}
