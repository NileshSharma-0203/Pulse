package dev.pulse.audit;

import dev.pulse.common.PageResponse;
import dev.pulse.org.OrgAccess;
import dev.pulse.org.Permission;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}/audit-logs")
public class AuditController {
    private final OrgAccess access;
    private final AuditService audit;

    public AuditController(OrgAccess access, AuditService audit) {
        this.access = access;
        this.audit = audit;
    }

    @GetMapping
    public PageResponse<AuditLog> list(@PathVariable UUID orgId, @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "50") int size) {
        access.require(orgId, Permission.AUDIT_READ);
        return audit.list(orgId, page, size);
    }
}
