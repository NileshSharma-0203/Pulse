package dev.pulse.maintenance;

import dev.pulse.maintenance.MaintenanceService.*;
import dev.pulse.org.OrgAccess;
import dev.pulse.org.Permission;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}/maintenance-windows")
public class MaintenanceController {
    private final MaintenanceService service;
    private final OrgAccess access;

    public MaintenanceController(MaintenanceService service, OrgAccess access) {
        this.service = service;
        this.access = access;
    }

    @GetMapping
    public List<WindowResponse> list(@PathVariable UUID orgId) {
        access.require(orgId, Permission.MONITORS_READ);
        return service.list(orgId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public WindowResponse create(@PathVariable UUID orgId, @Valid @RequestBody WindowRequest req) {
        return service.create(access.require(orgId, Permission.MAINTENANCE_MANAGE), req);
    }

    @PatchMapping("/{windowId}")
    public WindowResponse update(@PathVariable UUID orgId, @PathVariable UUID windowId, @Valid @RequestBody WindowRequest req) {
        return service.update(access.require(orgId, Permission.MAINTENANCE_MANAGE), windowId, req);
    }

    @DeleteMapping("/{windowId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID windowId) {
        service.delete(access.require(orgId, Permission.MAINTENANCE_MANAGE), windowId);
    }
}
