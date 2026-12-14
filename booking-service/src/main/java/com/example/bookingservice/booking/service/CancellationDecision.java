package com.example.bookingservice.booking.service;

import com.example.bookingservice.booking.entity.Booking;
import com.example.bookingservice.booking.enums.BookingStatus;
import com.example.bookingservice.payment.entity.Payment;
import com.example.bookingservice.payment.enums.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.function.Supplier;

/**
 * The pure part of a guest cancellation: which branch {@code DELETE /api/bookings/{id}} takes for this booking and
 * payment, without writing or calling another service. The cancellation itself and the preview route share it, so a
 * preview that says "cancellable" is the same decision the cancellation makes on the same data.
 */
public record CancellationDecision(Outcome outcome, Reconciliation reconciliation, Payment payment, boolean paid,
                                   Instant evaluatedAt) {

    public enum Outcome {
        CANCELLABLE_NO_CHARGE, CANCELLABLE_FULL_REFUND_REQUEST, REVIEW_REQUIRED, NOT_CANCELLABLE,
        ALREADY_CANCELLED, RECONCILIATION_REQUIRED, ORDER_BACKED
    }

    /** Why a cancellation needs manual reconciliation; null for every other outcome. */
    public enum Reconciliation { PAYMENT, MISSING_INVENTORY_RESERVATION }

    public boolean cancellable() {
        return outcome == Outcome.CANCELLABLE_NO_CHARGE || outcome == Outcome.CANCELLABLE_FULL_REFUND_REQUEST;
    }

    /** Amount a cancellation would request back: the applied payment's amount, as RefundRequestService records it. */
    public BigDecimal refundAmount() {
        return outcome == Outcome.CANCELLABLE_FULL_REFUND_REQUEST && payment != null ? payment.getAmount() : null;
    }

    /**
     * @param paymentLookup the latest applied payment, consulted only when the booking's status allows cancellation
     * @param reviewed      ADMIN reviewed workflow: the deadline does not apply, every other rule does
     */
    static CancellationDecision decide(Booking booking, Supplier<Payment> paymentLookup, boolean reviewed,
                                       CancellationPolicy policy, Instant now) {
        if (booking.isOrderBacked()) return of(Outcome.ORDER_BACKED, null, null, false, now);
        if (booking.getStatus() == BookingStatus.CANCELLED) return of(Outcome.ALREADY_CANCELLED, null, null, false, now);
        if (booking.getStatus() == BookingStatus.CHECKED_IN || booking.getStatus() == BookingStatus.CHECKED_OUT
                || booking.getStatus() == BookingStatus.NO_SHOW) {
            return of(Outcome.NOT_CANCELLABLE, null, null, false, now);
        }
        Payment payment = paymentLookup.get();
        boolean paid = (booking.getPaidAmount() != null && booking.getPaidAmount().signum() > 0)
                || (payment != null && payment.getStatus() == PaymentStatus.COMPLETED);
        if (!reviewed && ((paid && !policy.freeCancellationAllowed(booking))
                || (!paid && !policy.beforeCheckIn(booking)))) {
            return of(Outcome.REVIEW_REQUIRED, null, payment, paid, now);
        }
        if (paid && (payment == null || payment.getStatus() != PaymentStatus.COMPLETED)) {
            return of(Outcome.RECONCILIATION_REQUIRED, Reconciliation.PAYMENT, payment, true, now);
        }
        if (booking.getHoldId() == null && (paid || booking.getStatus() == BookingStatus.CONFIRMED)) {
            return of(Outcome.RECONCILIATION_REQUIRED, Reconciliation.MISSING_INVENTORY_RESERVATION, payment, paid, now);
        }
        return of(paid ? Outcome.CANCELLABLE_FULL_REFUND_REQUEST : Outcome.CANCELLABLE_NO_CHARGE, null, payment, paid, now);
    }

    private static CancellationDecision of(Outcome outcome, Reconciliation reconciliation, Payment payment, boolean paid, Instant now) {
        return new CancellationDecision(outcome, reconciliation, payment, paid, now);
    }
}
