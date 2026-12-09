package com.example.orderservice.event;

import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.LegType;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.ProcessedEvent;
import com.example.orderservice.domain.ProcessedEventStatus;
import com.example.orderservice.repository.OrderLegRepository;
import com.example.orderservice.repository.ProcessedEventRepository;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.saga.OrderLocks;
import com.example.orderservice.saga.SagaEngine;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

/**
 * Applies {@code LegCancelledByProvider} (api-contract 8.1, design D12). The inbox row is written in the transaction
 * of the leg change, so a redelivered event is a no-op and an event that does not match is acked, never requeued.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProviderCancellationIntake {

    public static final String EVENT_TYPE = "LegCancelledByProvider";

    public enum Result { CANCELLED, IGNORED, DUPLICATE }

    public record LegCancelledByProvider(String eventId, String eventType, String provider, String orderLegId,
                                         String providerRef, String reasonCode) {}

    private final OrderLegRepository legs;
    private final OrderLocks locks;
    private final ProcessedEventRepository processed;
    private final SagaEngine engine;
    private final Clock clock;

    /**
     * The order lock is taken before the inbox check: two deliveries of one event always name the same leg, so the
     * second waits for the first to commit and then sees its inbox row.
     */
    @Transactional
    public Result handle(LegCancelledByProvider event) {
        UUID legId = uuid(event.orderLegId());
        Optional<LockedOrder> locked = Optional.ofNullable(legId).flatMap(legs::findOrderIdById).flatMap(locks::lock);
        if (processed.existsById(event.eventId())) return Result.DUPLICATE;
        Optional<OrderLeg> known = locked.flatMap(l -> l.findLeg(legId)).filter(l -> fromItsProvider(l, event));
        Optional<OrderLeg> leg = known.filter(l -> matches(l, event));
        Result result = Result.IGNORED;
        if (leg.isPresent()) {
            String reasonCode = event.reasonCode() == null || event.reasonCode().isBlank() ? "PROVIDER_CANCELLED" : event.reasonCode();
            engine.providerCancelled(locked.get(), leg.get(), reasonCode);
            result = Result.CANCELLED;
        } else if (known.filter(engine::confirmOutcomePending).isPresent()) {
            log.warn("[LEG_CANCELLED_BY_PROVIDER_WHILE_CONFIRMING] event {} leg {}", event.eventId(), legId);
            engine.providerCancelledWhileConfirming(locked.get(), known.get());
        }
        processed.save(new ProcessedEvent(event.eventId(), EVENT_TYPE, source(event.provider()),
                result == Result.CANCELLED ? ProcessedEventStatus.PROCESSED : ProcessedEventStatus.IGNORED, clock.instant()));
        if (result == Result.IGNORED) log.info("[LEG_CANCELLED_BY_PROVIDER_IGNORED] event {} leg {}", event.eventId(), legId);
        return result;
    }

    private static boolean fromItsProvider(OrderLeg leg, LegCancelledByProvider event) {
        return (event.eventType() == null || EVENT_TYPE.equals(event.eventType())) && leg.getLegType() == legType(event.provider());
    }

    /** The leg ref is only known once the Confirm answered, so a leg still confirming is matched by id and provider. */
    private static boolean matches(OrderLeg leg, LegCancelledByProvider event) {
        return leg.getState() == LegState.CONFIRMED && leg.getLegRef() != null && leg.getLegRef().equals(event.providerRef());
    }

    private static LegType legType(String provider) {
        if ("TRANSPORT".equals(provider)) return LegType.BUS;
        if ("TOUR".equals(provider)) return LegType.TOUR;
        return null;
    }

    private static String source(String provider) {
        if (provider == null || provider.isBlank()) return "UNKNOWN";
        return provider.length() > 32 ? provider.substring(0, 32) : provider;
    }

    private static UUID uuid(String value) {
        if (value == null) return null;
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }
}
