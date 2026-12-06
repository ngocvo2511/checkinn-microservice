package com.example.orderservice.saga;

import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderPayment;
import com.example.orderservice.domain.PaymentState;
import com.example.orderservice.domain.Refund;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * An order whose row and leg rows are locked in this transaction. Payment, allocation and refund rows can only be
 * locked through it, which is what keeps the lock order Order -> Leg -> Payment/Allocation/Refund (design D5) in
 * every caller.
 */
public final class LockedOrder {

    private final Order order;
    private final List<OrderLeg> legs;
    private final Supplier<List<OrderPayment>> paymentLoader;
    private final Supplier<List<Allocation>> allocationLoader;
    private final Supplier<List<Refund>> refundLoader;
    private List<OrderPayment> payments;
    private List<Allocation> allocations;
    private List<Refund> refunds;

    LockedOrder(Order order, List<OrderLeg> legs, Supplier<List<OrderPayment>> payments,
                Supplier<List<Allocation>> allocations, Supplier<List<Refund>> refunds) {
        this.order = order;
        this.legs = new ArrayList<>(legs);
        this.paymentLoader = payments;
        this.allocationLoader = allocations;
        this.refundLoader = refunds;
    }

    public Order order() {
        return order;
    }

    public UUID id() {
        return order.getId();
    }

    public List<OrderLeg> legs() {
        return legs;
    }

    public OrderLeg leg(UUID legId) {
        return legs.stream().filter(leg -> leg.getId().equals(legId)).findFirst()
                .orElseThrow(() -> new IllegalStateException("Leg " + legId + " is not part of order " + order.getId()));
    }

    public Optional<OrderLeg> findLeg(UUID legId) {
        return legs.stream().filter(leg -> leg.getId().equals(legId)).findFirst();
    }

    void addLeg(OrderLeg leg) {
        legs.add(leg);
    }

    /** Legs that make up the order now: not dropped and not a failed leg that has been replaced. */
    public List<OrderLeg> currentLegs() {
        return legs.stream().filter(leg -> leg.getState() != LegState.DROPPED && replacementOf(leg).isEmpty()).toList();
    }

    public Optional<OrderLeg> replacementOf(OrderLeg leg) {
        return legs.stream().filter(other -> leg.getId().equals(other.getReplacesLegId())).findFirst();
    }

    public List<OrderPayment> payments() {
        if (payments == null) payments = new ArrayList<>(paymentLoader.get());
        return payments;
    }

    public Optional<OrderPayment> openPayment() {
        return payments().stream().filter(p -> p.getState() == PaymentState.OPEN).findFirst();
    }

    /** The payment that paid the order through the normal path; late payments are refunded on their own. */
    public Optional<OrderPayment> settledPayment() {
        return payments().stream().filter(p -> p.getState() == PaymentState.SUCCEEDED && !p.isLate()).findFirst();
    }

    /**
     * True while an attempt the provider reported as paid is parked for review: the guest's money is held, so the
     * order must neither take another payment nor release its holds until an admin resolves it.
     */
    public boolean hasCapturedPaymentUnderReview() {
        return payments().stream().anyMatch(LockedOrder::capturedUnderReview);
    }

    static boolean capturedUnderReview(OrderPayment payment) {
        return payment.getState() == PaymentState.REVIEW_REQUIRED
                && "00".equals(payment.getResponseCode()) && "00".equals(payment.getTransactionStatus());
    }

    void addPayment(OrderPayment payment) {
        payments().add(payment);
    }

    public List<Allocation> allocations() {
        if (allocations == null) {
            payments();
            allocations = new ArrayList<>(allocationLoader.get());
        }
        return allocations;
    }

    public Optional<Allocation> allocationOf(OrderLeg leg) {
        return allocations().stream().filter(a -> a.getLegId().equals(leg.getId())).findFirst();
    }

    public List<Refund> refunds() {
        if (refunds == null) {
            allocations();
            refunds = new ArrayList<>(refundLoader.get());
        }
        return refunds;
    }

    public void addRefund(Refund refund) {
        refunds().add(refund);
    }
}
