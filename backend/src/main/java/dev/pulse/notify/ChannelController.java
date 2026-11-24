package dev.pulse.notify;

import dev.pulse.common.PageResponse;
import dev.pulse.notify.ChannelService.*;
import dev.pulse.org.OrgAccess;
import dev.pulse.org.Permission;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}")
public class ChannelController {
    private final ChannelService service;
    private final OrgAccess access;

    public ChannelController(ChannelService service, OrgAccess access) {
        this.service = service;
        this.access = access;
    }

    @PostMapping("/notification-channels")
    @ResponseStatus(HttpStatus.CREATED)
    public ChannelResponse create(@PathVariable UUID orgId, @Valid @RequestBody ChannelRequest req) {
        return service.create(access.require(orgId, Permission.INTEGRATIONS_MANAGE), req);
    }

    @GetMapping("/notification-channels")
    public List<ChannelResponse> list(@PathVariable UUID orgId) {
        access.require(orgId, Permission.INTEGRATIONS_READ);
        return service.list(orgId);
    }

    @PatchMapping("/notification-channels/{channelId}")
    public ChannelResponse update(@PathVariable UUID orgId, @PathVariable UUID channelId, @Valid @RequestBody ChannelRequest req) {
        return service.update(access.require(orgId, Permission.INTEGRATIONS_MANAGE), channelId, req);
    }

    @DeleteMapping("/notification-channels/{channelId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID channelId) {
        service.delete(access.require(orgId, Permission.INTEGRATIONS_MANAGE), channelId);
    }

    @PostMapping("/notification-channels/{channelId}/test")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void test(@PathVariable UUID orgId, @PathVariable UUID channelId) {
        service.test(access.require(orgId, Permission.INTEGRATIONS_MANAGE), channelId);
    }

    @GetMapping("/notification-deliveries")
    public PageResponse<DeliveryResponse> deliveries(@PathVariable UUID orgId, @RequestParam(required = false) String status,
                                                     @RequestParam(defaultValue = "0") int page,
                                                     @RequestParam(defaultValue = "25") int size) {
        access.require(orgId, Permission.INTEGRATIONS_READ);
        return service.deliveries(orgId, status, page, size);
    }

    @GetMapping("/notifications")
    public List<InAppNotification> inApp(@PathVariable UUID orgId, @RequestParam(defaultValue = "20") int limit) {
        access.require(orgId, Permission.ORG_READ);
        return service.inApp(orgId, limit);
    }
}
