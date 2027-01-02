package com.example.bookingservice.payment.controller;

import static com.example.bookingservice.contract.TestIds.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.example.bookingservice.booking.entity.Booking;
import com.example.bookingservice.booking.enums.BookingStatus;
import com.example.bookingservice.booking.repository.BookingRepository;
import com.example.bookingservice.booking.service.BookingService;
import com.example.bookingservice.messaging.HotelEventPublisher;
import com.example.bookingservice.payment.entity.Payment;
import com.example.bookingservice.payment.enums.PaymentMethod;
import com.example.bookingservice.payment.enums.PaymentStatus;
import com.example.bookingservice.payment.refund.RefundRequestService;
import com.example.bookingservice.payment.repository.PaymentRepository;
import com.example.bookingservice.payment.service.PaymentService;
import com.example.bookingservice.payment.service.factory.PaymentCreationPolicyFactory;
import com.example.bookingservice.payment.vnpay.VnPayCallbackHandler;
import com.example.bookingservice.payment.vnpay.VnPayProperties;
import com.example.bookingservice.payment.vnpay.VnPayUtil;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class PaymentControllerTest {
    private static final String SECRET = "test-hash-secret";
    private static final String TMN = "TESTTMN";

    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final BookingRepository bookings = mock(BookingRepository.class);
    private final HotelEventPublisher events = mock(HotelEventPublisher.class);
    private final RefundRequestService refunds = mock(RefundRequestService.class);
    private Booking booking;
    private Payment payment;
    private MockMvc mvc;

    @BeforeEach void setUp() {
        var properties = new VnPayProperties();
        properties.setHashSecret(SECRET);
        properties.setTmnCode(TMN);
        var service = new PaymentService(payments, bookings, properties, mock(BookingService.class), events,
                mock(PaymentCreationPolicyFactory.class), mock(org.springframework.context.ApplicationEventPublisher.class), refunds, java.time.Clock.systemUTC());
        var handler = new VnPayCallbackHandler(service, properties, payments);
        mvc = MockMvcBuilders.standaloneSetup(new PaymentController(service, handler))
                .setControllerAdvice(new com.example.bookingservice.validation.ValidationAdvice(),
                        new com.example.bookingservice.api.ApiErrorBodyAdvice())
                .build();

        booking = Booking.builder().id(id("booking-1")).status(BookingStatus.PENDING_PAYMENT).paidAmount(BigDecimal.ZERO)
                .totalAmount(new BigDecimal("1000000")).holdId(id("hold-1"))
                .checkInDate(LocalDate.now().plusDays(2)).checkOutDate(LocalDate.now().plusDays(3)).build();
        payment = Payment.builder().id(id("payment-1")).bookingId(id("booking-1")).method(PaymentMethod.VNPAY)
                .status(PaymentStatus.PENDING).amount(new BigDecimal("1000000")).vnpayOrderId("order-1").build();
        when(payments.findByVnpayOrderId("order-1")).thenReturn(Optional.of(payment));
        when(payments.findBookingIdByVnpayOrderId("order-1")).thenReturn(Optional.of(id("booking-1")));
        when(payments.findByVnpayOrderIdForUpdate("order-1")).thenReturn(Optional.of(payment));
        when(payments.findByVnpayTransactionNo(any())).thenReturn(Optional.empty());
        when(payments.save(any())).thenAnswer(call -> call.getArgument(0));
        when(bookings.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        when(bookings.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    private static Map<String, String> callback(String orderId, String amount) {
        Map<String, String> query = new HashMap<>();
        query.put("vnp_TmnCode", TMN);
        query.put("vnp_TxnRef", orderId);
        query.put("vnp_Amount", amount);
        query.put("vnp_ResponseCode", "00");
        query.put("vnp_TransactionStatus", "00");
        query.put("vnp_TransactionNo", "14000001");
        query.put("vnp_PayDate", "20261212101500");
        query.put("vnp_BankCode", "NCB");
        return query;
    }

    private static MockHttpServletRequestBuilder signed(String path, Map<String, String> query) {
        var request = get(path);
        query.forEach(request::param);
        return request.param("vnp_SecureHash", VnPayUtil.hmacSHA512(SECRET, VnPayUtil.buildQuery(query)));
    }

    @Test void validIpnAppliesThePaymentWithoutTheBrowserReturn() throws Exception {
        mvc.perform(signed("/api/payments/vnpay/ipn", callback("order-1", "100000000")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.RspCode").value("00"));
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        assertThat(payment.getTransactionOccurredAt()).isEqualTo(java.time.Instant.parse("2026-12-12T03:15:00Z"));
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("1000000");
        assertThat(booking.getPaidReservationStatus()).isEqualTo("V1_PENDING");
    }

    @Test void replayedIpnAnswersAlreadyConfirmed() throws Exception {
        var query = callback("order-1", "100000000");
        mvc.perform(signed("/api/payments/vnpay/ipn", query)).andExpect(jsonPath("$.RspCode").value("00"));
        mvc.perform(signed("/api/payments/vnpay/ipn", query))
                .andExpect(status().isOk()).andExpect(jsonPath("$.RspCode").value("02"));
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("1000000");
        verify(events, times(1)).publishPaymentCompleted(any());
    }

    @Test void badSignatureAnswers97AndChangesNothing() throws Exception {
        var request = get("/api/payments/vnpay/ipn");
        callback("order-1", "100000000").forEach(request::param);
        mvc.perform(request.param("vnp_SecureHash", "00".repeat(64)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.RspCode").value("97"));
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.PENDING);
        verifyNoInteractions(bookings, events, refunds);
        verify(payments, never()).save(any());
    }

    @Test void wrongAmountAnswers04AndChangesNothing() throws Exception {
        mvc.perform(signed("/api/payments/vnpay/ipn", callback("order-1", "100")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.RspCode").value("04"));
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.PENDING);
        verify(payments, never()).save(any());
    }

    @Test void unknownOrderAnswers01() throws Exception {
        mvc.perform(signed("/api/payments/vnpay/ipn", callback("order-unknown", "100000000")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.RspCode").value("01"));
        verify(payments, never()).save(any());
    }

    @Test void failureWhileApplyingAnswers99WithoutLeakingDetail() throws Exception {
        when(payments.findByVnpayTransactionNo("14000001")).thenReturn(Optional.of(
                Payment.builder().id(id("payment-2")).build()));
        mvc.perform(signed("/api/payments/vnpay/ipn", callback("order-1", "100000000")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.RspCode").value("99"))
                .andExpect(jsonPath("$.Message").value("Unknown error"));
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.PENDING);
    }

    @Test void ipnFollowedByReturnAddsTheAmountOnce() throws Exception {
        var query = callback("order-1", "100000000");
        mvc.perform(signed("/api/payments/vnpay/ipn", query)).andExpect(jsonPath("$.RspCode").value("00"));
        mvc.perform(signed("/api/payments/vnpay/return", query))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("1000000");
        verify(events, times(1)).publishPaymentCompleted(any());
    }

    @Test void returnKeepsItsErrorContract() throws Exception {
        var request = get("/api/payments/vnpay/return");
        callback("order-1", "100000000").forEach(request::param);
        mvc.perform(request.param("vnp_SecureHash", "bad"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(signed("/api/payments/vnpay/return", callback("order-unknown", "100000000")))
                .andExpect(status().isNotFound());
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.PENDING);
    }

    @Test void holdTooShortHasItsOwnErrorCode() throws Exception {
        var service = mock(PaymentService.class);
        when(service.initVnPayPayment(any(), any())).thenThrow(new com.example.bookingservice.payment.service.HoldTooShortException());
        var controller = MockMvcBuilders.standaloneSetup(new PaymentController(service, mock(VnPayCallbackHandler.class)))
                .setControllerAdvice(new com.example.bookingservice.validation.ValidationAdvice(),
                        new com.example.bookingservice.api.ApiErrorBodyAdvice())
                .build();
        controller.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/payments/vnpay/create")
                        .param("bookingId", wire("booking-1")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HOLD_TOO_SHORT"));
    }
}
