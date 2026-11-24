package dev.pulse.audit;

import dev.pulse.auth.PulsePrincipal;
import dev.pulse.common.PageResponse;
import dev.pulse.common.RequestIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Service
public class AuditService {
    /** Keys that must never be written to the audit trail even if a caller passes them. */
    private static final Set<String> REDACT = Set.of("password", "token", "secret", "key", "headers", "url", "webhookUrl");

    public interface AuditLogRepository extends JpaRepository<AuditLog, UUID> {
        org.springframework.data.domain.Page<AuditLog> findByOrganizationId(UUID orgId, org.springframework.data.domain.Pageable p);
    }

    private final AuditLogRepository repo;

    public AuditService(AuditLogRepository repo) {
        this.repo = repo;
    }

    public void record(UUID orgId, String action, String resourceType, UUID resourceId, Map<String, ?> metadata) {
        AuditLog log = new AuditLog();
        log.setOrganizationId(orgId);
        log.setAction(action);
        log.setResourceType(resourceType);
        log.setResourceId(resourceId);
        log.setRequestId(MDC.get(RequestIdFilter.MDC_KEY));
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof PulsePrincipal p) {
            log.setUserId(p.userId());
            log.setApiKeyId(p.apiKeyId());
        }
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            HttpServletRequest req = attrs.getRequest();
            log.setIpAddress(req.getRemoteAddr());
        }
        Map<String, Object> clean = new HashMap<>();
        if (metadata != null) {
            metadata.forEach((k, v) -> clean.put(k, REDACT.stream().anyMatch(r -> k.toLowerCase().contains(r.toLowerCase())) ? "[redacted]" : v));
        }
        log.setMetadata(clean);
        repo.save(log);
    }

    public void recordForUser(UUID orgId, UUID userId, String action, Map<String, ?> metadata) {
        AuditLog log = new AuditLog();
        log.setOrganizationId(orgId);
        log.setUserId(userId);
        log.setAction(action);
        log.setResourceType("user");
        log.setResourceId(userId);
        log.setRequestId(MDC.get(RequestIdFilter.MDC_KEY));
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            log.setIpAddress(attrs.getRequest().getRemoteAddr());
        }
        log.setMetadata(metadata == null ? Map.of() : new HashMap<>(metadata));
        repo.save(log);
    }

    public PageResponse<AuditLog> list(UUID orgId, int page, int size) {
        return PageResponse.of(repo.findByOrganizationId(orgId,
                PageRequest.of(page, Math.min(size, 100), Sort.by(Sort.Direction.DESC, "createdAt"))), x -> x);
    }
}
