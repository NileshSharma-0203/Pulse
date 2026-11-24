package dev.pulse.statuspage;

import dev.pulse.org.OrgAccess;
import dev.pulse.org.Permission;
import dev.pulse.statuspage.StatusPageService.*;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class StatusPageController {
    private final StatusPageService service;
    private final OrgAccess access;

    public StatusPageController(StatusPageService service, OrgAccess access) {
        this.service = service;
        this.access = access;
    }

    @PostMapping("/organizations/{orgId}/status-pages")
    @ResponseStatus(HttpStatus.CREATED)
    public PageResponse create(@PathVariable UUID orgId, @Valid @RequestBody PageRequest req) {
        return service.create(access.require(orgId, Permission.STATUS_PAGES_MANAGE), req);
    }

    @GetMapping("/organizations/{orgId}/status-pages")
    public List<PageResponse> list(@PathVariable UUID orgId) {
        access.require(orgId, Permission.STATUS_PAGES_READ);
        return service.list(orgId);
    }

    @GetMapping("/organizations/{orgId}/status-pages/{pageId}")
    public PageResponse get(@PathVariable UUID orgId, @PathVariable UUID pageId) {
        access.require(orgId, Permission.STATUS_PAGES_READ);
        return service.get(orgId, pageId);
    }

    @PatchMapping("/organizations/{orgId}/status-pages/{pageId}")
    public PageResponse update(@PathVariable UUID orgId, @PathVariable UUID pageId, @Valid @RequestBody PageRequest req) {
        return service.update(access.require(orgId, Permission.STATUS_PAGES_MANAGE), pageId, req);
    }

    @DeleteMapping("/organizations/{orgId}/status-pages/{pageId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID pageId) {
        service.delete(access.require(orgId, Permission.STATUS_PAGES_MANAGE), pageId);
    }

    @PostMapping("/organizations/{orgId}/status-pages/{pageId}/components")
    @ResponseStatus(HttpStatus.CREATED)
    public PageResponse addComponent(@PathVariable UUID orgId, @PathVariable UUID pageId, @Valid @RequestBody ComponentRequest req) {
        return service.addComponent(access.require(orgId, Permission.STATUS_PAGES_MANAGE), pageId, req);
    }

    // ───────────── Public, unauthenticated ─────────────

    private static <T> ResponseEntity<T> cached(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(30, TimeUnit.SECONDS).cachePublic()).body(body);
    }

    @GetMapping("/public/status/{slug}")
    public ResponseEntity<PublicStatus> publicStatus(@PathVariable String slug) {
        return cached(service.publicStatus(slug));
    }

    @GetMapping("/public/status/{slug}/incidents")
    public ResponseEntity<List<PublicIncident>> publicIncidents(@PathVariable String slug) {
        PublicStatus s = service.publicStatus(slug);
        var all = new java.util.ArrayList<>(s.activeIncidents());
        all.addAll(s.recentIncidents());
        return cached(all);
    }

    @GetMapping("/public/status/{slug}/history")
    public ResponseEntity<List<PublicComponent>> publicHistory(@PathVariable String slug) {
        return cached(service.publicStatus(slug).components());
    }

    @GetMapping("/public/status-by-domain/{domain}")
    public ResponseEntity<PublicStatus> byDomain(@PathVariable String domain) {
        return cached(service.publicStatusByDomain(domain));
    }
}
