package dev.pulse.apikey;

import dev.pulse.audit.AuditService;
import dev.pulse.auth.PulsePrincipal;
import dev.pulse.common.ApiException;
import dev.pulse.common.Crypto;
import dev.pulse.org.OrgAccess;
import dev.pulse.org.OrgRepositories.OrganizationRepository;
import dev.pulse.org.Permission;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API keys look like {@code pulse_<prefix>_<secret>}. The prefix is stored in clear for lookup and
 * display; only a SHA-256 hash of the full key is stored. (A fast hash is appropriate here because
 * keys carry 256 bits of entropy — unlike passwords, they cannot be brute-forced offline.)
 */
@Service
public class ApiKeyService {
    public interface ApiKeyRepository extends JpaRepository<ApiKey, UUID> {
        Optional<ApiKey> findByKeyPrefix(String prefix);
        List<ApiKey> findByOrganizationIdOrderByCreatedAtDesc(UUID orgId);
        Optional<ApiKey> findByIdAndOrganizationId(UUID id, UUID orgId);

        @Modifying
        @Query("update ApiKey k set k.lastUsedAt = current_timestamp, k.usageCount = k.usageCount + 1 where k.id = ?1")
        void touch(UUID id);
    }

    public record CreateRequest(@NotBlank @Size(max = 120) String name, @NotEmpty List<String> scopes,
                                @Min(1) @Max(730) Integer expiresInDays) {}

    public record KeyResponse(UUID id, String name, String keyPrefix, List<String> scopes, Instant lastUsedAt,
                              long usageCount, Instant expiresAt, Instant revokedAt, Instant createdAt) {
        static KeyResponse of(ApiKey k) {
            return new KeyResponse(k.getId(), k.getName(), k.getKeyPrefix(), k.getScopes(), k.getLastUsedAt(),
                    k.getUsageCount(), k.getExpiresAt(), k.getRevokedAt(), k.getCreatedAt());
        }
    }

    /** Returned exactly once, at creation/rotation time. */
    public record CreatedKey(KeyResponse key, String secret) {}

    private final ApiKeyRepository repo;
    private final OrganizationRepository orgs;
    private final AuditService audit;

    public ApiKeyService(ApiKeyRepository repo, OrganizationRepository orgs, AuditService audit) {
        this.repo = repo;
        this.orgs = orgs;
        this.audit = audit;
    }

    @Transactional
    public CreatedKey create(OrgAccess.Context ctx, CreateRequest req) {
        if (!ctx.org().getPlan().apiAccess) throw ApiException.planLimit("API access requires the Pro or Team plan");
        var unknown = new HashSet<>(req.scopes());
        unknown.removeAll(Permission.ALL_SCOPES);
        if (!unknown.isEmpty()) throw ApiException.badRequest("Unknown scopes: " + unknown + ". Valid: " + Permission.ALL_SCOPES);
        ApiKey k = new ApiKey();
        k.setOrganizationId(ctx.orgId());
        k.setCreatedBy(ctx.userId());
        k.setName(req.name().trim());
        k.setScopes(List.copyOf(new java.util.TreeSet<>(req.scopes())));
        if (req.expiresInDays() != null) k.setExpiresAt(Instant.now().plus(Duration.ofDays(req.expiresInDays())));
        String secret = assignSecret(k);
        repo.save(k);
        audit.record(ctx.orgId(), "api_key.created", "api_key", k.getId(), Map.of("name", k.getName(), "scopes", k.getScopes()));
        return new CreatedKey(KeyResponse.of(k), secret);
    }

    private static String assignSecret(ApiKey k) {
        String prefix = Crypto.randomToken(6).replaceAll("[^A-Za-z0-9]", "x");
        String full = "pulse_" + prefix + "_" + Crypto.randomToken(32);
        k.setKeyPrefix(prefix);
        k.setKeyHash(Crypto.sha256Hex(full));
        return full;
    }

    @Transactional(readOnly = true)
    public List<KeyResponse> list(UUID orgId) {
        return repo.findByOrganizationIdOrderByCreatedAtDesc(orgId).stream().map(KeyResponse::of).toList();
    }

    @Transactional
    public void revoke(OrgAccess.Context ctx, UUID keyId) {
        ApiKey k = repo.findByIdAndOrganizationId(keyId, ctx.orgId()).orElseThrow(() -> ApiException.notFound("API key"));
        if (k.getRevokedAt() == null) k.setRevokedAt(Instant.now());
        audit.record(ctx.orgId(), "api_key.revoked", "api_key", k.getId(), Map.of("name", k.getName()));
    }

    /** Rotation issues a new secret for the same key record, invalidating the old one immediately. */
    @Transactional
    public CreatedKey rotate(OrgAccess.Context ctx, UUID keyId) {
        ApiKey k = repo.findByIdAndOrganizationId(keyId, ctx.orgId()).orElseThrow(() -> ApiException.notFound("API key"));
        if (k.getRevokedAt() != null) throw ApiException.conflict("Key is revoked");
        String secret = assignSecret(k);
        audit.record(ctx.orgId(), "api_key.rotated", "api_key", k.getId(), Map.of("name", k.getName()));
        return new CreatedKey(KeyResponse.of(k), secret);
    }

    @Transactional
    public Optional<PulsePrincipal> authenticate(String presented) {
        String[] parts = presented.split("_", 3);
        if (parts.length != 3 || !"pulse".equals(parts[0])) return Optional.empty();
        return repo.findByKeyPrefix(parts[1])
                .filter(k -> Crypto.constantTimeEquals(k.getKeyHash(), Crypto.sha256Hex(presented)))
                .filter(k -> k.isUsable(Instant.now()))
                .filter(k -> orgs.findById(k.getOrganizationId()).map(o -> o.getPlan().apiAccess).orElse(false))
                .map(k -> {
                    repo.touch(k.getId());
                    return PulsePrincipal.apiKey(k.getId(), k.getOrganizationId(), new HashSet<>(k.getScopes()));
                });
    }
}
