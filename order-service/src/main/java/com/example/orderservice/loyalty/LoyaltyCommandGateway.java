package com.example.orderservice.loyalty;

import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.LoyaltyCommandKind;
import com.example.orderservice.domain.LoyaltyCommandStatus;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderLoyaltyCommand;
import com.example.orderservice.domain.PointsState;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.saga.CommandIds;
import com.example.orderservice.saga.LockedOrder;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Records user-service loyalty commands for the LoyaltyDispatcher (D11). */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "order.loyalty.enabled", havingValue = "true", matchIfMissing = true)
public class LoyaltyCommandGateway implements LoyaltyGateway {

    private final LoyaltyCommands commands;

    /**
     * Every reservation gets the next points generation: after a release (guest change, repricing over the cap) a
     * reused reservation id would be answered by user-service as a replay of the released one.
     */
    @Override
    public UUID reserve(LockedOrder locked, long points) {
        Order order = locked.order();
        int generation = order.getPointsGeneration() + 1;
        UUID reservationId = CommandIds.pointsReservation(order.getId(), generation);
        order.setPointsGeneration(generation);
        order.setPointsReservationId(reservationId);
        order.setPointsState(PointsState.RELEASED);
        long gross = order.getGrossAmount();
        return commands.record(order.getId(), LoyaltyCommandKind.RESERVE, reservationId, c -> {
            c.setReservationRef(reservationId);
            c.setPoints(points);
            c.setAmount(gross);
        }).getCommandId();
    }

    @Override
    public void commit(LockedOrder locked) {
        Order order = locked.order();
        UUID reservationId = order.getPointsReservationId();
        if (reservationId == null) throw new IllegalStateException("Order " + order.getId() + " has no points reservation");
        long points = order.getPointsUsed();
        long discount = order.getDiscountAmount();
        commands.record(order.getId(), LoyaltyCommandKind.COMMIT, reservationId, c -> {
            c.setReservationRef(reservationId);
            c.setPoints(points);
            c.setAmount(discount);
        });
    }

    @Override
    public void release(LockedOrder locked) {
        UUID reservationId = locked.order().getPointsReservationId();
        if (reservationId != null) commands.release(locked.id(), reservationId);
    }

    @Override
    public boolean returnPoints(LockedOrder locked, Refund refund) {
        UUID reservationId = locked.order().getPointsReservationId();
        if (refund.getPointsReturned() <= 0 || refund.getAllocationId() == null || reservationId == null) return false;
        Allocation allocation = locked.allocations().stream().filter(a -> a.getId().equals(refund.getAllocationId())).findFirst()
                .orElseThrow(() -> new IllegalStateException("Refund " + refund.getId() + " lost its allocation"));
        long points = refund.getPointsReturned();
        long discount = allocation.getPointsAllocated() == 0 ? 0
                : Math.multiplyExact(allocation.getDiscountAmount(), points) / allocation.getPointsAllocated();
        OrderLoyaltyCommand command = commands.record(locked.id(), LoyaltyCommandKind.RETURN, refund.getCommandId(), c -> {
            c.setReservationRef(reservationId);
            c.setLegId(allocation.getLegId());
            c.setRefundId(refund.getId());
            c.setPoints(points);
            c.setAmount(discount);
        });
        return command.getStatus() != LoyaltyCommandStatus.SUCCEEDED;
    }

    @Override
    public void earn(LockedOrder locked, OrderLeg leg) {
        long net = locked.allocationOf(leg).map(a -> Math.max(0, a.getNetAmount() - a.getRefundedAmount())).orElse(0L);
        commands.record(locked.id(), LoyaltyCommandKind.EARN, leg.getId(), c -> {
            c.setLegId(leg.getId());
            c.setAmount(net);
        });
    }
}
