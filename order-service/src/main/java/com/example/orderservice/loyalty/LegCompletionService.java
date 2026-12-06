package com.example.orderservice.loyalty;

import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.LegType;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.ProcessedEvent;
import com.example.orderservice.domain.ProcessedEventStatus;
import com.example.orderservice.repository.OrderLegRepository;
import com.example.orderservice.repository.ProcessedEventRepository;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.saga.OrderLocks;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Marks confirmed legs completed and earns their points (D11): bus legs once departed, tour legs once their start
 * date began, hotel legs on booking-service's CHECKED_OUT. A leg completes at most once and EARN has one command id
 * per leg, so re-running either path is harmless. Cancelled or failed legs never complete.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LegCompletionService {

    public static final String BOOKING_STATUS_EVENT = "booking.status.changed";
    static final Set<LegType> TIMED = EnumSet.of(LegType.BUS, LegType.TOUR);
    static final Set<OrderState> SETTLED = EnumSet.of(OrderState.CONFIRMED, OrderState.PARTIALLY_CONFIRMED);

    public enum Result { COMPLETED, IGNORED, DUPLICATE, UNKNOWN_BOOKING }

    public record BookingStatusChanged(String eventId, String bookingId, String bookingStatus) {}

    private final OrderLegRepository legs;
    private final OrderLocks locks;
    private final LoyaltyGateway loyalty;
    private final ProcessedEventRepository processed;
    private final Clock clock;

    public List<UUID> dueLegs(int limit) {
        return legs.findDueForCompletion(TIMED, SETTLED, clock.instant(), PageRequest.of(0, limit));
    }

    @Transactional
    public boolean completeTimed(UUID legId) {
        Optional<LockedOrder> locked = legs.findOrderIdById(legId).flatMap(locks::lock);
        if (locked.isEmpty()) return false;
        OrderLeg leg = locked.get().leg(legId);
        Instant now = clock.instant();
        if (!TIMED.contains(leg.getLegType()) || leg.getServiceStartsAt() == null || leg.getServiceStartsAt().isAfter(now)) return false;
        return complete(locked.get(), leg, now);
    }

    /**
     * Standalone bookings are most of this stream and are acked without a trace. For an order's booking the inbox
     * row is written with the leg change, after the order lock, so a redelivery waits and then sees it.
     */
    @Transactional
    public Result bookingStatusChanged(BookingStatusChanged event) {
        if (!"CHECKED_OUT".equals(event.bookingStatus())) return Result.IGNORED;
        String bookingId = normalized(event.bookingId());
        if (bookingId == null) return Result.IGNORED;
        List<UUID> orderIds = legs.findOrderIdsByLegTypeAndLegRef(LegType.HOTEL, bookingId);
        if (orderIds.size() != 1) {
            if (orderIds.size() > 1) log.warn("[ORDER_BOOKING_CHECKED_OUT_AMBIGUOUS] event {}", event.eventId());
            return Result.UNKNOWN_BOOKING;
        }
        Optional<LockedOrder> locked = locks.lock(orderIds.get(0));
        if (locked.isEmpty()) return Result.UNKNOWN_BOOKING;
        if (processed.existsById(event.eventId())) return Result.DUPLICATE;
        Optional<OrderLeg> leg = locked.get().legs().stream()
                .filter(l -> l.getLegType() == LegType.HOTEL && bookingId.equals(l.getLegRef())).findFirst();
        boolean completed = leg.isPresent() && complete(locked.get(), leg.get(), clock.instant());
        processed.save(new ProcessedEvent(event.eventId(), BOOKING_STATUS_EVENT, "BOOKING",
                completed ? ProcessedEventStatus.PROCESSED : ProcessedEventStatus.IGNORED, clock.instant()));
        return completed ? Result.COMPLETED : Result.IGNORED;
    }

    private boolean complete(LockedOrder locked, OrderLeg leg, Instant now) {
        if (leg.getState() != LegState.CONFIRMED || leg.getCompletedAt() != null || !SETTLED.contains(locked.order().getState())) {
            return false;
        }
        leg.setCompletedAt(now);
        loyalty.earn(locked, leg);
        log.info("[ORDER_LEG_COMPLETED] order {} leg {}", locked.id(), leg.getId());
        return true;
    }

    private static String normalized(String bookingId) {
        if (bookingId == null) return null;
        try {
            return UUID.fromString(bookingId).toString();
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }
}
