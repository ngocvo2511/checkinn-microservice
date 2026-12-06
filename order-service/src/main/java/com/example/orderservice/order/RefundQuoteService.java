package com.example.orderservice.order;

import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.refund.ProviderCancellationPolicies;
import com.example.orderservice.repository.AllocationRepository;
import com.example.orderservice.repository.OrderLegRepository;
import com.example.orderservice.repository.OrderRepository;
import com.example.orderservice.repository.RefundRepository;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.security.OwnerAccess;
import com.example.orderservice.web.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * O12/O13 estimates and the check behind {@code expectedRefundAmount}. The refund actually issued is decided when the
 * provider answers Cancel; this is the policy-based figure the guest agrees to before Cancel is sent.
 */
@Service
@RequiredArgsConstructor
public class RefundQuoteService {

    public static final Set<OrderState> CANCELLABLE_ORDER = EnumSet.of(OrderState.CONFIRMED, OrderState.PARTIALLY_CONFIRMED);

    private final OrderRepository orders;
    private final OrderLegRepository legs;
    private final AllocationRepository allocations;
    private final RefundRepository refunds;
    private final Clock clock;

    private record Ledger(Map<UUID, Allocation> byLeg, List<Refund> refunds) {
        Optional<Allocation> of(OrderLeg leg) {
            return Optional.ofNullable(byLeg.get(leg.getId()));
        }
    }

    @Transactional(readOnly = true)
    public OrderViews.RefundQuote orderQuote(UUID orderId, CurrentUser user) {
        Order order = OwnerAccess.owned(orders.findById(orderId), Order::getOwnerUserId, user);
        if (!CANCELLABLE_ORDER.contains(order.getState())) {
            throw ApiException.conflict("ORDER_NOT_CANCELLABLE", "Only a confirmed order has legs to cancel");
        }
        return quote(order, confirmed(legs.findByOrderIdOrderByCreatedAtAsc(orderId)), ledger(orderId));
    }

    @Transactional(readOnly = true)
    public OrderViews.RefundQuote legQuote(UUID orderId, UUID legId, CurrentUser user) {
        Order order = OwnerAccess.owned(orders.findById(orderId), Order::getOwnerUserId, user);
        OrderLeg leg = legs.findByIdAndOrderId(legId, orderId).orElseThrow(ApiException::notFound);
        if (!CANCELLABLE_ORDER.contains(order.getState())) {
            throw ApiException.conflict("LEG_NOT_CANCELLABLE", "Only a leg of a confirmed order can be cancelled");
        }
        return quote(order, List.of(leg), ledger(orderId));
    }

    /** Every CONFIRMED leg of the order, as O12 and the whole-order cancel see them. */
    public OrderViews.RefundQuote orderQuote(LockedOrder locked) {
        return quote(locked.order(), confirmed(locked.currentLegs()), ledger(locked));
    }

    public OrderViews.RefundQuoteLeg legQuote(LockedOrder locked, OrderLeg leg) {
        return legLine(leg, ledger(locked), clock.instant());
    }

    private OrderViews.RefundQuote quote(Order order, List<OrderLeg> quoted, Ledger ledger) {
        Instant now = clock.instant();
        List<OrderViews.RefundQuoteLeg> lines = quoted.stream().map(leg -> legLine(leg, ledger, now)).toList();
        long total = lines.stream().mapToLong(OrderViews.RefundQuoteLeg::refundableAmount).sum();
        return new OrderViews.RefundQuote(order.getId(), order.getCurrency(), now, total, lines);
    }

    /**
     * Refunds still in flight are reserved on the allocation already, so they count as refunded here: the quote must
     * never promise money another refund has claimed.
     */
    private static OrderViews.RefundQuoteLeg legLine(OrderLeg leg, Ledger ledger, Instant now) {
        Optional<Allocation> allocation = ledger.of(leg);
        long net = allocation.map(Allocation::getNetAmount).orElse(0L);
        long alreadyRefunded = allocation.map(a -> a.getRefundedAmount() + a.getReservedAmount()).orElse(0L);
        long remaining = Math.max(0, net - alreadyRefunded);
        String reason;
        long providerRefundable = 0;
        if (leg.getState() != LegState.CONFIRMED) {
            reason = "NOT_CONFIRMED";
        } else {
            ProviderCancellationPolicies.Estimate estimate = ProviderCancellationPolicies.guestCancel(leg, net, now);
            reason = estimate.cancellable() ? null : estimate.refusal().name();
            providerRefundable = estimate.refundable();
        }
        boolean cancellable = reason == null;
        long refundable = cancellable ? Math.min(remaining, providerRefundable) : 0;
        long points = allocation.map(a -> pointsToReturn(a, ledger.refunds(), refundable, remaining)).orElse(0L);
        return new OrderViews.RefundQuoteLeg(leg.getId(), leg.getLegType(), net, alreadyRefunded, providerRefundable,
                refundable, points, leg.getPolicyCode(), leg.getPolicyVersion(), cancellable, reason);
    }

    /** Same split as the refund requester: emptying the allocation returns every point left on it. */
    private static long pointsToReturn(Allocation allocation, List<Refund> refunds, long amount, long remaining) {
        if (amount <= 0 || allocation.getPointsAllocated() == 0 || allocation.getNetAmount() == 0) return 0;
        long returned = refunds.stream().filter(r -> Objects.equals(r.getAllocationId(), allocation.getId()))
                .mapToLong(Refund::getPointsReturned).sum();
        long left = Math.max(0, allocation.getPointsAllocated() - returned);
        if (amount >= remaining) return left;
        return Math.min(left, Math.multiplyExact(allocation.getPointsAllocated(), amount) / allocation.getNetAmount());
    }

    private static List<OrderLeg> confirmed(List<OrderLeg> candidates) {
        return candidates.stream().filter(leg -> leg.getState() == LegState.CONFIRMED).toList();
    }

    private Ledger ledger(UUID orderId) {
        return new Ledger(byLeg(allocations.findByOrderId(orderId)), refunds.findByOrderIdOrderByCreatedAtDesc(orderId));
    }

    private static Ledger ledger(LockedOrder locked) {
        return new Ledger(byLeg(locked.allocations()), locked.refunds());
    }

    private static Map<UUID, Allocation> byLeg(List<Allocation> rows) {
        return rows.stream().collect(Collectors.toMap(Allocation::getLegId, Function.identity()));
    }
}
