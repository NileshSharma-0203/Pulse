package dev.pulse.incident;

import dev.pulse.common.PageResponse;
import dev.pulse.incident.IncidentService.*;
import dev.pulse.org.OrgAccess;
import dev.pulse.org.Permission;
import jakarta.validation.Valid;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}/incidents")
public class IncidentController {
    private final IncidentService service;
    private final OrgAccess access;

    public IncidentController(IncidentService service, OrgAccess access) {
        this.service = service;
        this.access = access;
    }

    @GetMapping
    public PageResponse<IncidentResponse> list(@PathVariable UUID orgId, @RequestParam(required = false) String status,
                                               @RequestParam(required = false) UUID monitorId,
                                               @RequestParam(required = false) String severity,
                                               @RequestParam(defaultValue = "false") boolean active,
                                               @RequestParam(defaultValue = "0") int page,
                                               @RequestParam(defaultValue = "25") int size) {
        access.require(orgId, Permission.INCIDENTS_READ);
        return service.list(orgId, status, monitorId, severity, active, page, size);
    }

    @GetMapping("/{incidentId}")
    public IncidentResponse get(@PathVariable UUID orgId, @PathVariable UUID incidentId) {
        access.require(orgId, Permission.INCIDENTS_READ);
        return service.get(orgId, incidentId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public IncidentResponse create(@PathVariable UUID orgId, @Valid @RequestBody CreateIncidentRequest req) {
        return service.create(access.require(orgId, Permission.INCIDENTS_WRITE), req);
    }

    @PatchMapping("/{incidentId}")
    public IncidentResponse update(@PathVariable UUID orgId, @PathVariable UUID incidentId,
                                   @Valid @RequestBody UpdateIncidentRequest req) {
        return service.update(access.require(orgId, Permission.INCIDENTS_WRITE), incidentId, req);
    }

    @PostMapping("/{incidentId}/acknowledge")
    public IncidentResponse acknowledge(@PathVariable UUID orgId, @PathVariable UUID incidentId) {
        return service.acknowledge(access.require(orgId, Permission.INCIDENTS_WRITE), incidentId);
    }

    @PostMapping("/{incidentId}/resolve")
    public IncidentResponse resolve(@PathVariable UUID orgId, @PathVariable UUID incidentId,
                                    @RequestBody(required = false) Map<String, String> body) {
        return service.resolve(access.require(orgId, Permission.INCIDENTS_WRITE), incidentId, body == null ? null : body.get("note"));
    }

    @PostMapping("/{incidentId}/notes")
    @ResponseStatus(HttpStatus.CREATED)
    public IncidentResponse note(@PathVariable UUID orgId, @PathVariable UUID incidentId, @Valid @RequestBody NoteRequest req) {
        return service.addNote(access.require(orgId, Permission.INCIDENTS_WRITE), incidentId, req.note());
    }
}
