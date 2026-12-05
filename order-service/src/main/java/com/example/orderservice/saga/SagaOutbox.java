package com.example.orderservice.saga;

import com.example.orderservice.domain.CancelInitiator;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OutboxStatus;
import com.example.orderservice.domain.SagaOutboxEntry;
import com.example.orderservice.domain.SagaStep;
import com.example.orderservice.repository.SagaOutboxRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.protobuf.MessageLite;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

/**
 * Writes provider commands in the transaction of the state change that implies them. The payload keeps the exact
 * request bytes, so every retry resends identical input under the same command id.
 */
@Component
@RequiredArgsConstructor
public class SagaOutbox {

    static final String REQUEST = "request";
    static final String INITIATOR = "initiator";

    private final SagaOutboxRepository entries;
    private final Clock clock;

    public static UUID commandId(OrderLeg leg, SagaStep step) {
        return CommandIds.legCommand(leg.getId(), step, leg.getGeneration());
    }

    public Optional<SagaOutboxEntry> find(OrderLeg leg, SagaStep step) {
        return entries.findByCommandId(commandId(leg, step));
    }

    /** Idempotent: a command that already exists for this leg, step and generation is returned unchanged. */
    public SagaOutboxEntry enqueue(OrderLeg leg, SagaStep step, MessageLite request) {
        return enqueue(leg, step, request, null);
    }

    public SagaOutboxEntry enqueue(OrderLeg leg, SagaStep step, MessageLite request, CancelInitiator initiator) {
        UUID commandId = commandId(leg, step);
        Optional<SagaOutboxEntry> existing = entries.findByCommandId(commandId);
        if (existing.isPresent()) return existing.get();
        ObjectNode payload = JsonNodeFactory.instance.objectNode();
        payload.put(REQUEST, Base64.getEncoder().encodeToString(request.toByteArray()));
        if (initiator != null) payload.put(INITIATOR, initiator.name());
        SagaOutboxEntry entry = new SagaOutboxEntry();
        entry.setCommandId(commandId);
        entry.setOrderId(leg.getOrderId());
        entry.setLegId(leg.getId());
        entry.setStep(step);
        entry.setGeneration(leg.getGeneration());
        entry.setPayload(payload);
        entry.setStatus(OutboxStatus.PENDING);
        entry.setNextAttemptAt(clock.instant());
        return entries.save(entry);
    }

    /** Only for steps without a provider effect (QUOTE): the order no longer needs the answer. */
    public void abandon(SagaOutboxEntry entry) {
        entry.setStatus(OutboxStatus.COMPLETED);
        entry.setOutcome("ABANDONED");
        entry.setCompletedAt(clock.instant());
        entries.save(entry);
    }

    static byte[] request(SagaOutboxEntry entry) {
        return Base64.getDecoder().decode(entry.getPayload().get(REQUEST).asText());
    }

    static CancelInitiator initiator(SagaOutboxEntry entry) {
        JsonNode value = entry.getPayload().get(INITIATOR);
        return value == null ? CancelInitiator.COMPENSATION : CancelInitiator.valueOf(value.asText());
    }
}
