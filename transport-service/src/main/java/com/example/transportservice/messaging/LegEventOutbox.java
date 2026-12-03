package com.example.transportservice.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/** Events are written in the same transaction as the state change that causes them. */
@Service
public class LegEventOutbox {

    static final String PROVIDER = "TRANSPORT";

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final String exchange;

    public LegEventOutbox(JdbcTemplate jdbc, ObjectMapper json, @Value("${events.exchange}") String exchange) {
        this.jdbc = jdbc;
        this.json = json;
        this.exchange = exchange;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueCancelledByProvider(UUID orderLegId, UUID providerRef, String reasonCode, Instant occurredAt) {
        UUID eventId = UUID.randomUUID();
        var event = new LegCancelledByProvider(eventId, LegCancelledByProvider.TYPE, PROVIDER, orderLegId, providerRef,
                reasonCode, occurredAt, "FULL");
        try {
            jdbc.update("INSERT INTO event_outbox (id, exchange_name, routing_key, payload) VALUES (?, ?, ?, CAST(? AS jsonb))",
                    eventId, exchange, LegCancelledByProvider.ROUTING_KEY, json.writeValueAsString(event));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Event could not be serialized", e);
        }
    }
}
