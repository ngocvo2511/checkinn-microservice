package com.example.orderservice.refund;

import com.example.orderservice.allocation.AllocationLedger;
import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.OrderPayment;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundReason;
import com.example.orderservice.domain.RefundState;
import com.example.orderservice.repository.AllocationRepository;
import com.example.orderservice.repository.RefundRepository;
import com.example.orderservice.saga.CommandIds;
import com.example.orderservice.saga.LockedOrder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class LedgerRefundRequester implements RefundRequester {

    private final RefundRepository refunds;
    private final AllocationRepository allocations;
    private final Clock clock;

    @Override
    public Optional<Refund> requestLegRefund(LockedOrder locked, Allocation allocation, long amount, RefundReason reason) {
        if (reason == RefundReason.LATE_PAYMENT) throw new IllegalArgumentException("LATE_PAYMENT refunds the whole payment");
        UUID commandId = CommandIds.refund(allocation.getId(), reason);
        Optional<Refund> existing = find(locked, commandId);
        if (existing.isPresent()) return existing;
        long refundable = Math.min(amount, AllocationLedger.remaining(allocation));
        if (refundable <= 0) return Optional.empty();
        OrderPayment payment = locked.settledPayment()
                .orElseThrow(() -> new IllegalStateException("Order " + locked.id() + " has no settled payment to refund"));
        allocation.setReservedAmount(allocation.getReservedAmount() + refundable);
        allocations.save(allocation);
        Refund refund = newRefund(locked, commandId, payment, refundable, reason);
        refund.setAllocationId(allocation.getId());
        refund.setPointsReturned(pointsFor(locked, allocation, refundable));
        return Optional.of(save(locked, refund));
    }

    @Override
    public Refund requestLatePaymentRefund(LockedOrder locked, OrderPayment payment) {
        UUID commandId = CommandIds.refund(payment.getId(), RefundReason.LATE_PAYMENT);
        return find(locked, commandId).orElseGet(() ->
                save(locked, newRefund(locked, commandId, payment, payment.getAmount(), RefundReason.LATE_PAYMENT)));
    }

    /** The refund that empties the allocation returns whatever points are left, so a full refund returns them all. */
    private static long pointsFor(LockedOrder locked, Allocation allocation, long amount) {
        if (allocation.getPointsAllocated() == 0 || allocation.getNetAmount() == 0) return 0;
        long alreadyReturned = locked.refunds().stream()
                .filter(r -> Objects.equals(r.getAllocationId(), allocation.getId()) && r.getState() != RefundState.FAILED)
                .mapToLong(Refund::getPointsReturned).sum();
        long left = allocation.getPointsAllocated() - alreadyReturned;
        if (AllocationLedger.remaining(allocation) == 0) return Math.max(0, left);
        return Math.min(left, Math.multiplyExact(allocation.getPointsAllocated(), amount) / allocation.getNetAmount());
    }

    private Optional<Refund> find(LockedOrder locked, UUID commandId) {
        return locked.refunds().stream().filter(r -> r.getCommandId().equals(commandId)).findFirst();
    }

    private Refund newRefund(LockedOrder locked, UUID commandId, OrderPayment payment, long amount, RefundReason reason) {
        Refund refund = new Refund();
        refund.setCommandId(commandId);
        refund.setOrderId(locked.id());
        refund.setPaymentId(payment.getId());
        refund.setAmount(amount);
        refund.setReason(reason);
        refund.setState(RefundState.REQUESTED);
        refund.setNextAttemptAt(clock.instant());
        return refund;
    }

    private Refund save(LockedOrder locked, Refund refund) {
        Refund saved = refunds.save(refund);
        locked.addRefund(saved);
        return saved;
    }
}
