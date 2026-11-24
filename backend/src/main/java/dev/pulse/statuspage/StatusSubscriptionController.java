package dev.pulse.statuspage;

import dev.pulse.org.OrgAccess;
import dev.pulse.org.Permission;
import dev.pulse.statuspage.StatusSubscriptionService.Preferences;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class StatusSubscriptionController {
    private final StatusSubscriptionService service;
    private final OrgAccess access;

    public StatusSubscriptionController(StatusSubscriptionService service, OrgAccess access) {
        this.service = service;
        this.access = access;
    }

    /** Always 202 with the same body, whether or not the address was already subscribed. */
    @PostMapping("/public/status/{slug}/subscribe")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> subscribe(@PathVariable String slug, @RequestBody Map<String, String> body, HttpServletRequest http) {
        service.subscribe(slug, body.get("email"), http.getRemoteAddr());
        return Map.of("message", "Check your inbox to confirm the subscription.");
    }

    @PostMapping("/public/status/subscriptions/confirm")
    public Preferences confirm(@RequestBody Map<String, String> body) {
        return service.confirm(String.valueOf(body.get("token")));
    }

    @GetMapping("/public/status/subscriptions/{manageToken}")
    public Preferences preferences(@PathVariable String manageToken) {
        return service.preferences(manageToken);
    }

    @PatchMapping("/public/status/subscriptions/{manageToken}")
    public Preferences update(@PathVariable String manageToken, @RequestBody Map<String, Boolean> body) {
        return service.update(manageToken, body.get("notifyIncidents"), body.get("notifyMaintenance"));
    }

    @PostMapping("/public/status/subscriptions/{manageToken}/unsubscribe")
    public Preferences unsubscribe(@PathVariable String manageToken) {
        return service.unsubscribe(manageToken);
    }

    @GetMapping("/organizations/{orgId}/status-pages/{pageId}/subscribers")
    public Map<String, Object> stats(@PathVariable UUID orgId, @PathVariable UUID pageId) {
        access.require(orgId, Permission.STATUS_PAGES_READ);
        return service.stats(orgId, pageId);
    }
}
