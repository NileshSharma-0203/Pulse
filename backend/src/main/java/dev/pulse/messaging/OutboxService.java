package dev.pulse.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes messages to the outbox inside the caller's transaction. */
@Service
public class OutboxService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public OutboxService(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(String exchange, String routingKey, String eventType, Object payload) {
        try {
            jdbc.update("INSERT INTO outbox_events (exchange, routing_key, event_type, payload) VALUES (?, ?, ?, ?::jsonb)",
                    exchange, routingKey, eventType, mapper.writeValueAsString(payload));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    public void uiEvent(java.util.UUID orgId, String type, java.util.Map<String, Object> data) {
        enqueue(Queues.EVENTS_EXCHANGE, "", "UI_EVENT", new Messages.UiEvent(orgId, type, data, java.time.Instant.now()));
    }
}
