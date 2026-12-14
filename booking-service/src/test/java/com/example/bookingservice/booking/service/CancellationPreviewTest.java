package com.example.bookingservice.booking.service;

import static com.example.bookingservice.contract.TestIds.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.example.bookingservice.booking.dto.CancellationPreview;
import com.example.bookingservice.booking.entity.Booking;
import com.example.bookingservice.booking.enums.BookingMode;
import com.example.bookingservice.booking.enums.BookingStatus;
import com.example.bookingservice.booking.repository.BookingItemRepository;
import com.example.bookingservice.booking.repository.BookingRepository;
import com.example.bookingservice.integration.hotel.HotelAvailabilityClient;
import com.example.bookingservice.integration.hotel.HotelCatalogClient;
import com.example.bookingservice.integration.loyalty.LoyaltyPointsClient;
import com.example.bookingservice.messaging.HotelEventPublisher;
import com.example.bookingservice.payment.entity.Payment;
import com.example.bookingservice.payment.enums.PaymentStatus;
import com.example.bookingservice.payment.refund.RefundRequestService;
import com.example.bookingservice.payment.repository.PaymentRepository;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Phase 8: the cancellation preview and DELETE share one decision. Fixed clock in Asia/Ho_Chi_Minh; check-in is
 * 2027-03-10 14:00 local, so the free-cancellation boundary is exactly 2027-03-09 14:00 local.
 */
class CancellationPreviewTest {
    private static final LocalDate CHECK_IN = LocalDate.of(2027, 3, 10);
    private static final Instant CHECK_IN_AT = CHECK_IN.atTime(14, 0).atZone(CancellationPolicy.ZONE).toInstant();
    private static final Instant DEADLINE = CHECK_IN_AT.minus(Duration.ofHours(24));

    private final BookingRepository bookings = mock(BookingRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final HotelAvailabilityClient availability = mock(HotelAvailabilityClient.class);
    private final HotelEventPublisher events = mock(HotelEventPublisher.class);
    private final RefundRequestService refunds = mock(RefundRequestService.class);

    private BookingService serviceAt(Instant now) {
        return new BookingService(bookings, mock(BookingItemRepository.class), payments, availability, events,
                mock(LoyaltyPointsClient.class), mock(HotelCatalogClient.class),
                new CancellationPolicy(Clock.fixed(now, ZoneOffset.UTC)), refunds, mock(BookingCreationLock.class));
    }

    private Booking booking(boolean paid, Consumer<Booking> change) {
        Booking booking = Booking.builder().id(id("booking-p8")).userId(id("guest-p8")).hotelId(id("hotel-p8"))
                .checkInDate(CHECK_IN).checkOutDate(CHECK_IN.plusDays(1)).holdId(id("hold-p8"))
                .paidAmount(paid ? new BigDecimal("1250000") : BigDecimal.ZERO).totalAmount(new BigDecimal("1250000"))
                .status(paid ? BookingStatus.CONFIRMED : BookingStatus.PENDING).bookingMode(BookingMode.STANDALONE).items(List.of()).build();
        new CancellationPolicy().snapshot(booking, CancellationPolicy.VERSION);
        change.accept(booking);
        when(bookings.findById(booking.getId())).thenReturn(Optional.of(booking));
        when(bookings.findByIdForUpdate(booking.getId())).thenReturn(Optional.of(booking));
        when(bookings.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        Payment payment = Payment.builder().id(id("payment-p8")).bookingId(booking.getId()).amount(new BigDecimal("1250000"))
                .status(paid ? PaymentStatus.COMPLETED : PaymentStatus.ONSITE_PENDING).build();
        when(payments.findFirstByBookingIdOrderByCreatedAtDesc(booking.getId())).thenReturn(Optional.of(payment));
        return booking;
    }

    private CancellationPreview preview(Instant now) {
        return serviceAt(now).previewCancellation(id("booking-p8"));
    }

    @Test void unpaidBeforeCheckInIsCancellableWithoutCharge() {
        booking(false, b -> {});
        var preview = preview(DEADLINE.plus(Duration.ofHours(1)));
        assertThat(preview.outcome()).isEqualTo("CANCELLABLE_NO_CHARGE");
        assertThat(preview.refundAmount()).isNull();
        assertThat(preview.currency()).isNull();
        assertThat(preview.freeCancellationUntil()).isEqualTo(DEADLINE);
        assertThat(preview.checkInAt()).isEqualTo(CHECK_IN_AT);
        assertThat(preview.policyVersion()).isEqualTo(CancellationPolicy.VERSION);
    }

    @Test void paidAtExactlyTheDeadlineIsAFullRefundRequestOfThePaymentAmount() {
        booking(true, b -> {});
        var preview = preview(DEADLINE);
        assertThat(preview.outcome()).isEqualTo("CANCELLABLE_FULL_REFUND_REQUEST");
        assertThat(preview.refundAmount()).isEqualByComparingTo("1250000");
        assertThat(preview.currency()).isEqualTo("VND");
        assertThat(preview.evaluatedAt()).isEqualTo(DEADLINE);
    }

    @Test void paidOneSecondAfterTheDeadlineRequiresReview() {
        booking(true, b -> {});
        var preview = preview(DEADLINE.plusSeconds(1));
        assertThat(preview.outcome()).isEqualTo("REVIEW_REQUIRED");
        assertThat(preview.refundAmount()).isNull();
    }

    @Test void paidWithoutPolicySnapshotRequiresReview() {
        booking(true, b -> b.setCancellationPolicyVersion(null));
        assertThat(preview(DEADLINE.minus(Duration.ofDays(2))).outcome()).isEqualTo("REVIEW_REQUIRED");
    }

    @Test void unpaidAtCheckInTimeRequiresReview() {
        booking(false, b -> {});
        assertThat(preview(CHECK_IN_AT.minusSeconds(1)).outcome()).isEqualTo("CANCELLABLE_NO_CHARGE");
        assertThat(preview(CHECK_IN_AT).outcome()).isEqualTo("REVIEW_REQUIRED");
    }

    @ParameterizedTest
    @EnumSource(value = BookingStatus.class, names = {"CHECKED_IN", "CHECKED_OUT", "NO_SHOW"})
    void stayStatusesAreNotCancellable(BookingStatus status) {
        booking(true, b -> b.setStatus(status));
        assertThat(preview(DEADLINE.minusSeconds(60)).outcome()).isEqualTo("NOT_CANCELLABLE");
        verifyNoInteractions(payments);
    }

    @Test void cancelledBookingIsAlreadyCancelled() {
        booking(true, b -> b.setStatus(BookingStatus.CANCELLED));
        var preview = preview(DEADLINE.minusSeconds(60));
        assertThat(preview.outcome()).isEqualTo("ALREADY_CANCELLED");
        assertThat(preview.refundAmount()).isNull();
    }

    @Test void orderBackedBookingIsOutOfScope() {
        booking(true, b -> b.setBookingMode(BookingMode.ORDER_BACKED));
        assertThat(preview(DEADLINE.minusSeconds(60)).outcome()).isEqualTo("ORDER_BACKED");
    }

    @Test void paidAmountWithoutACompletedPaymentNeedsReconciliation() {
        booking(true, b -> {});
        when(payments.findFirstByBookingIdOrderByCreatedAtDesc(id("booking-p8"))).thenReturn(Optional.of(Payment.builder()
                .id(id("payment-p8")).bookingId(id("booking-p8")).amount(new BigDecimal("1250000")).status(PaymentStatus.PENDING).build()));
        var preview = preview(DEADLINE.minusSeconds(60));
        assertThat(preview.outcome()).isEqualTo("RECONCILIATION_REQUIRED");
        assertThat(preview.reasonCode()).isEqualTo("PAYMENT_NEEDS_RECONCILIATION");
    }

    @Test void missingHoldNeedsReconciliation() {
        booking(true, b -> b.setHoldId(null));
        var preview = preview(DEADLINE.minusSeconds(60));
        assertThat(preview.outcome()).isEqualTo("RECONCILIATION_REQUIRED");
        assertThat(preview.reasonCode()).isEqualTo("MISSING_INVENTORY_RESERVATION");
    }

    @Test void refundAmountComesFromTheAppliedReceiptNotAnUnappliedDuplicate() {
        booking(true, b -> {});
        when(payments.findFirstByBookingIdOrderByCreatedAtDesc(id("booking-p8"))).thenReturn(Optional.of(Payment.builder()
                .id(id("payment-dup")).bookingId(id("booking-p8")).amount(new BigDecimal("999")).status(PaymentStatus.COMPLETED).unapplied(true).build()));
        when(payments.findFirstByBookingIdAndUnappliedFalseOrderByCreatedAtDesc(id("booking-p8"))).thenReturn(Optional.of(Payment.builder()
                .id(id("payment-p8")).bookingId(id("booking-p8")).amount(new BigDecimal("1250000")).status(PaymentStatus.COMPLETED).build()));
        assertThat(preview(DEADLINE.minusSeconds(60)).refundAmount()).isEqualByComparingTo("1250000");
    }

    @Test void pointsReversalIsReportedOnlyWhenPointsWereUsedOrEarned() {
        booking(false, b -> {});
        assertThat(preview(DEADLINE).pointsReversal()).isFalse();
        booking(false, b -> b.setUsedPoints(10L));
        assertThat(preview(DEADLINE).pointsReversal()).isTrue();
        booking(false, b -> { b.setUsedPoints(10L); b.setLoyaltyStatus("REVERSED"); });
        assertThat(preview(DEADLINE).pointsReversal()).isFalse();
    }

    @Test void previewNeverWritesOrCallsAnotherService() {
        booking(true, b -> {});
        preview(DEADLINE);
        verify(bookings, never()).save(any());
        verify(bookings, never()).findByIdForUpdate(any());
        verify(payments, never()).save(any());
        verifyNoInteractions(availability, events, refunds);
    }

    // ------------------------------------------------------------ consistency: preview <-> DELETE
    enum Scenario {
        UNPAID_EARLY(false, b -> {}, DEADLINE.minusSeconds(60)),
        UNPAID_AFTER_CHECK_IN(false, b -> {}, CHECK_IN_AT.plusSeconds(1)),
        PAID_AT_DEADLINE(true, b -> {}, DEADLINE),
        PAID_LATE(true, b -> {}, DEADLINE.plusSeconds(1)),
        PAID_NO_SNAPSHOT(true, b -> b.setCancellationPolicyVersion(null), DEADLINE.minusSeconds(60)),
        PAID_MISSING_HOLD(true, b -> b.setHoldId(null), DEADLINE.minusSeconds(60)),
        CHECKED_IN(true, b -> b.setStatus(BookingStatus.CHECKED_IN), DEADLINE.minusSeconds(60)),
        ORDER_BACKED(true, b -> b.setBookingMode(BookingMode.ORDER_BACKED), DEADLINE.minusSeconds(60)),
        ALREADY_CANCELLED(false, b -> b.setStatus(BookingStatus.CANCELLED), DEADLINE.minusSeconds(60));

        final boolean paid; final Consumer<Booking> change; final Instant now;
        Scenario(boolean paid, Consumer<Booking> change, Instant now) { this.paid = paid; this.change = change; this.now = now; }
    }

    @ParameterizedTest
    @EnumSource(Scenario.class)
    void previewAgreesWithWhatDeleteDoes(Scenario scenario) {
        booking(scenario.paid, scenario.change);
        String outcome = preview(scenario.now).outcome();
        BookingService service = serviceAt(scenario.now);
        switch (outcome) {
            case "CANCELLABLE_NO_CHARGE", "CANCELLABLE_FULL_REFUND_REQUEST", "ALREADY_CANCELLED" -> {
                service.cancelBooking(id("booking-p8"), id("guest-p8"));
                if (outcome.equals("CANCELLABLE_FULL_REFUND_REQUEST"))
                    verify(refunds).request(id("payment-p8"), id("guest-p8"), "BOOKING_CANCELLED_STANDARD_24H");
                else verifyNoInteractions(refunds);
            }
            case "REVIEW_REQUIRED", "RECONCILIATION_REQUIRED", "ORDER_BACKED" ->
                    assertThatThrownBy(() -> service.cancelBooking(id("booking-p8"), id("guest-p8")))
                            .isInstanceOfSatisfying(ResponseStatusException.class,
                                    e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
            case "NOT_CANCELLABLE" ->
                    assertThatThrownBy(() -> service.cancelBooking(id("booking-p8"), id("guest-p8")))
                            .isInstanceOf(IllegalArgumentException.class);
            default -> throw new AssertionError("unexpected outcome " + outcome);
        }
        if (!outcome.startsWith("CANCELLABLE")) verify(events, never()).publishBookingStatus(any());
    }

    @Test void deleteKeepsItsExactConflictMessages() {
        booking(true, b -> {});
        assertThatThrownBy(() -> serviceAt(DEADLINE.plusSeconds(1)).cancelBooking(id("booking-p8"), id("guest-p8")))
                .hasMessageContaining("Cancellation requires review: deadline passed or this booking has no accepted policy snapshot");
        booking(true, b -> b.setHoldId(null));
        assertThatThrownBy(() -> serviceAt(DEADLINE).cancelBooking(id("booking-p8"), id("guest-p8")))
                .hasMessageContaining("Missing inventory reservation; manual reconciliation required");
        booking(true, b -> {});
        when(payments.findFirstByBookingIdOrderByCreatedAtDesc(id("booking-p8"))).thenReturn(Optional.of(Payment.builder()
                .id(id("payment-p8")).bookingId(id("booking-p8")).amount(BigDecimal.TEN).status(PaymentStatus.PENDING).build()));
        assertThatThrownBy(() -> serviceAt(DEADLINE).cancelBooking(id("booking-p8"), id("guest-p8")))
                .hasMessageContaining("Payment needs reconciliation");
        booking(true, b -> b.setStatus(BookingStatus.NO_SHOW));
        assertThatThrownBy(() -> serviceAt(DEADLINE).cancelBooking(id("booking-p8"), id("guest-p8")))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Cannot cancel booking with status: NO_SHOW");
        booking(true, b -> b.setBookingMode(BookingMode.ORDER_BACKED));
        assertThatThrownBy(() -> serviceAt(DEADLINE).cancelBooking(id("booking-p8"), id("guest-p8")))
                .isInstanceOf(OrderBackedBookings.Rejected.class);
    }

    @Test void unpaidCancellationReleasesTheHoldAndCancelsTheOnsitePayment() {
        Booking booking = booking(false, b -> {});
        serviceAt(DEADLINE).cancelBooking(id("booking-p8"), id("guest-p8"));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        verify(availability).cancelReservation(id("hold-p8"));
        verify(payments).save(argThat(p -> p.getStatus() == PaymentStatus.CANCELLED));
    }
}
