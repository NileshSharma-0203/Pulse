package dev.pulse.events;

import dev.pulse.config.Roles;
import dev.pulse.messaging.Messages.UiEvent;
import dev.pulse.messaging.Queues;
import dev.pulse.org.OrgAccess;
import dev.pulse.org.Permission;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.amqp.core.ExchangeTypes;
import org.springframework.amqp.rabbit.annotation.Exchange;
import org.springframework.amqp.rabbit.annotation.Queue;
import org.springframework.amqp.rabbit.annotation.QueueBinding;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Server-Sent Events for live dashboards. Each API instance binds an exclusive, auto-delete queue
 * to the {@code pulse.events} fanout exchange and forwards events to the SSE connections it holds
 * for that organization — so it works with any number of load-balanced API instances.
 */
@RestController
@Roles("api")
public class EventStreamController {
    private final OrgAccess access;
    private final Map<UUID, Set<SseEmitter>> emitters = new ConcurrentHashMap<>();

    public EventStreamController(OrgAccess access) {
        this.access = access;
    }

    @GetMapping(value = "/api/v1/organizations/{orgId}/events/stream", produces = "text/event-stream")
    public SseEmitter stream(@PathVariable UUID orgId) {
        access.require(orgId, Permission.ORG_READ);
        SseEmitter emitter = new SseEmitter(0L);
        Set<SseEmitter> set = emitters.computeIfAbsent(orgId, k -> ConcurrentHashMap.newKeySet());
        if (set.size() > 200) throw new IllegalStateException("Too many live connections for this organization");
        set.add(emitter);
        Runnable remove = () -> set.remove(emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        try {
            emitter.send(SseEmitter.event().name("ready").data(Map.of("ok", true)));
        } catch (IOException e) {
            remove.run();
        }
        return emitter;
    }

    @RabbitListener(bindings = @QueueBinding(value = @Queue(exclusive = "true", autoDelete = "true", durable = "false"),
            exchange = @Exchange(value = Queues.EVENTS_EXCHANGE, type = ExchangeTypes.FANOUT)))
    public void onEvent(UiEvent event) {
        Set<SseEmitter> set = emitters.get(event.organizationId());
        if (set == null) return;
        for (SseEmitter e : set) {
            try {
                e.send(SseEmitter.event().name(event.type()).data(event.data() == null ? Map.of() : event.data()));
            } catch (Exception ex) {
                set.remove(e);
            }
        }
    }

    /** Keeps connections alive through proxies/load balancers (ALB idle timeout). */
    @Scheduled(fixedRate = 25_000)
    public void heartbeat() {
        emitters.values().forEach(set -> set.forEach(e -> {
            try {
                e.send(SseEmitter.event().comment("ping"));
            } catch (Exception ex) {
                set.remove(e);
            }
        }));
    }
}
