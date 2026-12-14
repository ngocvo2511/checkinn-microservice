package com.example.bookingservice.booking.dto;

import com.example.bookingservice.booking.entity.Booking;
import com.example.bookingservice.booking.service.CancellationDecision;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Read-only answer of {@code GET /api/bookings/{id}/cancellation-preview}: the branch a guest {@code DELETE} would take
 * now. {@code refundAmount} is the amount the cancellation would put in an ADMIN refund request, never a promise of
 * money movement; null when no refund request would be created.
 */
public record CancellationPreview(String bookingId, String outcome, String reasonCode, BigDecimal refundAmount, String currency,
                                  Instant freeCancellationUntil, Instant checkInAt, String policyVersion,
                                  boolean pointsReversal, Instant evaluatedAt) {

    /** Payments are recorded in VND (VNPay vnp_CurrCode and manual refund executions). */
    public static final String CURRENCY = "VND";

    public static CancellationPreview from(Booking booking, CancellationDecision decision) {
        BigDecimal refund = decision.refundAmount();
        String reason = decision.reconciliation() == null ? null : switch (decision.reconciliation()) {
            case PAYMENT -> "PAYMENT_NEEDS_RECONCILIATION";
            case MISSING_INVENTORY_RESERVATION -> "MISSING_INVENTORY_RESERVATION";
        };
        return new CancellationPreview(String.valueOf(booking.getId()), decision.outcome().name(), reason, refund,
                refund == null ? null : CURRENCY, booking.getFreeCancellationUntil(), booking.getCheckInAt(),
                booking.getCancellationPolicyVersion(), decision.cancellable() && reversesPoints(booking), decision.evaluatedAt());
    }

    /** Cancellation queues loyalty reversal unless already reversed; it only matters when points were used or earned. */
    private static boolean reversesPoints(Booking booking) {
        if ("REVERSED".equals(booking.getLoyaltyStatus())) return false;
        return (booking.getUsedPoints() != null && booking.getUsedPoints() > 0)
                || (booking.getEarnedPoints() != null && booking.getEarnedPoints() > 0);
    }
}
