package dev.pulse.apikey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import dev.pulse.apikey.ApiKeyService.ApiKeyRepository;
import dev.pulse.audit.AuditService;
import dev.pulse.common.Crypto;
import dev.pulse.org.OrgRepositories.OrganizationRepository;
import dev.pulse.org.Organization;
import dev.pulse.org.Plan;
import dev.pulse.auth.PulsePrincipal;
import dev.pulse.common.ApiException;
import dev.pulse.org.OrgAccess;
import dev.pulse.org.Role;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;

class ApiKeyServiceTest {
    ApiKeyRepository repo = mock(ApiKeyRepository.class);
    OrganizationRepository orgs = mock(OrganizationRepository.class);
    ApiKeyService service = new ApiKeyService(repo, orgs, mock(AuditService.class));
    UUID orgId = UUID.randomUUID();
    String secret = "pulse_abc123_" + Crypto.randomToken(32);
    ApiKey key = new ApiKey();
    Organization org = new Organization();

    @BeforeEach
    void setUp() {
        key.setId(UUID.randomUUID());
        key.setOrganizationId(orgId);
        key.setKeyPrefix("abc123");
        key.setName("deploy key");
        key.setKeyHash(Crypto.sha256Hex(secret));
        key.setScopes(List.of("monitors:read"));
        org.setId(orgId);
        org.setPlan(Plan.PRO);
        when(repo.findByKeyPrefix("abc123")).thenReturn(Optional.of(key));
        when(orgs.findById(orgId)).thenReturn(Optional.of(org));
    }

    @Test
    void validKeyAuthenticatesAndIsTouched() {
        var p = service.authenticate(secret).orElseThrow();
        assertThat(p.apiKeyOrgId()).isEqualTo(orgId);
        assertThat(p.scopes()).containsExactly("monitors:read");
        verify(repo).touch(key.getId());
    }

    @Test
    void rejectsMalformedWrongSecretRevokedExpiredAndUnentitledKeys() {
        assertThat(service.authenticate("not-a-key")).isEmpty();
        assertThat(service.authenticate("pulse_abc123")).isEmpty();
        assertThat(service.authenticate("pulse_abc123_wrongsecret")).isEmpty();
        assertThat(service.authenticate("pulse_unknown_" + Crypto.randomToken(32))).isEmpty();
        key.setRevokedAt(Instant.now());
        assertThat(service.authenticate(secret)).isEmpty();
        key.setRevokedAt(null);
        key.setExpiresAt(Instant.now().minusSeconds(1));
        assertThat(service.authenticate(secret)).isEmpty();
        key.setExpiresAt(Instant.now().plusSeconds(3600));
        org.setPlan(Plan.FREE);
        assertThat(service.authenticate(secret)).as("plan without API access").isEmpty();
        verify(repo, never()).touch(any());
    }

    OrgAccess.Context ctx() {
        return new OrgAccess.Context(org, Role.ADMIN, PulsePrincipal.user(UUID.randomUUID(), "a@b.c"));
    }

    @Test
    void createdKeyIsReturnedOnceStoredHashedAndAuthenticates() {
        when(repo.save(any())).thenAnswer(i -> i.getArgument(0));
        var created = service.create(ctx(), new ApiKeyService.CreateRequest("  CI deploys ", List.of("monitors:write", "monitors:read"), 30));
        assertThat(created.secret()).startsWith("pulse_" + created.key().keyPrefix() + "_");
        assertThat(created.key().name()).isEqualTo("CI deploys");
        assertThat(created.key().scopes()).containsExactly("monitors:read", "monitors:write");
        assertThat(created.key().expiresAt()).isBetween(Instant.now().plus(Duration.ofDays(29)), Instant.now().plus(Duration.ofDays(31)));
        var stored = ArgumentCaptor.forClass(ApiKey.class);
        verify(repo).save(stored.capture());
        assertThat(stored.getValue().getKeyHash()).isEqualTo(Crypto.sha256Hex(created.secret())).isNotEqualTo(created.secret());

        var noExpiry = service.create(ctx(), new ApiKeyService.CreateRequest("x", List.of("monitors:read"), null));
        assertThat(noExpiry.key().expiresAt()).isNull();
    }

    @Test
    void createRejectsUnknownScopesAndPlansWithoutApiAccess() {
        assertThatThrownBy(() -> service.create(ctx(), new ApiKeyService.CreateRequest("x", List.of("root:everything"), null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status().value()).isEqualTo(400));
        org.setPlan(Plan.FREE);
        assertThatThrownBy(() -> service.create(ctx(), new ApiKeyService.CreateRequest("x", List.of("monitors:read"), null)))
                .isInstanceOf(ApiException.class);
        verify(repo, never()).save(any());
    }

    @Test
    void rotationInvalidatesTheOldSecretAndRevokedKeysCannotRotate() {
        when(repo.findByIdAndOrganizationId(key.getId(), orgId)).thenReturn(Optional.of(key));
        var rotated = service.rotate(ctx(), key.getId());
        assertThat(key.getKeyHash()).isEqualTo(Crypto.sha256Hex(rotated.secret()));
        when(repo.findByKeyPrefix(key.getKeyPrefix())).thenReturn(Optional.of(key));
        assertThat(service.authenticate(secret)).as("old secret").isEmpty();
        assertThat(service.authenticate(rotated.secret())).isPresent();

        service.revoke(ctx(), key.getId());
        Instant revokedAt = key.getRevokedAt();
        assertThat(revokedAt).isNotNull();
        service.revoke(ctx(), key.getId());
        assertThat(key.getRevokedAt()).as("revocation time is not moved").isEqualTo(revokedAt);
        assertThatThrownBy(() -> service.rotate(ctx(), key.getId()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status().value()).isEqualTo(409));
    }

    @Test
    void keysOfOtherOrganizationsAreNotFound() {
        when(repo.findByIdAndOrganizationId(any(), any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.revoke(ctx(), key.getId()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status().value()).isEqualTo(404));
        assertThatThrownBy(() -> service.rotate(ctx(), key.getId())).isInstanceOf(ApiException.class);
        assertThat(service.authenticate("other_abc123_x")).isEmpty();
    }
}
