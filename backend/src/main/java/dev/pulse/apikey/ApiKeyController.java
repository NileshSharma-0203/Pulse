package dev.pulse.apikey;

import dev.pulse.apikey.ApiKeyService.*;
import dev.pulse.org.OrgAccess;
import dev.pulse.org.Permission;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}/api-keys")
public class ApiKeyController {
    private final ApiKeyService service;
    private final OrgAccess access;

    public ApiKeyController(ApiKeyService service, OrgAccess access) {
        this.service = service;
        this.access = access;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CreatedKey create(@PathVariable UUID orgId, @Valid @RequestBody CreateRequest req) {
        return service.create(access.require(orgId, Permission.API_KEYS_MANAGE), req);
    }

    @GetMapping
    public List<KeyResponse> list(@PathVariable UUID orgId) {
        access.require(orgId, Permission.API_KEYS_MANAGE);
        return service.list(orgId);
    }

    @GetMapping("/scopes")
    public Set<String> scopes(@PathVariable UUID orgId) {
        access.require(orgId, Permission.API_KEYS_MANAGE);
        return Permission.ALL_SCOPES;
    }

    @DeleteMapping("/{keyId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable UUID orgId, @PathVariable UUID keyId) {
        service.revoke(access.require(orgId, Permission.API_KEYS_MANAGE), keyId);
    }

    @PostMapping("/{keyId}/rotate")
    public CreatedKey rotate(@PathVariable UUID orgId, @PathVariable UUID keyId) {
        return service.rotate(access.require(orgId, Permission.API_KEYS_MANAGE), keyId);
    }
}
