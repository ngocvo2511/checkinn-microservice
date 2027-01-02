package com.example.bookingservice.payment.service;
import static com.example.bookingservice.contract.TestIds.*;

import com.example.bookingservice.booking.entity.Booking;
import com.example.bookingservice.booking.enums.BookingStatus;
import com.example.bookingservice.booking.repository.BookingRepository;
import com.example.bookingservice.booking.service.BookingService;
import com.example.bookingservice.messaging.HotelEventPublisher;
import com.example.bookingservice.payment.dto.CreatePaymentRequest;
import com.example.bookingservice.payment.entity.Payment;
import com.example.bookingservice.payment.enums.PaymentMethod;
import com.example.bookingservice.payment.enums.PaymentStatus;
import com.example.bookingservice.payment.repository.PaymentRepository;
import com.example.bookingservice.payment.service.factory.HotelPaymentCreationPolicy;
import com.example.bookingservice.payment.service.factory.PaymentCreationPolicyFactory;
import com.example.bookingservice.payment.service.factory.VnPayPaymentCreationPolicy;
import com.example.bookingservice.payment.vnpay.VnPayProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentServiceTest {
    @Test void confirmedOnsitePaymentChoiceReplaysWithoutAnotherHoldOrPayment() {
        var booking = Booking.builder().id(id("booking-1")).status(BookingStatus.CONFIRMED).paidAmount(BigDecimal.ZERO)
                .onsiteReservationStatus("V1_CONFIRMED").totalAmount(BigDecimal.TEN).build();
        var payment = Payment.builder().id(id("payment-1")).bookingId(id("booking-1")).method(PaymentMethod.HOTEL)
                .status(PaymentStatus.ONSITE_PENDING).amount(BigDecimal.TEN).build();
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        when(paymentRepository.findFirstByBookingIdOrderByCreatedAtDesc(id("booking-1"))).thenReturn(Optional.of(payment));
        assertThat(paymentService.createPayment(CreatePaymentRequest.builder().bookingId(id("booking-1"))
                .method(PaymentMethod.HOTEL).amount(BigDecimal.TEN).build()).getId()).isEqualTo(id("payment-1"));
        verify(paymentRepository, never()).save(any()); verifyNoInventoryOrLoyalty();
    }
    private void verifyNoInventoryOrLoyalty() {
        verify(bookingService, never()).ensureActiveHold(any());
        verify(bookingService, never()).confirmBookingHold(any());
        verify(bookingService, never()).settleLoyaltyPoints(any());
    }

    @Test void onsiteReceiptCannotClaimMoneyWhileInventoryIsUnknown() {
        var booking = Booking.builder().id(id("booking-1")).status(BookingStatus.PENDING_PAYMENT).paidAmount(BigDecimal.ZERO)
                .onsiteReservationStatus("V1_PENDING").totalAmount(BigDecimal.TEN).build();
        var payment = Payment.builder().id(id("payment-1")).method(PaymentMethod.HOTEL).status(PaymentStatus.ONSITE_PENDING).amount(BigDecimal.TEN).build();
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        when(paymentRepository.findFirstByBookingIdAndStatusOrderByCreatedAtDesc(id("booking-1"), PaymentStatus.ONSITE_PENDING)).thenReturn(Optional.of(payment));
        assertThatThrownBy(() -> paymentService.confirmHotelPayment(id("booking-1")))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.ONSITE_PENDING);
        verify(paymentRepository, never()).save(any()); verifyNoInventoryOrLoyalty();
    }

    private PaymentRepository paymentRepository;
    private BookingRepository bookingRepository;
    private BookingService bookingService;
    private HotelEventPublisher eventPublisher;
    private VnPayProperties vnPayProperties;
    private PaymentCreationPolicyFactory paymentCreationPolicyFactory;
    private PaymentService paymentService;
    private com.example.bookingservice.payment.refund.RefundRequestService refundRequests;

    @BeforeEach
    void setUp() {
        paymentRepository = mock(PaymentRepository.class);
        bookingRepository = mock(BookingRepository.class);
        bookingService = mock(BookingService.class);
        eventPublisher = mock(HotelEventPublisher.class);
        vnPayProperties = mock(VnPayProperties.class);
        paymentCreationPolicyFactory = mock(PaymentCreationPolicyFactory.class);
        refundRequests = mock(com.example.bookingservice.payment.refund.RefundRequestService.class);

        paymentService = new PaymentService(
                paymentRepository,
                bookingRepository,
                vnPayProperties,
                bookingService,
                eventPublisher,
                paymentCreationPolicyFactory,
                mock(org.springframework.context.ApplicationEventPublisher.class),
                refundRequests,
                java.time.Clock.systemUTC()
        );
    }

    @Test
    void createPaymentCreatesHotelPaymentOnly() {
        Booking booking = Booking.builder()
                .id(id("booking-1"))
                .status(BookingStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(1_000_000))
                .build();
        CreatePaymentRequest request = CreatePaymentRequest.builder()
                .bookingId(id("booking-1"))
                .amount(BigDecimal.valueOf(1_000_000))
                .method(PaymentMethod.HOTEL)
                .build();

        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        when(paymentRepository.findFirstByBookingIdOrderByCreatedAtDesc(id("booking-1"))).thenReturn(Optional.empty());
        when(bookingService.ensureActiveHold(id("booking-1"))).thenReturn(booking);
        when(paymentCreationPolicyFactory.getPolicy(PaymentMethod.HOTEL)).thenReturn(new HotelPaymentCreationPolicy());
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(invocation -> {
            Payment payment = invocation.getArgument(0);
            payment.setId(id("payment-1"));
            return payment;
        });

        var response = paymentService.createPayment(request);

        assertThat(response.getMethod()).isEqualTo(PaymentMethod.HOTEL);
        assertThat(response.getStatus()).isEqualTo(PaymentStatus.ONSITE_PENDING);
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
    }

    @Test
    void createPaymentRejectsVnPayBecauseVnPayUsesInitFlow() {
        CreatePaymentRequest request = CreatePaymentRequest.builder()
                .bookingId(id("booking-1"))
                .amount(BigDecimal.valueOf(1_000_000))
                .method(PaymentMethod.VNPAY)
                .build();

        assertThatThrownBy(() -> paymentService.createPayment(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("initVnPayPayment");

        verify(bookingRepository, never()).findById(any());
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void initVnPayPaymentCreatesPaymentThroughPolicyFactory() {
        Booking booking = Booking.builder()
                .id(id("booking-1"))
                .status(BookingStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(1_000_000))
                .build();

        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        when(paymentRepository.findFirstByBookingIdOrderByCreatedAtDesc(id("booking-1"))).thenReturn(Optional.empty());
        when(bookingService.ensureActiveHold(id("booking-1"))).thenReturn(booking);
        when(paymentCreationPolicyFactory.getPolicy(PaymentMethod.VNPAY)).thenReturn(new VnPayPaymentCreationPolicy());
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(invocation -> {
            Payment payment = invocation.getArgument(0);
            // Must be present at the first INSERT because the column is immutable.
            assertThat(payment.getVnpayCreateDate()).matches("[0-9]{14}");
            if (payment.getId() == null) {
                payment.setId(id("payment-1"));
            }
            return payment;
        });
        when(vnPayProperties.getVersion()).thenReturn("2.1.0");
        when(vnPayProperties.getTmnCode()).thenReturn("TEST");
        when(vnPayProperties.getReturnUrl()).thenReturn("http://localhost/vnpay/return");
        when(vnPayProperties.getPayUrl()).thenReturn("http://sandbox.vnpayment.vn/paymentv2/vpcpay.html");
        when(vnPayProperties.getHashSecret()).thenReturn("secret");

        var response = paymentService.initVnPayPayment(id("booking-1"), "127.0.0.1");

        assertThat(response.getOrderId()).isEqualTo(wire("payment-1"));
        assertThat(response.getRedirectUrl()).contains("vnp_TxnRef="+wire("payment-1"));
        var saved = org.mockito.ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepository, times(2)).save(saved.capture());
        assertThat(response.getRedirectUrl()).contains("vnp_CreateDate=" + saved.getValue().getVnpayCreateDate());
        var originalDate = java.time.LocalDateTime.parse(saved.getValue().getVnpayCreateDate(),
                java.time.format.DateTimeFormatter.ofPattern("uuuuMMddHHmmss"));
        assertThat(originalDate).isCloseTo(java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")),
                org.assertj.core.api.Assertions.within(5, java.time.temporal.ChronoUnit.SECONDS));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        verify(paymentCreationPolicyFactory).getPolicy(PaymentMethod.VNPAY);
    }

    @Test
    void processVNPayCallbackReturnsExistingPaymentOnSuccessfulReplay() {
        Booking booking = Booking.builder()
                .id(id("booking-1"))
                .userId(id("user-1"))
                .hotelId(id("hotel-1"))
                .hotelName("Tripto Hotel")
                .checkInDate(LocalDate.now().plusDays(1))
                .checkOutDate(LocalDate.now().plusDays(2))
                .adults(2)
                .children(0)
                .status(BookingStatus.PENDING_PAYMENT)
                .totalAmount(BigDecimal.valueOf(1_000_000))
                .paidAmount(BigDecimal.ZERO)
                .contactName("Test User")
                .contactEmail("test@example.com")
                .contactPhone("0900000000")
                .holdId(id("hold-1"))
                .build();

        Payment payment = Payment.builder()
                .id(id("payment-1"))
                .bookingId(id("booking-1"))
                .amount(BigDecimal.valueOf(1_000_000))
                .method(PaymentMethod.VNPAY)
                .status(PaymentStatus.PENDING)
                .vnpayOrderId("payment-1")
                .build();

        when(paymentRepository.findBookingIdByVnpayOrderId("payment-1")).thenReturn(Optional.of(id("booking-1")));
        when(paymentRepository.findByVnpayOrderIdForUpdate("payment-1")).thenReturn(Optional.of(payment));
        when(paymentRepository.findByVnpayTransactionNo("vnpay-txn-1")).thenReturn(Optional.empty());
        when(paymentRepository.save(any(Payment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));

        paymentService.processVNPayCallback("payment-1", "00", "vnpay-txn-1");
        var replayResponse = paymentService.processVNPayCallback("payment-1", "00", "vnpay-txn-1");

        assertThat(replayResponse.getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        assertThat(replayResponse.getVnpayResponseCode()).isEqualTo("00");

        assertThat(booking.getPaidAmount()).isEqualByComparingTo("1000000");
        assertThat(booking.getPaidReservationStatus()).isEqualTo("V1_PENDING");
        assertThat(booking.getPaidReservationPaymentId()).isEqualTo(id("payment-1"));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        verify(bookingService, never()).confirmBookingHold(any());
        verify(eventPublisher, times(1)).publishPaymentCompleted(any());
        verify(eventPublisher, never()).publishBookingStatus(any());
        verify(bookingService, never()).settleLoyaltyPoints(any());
    }

    @Test
    void clientAmountCannotChangeBookingPaymentAmount() {
        Booking booking = Booking.builder().id(id("booking-1")).status(BookingStatus.PENDING)
                .totalAmount(new BigDecimal("1000000")).build();
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        when(bookingService.ensureActiveHold(id("booking-1"))).thenReturn(booking);
        when(paymentCreationPolicyFactory.getPolicy(PaymentMethod.HOTEL)).thenReturn(new HotelPaymentCreationPolicy());
        when(paymentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        CreatePaymentRequest request = CreatePaymentRequest.builder().bookingId(id("booking-1"))
                .amount(BigDecimal.ONE).method(PaymentMethod.HOTEL).build();

        assertThatThrownBy(() -> paymentService.createPayment(request)).isInstanceOf(IllegalArgumentException.class);
        verify(bookingService, never()).ensureActiveHold(any());
        verify(paymentRepository, never()).save(any());
    }

    @Test void onsiteReceiptReplayRetriesOnlyLoyaltyWithoutRepeatingPaymentOrEvents() {
        Booking booking = Booking.builder().id(id("booking-1")).status(BookingStatus.CONFIRMED).build();
        Payment payment = Payment.builder().id(id("payment-1")).bookingId(id("booking-1"))
                .method(PaymentMethod.HOTEL).status(PaymentStatus.COMPLETED).build();
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        when(paymentRepository.findFirstByBookingIdOrderByCreatedAtDesc(id("booking-1"))).thenReturn(Optional.of(payment));
        assertThat(paymentService.confirmHotelPayment(id("booking-1")).getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        verify(bookingService).settleLoyaltyPoints(booking);
        verify(bookingService, never()).confirmBookingHold(any());
        org.mockito.Mockito.verifyNoInteractions(eventPublisher);
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void refundCannotClaimMoneyWasReturnedWithoutProviderConfirmation() {
        Booking booking = Booking.builder().id(id("booking-1")).userId(id("user-1")).hotelId(id("hotel-1"))
                .checkInDate(LocalDate.now().plusDays(2)).checkOutDate(LocalDate.now().plusDays(3))
                .status(BookingStatus.CONFIRMED).paidAmount(new BigDecimal("1000000")).build();
        Payment payment = Payment.builder().id(id("payment-1")).bookingId(id("booking-1"))
                .method(PaymentMethod.VNPAY).amount(new BigDecimal("1000000")).status(PaymentStatus.COMPLETED).build();
        when(paymentRepository.findById(id("payment-1"))).thenReturn(Optional.of(payment));
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        when(paymentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        assertThatThrownBy(() -> paymentService.refundPayment(id("payment-1")))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode().value()).isEqualTo(503));
        verify(refundRequests).validateExecution(id("payment-1"));
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("1000000");
        verify(paymentRepository, never()).save(any());
        verify(eventPublisher, never()).publishPaymentRefunded(any());
    }

    @Test void refundCannotBypassApprovalGuardThroughPaymentService() {
        org.mockito.Mockito.doThrow(new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT, "Approval required"))
                .when(refundRequests).validateExecution(id("payment-1"));
        assertThatThrownBy(() -> paymentService.refundPayment(id("payment-1")))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode().value()).isEqualTo(409));
        org.mockito.Mockito.verifyNoInteractions(paymentRepository, bookingRepository, eventPublisher, bookingService);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.NullAndEmptySource
    @org.junit.jupiter.params.provider.ValueSource(strings = "2026-02-28T17:01:00Z")
    void callbackQueuesReservationWithoutClaimingInventorySuccess(String signedTime) {
        Booking booking = Booking.builder().id(id("booking-1")).userId(id("user-1"))
                .status(BookingStatus.PENDING_PAYMENT).paidAmount(BigDecimal.ZERO).totalAmount(new BigDecimal("1000000"))
                .checkInDate(LocalDate.now().plusDays(2)).checkOutDate(LocalDate.now().plusDays(3)).build();
        Payment payment = Payment.builder().id(id("payment-1")).bookingId(id("booking-1")).method(PaymentMethod.VNPAY)
                .status(PaymentStatus.PENDING).amount(new BigDecimal("1000000")).vnpayOrderId("payment-1").build();
        when(paymentRepository.findBookingIdByVnpayOrderId("payment-1")).thenReturn(Optional.of(id("booking-1")));
        when(paymentRepository.findByVnpayOrderIdForUpdate("payment-1")).thenReturn(Optional.of(payment));
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        when(paymentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var transactionAt = signedTime == null || signedTime.isEmpty() ? null : java.time.Instant.parse(signedTime);
        paymentService.processVNPayCallback("payment-1", "00", "123456789", transactionAt);
        assertThat(payment.getTransactionOccurredAt()).isEqualTo(transactionAt);
        var snapshot = org.mockito.ArgumentCaptor.forClass(com.example.bookingservice.messaging.event.PaymentEvent.class);
        verify(eventPublisher).publishPaymentCompleted(snapshot.capture());
        assertThat(snapshot.getValue().getTransactionAt()).isEqualTo(transactionAt);
        paymentService.processVNPayCallback("payment-1", "00", "123456789", transactionAt);
        verify(eventPublisher, times(1)).publishPaymentCompleted(any());
        if (transactionAt != null) {
            assertThatThrownBy(() -> paymentService.processVNPayCallback("payment-1", "00", "123456789", transactionAt.plusSeconds(1)))
                    .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            assertThat(payment.getTransactionOccurredAt()).isEqualTo(transactionAt);
        }
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("1000000");
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        verify(eventPublisher, never()).publishBookingStatus(any());
        verify(bookingService, never()).settleLoyaltyPoints(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"0", "-1", "10000000000", "1.000001"})
    void unsupportedProviderAmountIsRejectedWithoutRoundingOrOverflow(String amount) {
        var booking = Booking.builder().id(id("booking-1")).status(BookingStatus.PENDING)
                .paidAmount(BigDecimal.ZERO).totalAmount(new BigDecimal(amount)).build();
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        assertThatThrownBy(() -> paymentService.initVnPayPayment(id("booking-1"), "127.0.0.1"))
                .isInstanceOf(IllegalArgumentException.class);
        verify(bookingService, never()).ensureActiveHold(any());
        verify(paymentRepository, never()).save(any());
    }
    @Test void legacyOnsiteAmountMismatchCannotInventReceivedMoney() {
        var booking = Booking.builder().id(id("booking-1")).status(BookingStatus.PENDING_PAYMENT)
                .paidAmount(BigDecimal.ZERO).totalAmount(new BigDecimal("1000000")).build();
        var payment = Payment.builder().id(id("payment-1")).status(PaymentStatus.ONSITE_PENDING).amount(BigDecimal.ONE).build();
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        when(paymentRepository.findFirstByBookingIdAndStatusOrderByCreatedAtDesc(id("booking-1"), PaymentStatus.ONSITE_PENDING)).thenReturn(Optional.of(payment));
        assertThatThrownBy(() -> paymentService.confirmHotelPayment(id("booking-1")))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("0");
        verify(paymentRepository, never()).save(any());
    }
    @Test void lateFailedCallbackDoesNotReopenCancelledBooking() {
        var booking = Booking.builder().id(id("booking-1")).status(BookingStatus.CANCELLED)
                .paidAmount(BigDecimal.ZERO).totalAmount(new BigDecimal("1000000")).build();
        var payment = Payment.builder().id(id("payment-1")).bookingId(id("booking-1")).method(PaymentMethod.VNPAY)
                .status(PaymentStatus.PENDING).amount(new BigDecimal("1000000")).build();
        when(paymentRepository.findBookingIdByVnpayOrderId("payment-1")).thenReturn(Optional.of(id("booking-1")));
        when(paymentRepository.findByVnpayOrderIdForUpdate("payment-1")).thenReturn(Optional.of(payment));
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        when(paymentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        paymentService.processVNPayCallback("payment-1", "24", "0");
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.FAILED);
        verify(bookingRepository, never()).save(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"0", "1000000"})
    void lateSuccessRecordsCancelledPaymentOnceWithoutReopeningReservation(String received) {
        var booking = Booking.builder().id(id("booking-1")).status(BookingStatus.CANCELLED)
                .paidAmount(new BigDecimal(received)).totalAmount(new BigDecimal("1000000"))
                .checkInDate(LocalDate.now().plusDays(2)).checkOutDate(LocalDate.now().plusDays(3)).build();
        var payment = Payment.builder().id(id("payment-1")).bookingId(id("booking-1")).method(PaymentMethod.VNPAY)
                .status(PaymentStatus.CANCELLED).amount(new BigDecimal("1000000")).build();
        when(paymentRepository.findBookingIdByVnpayOrderId("payment-1")).thenReturn(Optional.of(id("booking-1")));
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        when(paymentRepository.findByVnpayOrderIdForUpdate("payment-1")).thenReturn(Optional.of(payment));
        when(paymentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        paymentService.processVNPayCallback("payment-1", "00", "123456789");
        paymentService.processVNPayCallback("payment-1", "00", "123456789");

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        assertThat(booking.getPaidAmount()).isEqualByComparingTo(new BigDecimal(received).add(payment.getAmount()));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        verify(bookingService, never()).confirmBookingHold(any());
        verify(eventPublisher, times(1)).publishPaymentCompleted(any());
        verify(eventPublisher, never()).publishBookingStatus(any());
        verify(bookingService, never()).settleLoyaltyPoints(any());
        verify(paymentRepository, never()).findByVnpayOrderId(any());
        verify(refundRequests, times(1)).requestBySystem(id("payment-1"), "BOOKING_CANCELLED");
        assertThat(booking.getPaidReservationStatus()).isEqualTo("V1_REFUND_PENDING");
        assertThat(booking.getPaidReservationPaymentId()).isEqualTo(id("payment-1"));
    }
    @Test void latePaymentKeepsAnEarlierReceiptsReleaseInProgress() {
        var booking = Booking.builder().id(id("booking-1")).status(BookingStatus.CANCELLED).paidAmount(new BigDecimal("1000000"))
                .totalAmount(new BigDecimal("1000000")).paidReservationStatus("V1_PENDING").paidReservationPaymentId(id("payment-0"))
                .checkInDate(LocalDate.now().plusDays(2)).checkOutDate(LocalDate.now().plusDays(3)).build();
        var payment = vnPayAttempt("payment-1", PaymentStatus.CANCELLED);
        stubCallback(booking, payment);
        paymentService.processVNPayCallback("payment-1", "00", "123456789");
        verify(refundRequests, times(1)).requestBySystem(id("payment-1"), "BOOKING_CANCELLED");
        assertThat(booking.getPaidReservationStatus()).isEqualTo("V1_PENDING");
        assertThat(booking.getPaidReservationPaymentId()).isEqualTo(id("payment-0"));
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("2000000");
    }
    @Test void providerReceiptHasNoRemoteReservationEffectsBeforeCommit() {
        var booking=Booking.builder().id(id("booking-1")).status(BookingStatus.PENDING_PAYMENT).paidAmount(BigDecimal.ZERO)
            .totalAmount(new BigDecimal("1000000")).holdId(id("hold-1")).checkInDate(LocalDate.now().plusDays(2))
            .checkOutDate(LocalDate.now().plusDays(3)).items(java.util.List.of()).build();
        var payment=Payment.builder().id(id("payment-1")).bookingId(id("booking-1")).method(PaymentMethod.VNPAY)
            .status(PaymentStatus.PENDING).amount(new BigDecimal("1000000")).build();
        when(paymentRepository.findBookingIdByVnpayOrderId("payment-1")).thenReturn(Optional.of(id("booking-1")));
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        when(paymentRepository.findByVnpayOrderIdForUpdate("payment-1")).thenReturn(Optional.of(payment));
        when(paymentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            paymentService.processVNPayCallback("payment-1","00","123456789");
            assertThat(payment.getStatus()).isEqualTo(PaymentStatus.COMPLETED);
            assertThat(booking.getPaidAmount()).isEqualByComparingTo("1000000");
            assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
            assertThat(booking.getPaidReservationStatus()).isEqualTo("V1_PENDING");
            org.mockito.Mockito.verifyNoInteractions(bookingService);
            // Producer is a transactional outbox enqueue; no broker or inventory I/O here.
            verify(eventPublisher,times(1)).publishPaymentCompleted(any());
            org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCommit());
            verify(eventPublisher,times(1)).publishPaymentCompleted(any());
        } finally {org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();}
    }


    private static final java.time.ZoneId VNPAY_ZONE = java.time.ZoneId.of("Asia/Ho_Chi_Minh");
    private static final java.time.format.DateTimeFormatter VNPAY_DATE = java.time.format.DateTimeFormatter.ofPattern("uuuuMMddHHmmss");

    private Booking payableBooking(java.time.LocalDateTime holdExpiresAt) {
        return Booking.builder().id(id("booking-1")).status(BookingStatus.PENDING).paidAmount(BigDecimal.ZERO)
                .totalAmount(new BigDecimal("1000000")).holdId(id("hold-1")).holdExpiresAt(holdExpiresAt)
                .checkInDate(LocalDate.now().plusDays(2)).checkOutDate(LocalDate.now().plusDays(3)).build();
    }
    private Payment vnPayAttempt(String alias, PaymentStatus status) {
        return Payment.builder().id(id(alias)).bookingId(id("booking-1")).method(PaymentMethod.VNPAY).status(status)
                .amount(new BigDecimal("1000000")).vnpayOrderId(alias).build();
    }
    private void stubNewAttempt(Booking booking, Payment latest) {
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        when(paymentRepository.findFirstByBookingIdOrderByCreatedAtDesc(id("booking-1"))).thenReturn(Optional.ofNullable(latest));
        when(bookingService.ensureActiveHold(id("booking-1"))).thenReturn(booking);
        when(paymentCreationPolicyFactory.getPolicy(PaymentMethod.VNPAY)).thenReturn(new VnPayPaymentCreationPolicy());
        when(paymentCreationPolicyFactory.getPolicy(PaymentMethod.HOTEL)).thenReturn(new HotelPaymentCreationPolicy());
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(invocation -> {
            Payment payment = invocation.getArgument(0);
            if (payment.getId() == null) payment.setId(id("payment-new"));
            return payment;
        });
        when(vnPayProperties.getVersion()).thenReturn("2.1.0");
        when(vnPayProperties.getTmnCode()).thenReturn("TEST");
        when(vnPayProperties.getReturnUrl()).thenReturn("http://localhost/vnpay/return");
        when(vnPayProperties.getPayUrl()).thenReturn("http://sandbox.vnpayment.vn/paymentv2/vpcpay.html");
        when(vnPayProperties.getHashSecret()).thenReturn("secret");
        when(vnPayProperties.getMinRemainingHold()).thenReturn(java.time.Duration.ofMinutes(3));
    }
    private void stubCallback(Booking booking, Payment payment) {
        when(paymentRepository.findBookingIdByVnpayOrderId(payment.getVnpayOrderId())).thenReturn(Optional.of(id("booking-1")));
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        when(paymentRepository.findByVnpayOrderIdForUpdate(payment.getVnpayOrderId())).thenReturn(Optional.of(payment));
        when(paymentRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(bookingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }
    private static java.time.LocalDateTime signedExpiry(String redirectUrl) {
        var matcher = java.util.regex.Pattern.compile("vnp_ExpireDate=([0-9]{14})").matcher(redirectUrl);
        assertThat(matcher.find()).isTrue();
        return java.time.LocalDateTime.parse(matcher.group(1), VNPAY_DATE);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"6,5", "10,9", "14,13", "20,15"})
    void vnPayExpiryEndsOneMinuteBeforeTheHoldAndNeverAfterFifteenMinutes(int holdMinutesLeft, int expectedWindowMinutes) {
        var booking = payableBooking(java.time.LocalDateTime.now().plusMinutes(holdMinutesLeft));
        stubNewAttempt(booking, null);

        var response = paymentService.initVnPayPayment(id("booking-1"), "127.0.0.1");

        assertThat(signedExpiry(response.getRedirectUrl())).isCloseTo(
                java.time.LocalDateTime.now(VNPAY_ZONE).plusMinutes(expectedWindowMinutes),
                org.assertj.core.api.Assertions.within(5, java.time.temporal.ChronoUnit.SECONDS));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {-1, 0, 2})
    void tooLittleHoldLeftCreatesNoPaymentAndChangesNothing(int holdMinutesLeft) {
        var booking = payableBooking(java.time.LocalDateTime.now().plusMinutes(holdMinutesLeft).plusSeconds(30));
        var abandoned = vnPayAttempt("payment-old", PaymentStatus.PENDING);
        stubNewAttempt(booking, abandoned);

        assertThatThrownBy(() -> paymentService.initVnPayPayment(id("booking-1"), "127.0.0.1"))
                .isInstanceOf(HoldTooShortException.class)
                .satisfies(error -> assertThat(((HoldTooShortException) error).getStatusCode().value()).isEqualTo(409));

        verify(paymentRepository, never()).save(any());
        verify(bookingRepository, never()).save(any());
        verify(bookingService, never()).ensureActiveHold(any());
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING);
        assertThat(abandoned.getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(abandoned.getReplacedBy()).isNull();
    }

    @Test void configuredMinimumHoldIsHonoured() {
        var booking = payableBooking(java.time.LocalDateTime.now().plusMinutes(4));
        stubNewAttempt(booking, null);
        when(vnPayProperties.getMinRemainingHold()).thenReturn(java.time.Duration.ofMinutes(5));
        assertThatThrownBy(() -> paymentService.initVnPayPayment(id("booking-1"), "127.0.0.1")).isInstanceOf(HoldTooShortException.class);
        verify(paymentRepository, never()).save(any());
    }

    @Test void abandonedVnPayAttemptIsReplacedByANewVnPayAttempt() {
        var booking = payableBooking(java.time.LocalDateTime.now().plusMinutes(10));
        booking.setStatus(BookingStatus.PENDING_PAYMENT);
        var abandoned = vnPayAttempt("payment-old", PaymentStatus.PENDING);
        stubNewAttempt(booking, abandoned);

        var response = paymentService.initVnPayPayment(id("booking-1"), "127.0.0.1");

        assertThat(response.getOrderId()).isEqualTo(wire("payment-new"));
        assertThat(abandoned.getStatus()).isEqualTo(PaymentStatus.CANCELLED);
        assertThat(abandoned.getReplacedBy()).isEqualTo(id("payment-new"));
        verify(paymentRepository).save(abandoned);
        var lockOrder = org.mockito.Mockito.inOrder(bookingRepository, paymentRepository);
        lockOrder.verify(bookingRepository).findByIdForUpdate(id("booking-1"));
        lockOrder.verify(paymentRepository).save(abandoned);
    }

    @Test void abandonedVnPayAttemptIsReplacedByPayAtHotel() {
        var booking = payableBooking(java.time.LocalDateTime.now().plusMinutes(10));
        booking.setStatus(BookingStatus.PENDING_PAYMENT);
        var abandoned = vnPayAttempt("payment-old", PaymentStatus.PENDING);
        stubNewAttempt(booking, abandoned);

        var response = paymentService.createPayment(CreatePaymentRequest.builder().bookingId(id("booking-1"))
                .method(PaymentMethod.HOTEL).amount(new BigDecimal("1000000")).build());

        assertThat(response.getId()).isEqualTo(id("payment-new"));
        assertThat(response.getStatus()).isEqualTo(PaymentStatus.ONSITE_PENDING);
        assertThat(abandoned.getStatus()).isEqualTo(PaymentStatus.CANCELLED);
        assertThat(abandoned.getReplacedBy()).isEqualTo(id("payment-new"));
    }

    @Test void pendingPayAtHotelStillBlocksSwitchingToVnPay() {
        var booking = payableBooking(java.time.LocalDateTime.now().plusMinutes(10));
        var onsite = Payment.builder().id(id("payment-old")).bookingId(id("booking-1")).method(PaymentMethod.HOTEL)
                .status(PaymentStatus.ONSITE_PENDING).amount(new BigDecimal("1000000")).build();
        stubNewAttempt(booking, onsite);

        assertThatThrownBy(() -> paymentService.initVnPayPayment(id("booking-1"), "127.0.0.1")).isInstanceOf(IllegalArgumentException.class);
        assertThat(onsite.getStatus()).isEqualTo(PaymentStatus.ONSITE_PENDING);
        verify(paymentRepository, never()).save(any());
    }

    @Test void replacedAttemptPaidAfterTheNewAttemptOpensItsOwnRefundAndCountsOnce() {
        var booking = payableBooking(java.time.LocalDateTime.now().plusMinutes(10));
        booking.setStatus(BookingStatus.PENDING_PAYMENT);
        booking.setPaidAmount(new BigDecimal("1000000"));
        booking.setPaidReservationStatus("V1_PENDING");
        booking.setPaidReservationPaymentId(id("payment-new"));
        var replaced = vnPayAttempt("payment-old", PaymentStatus.CANCELLED);
        replaced.setReplacedBy(id("payment-new"));
        stubCallback(booking, replaced);

        var first = paymentService.handleVnPayCallback("payment-old", "00", "222222222", null);
        var replay = paymentService.handleVnPayCallback("payment-old", "00", "222222222", null);

        assertThat(first.replay()).isFalse();
        assertThat(replay.replay()).isTrue();
        assertThat(replaced.getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        verify(refundRequests, times(1)).requestBySystem(id("payment-old"), "REPLACED_ATTEMPT");
        assertThat(replaced.isUnapplied()).isTrue();
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("1000000");
        assertThat(booking.getPaidReservationStatus()).isEqualTo("V1_PENDING");
        assertThat(booking.getPaidReservationPaymentId()).isEqualTo(id("payment-new"));
        verify(eventPublisher, times(1)).publishPaymentCompleted(any());
    }

    @Test void replacedAttemptPaidFirstIsParkedAndTheNewAttemptStaysPayable() {
        var booking = payableBooking(java.time.LocalDateTime.now().plusMinutes(10));
        booking.setStatus(BookingStatus.PENDING_PAYMENT);
        var replaced = vnPayAttempt("payment-old", PaymentStatus.CANCELLED);
        replaced.setReplacedBy(id("payment-new"));
        stubCallback(booking, replaced);
        var replacement = vnPayAttempt("payment-new", PaymentStatus.PENDING);
        when(paymentRepository.findBookingIdByVnpayOrderId("payment-new")).thenReturn(Optional.of(id("booking-1")));
        when(paymentRepository.findByVnpayOrderIdForUpdate("payment-new")).thenReturn(Optional.of(replacement));

        paymentService.processVNPayCallback("payment-old", "00", "222222222");

        assertThat(replaced.getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        assertThat(replaced.isUnapplied()).isTrue();
        verify(refundRequests, times(1)).requestBySystem(id("payment-old"), "REPLACED_ATTEMPT");
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("0");
        assertThat(booking.getPaidReservationStatus()).isNull();

        paymentService.processVNPayCallback("payment-new", "00", "333333333");

        assertThat(replacement.isUnapplied()).isFalse();
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("1000000");
        assertThat(booking.getPaidReservationStatus()).isEqualTo("V1_PENDING");
        assertThat(booking.getPaidReservationPaymentId()).isEqualTo(id("payment-new"));
        verify(refundRequests, never()).requestBySystem(org.mockito.ArgumentMatchers.eq(id("payment-new")), any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"V1_REVIEW_REQUIRED", "V1_PENDING"})
    void latePaymentOnACancelledBookingKeepsAnOpenReservationState(String state) {
        var booking = payableBooking(null);
        booking.setStatus(BookingStatus.CANCELLED);
        booking.setPaidReservationStatus(state);
        booking.setPaidReservationLastError("INVENTORY_RECONCILIATION_REQUIRED");
        var payment = vnPayAttempt("payment-1", PaymentStatus.CANCELLED);
        stubCallback(booking, payment);
        paymentService.processVNPayCallback("payment-1", "00", "123456789");
        verify(refundRequests, times(1)).requestBySystem(id("payment-1"), "BOOKING_CANCELLED");
        assertThat(booking.getPaidReservationStatus()).isEqualTo(state);
        assertThat(booking.getPaidReservationLastError()).isEqualTo("INVENTORY_RECONCILIATION_REQUIRED");
        assertThat(payment.isUnapplied()).isFalse();
    }

    @Test void latePaymentAfterAReleaseMarksRefundPending() {
        var booking = payableBooking(null);
        booking.setStatus(BookingStatus.CANCELLED);
        booking.setPaidReservationStatus("V1_RELEASED");
        stubCallback(booking, vnPayAttempt("payment-1", PaymentStatus.CANCELLED));
        paymentService.processVNPayCallback("payment-1", "00", "123456789");
        assertThat(booking.getPaidReservationStatus()).isEqualTo("V1_REFUND_PENDING");
    }

    @Test void attemptReplacedByPayAtHotelIsRefundedWithoutTouchingTheOnsiteReservation() {
        var booking = payableBooking(java.time.LocalDateTime.now().plusMinutes(10));
        booking.setStatus(BookingStatus.CONFIRMED);
        booking.setOnsiteReservationStatus("V1_CONFIRMED");
        var replaced = vnPayAttempt("payment-old", PaymentStatus.CANCELLED);
        replaced.setReplacedBy(id("payment-new"));
        stubCallback(booking, replaced);

        paymentService.processVNPayCallback("payment-old", "00", "222222222");

        verify(refundRequests, times(1)).requestBySystem(id("payment-old"), "REPLACED_ATTEMPT");
        assertThat(replaced.isUnapplied()).isTrue();
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("0");
        assertThat(booking.getPaidReservationStatus()).isNull();
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test void failedCallbackForAReplacedAttemptLeavesTheNewAttemptsBookingState() {
        var booking = payableBooking(java.time.LocalDateTime.now().plusMinutes(10));
        booking.setStatus(BookingStatus.PENDING_PAYMENT);
        var replaced = vnPayAttempt("payment-old", PaymentStatus.CANCELLED);
        replaced.setReplacedBy(id("payment-new"));
        stubCallback(booking, replaced);

        paymentService.processVNPayCallback("payment-old", "24", "0");

        assertThat(replaced.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        verify(bookingRepository, never()).save(any());
    }

    @Test void secondPaidAttemptIsUnappliedAndCountedOnce() {
        var booking = payableBooking(null);
        booking.setStatus(BookingStatus.CONFIRMED);
        booking.setPaidAmount(new BigDecimal("1000000"));
        booking.setPaidReservationStatus("V1_CONFIRMED");
        var second = vnPayAttempt("payment-2", PaymentStatus.PENDING);
        stubCallback(booking, second);
        paymentService.processVNPayCallback("payment-2", "00", "444444444");
        paymentService.processVNPayCallback("payment-2", "00", "444444444");
        assertThat(second.isUnapplied()).isTrue();
        verify(refundRequests, times(1)).requestBySystem(id("payment-2"), "ALREADY_PAID_BY_ANOTHER_PAYMENT");
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("1000000");
        assertThat(booking.getPaidReservationStatus()).isEqualTo("V1_CONFIRMED");
    }
}
