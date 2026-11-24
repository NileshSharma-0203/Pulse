package dev.pulse.apikey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import dev.pulse.apikey.ApiKeyService.ApiKeyRepository;
import dev.pulse.audit.AuditService;
import dev.pulse.common.Crypto;
import dev.pulse.org.OrgRepositories.OrganizationRepository;
import dev.pulse.org.Organization;
import dev.pulse.org.Plan;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.*;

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
}
