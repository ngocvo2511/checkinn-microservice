package com.example.bookingservice.booking.service;

import com.example.bookingservice.booking.entity.Booking;
import com.example.bookingservice.booking.enums.BookingMode;
import com.example.bookingservice.booking.enums.BookingStatus;
import com.example.bookingservice.booking.repository.BookingItemRepository;
import com.example.bookingservice.booking.repository.BookingRepository;
import com.example.bookingservice.integration.hotel.HotelAvailabilityClient;
import com.example.bookingservice.integration.hotel.HotelCatalogClient;
import com.example.bookingservice.integration.loyalty.LoyaltyPointsClient;
import com.example.bookingservice.messaging.HotelEventPublisher;
import com.example.bookingservice.payment.dto.CreatePaymentRequest;
import com.example.bookingservice.payment.enums.PaymentMethod;
import com.example.bookingservice.payment.refund.RefundRequestRepository;
import com.example.bookingservice.payment.refund.RefundRequestService;
import com.example.bookingservice.payment.repository.PaymentRepository;
import com.example.bookingservice.payment.service.PaymentService;
import com.example.bookingservice.payment.service.factory.PaymentCreationPolicyFactory;
import com.example.bookingservice.payment.vnpay.VnPayProperties;
import com.example.bookingservice.validation.ValidationAdvice;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockHttpServletRequest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static com.example.bookingservice.contract.TestIds.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OrderBackedGuardTest {

    private BookingRepository bookings;
    private PaymentRepository payments;
    private HotelAvailabilityClient inventory;
    private LoyaltyPointsClient points;
    private BookingService bookingService;
    private PaymentService paymentService;
    private Booking booking;

    @BeforeEach
    void setUp() {
        bookings = mock(BookingRepository.class);
        payments = mock(PaymentRepository.class);
        inventory = mock(HotelAvailabilityClient.class);
        points = mock(LoyaltyPointsClient.class);
        var refundRequests = mock(RefundRequestService.class);
        var creationLock = mock(BookingCreationLock.class);
        when(creationLock.tryAcquire(any())).thenReturn(true);
        bookingService = new BookingService(bookings, mock(BookingItemRepository.class), payments, inventory,
                mock(HotelEventPublisher.class), points, mock(HotelCatalogClient.class), new CancellationPolicy(),
                refundRequests, creationLock);
        paymentService = new PaymentService(payments, bookings, mock(VnPayProperties.class), mock(BookingService.class),
                mock(HotelEventPublisher.class), mock(PaymentCreationPolicyFactory.class), mock(ApplicationEventPublisher.class),
                refundRequests, java.time.Clock.systemUTC());
        booking = Booking.builder().id(id("booking")).userId(id("owner")).bookingMode(BookingMode.ORDER_BACKED).orderLegId(id("leg"))
                .status(BookingStatus.PENDING).holdId(id("hold")).totalAmount(new BigDecimal("1500000")).paidAmount(BigDecimal.ZERO)
                .checkInDate(LocalDate.now().plusDays(10)).checkOutDate(LocalDate.now().plusDays(12)).items(List.of()).build();
        when(bookings.findByIdForUpdate(id("booking"))).thenReturn(Optional.of(booking));
        when(bookings.findById(id("booking"))).thenReturn(Optional.of(booking));
    }

    @Test
    void standalonePaymentCreationIsRejected() {
        assertThatThrownBy(() -> paymentService.createPayment(CreatePaymentRequest.builder().bookingId(id("booking"))
                .method(PaymentMethod.HOTEL).amount(new BigDecimal("1500000")).build())).isInstanceOf(OrderBackedBookings.Rejected.class);
        assertThatThrownBy(() -> paymentService.initVnPayPayment(id("booking"), "127.0.0.1"))
                .isInstanceOf(OrderBackedBookings.Rejected.class);
        verify(payments, never()).save(any());
    }

    @Test
    void onsitePaymentConfirmationIsRejected() {
        booking.setStatus(BookingStatus.CONFIRMED);
        assertThatThrownBy(() -> paymentService.confirmHotelPayment(id("booking"))).isInstanceOf(OrderBackedBookings.Rejected.class);
        verify(payments, never()).save(any());
    }

    @Test
    void vnPayCallbackIsRejected() {
        when(payments.findBookingIdByVnpayOrderId("txn")).thenReturn(Optional.of(id("booking")));
        assertThatThrownBy(() -> paymentService.processVNPayCallback("txn", "00", "123", null))
                .isInstanceOf(OrderBackedBookings.Rejected.class);
        verify(payments, never()).findByVnpayOrderIdForUpdate(any());
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("0");
    }

    @Test
    void refundRequestIsRejected() {
        var requests = mock(RefundRequestRepository.class);
        var refunds = new RefundRequestService(requests, payments, bookings);
        when(payments.findBookingIdById(id("payment"))).thenReturn(Optional.of(id("booking")));
        assertThatThrownBy(() -> refunds.request(id("payment"), id("owner"), "Changed plans"))
                .isInstanceOf(OrderBackedBookings.Rejected.class);
        assertThatThrownBy(() -> refunds.approve(id("payment"), id("admin"))).isInstanceOf(OrderBackedBookings.Rejected.class);
        verify(requests, never()).save(any());
    }

    @Test
    void guestAndReviewedCancellationAreRejectedAndLeaveTheBookingUnchanged() {
        booking.setStatus(BookingStatus.CONFIRMED);
        booking.setPaidAmount(new BigDecimal("1500000"));
        assertThatThrownBy(() -> bookingService.cancelBooking(id("booking"), id("owner"))).isInstanceOf(OrderBackedBookings.Rejected.class);
        assertThatThrownBy(() -> bookingService.cancelBookingReviewed(id("booking"), id("admin"), "Guest called"))
                .isInstanceOf(OrderBackedBookings.Rejected.class);
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        verifyNoInteractions(inventory);
    }

    @Test
    void rejectionIsA409WithAClearCode() {
        var request = new MockHttpServletRequest("DELETE", "/api/bookings/x");
        var response = new ValidationAdvice().orderBacked(new OrderBackedBookings.Rejected(), request);
        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).containsEntry("code", "ORDER_BACKED_BOOKING").containsEntry("status", 409);
    }

    @Test
    void loyaltyIsNeverQueuedOrSettledForOrderBackedBookings() {
        booking.setStatus(BookingStatus.CONFIRMED);
        bookingService.settleLoyaltyPoints(booking);
        assertThat(booking.getLoyaltyStatus()).isNull();

        booking.setLoyaltyStatus("PENDING");
        booking.setLoyaltyNextAttemptAt(LocalDateTime.now().minusSeconds(1));
        new LoyaltySettlementService(bookings, payments, points).process(id("booking"));
        assertThat(booking.getLoyaltyStatus()).isEqualTo("REVIEW_REQUIRED");
        assertThat(booking.getLoyaltyLastError()).isEqualTo(OrderBackedBookings.CODE);
        verifyNoInteractions(points);
    }

    @Test
    void paidReservationRecoverySkipsOrderBackedBookings() {
        booking.setPaidReservationStatus("V1_PENDING");
        booking.setPaidReservationNextAttemptAt(LocalDateTime.now().minusSeconds(1));
        var reservations = new PaidReservationService(bookings, payments, inventory, mock(HotelEventPublisher.class), mock(BookingService.class), mock(RefundRequestService.class), java.time.Clock.systemUTC());
        assertThat(reservations.process(id("booking"))).isNull();
        assertThat(booking.getPaidReservationStatus()).isEqualTo("V1_REVIEW_REQUIRED");
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING);
        verifyNoInteractions(inventory);
    }

    @Test
    void holdExpiryStillCancelsAnOrderBackedBooking() {
        booking.setHoldExpiresAt(LocalDateTime.now().minusMinutes(1));
        when(bookings.findExpiredHoldIds(any(), any())).thenReturn(List.of(id("booking")));
        new BookingScheduledTask(bookings, payments, mock(HotelEventPublisher.class), java.time.Clock.systemUTC(),
                org.springframework.transaction.support.TransactionOperations.withoutTransaction(), 500).processExpiredPaymentHolds();
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
    }

    @Test
    void standaloneBookingsAreUnaffectedByTheGuard() {
        Booking standalone = Booking.builder().id(id("other")).build();
        OrderBackedBookings.requireStandalone(standalone);
        assertThat(standalone.getBookingMode()).isEqualTo(BookingMode.STANDALONE);
        assertThat(new Booking().getBookingMode()).isEqualTo(BookingMode.STANDALONE);
    }
}
