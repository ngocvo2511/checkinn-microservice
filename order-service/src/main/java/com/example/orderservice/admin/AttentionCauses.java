package com.example.orderservice.admin;

import com.example.orderservice.admin.AdminViews.AttentionReason;
import com.example.orderservice.config.OrderSagaProperties;
import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.LoyaltyCommandStatus;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderAttentionAck;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderLoyaltyCommand;
import com.example.orderservice.domain.OrderPayment;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.OrderTransition;
import com.example.orderservice.domain.OutboxStatus;
import com.example.orderservice.domain.PaymentState;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundState;
import com.example.orderservice.domain.SagaOutboxEntry;
import com.example.orderservice.domain.SagaStep;
import com.example.orderservice.repository.OrderAttentionAckRepository;
import com.example.orderservice.repository.OrderLegRepository;
import com.example.orderservice.repository.OrderLoyaltyCommandRepository;
import com.example.orderservice.repository.OrderPaymentRepository;
import com.example.orderservice.repository.OrderRepository;
import com.example.orderservice.repository.OrderTransitionRepository;
import com.example.orderservice.repository.RefundRepository;
import com.example.orderservice.repository.SagaOutboxRepository;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.saga.SagaEngine;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The A4 reasons and the review clearing rule of A6-A9 (api-contract 5), derived from the order's rows on every read.
 * OrderRepository.ATTENTION_WHERE selects the same orders in SQL; the two must change together.
 */
@Component
@RequiredArgsConstructor
public class AttentionCauses {

    static final List<String> CAUSE_TRANSITIONS = List.of(SagaEngine.PROVIDER_CANCELLED_WHILE_CONFIRMING,
            SagaEngine.GUEST_CANCEL_REFUSED);
    private static final Set<OutboxStatus> OPEN_COMMANDS = EnumSet.of(OutboxStatus.PENDING, OutboxStatus.REVIEW_REQUIRED);
    private static final Set<LoyaltyCommandStatus> OPEN_LOYALTY = EnumSet.of(LoyaltyCommandStatus.PENDING,
            LoyaltyCommandStatus.REVIEW_REQUIRED);
    private static final Set<OrderState> SETTLED = EnumSet.of(OrderState.CONFIRMED, OrderState.PARTIALLY_CONFIRMED);

    /** What the attention rules read about one order. {@code payments} may hold only the attempts under review. */
    public record Facts(Order order, List<OrderLeg> legs, List<Refund> refunds, List<OrderPayment> payments,
                        List<SagaOutboxEntry> openCommands, List<OrderLoyaltyCommand> openLoyalty,
                        List<OrderTransition> causeTransitions, Optional<OrderAttentionAck> latestAck) {}

    private final OrderRepository orders;
    private final OrderLegRepository legs;
    private final RefundRepository refunds;
    private final OrderPaymentRepository payments;
    private final SagaOutboxRepository sagaCommands;
    private final OrderLoyaltyCommandRepository loyaltyCommands;
    private final OrderTransitionRepository transitions;
    private final OrderAttentionAckRepository acks;
    private final OrderSagaProperties properties;
    private final Clock clock;

    public Page<UUID> listed(Pageable pageable) {
        return orders.findAttentionIds(clock.instant(), properties.maxAttempts(), pageable);
    }

    /** Batch read for the A4 page, in the order given. */
    public List<Facts> of(List<Order> page) {
        List<UUID> ids = page.stream().map(Order::getId).toList();
        if (ids.isEmpty()) return List.of();
        Map<UUID, List<OrderLeg>> legsOf = group(legs.findByOrderIdIn(ids), OrderLeg::getOrderId);
        Map<UUID, List<Refund>> refundsOf = group(refunds.findByOrderIdIn(ids), Refund::getOrderId);
        Map<UUID, List<OrderPayment>> paymentsOf = group(payments.findByOrderIdInAndState(ids, PaymentState.REVIEW_REQUIRED),
                OrderPayment::getOrderId);
        Map<UUID, List<SagaOutboxEntry>> commandsOf = group(sagaCommands.findByOrderIdInAndStatusIn(ids, OPEN_COMMANDS),
                SagaOutboxEntry::getOrderId);
        Map<UUID, List<OrderLoyaltyCommand>> loyaltyOf = group(loyaltyCommands.findByOrderIdInAndStatusIn(ids, OPEN_LOYALTY),
                OrderLoyaltyCommand::getOrderId);
        Map<UUID, List<OrderTransition>> transitionsOf = group(transitions.findByOrderIdInAndReasonIn(ids, CAUSE_TRANSITIONS),
                OrderTransition::getOrderId);
        Map<UUID, List<OrderAttentionAck>> acksOf = group(acks.findByOrderIdIn(ids), OrderAttentionAck::getOrderId);
        return page.stream().map(order -> {
            UUID id = order.getId();
            return new Facts(order, legsOf.getOrDefault(id, List.of()), refundsOf.getOrDefault(id, List.of()),
                    paymentsOf.getOrDefault(id, List.of()), commandsOf.getOrDefault(id, List.of()),
                    loyaltyOf.getOrDefault(id, List.of()), transitionsOf.getOrDefault(id, List.of()),
                    latest(acksOf.getOrDefault(id, List.of())));
        }).toList();
    }

    /** Facts of an order locked in this transaction; its payment, allocation and refund rows are locked as well. */
    public Facts of(LockedOrder locked) {
        List<UUID> id = List.of(locked.id());
        return new Facts(locked.order(), locked.legs(), locked.refunds(), locked.payments(),
                sagaCommands.findByOrderIdInAndStatusIn(id, OPEN_COMMANDS),
                loyaltyCommands.findByOrderIdInAndStatusIn(id, OPEN_LOYALTY),
                transitions.findByOrderIdInAndReasonIn(id, CAUSE_TRANSITIONS),
                latest(acks.findByOrderIdIn(id)));
    }

    public List<AttentionReason> reasons(Facts facts) {
        Order order = facts.order();
        List<AttentionReason> reasons = new ArrayList<>();
        if (order.isNeedsReview() && order.getState() == OrderState.COMPENSATING) {
            reasons.add(AttentionReason.COMPENSATION_STUCK);
        }
        if (order.isNeedsReview() && (order.getState() == OrderState.PAID || order.getState() == OrderState.CONFIRMING)) {
            reasons.add(AttentionReason.CONFIRM_STUCK);
        }
        if (order.isNeedsReview() && providerCancelledWhileConfirming(facts)) {
            reasons.add(AttentionReason.PROVIDER_CANCELLED_WHILE_CONFIRMING);
        }
        if (guestCancelInReview(facts) || !refusedGuestCancels(facts).isEmpty()) {
            reasons.add(AttentionReason.GUEST_CANCEL_STUCK);
        }
        if (facts.refunds().stream().anyMatch(r -> r.getState() == RefundState.FAILED)) {
            reasons.add(AttentionReason.REFUND_FAILED);
        }
        if (facts.refunds().stream().anyMatch(r -> r.getState() == RefundState.REVIEW_REQUIRED)) {
            reasons.add(AttentionReason.REFUND_REVIEW_REQUIRED);
        }
        if (facts.payments().stream().anyMatch(p -> p.getState() == PaymentState.REVIEW_REQUIRED)) {
            reasons.add(AttentionReason.PAYMENT_REVIEW_REQUIRED);
        }
        if (facts.openLoyalty().stream().anyMatch(c -> c.getStatus() == LoyaltyCommandStatus.REVIEW_REQUIRED)) {
            reasons.add(AttentionReason.LOYALTY_REVIEW_REQUIRED);
        }
        return reasons;
    }

    /** A provider cancellation that arrived while the leg's Confirm was unanswered and no admin has acknowledged. */
    public boolean providerCancelledWhileConfirming(Facts facts) {
        return facts.causeTransitions().stream()
                .anyMatch(t -> SagaEngine.PROVIDER_CANCELLED_WHILE_CONFIRMING.equals(t.getReason()) && unacknowledged(t, facts));
    }

    /** GUEST_CANCEL_STUCK case (b): still-usable confirmed legs whose provider refused the guest's Cancel. */
    public List<UUID> refusedGuestCancels(Facts facts) {
        if (!SETTLED.contains(facts.order().getState())) return List.of();
        Instant now = clock.instant();
        Set<UUID> refused = facts.causeTransitions().stream()
                .filter(t -> SagaEngine.GUEST_CANCEL_REFUSED.equals(t.getReason()) && t.getLegId() != null && unacknowledged(t, facts))
                .map(OrderTransition::getLegId).collect(Collectors.toSet());
        return facts.legs().stream()
                .filter(leg -> leg.getState() == LegState.CONFIRMED && refused.contains(leg.getId()))
                .filter(leg -> leg.getServiceStartsAt() == null || leg.getServiceStartsAt().isAfter(now))
                .map(OrderLeg::getId).toList();
    }

    /** GUEST_CANCEL_STUCK case (a): every Cancel of a settled order comes from the guest. */
    private boolean guestCancelInReview(Facts facts) {
        return SETTLED.contains(facts.order().getState())
                && facts.openCommands().stream().anyMatch(e -> e.getStep() == SagaStep.CANCEL && stuck(e));
    }

    /**
     * The clearing rule of A6-A9. Also keeps the flag of a compensation whose Cancel the provider refused: that leg
     * stays CONFIRMED with no command left, and nothing else on the order would show it.
     */
    public boolean reviewCauseRemains(Facts facts) {
        int limit = properties.maxAttempts();
        Set<UUID> cancelling = facts.openCommands().stream()
                .filter(e -> e.getStep() == SagaStep.CANCEL && e.getStatus() == OutboxStatus.PENDING)
                .map(SagaOutboxEntry::getLegId).collect(Collectors.toSet());
        return facts.openCommands().stream().anyMatch(this::stuck)
                || facts.refunds().stream().anyMatch(r -> r.getState() == RefundState.FAILED || r.getState() == RefundState.REVIEW_REQUIRED)
                || facts.payments().stream().anyMatch(p -> p.getState() == PaymentState.REVIEW_REQUIRED)
                || facts.openLoyalty().stream().anyMatch(c -> c.getStatus() == LoyaltyCommandStatus.REVIEW_REQUIRED
                        || c.getAttempts() >= limit)
                || providerCancelledWhileConfirming(facts)
                || (facts.order().getState() == OrderState.COMPENSATING && facts.legs().stream()
                        .anyMatch(leg -> leg.getState() == LegState.CONFIRMED && !cancelling.contains(leg.getId())));
    }

    /**
     * Runs the clearing rule on a locked order after an admin action.
     *
     * @return whether the order is free of its review flag now
     */
    public boolean clearIfResolved(LockedOrder locked) {
        Order order = locked.order();
        if (order.isNeedsReview() && !reviewCauseRemains(of(locked))) {
            order.setNeedsReview(false);
            order.setReviewReason(null);
        }
        return !order.isNeedsReview();
    }

    private boolean stuck(SagaOutboxEntry entry) {
        return entry.getStatus() == OutboxStatus.REVIEW_REQUIRED
                || (entry.getStatus() == OutboxStatus.PENDING && entry.getAttempts() >= properties.maxAttempts());
    }

    private static boolean unacknowledged(OrderTransition transition, Facts facts) {
        return facts.latestAck().map(ack -> transition.getOccurredAt().isAfter(ack.getAcknowledgedAt())).orElse(true);
    }

    static Optional<OrderAttentionAck> latest(Collection<OrderAttentionAck> acks) {
        return acks.stream().max(Comparator.comparing(OrderAttentionAck::getAcknowledgedAt)
                .thenComparing(OrderAttentionAck::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder())));
    }

    private static <T> Map<UUID, List<T>> group(List<T> rows, Function<T, UUID> orderOf) {
        return rows.stream().collect(Collectors.groupingBy(orderOf));
    }
}
