package com.example.orderservice.reminder;

import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.OrderTransition;
import com.example.orderservice.domain.TransitionEntity;
import com.example.orderservice.event.OrderEvents;
import com.example.orderservice.repository.OrderLegRepository;
import com.example.orderservice.repository.OrderRepository;
import com.example.orderservice.repository.OrderTransitionRepository;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Queues one order.leg.reminder per confirmed leg once its service starts within the next 24 h. A leg confirmed
 * less than 24 h before it starts is marked without a reminder: the guest just received the confirmation. Legs that
 * already started are never reminded, and a leg is never looked at again once {@code reminder_queued_at} is set.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LegReminderService {

    public static final Duration WINDOW = Duration.ofHours(24);
    public static final String SKIP_LATE_CONFIRMATION = "LATE_CONFIRMATION";
    public static final String METRIC = "order.leg_reminders";
    static final Set<OrderState> SETTLED = EnumSet.of(OrderState.CONFIRMED, OrderState.PARTIALLY_CONFIRMED);
    private static final List<String> CONFIRMED_STATES = SETTLED.stream().map(Enum::name).toList();

    public enum Result { QUEUED, SKIPPED_LATE, NOT_CLAIMED }

    private final OrderLegRepository legs;
    private final OrderRepository orders;
    private final OrderTransitionRepository transitions;
    private final OrderEvents events;
    private final MeterRegistry meters;
    private final Clock clock;

    public List<UUID> dueLegs(int limit) {
        Instant now = clock.instant();
        return legs.findDueForReminder(SETTLED, now, now.plus(WINDOW), PageRequest.of(0, limit));
    }

    @Transactional
    public Result remind(UUID legId) {
        Instant now = clock.instant();
        Optional<OrderLeg> claimed = legs.claimForReminder(legId, now, now.plus(WINDOW));
        if (claimed.isEmpty()) return Result.NOT_CLAIMED;
        OrderLeg leg = claimed.get();
        Optional<Order> order = orders.findById(leg.getOrderId());
        if (order.isEmpty() || !due(leg, order.get(), now)) return Result.NOT_CLAIMED;

        Optional<Instant> confirmedAt = transitions.findFirstByOrderIdAndEntityAndToStateInOrderByIdAsc(
                leg.getOrderId(), TransitionEntity.ORDER, CONFIRMED_STATES).map(OrderTransition::getOccurredAt);
        leg.setReminderQueuedAt(now);
        if (confirmedAt.isPresent() && Duration.between(confirmedAt.get(), leg.getServiceStartsAt()).compareTo(WINDOW) < 0) {
            leg.setReminderSkipReason(SKIP_LATE_CONFIRMATION);
            legs.save(leg);
            count("skipped_late");
            return Result.SKIPPED_LATE;
        }
        if (!events.legReminder(order.get(), leg)) {
            log.info("[ORDER_LEG_REMINDER_ALREADY_QUEUED] order {} leg {}", leg.getOrderId(), leg.getId());
        }
        legs.save(leg);
        count("queued");
        return Result.QUEUED;
    }

    private static boolean due(OrderLeg leg, Order order, Instant now) {
        Instant start = leg.getServiceStartsAt();
        return leg.getState() == LegState.CONFIRMED && leg.getReminderQueuedAt() == null && SETTLED.contains(order.getState())
                && start != null && start.isAfter(now) && !start.isAfter(now.plus(WINDOW));
    }

    private void count(String result) {
        meters.counter(METRIC, "result", result).increment();
    }
}
