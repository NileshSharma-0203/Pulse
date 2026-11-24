package dev.pulse.auth;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

public final class AuthRepositories {
    private AuthRepositories() {}

    @Repository
    public interface UserRepository extends JpaRepository<User, UUID> {
        @Query("select u from User u where lower(u.email) = lower(?1)")
        Optional<User> findByEmail(String email);
    }

    @Repository
    public interface OAuthIdentityRepository extends JpaRepository<OAuthIdentity, UUID> {
        Optional<OAuthIdentity> findByProviderAndProviderUserId(String provider, String providerUserId);
    }

    @Repository
    public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {
        Optional<RefreshToken> findByTokenHash(String hash);

        @Modifying
        @Query("update RefreshToken t set t.revokedAt = current_timestamp where t.familyId = ?1 and t.revokedAt is null")
        int revokeFamily(UUID familyId);

        @Modifying
        @Query("update RefreshToken t set t.revokedAt = current_timestamp where t.userId = ?1 and t.revokedAt is null")
        int revokeAllForUser(UUID userId);
    }

    @Repository
    public interface UserTokenRepository extends JpaRepository<UserToken, UUID> {
        Optional<UserToken> findByTokenHashAndTokenType(String hash, String type);

        @Modifying
        @Query("update UserToken t set t.usedAt = current_timestamp where t.userId = ?1 and t.tokenType = ?2 and t.usedAt is null")
        int invalidateAll(UUID userId, String type);
    }
}
