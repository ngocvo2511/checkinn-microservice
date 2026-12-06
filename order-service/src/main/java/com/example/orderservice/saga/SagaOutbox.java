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
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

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
        if (step == SagaStep.CANCEL) throw new IllegalArgumentException("Cancel ids carry a sequence; use enqueueCancel");
        return CommandIds.legCommand(leg.getId(), step, leg.getGeneration());
    }

    public Optional<SagaOutboxEntry> find(OrderLeg leg, SagaStep step) {
        return entries.findByCommandId(commandId(leg, step));
    }

    /** Idempotent: a command that already exists for this leg, step and generation is returned unchanged. */
    public SagaOutboxEntry enqueue(OrderLeg leg, SagaStep step, MessageLite request) {
        UUID commandId = commandId(leg, step);
        return entries.findByCommandId(commandId).orElseGet(() -> create(leg, step, commandId, request, null));
    }

    /**
     * A cancel still in flight (or parked for review) is reused whoever asks. Compensation asks at most once per
     * leg generation, so a refused compensation cancel waits for an admin instead of looping. Otherwise a new
     * cancel gets the next sequence and its own initiator.
     */
    public SagaOutboxEntry enqueueCancel(OrderLeg leg, CancelInitiator initiator, Function<UUID, MessageLite> request) {
        List<SagaOutboxEntry> cancels = cancels(leg);
        Optional<SagaOutboxEntry> reusable = inFlight(cancels);
        if (reusable.isEmpty() && initiator == CancelInitiator.COMPENSATION) {
            reusable = cancels.stream().filter(e -> initiator(e) == CancelInitiator.COMPENSATION).findFirst();
        }
        if (reusable.isPresent()) return reusable.get();
        UUID commandId = CommandIds.legCancel(leg.getId(), leg.getGeneration(), cancels.size() + 1);
        return create(leg, SagaStep.CANCEL, commandId, request.apply(commandId), initiator);
    }

    /** A cancel of the leg's current generation that is still being sent or is parked for review. */
    public boolean cancelInFlight(OrderLeg leg) {
        return inFlight(cancels(leg)).isPresent();
    }

    private List<SagaOutboxEntry> cancels(OrderLeg leg) {
        return entries.findByLegIdOrderByCreatedAtAsc(leg.getId()).stream()
                .filter(e -> e.getStep() == SagaStep.CANCEL && e.getGeneration() == leg.getGeneration()).toList();
    }

    private static Optional<SagaOutboxEntry> inFlight(List<SagaOutboxEntry> cancels) {
        return cancels.stream()
                .filter(e -> e.getStatus() == OutboxStatus.PENDING || e.getStatus() == OutboxStatus.REVIEW_REQUIRED)
                .findFirst();
    }

    private SagaOutboxEntry create(OrderLeg leg, SagaStep step, UUID commandId, MessageLite request, CancelInitiator initiator) {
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

    /**
     * Only for a command that cannot have had a provider effect: a QUOTE, or a command never claimed
     * (attempts == 0), which therefore never left this service.
     */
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
