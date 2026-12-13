package com.example.bookingservice.payment.refund;

import static com.example.bookingservice.contract.UuidContract.*;
import java.util.UUID;
import com.example.bookingservice.booking.enums.BookingStatus;
import com.example.bookingservice.booking.repository.BookingRepository;
import com.example.bookingservice.payment.entity.Payment;
import com.example.bookingservice.payment.enums.PaymentStatus;
import com.example.bookingservice.payment.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;

@Service
@RequiredArgsConstructor
public class RefundRequestService {
    public static final String SYSTEM_ACTOR_NAME = "SYSTEM_PAYMENT_RECONCILIATION";
    /** requested_by is a UUID column, so the system actor is a fixed name-based UUID admins can filter on. */
    public static final UUID SYSTEM_ACTOR = UUID.nameUUIDFromBytes(SYSTEM_ACTOR_NAME.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    private final RefundRequestRepository requests;
    private final PaymentRepository payments;
    private final BookingRepository bookings;

    @Transactional
    public RefundRequest request(UUID paymentId, UUID actorId, String reason) {
        if (reason == null || reason.isBlank() || reason.length() > 1000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Refund reason must contain 1 to 1000 characters");
        }
        Payment payment = lockPayment(paymentId);
        requireCompleted(payment);
        return requests.findByPaymentId(paymentId).orElseGet(() -> {
            RefundRequest request = new RefundRequest();
            request.setPaymentId(paymentId); request.setBookingId(payment.getBookingId()); request.setAmount(payment.getAmount());
            request.setReason(reason.strip()); request.setRequestedBy(actorId); request.setRequestedAt(Instant.now());
            request.setStatus(RefundRequest.Status.REQUESTED);
            return requests.save(request);
        });
    }

    /**
     * Opens the refund request for VNPay money that cannot be applied to its booking. Unlike {@link #request}, the
     * booking's paidAmount need not include the payment: unapplied money is deliberately kept out of it.
     */
    @Transactional
    public RefundRequest requestBySystem(UUID paymentId, String reasonCode) {
        if (reasonCode == null || !reasonCode.matches("[A-Z][A-Z0-9_]{0,63}")) {
            throw new IllegalArgumentException("System refund reason must be a code");
        }
        UUID bookingId = payments.findBookingIdById(paymentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment not found"));
        var booking = bookings.findByIdForUpdate(bookingId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Booking not found"));
        com.example.bookingservice.booking.service.OrderBackedBookings.requireStandalone(booking);
        Payment payment = payments.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment not found"));
        requireCompleted(payment);
        return requests.findByPaymentId(paymentId).orElseGet(() -> {
            RefundRequest request = new RefundRequest();
            request.setPaymentId(paymentId); request.setBookingId(payment.getBookingId()); request.setAmount(payment.getAmount());
            request.setReason(SYSTEM_ACTOR_NAME + ": " + reasonCode); request.setRequestedBy(SYSTEM_ACTOR);
            request.setRequestedAt(Instant.now()); request.setStatus(RefundRequest.Status.REQUESTED);
            return requests.save(request);
        });
    }

    public static boolean isSystemRequest(RefundRequest request) {
        return request != null && SYSTEM_ACTOR.equals(request.getRequestedBy());
    }

    public RefundRequest get(UUID paymentId) {
        return requests.findByPaymentId(paymentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Refund request not found"));
    }

    @Transactional
    public RefundRequest approve(UUID paymentId, UUID administratorId) {
        if (administratorId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Approval actor is required");
        }
        Payment payment = lockPayment(paymentId);
        requireCompleted(payment);
        var booking = bookings.findByIdForUpdate(payment.getBookingId()).orElseThrow();
        if (!payment.isUnapplied() && booking.getStatus() != BookingStatus.CANCELLED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cancel the reservation through the reviewed workflow before approving refund");
        }
        RefundRequest request = get(paymentId);
        validateRequestIdentity(request, payment);
        if (request.getStatus() == RefundRequest.Status.APPROVED_PENDING_EXECUTION) return request;
        if (request.getStatus() != RefundRequest.Status.REQUESTED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Refund request state requires reconciliation");
        }
        request.setApprovedBy(administratorId); request.setApprovedAt(Instant.now());
        request.setStatus(RefundRequest.Status.APPROVED_PENDING_EXECUTION);
        return requests.save(request); // approval is not provider settlement; paidAmount stays unchanged
    }

    /** Shared REST/RPC execution precondition; caller retains the booking/payment locks. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void validateExecution(UUID paymentId) {
        Payment payment = lockPayment(paymentId);
        requireCompleted(payment);
        var booking = bookings.findByIdForUpdate(payment.getBookingId()).orElseThrow();
        if (!payment.isUnapplied() && booking.getStatus() != BookingStatus.CANCELLED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Refund requires a cancelled reservation");
        }
        RefundRequest request = get(paymentId);
        validateRequestIdentity(request, payment);
        if (request.getStatus() != RefundRequest.Status.APPROVED_PENDING_EXECUTION
                || request.getApprovedBy() == null
                || request.getApprovedAt() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Audited ADMIN approval is required before execution");
        }
    }

    @Transactional
    public RefundRequest reject(UUID paymentId, String actor) {
        lockPayment(paymentId);
        var r=get(paymentId);
        if(r.getStatus()==RefundRequest.Status.REJECTED) return r;
        if(r.getStatus()!=RefundRequest.Status.REQUESTED)
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Only requested refunds may be rejected");
        r.setStatus(RefundRequest.Status.REJECTED);
        r.setApprovedBy(required(actor));r.setApprovedAt(Instant.now());
        return requests.save(r);
    }

    private void validateRequestIdentity(RefundRequest request, Payment payment) {
        if (!payment.getId().equals(request.getPaymentId())
                || !payment.getBookingId().equals(request.getBookingId())
                || request.getAmount() == null || request.getAmount().compareTo(payment.getAmount()) != 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Refund request identity or amount requires reconciliation");
        }
    }

    private Payment lockPayment(UUID paymentId) {
        UUID bookingId = payments.findBookingIdById(paymentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment not found"));
        var booking = bookings.findByIdForUpdate(bookingId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Booking not found"));
        com.example.bookingservice.booking.service.OrderBackedBookings.requireStandalone(booking);
        var payment = payments.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment not found"));
        // Unapplied money never entered paidAmount, so neither the ledger check nor a cancelled booking applies to it.
        if (payment.getAmount() == null || (!payment.isUnapplied() && (booking.getPaidAmount() == null
                || booking.getPaidAmount().compareTo(payment.getAmount()) < 0))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Received payment amount requires reconciliation");
        }
        return payment;
    }
    private void requireCompleted(Payment payment) {
        if (payment.getStatus() != PaymentStatus.COMPLETED || payment.getAmount() == null || payment.getAmount().signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only a completed positive payment can be refunded");
        }
    }
}
