package com.example.bookingservice.messaging;

import static com.example.bookingservice.contract.TestIds.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.bookingservice.booking.entity.Booking;
import com.example.bookingservice.booking.enums.BookingStatus;
import com.example.bookingservice.booking.repository.BookingRepository;
import com.example.bookingservice.booking.service.BookingService;
import com.example.bookingservice.booking.service.OnsiteReservationService;
import com.example.bookingservice.booking.service.PaidReservationService;
import com.example.bookingservice.integration.hotel.HotelAvailabilityClient;
import com.example.bookingservice.messaging.event.PaymentEvent;
import com.example.bookingservice.payment.dto.PaymentResponse;
import com.example.bookingservice.payment.entity.Payment;
import com.example.bookingservice.payment.enums.PaymentMethod;
import com.example.bookingservice.payment.enums.PaymentStatus;
import com.example.bookingservice.payment.refund.RefundRequestService;
import com.example.bookingservice.payment.repository.PaymentRepository;
import com.example.bookingservice.payment.service.PaymentService;
import com.example.bookingservice.payment.service.factory.PaymentCreationPolicyFactory;
import com.example.bookingservice.payment.vnpay.VnPayProperties;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

/** 18:30 UTC is already 01:30 of the next day in Vietnam. The result may not depend on the zone of the JVM. */
class VietnamEventTimeTest {
    private static final Instant NOW = Instant.parse("2027-01-01T18:30:00Z");
    private static final LocalDateTime VIETNAM = LocalDateTime.of(2027, 1, 2, 1, 30);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private final BookingRepository bookings = mock(BookingRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final HotelEventPublisher events = mock(HotelEventPublisher.class);
    private final BookingService bookingService = mock(BookingService.class);
    private final RefundRequestService refunds = mock(RefundRequestService.class);
    private final HotelAvailabilityClient inventory = mock(HotelAvailabilityClient.class);
    private final PaymentService paymentService = new PaymentService(payments, bookings, mock(VnPayProperties.class), bookingService,
            events, mock(PaymentCreationPolicyFactory.class), mock(ApplicationEventPublisher.class), refunds, clock);
    private Booking booking;

    @BeforeEach void setUp() {
        booking = Booking.builder().id(id("booking")).hotelId(id("hotel")).userId(id("user")).holdId(id("hold"))
                .status(BookingStatus.PENDING_PAYMENT).paidAmount(BigDecimal.ZERO).totalAmount(BigDecimal.TEN)
                .checkInDate(LocalDate.of(2027, 3, 1)).checkOutDate(LocalDate.of(2027, 3, 2)).items(List.of()).build();
        when(bookings.findByIdForUpdate(id("booking"))).thenReturn(Optional.of(booking));
        when(payments.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    private Payment payment(PaymentMethod method, PaymentStatus status) {
        return Payment.builder().id(id("payment")).bookingId(id("booking")).method(method).status(status)
                .amount(BigDecimal.TEN).vnpayOrderId("order").build();
    }

    private PaymentEvent completed() {
        var event = ArgumentCaptor.forClass(PaymentEvent.class);
        verify(events).publishPaymentCompleted(event.capture());
        return event.getValue();
    }

    private static String json(PaymentResponse response) throws Exception {
        return Jackson2ObjectMapperBuilder.json().timeZone("Asia/Ho_Chi_Minh").simpleDateFormat("yyyy-MM-dd")
                .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build().writeValueAsString(response);
    }

    @Test void vnPayReceiptIsStoredAsBeforeAndLeavesInVietnamTime() throws Exception {
        var payment = payment(PaymentMethod.VNPAY, PaymentStatus.PENDING);
        when(payments.findBookingIdByVnpayOrderId("order")).thenReturn(Optional.of(id("booking")));
        when(payments.findByVnpayOrderIdForUpdate("order")).thenReturn(Optional.of(payment));

        PaymentResponse response = paymentService.processVNPayCallback("order", "00", "123456789", NOW);

        assertThat(payment.getPaidAt()).as("payments.paid_at").isEqualTo(LocalDateTime.ofInstant(NOW, ZoneId.systemDefault()));
        assertThat(completed().getEventAt()).isEqualTo(VIETNAM);
        assertThat(completed().getPaidAt()).isEqualTo(VIETNAM);
        assertThat(response.getPaidAt().toInstant()).isEqualTo(NOW);
        assertThat(json(response)).contains("\"paidAt\":\"2027-01-02T01:30:00+07:00\"");
    }

    @Test void hotelReceiptLeavesInVietnamTime() {
        when(payments.findFirstByBookingIdAndStatusOrderByCreatedAtDesc(id("booking"), PaymentStatus.ONSITE_PENDING))
                .thenReturn(Optional.of(payment(PaymentMethod.HOTEL, PaymentStatus.ONSITE_PENDING)));

        PaymentResponse response = paymentService.confirmHotelPayment(id("booking"));

        assertThat(completed().getEventAt()).isEqualTo(VIETNAM);
        assertThat(completed().getPaidAt()).isEqualTo(VIETNAM);
        assertThat(response.getPaidAt()).hasToString("2027-01-02T01:30+07:00");
    }

    @Test void unpaidPaymentHasNoPaidTime() throws Exception {
        when(payments.findFirstByBookingIdOrderByCreatedAtDesc(id("booking")))
                .thenReturn(Optional.of(payment(PaymentMethod.VNPAY, PaymentStatus.PENDING)));
        assertThat(json(paymentService.getPaymentByBookingId(id("booking")))).contains("\"paidAt\":null");
    }

    @Test void paidReservationEventIsInVietnamTime() {
        booking.setPaidAmount(BigDecimal.TEN);
        booking.setPaidReservationStatus("V1_PENDING");
        booking.setPaidReservationPaymentId(id("payment"));
        booking.setPaidReservationNextAttemptAt(LocalDateTime.now().minusSeconds(1));
        var payment = payment(PaymentMethod.VNPAY, PaymentStatus.COMPLETED);
        payment.setPaidAt(LocalDateTime.now());
        when(payments.findById(id("payment"))).thenReturn(Optional.of(payment));

        var event = new PaidReservationService(bookings, payments, inventory, events, bookingService, refunds, clock).process(id("booking"));

        assertThat(event.getEventAt()).isEqualTo(VIETNAM);
        assertThat(event.getBookingStatus()).isEqualTo("CONFIRMED");
    }

    @Test void onsiteReservationEventIsInVietnamTime() {
        booking.setOnsiteReservationStatus("V1_PENDING");
        booking.setOnsiteNextAttemptAt(LocalDateTime.now().minusSeconds(1));
        when(payments.findFirstByBookingIdOrderByCreatedAtDesc(id("booking")))
                .thenReturn(Optional.of(payment(PaymentMethod.HOTEL, PaymentStatus.ONSITE_PENDING)));

        var event = new OnsiteReservationService(bookings, payments, inventory, events, clock).process(id("booking"));

        assertThat(event.getEventAt()).isEqualTo(VIETNAM);
        assertThat(event.getBookingStatus()).isEqualTo("CONFIRMED");
    }

    @Test void orderLegPaymentEventsAreInVietnamTime() {
        assertThat(OrderLegPayments.completed(booking, NOW).getEventAt()).isEqualTo(VIETNAM);
        assertThat(OrderLegPayments.completed(booking, NOW).getPaidAt()).isEqualTo(VIETNAM);
        assertThat(OrderLegPayments.refunded(booking, BigDecimal.TEN, NOW).getEventAt()).isEqualTo(VIETNAM);
    }
}
