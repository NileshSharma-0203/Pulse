package dev.pulse.admin;

import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** Platform-administrator endpoints (returns 404 to everyone else). */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {
    private final AdminService admin;

    public AdminController(AdminService admin) {
        this.admin = admin;
    }

    @GetMapping("/usage")
    public Map<String, Object> usage() {
        return admin.usage();
    }

    @PostMapping("/users/{id}/suspend")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void suspendUser(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        admin.suspendUser(id, body.get("reason"));
    }

    @PostMapping("/users/{id}/unsuspend")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unsuspendUser(@PathVariable UUID id) {
        admin.unsuspendUser(id);
    }

    @PostMapping("/organizations/{id}/suspend")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void suspendOrg(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        admin.suspendOrganization(id, body.get("reason"));
    }

    @PostMapping("/organizations/{id}/unsuspend")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unsuspendOrg(@PathVariable UUID id) {
        admin.unsuspendOrganization(id);
    }

    @PostMapping("/monitors/{id}/pause")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void pauseMonitor(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        admin.pauseMonitor(id, body.get("reason"));
    }

    /** Emergency kill switches: {"key": "scheduling_paused"|"checks_paused", "value": true, "reason": "..."} */
    @PostMapping("/controls")
    public Map<String, Object> control(@RequestBody Map<String, Object> body) {
        return admin.setControl(String.valueOf(body.get("key")), Boolean.TRUE.equals(body.get("value")), (String) body.get("reason"));
    }
}
