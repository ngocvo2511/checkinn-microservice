package com.example.orderservice.allocation;

import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.PointsState;
import com.example.orderservice.loyalty.LoyaltyGateway;
import com.example.orderservice.repository.AllocationRepository;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.saga.SagaTransitions;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Keeps order totals and per-leg allocations in step with the priced legs until payment freezes them (D9). */
@Component
@RequiredArgsConstructor
public class AllocationLedger {

    private static final Set<OrderState> REPRICEABLE = EnumSet.of(OrderState.HOLDING, OrderState.NEEDS_REPLACEMENT,
            OrderState.AWAITING_PAYMENT);

    public static final String DISCOUNT_RELEASED = "POINTS_DISCOUNT_RELEASED";

    private final AllocationRepository allocations;
    private final LoyaltyGateway loyalty;
    private final SagaTransitions transitions;

    /** Recomputes totals and allocations over the current priced legs; legs that left the order lose theirs. */
    public void reprice(LockedOrder locked) {
        Order order = locked.order();
        if (!REPRICEABLE.contains(order.getState())) {
            throw new IllegalStateException("Allocations are frozen once order " + order.getId() + " is " + order.getState());
        }
        List<OrderLeg> priced = locked.currentLegs().stream().filter(leg -> leg.getTotalPrice() != null)
                .sorted((a, b) -> a.getId().toString().compareTo(b.getId().toString())).toList();
        List<AllocationCalculator.Share> shares = priced.stream()
                .map(leg -> new AllocationCalculator.Share(leg.getId(), leg.getTotalPrice())).toList();
        long gross = shares.stream().mapToLong(AllocationCalculator.Share::gross).sum();
        if (order.getDiscountAmount() > 0 && exceedsCap(order.getDiscountAmount(), gross)) withdrawDiscount(locked);
        long discount = order.getDiscountAmount();
        List<AllocationCalculator.Split> splits = AllocationCalculator.allocate(shares, discount, order.getPointsUsed());
        order.setGrossAmount(gross);
        order.setNetAmount(gross - discount);

        Map<UUID, AllocationCalculator.Split> byLeg = new HashMap<>();
        splits.forEach(split -> byLeg.put(split.legId(), split));
        for (Allocation existing : List.copyOf(locked.allocations())) {
            if (!byLeg.containsKey(existing.getLegId())) {
                locked.allocations().remove(existing);
                allocations.delete(existing);
            }
        }
        for (AllocationCalculator.Split split : splits) {
            Allocation allocation = locked.allocations().stream().filter(a -> a.getLegId().equals(split.legId())).findFirst()
                    .orElseGet(() -> {
                        Allocation created = new Allocation();
                        created.setOrderId(order.getId());
                        created.setLegId(split.legId());
                        locked.allocations().add(created);
                        return created;
                    });
            allocation.setGrossAmount(split.gross());
            allocation.setDiscountAmount(split.discount());
            allocation.setNetAmount(split.net());
            allocation.setPointsAllocated(split.points());
            allocations.save(allocation);
        }
        assertBalanced(locked);
    }

    /** user-service reserved the points against the gross at that time and caps a discount at half the amount. */
    private static boolean exceedsCap(long discount, long gross) {
        return discount > gross || Math.multiplyExact(discount, 2L) > gross;
    }

    /**
     * The discount is never shrunk here: a smaller discount for the same reserved points would not match what
     * user-service holds. The reservation is released instead and the guest is asked to apply points again.
     */
    private void withdrawDiscount(LockedOrder locked) {
        Order order = locked.order();
        if (order.getPointsState() == PointsState.HELD) {
            order.setPointsState(PointsState.RELEASED);
            loyalty.release(locked);
        }
        order.setPointsUsed(0);
        order.setDiscountAmount(0);
        transitions.note(order, DISCOUNT_RELEASED);
    }

    public void assertBalanced(LockedOrder locked) {
        Order order = locked.order();
        long net = locked.allocations().stream().mapToLong(Allocation::getNetAmount).sum();
        if (net != order.getNetAmount() || order.getNetAmount() != order.getGrossAmount() - order.getDiscountAmount()) {
            throw new IllegalStateException("Allocations of order " + order.getId() + " do not sum to its net amount");
        }
    }

    public static long remaining(Allocation allocation) {
        return allocation.getNetAmount() - allocation.getRefundedAmount() - allocation.getReservedAmount();
    }
}
