package dev.pulse.monitor;

import dev.pulse.common.ApiException;
import dev.pulse.monitor.MonitorDtos.*;
import dev.pulse.org.OrgAccess;
import dev.pulse.org.Permission;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class MonitorController {
    private final MonitorService service;
    private final OrgAccess access;

    public MonitorController(MonitorService service, OrgAccess access) {
        this.service = service;
        this.access = access;
    }

    @PostMapping("/organizations/{orgId}/monitors")
    @ResponseStatus(HttpStatus.CREATED)
    public MonitorResponse create(@PathVariable UUID orgId, @Valid @RequestBody MonitorRequest req) {
        return service.create(access.require(orgId, Permission.MONITORS_WRITE), req);
    }

    @GetMapping("/organizations/{orgId}/monitors")
    public List<MonitorResponse> list(@PathVariable UUID orgId, @RequestParam(required = false) String search,
                                      @RequestParam(required = false) MonitorStatus status,
                                      @RequestParam(required = false) String tag) {
        access.require(orgId, Permission.MONITORS_READ);
        return service.list(orgId, search, status, tag);
    }

    @GetMapping("/organizations/{orgId}/monitors/{monitorId}")
    public MonitorResponse get(@PathVariable UUID orgId, @PathVariable UUID monitorId) {
        access.require(orgId, Permission.MONITORS_READ);
        return service.toResponse(service.load(orgId, monitorId));
    }

    @PatchMapping("/organizations/{orgId}/monitors/{monitorId}")
    public MonitorResponse update(@PathVariable UUID orgId, @PathVariable UUID monitorId,
                                  @Valid @RequestBody MonitorRequest req) {
        return service.update(access.require(orgId, Permission.MONITORS_WRITE), monitorId, req);
    }

    @DeleteMapping("/organizations/{orgId}/monitors/{monitorId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID monitorId) {
        service.delete(access.require(orgId, Permission.MONITORS_WRITE), monitorId);
    }

    @PostMapping("/organizations/{orgId}/monitors/{monitorId}/pause")
    public MonitorResponse pause(@PathVariable UUID orgId, @PathVariable UUID monitorId) {
        return service.pause(access.require(orgId, Permission.MONITORS_WRITE), monitorId);
    }

    @PostMapping("/organizations/{orgId}/monitors/{monitorId}/resume")
    public MonitorResponse resume(@PathVariable UUID orgId, @PathVariable UUID monitorId) {
        return service.resume(access.require(orgId, Permission.MONITORS_WRITE), monitorId);
    }

    @PostMapping("/organizations/{orgId}/monitors/{monitorId}/duplicate")
    @ResponseStatus(HttpStatus.CREATED)
    public MonitorResponse duplicate(@PathVariable UUID orgId, @PathVariable UUID monitorId) {
        return service.duplicate(access.require(orgId, Permission.MONITORS_WRITE), monitorId);
    }

    @PostMapping("/organizations/{orgId}/monitors/{monitorId}/check")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public CheckQueuedResponse check(@PathVariable UUID orgId, @PathVariable UUID monitorId) {
        return service.checkNow(access.require(orgId, Permission.MONITORS_WRITE), monitorId);
    }

    @GetMapping("/organizations/{orgId}/monitors/{monitorId}/checks")
    public List<HealthCheckResponse> checks(@PathVariable UUID orgId, @PathVariable UUID monitorId,
                                            @RequestParam(required = false) Instant before,
                                            @RequestParam(defaultValue = "50") int limit,
                                            @RequestParam(required = false) Boolean failedOnly) {
        var ctx = access.require(orgId, Permission.MONITORS_READ);
        return service.healthChecks(orgId, monitorId, before, limit, failedOnly, ctx.org().getPlan().retentionDays);
    }

    /** Heartbeat endpoint for cron jobs: {@code curl -X POST https://pulse.example.com/api/v1/heartbeat/<token>}. */
    @RequestMapping(value = "/heartbeat/{token}", method = {RequestMethod.GET, RequestMethod.POST})
    public Map<String, Object> heartbeat(@PathVariable String token) {
        if (!service.heartbeat(token)) throw ApiException.notFound("Heartbeat");
        return Map.of("ok", true);
    }
}
