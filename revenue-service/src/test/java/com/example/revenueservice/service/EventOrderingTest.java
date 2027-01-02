package com.example.revenueservice.service;
import static com.example.revenueservice.contract.TestIds.*;

import com.example.revenueservice.entity.*;
import com.example.revenueservice.messaging.event.*;
import com.example.revenueservice.repository.*;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class EventOrderingTest {
    final PaymentRecordRepository payments=mock(PaymentRecordRepository.class);
    final BookingStatusRecordRepository bookings=mock(BookingStatusRecordRepository.class);
    final EventIngestionService service=new EventIngestionService(payments,bookings,mock(org.springframework.jdbc.core.JdbcTemplate.class),new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules(),new CashTransactionWriter(mock(org.springframework.jdbc.core.JdbcTemplate.class)));
    final LocalDateTime time=LocalDateTime.of(2027,1,1,12,0);
    final String booking=UUID.randomUUID().toString(), hotel=UUID.randomUUID().toString(), customer=UUID.randomUUID().toString();
    BookingStatusEvent status(String state,LocalDateTime at) {
        return new BookingStatusEvent(booking,hotel,null,LocalDate.of(2027,1,10),LocalDate.of(2027,1,11),1,1,state,at,null,null);
    }
    PaymentEvent payment(String state,LocalDateTime at) {
        return new PaymentEvent(booking,customer,hotel,null,null,null,null,null,null,
                LocalDate.of(2027,1,10),LocalDate.of(2027,1,11),1,1,1,BigDecimal.TEN,state,"VNPAY",time,at,null,null,null,null,null);
    }
    AtomicReference<BookingStatusRecord> bookingState() {
        var state=new AtomicReference<BookingStatusRecord>();
        when(bookings.findByBookingId(id(booking))).thenAnswer(i->Optional.ofNullable(state.get()));
        when(bookings.save(any())).thenAnswer(i->{ state.set(i.getArgument(0));return state.get(); });
        return state;
    }
    @Test void delayedBookingEventCannotResurrectCancelledReservation() {
        var state=bookingState();
        service.saveBookingStatusEvent(status("CANCELLED",time.plusMinutes(1)));
        service.saveBookingStatusEvent(status("CONFIRMED",time));
        assertThat(state.get().getBookingStatus()).isEqualTo("CANCELLED");
        verify(bookings,times(1)).save(any());
    }
    @Test void exactDuplicateDoesNotRewriteProjection() {
        bookingState();var event=status("CONFIRMED",time);
        service.saveBookingStatusEvent(event);service.saveBookingStatusEvent(event);
        verify(bookings,times(1)).save(any());
    }
    @Test void timestampMissingDoesNotInventSourceOrder() {
        bookingState();service.saveBookingStatusEvent(status("CONFIRMED",null));
        verify(bookings,never()).save(any());
    }
    @Test void equalTimestampWithDifferentStateDoesNotChooseArrivalOrder() {
        var state=bookingState();service.saveBookingStatusEvent(status("CANCELLED",time));
        service.saveBookingStatusEvent(status("CONFIRMED",time));
        assertThat(state.get().getBookingStatus()).isEqualTo("CANCELLED");
        verify(bookings,times(1)).save(any());
    }
    @Test void delayedPaymentCannotReplaceNewerRefundProjection() {
        var state=new AtomicReference<PaymentRecord>();
        when(payments.findByBookingId(id(booking))).thenAnswer(i->Optional.ofNullable(state.get()));
        when(payments.save(any())).thenAnswer(i->{state.set(i.getArgument(0));return state.get();});
        service.savePaymentEvent(payment("REFUNDED",time.plusMinutes(1)));
        service.savePaymentEvent(payment("COMPLETED",time));
        assertThat(state.get().getPaymentStatus()).isEqualTo("REFUNDED");
        verify(payments,times(1)).save(any());
    }
    @Test void newerValidBookingEventStillApplies() {
        var state=bookingState();service.saveBookingStatusEvent(status("CONFIRMED",time));
        service.saveBookingStatusEvent(status("CHECKED_IN",time.plusMinutes(1)));
        assertThat(state.get().getBookingStatus()).isEqualTo("CHECKED_IN");
        verify(bookings,times(2)).save(any());
    }
    @Test void sourceVersionWinsEvenWhenProducerClockMovesBackwards() {
        var state=bookingState();
        var a=status("CONFIRMED",time.plusMinutes(1));var b=status("CANCELLED",time);
        service.saveBookingStatusEvent(new BookingStatusEvent(a.bookingId(),a.hotelId(),a.roomTypeId(),a.checkInDate(),a.checkOutDate(),a.nights(),a.rooms(),a.bookingStatus(),a.eventAt(),1L,UUID.randomUUID()));
        service.saveBookingStatusEvent(new BookingStatusEvent(b.bookingId(),b.hotelId(),b.roomTypeId(),b.checkInDate(),b.checkOutDate(),b.nights(),b.rooms(),b.bookingStatus(),b.eventAt(),2L,UUID.randomUUID()));
        assertThat(state.get().getBookingStatus()).isEqualTo("CANCELLED");
        assertThat(state.get().getEventVersion()).isEqualTo(2L);
    }
    @Test void legacyEventCannotOverwriteVersionedProjection() {
        var state=bookingState();var a=status("CANCELLED",time);
        service.saveBookingStatusEvent(new BookingStatusEvent(a.bookingId(),a.hotelId(),a.roomTypeId(),a.checkInDate(),a.checkOutDate(),a.nights(),a.rooms(),a.bookingStatus(),a.eventAt(),1L,UUID.randomUUID()));
        service.saveBookingStatusEvent(status("CONFIRMED",time.plusDays(1)));
        assertThat(state.get().getBookingStatus()).isEqualTo("CANCELLED");
        verify(bookings,times(1)).save(any());
    }
    BookingStatusEvent versioned(String state,LocalDateTime at,long version) {
        var e=status(state,at);
        return new BookingStatusEvent(e.bookingId(),e.hotelId(),e.roomTypeId(),e.checkInDate(),e.checkOutDate(),e.nights(),e.rooms(),e.bookingStatus(),e.eventAt(),version,UUID.randomUUID());
    }
    // Before the time-zone fix part of the events carried UTC, 7 hours behind Vietnam time. A booking can be between the two.
    @Test void bookingInFlightAcrossTheTimeZoneFixKeepsItsVersionOrder() {
        var state=bookingState();var vietnam=LocalDateTime.of(2027,1,2,1,30);
        service.saveBookingStatusEvent(versioned("PENDING",vietnam.minusHours(7),1));
        service.saveBookingStatusEvent(versioned("CONFIRMED",vietnam,2));
        assertThat(state.get().getBookingStatus()).isEqualTo("CONFIRMED");
        // The other way round: the row already holds Vietnam time and an older UTC event is delivered with a newer version.
        service.saveBookingStatusEvent(versioned("CHECKED_IN",vietnam.minusHours(7).plusMinutes(1),3));
        assertThat(state.get().getBookingStatus()).isEqualTo("CHECKED_IN");
        service.saveBookingStatusEvent(versioned("CANCELLED",vietnam.plusHours(7),2));
        assertThat(state.get().getBookingStatus()).isEqualTo("CHECKED_IN");
    }
    @Test void paymentInFlightAcrossTheTimeZoneFixKeepsTheVietnamDay() throws Exception {
        var jdbc=mock(org.springframework.jdbc.core.JdbcTemplate.class);var cash=mock(CashTransactionWriter.class);
        when(cash.record(any())).thenReturn(CashTransactionWriter.Outcome.RECORDED);
        var json=new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules();
        var service=new EventIngestionService(payments,bookings,jdbc,json,cash);
        var state=new AtomicReference<PaymentRecord>();
        when(payments.findByBookingId(id(booking))).thenAnswer(i->Optional.ofNullable(state.get()));
        when(payments.save(any())).thenAnswer(i->{state.set(i.getArgument(0));return state.get();});
        service.savePaymentEvent(json.readValue(body("COMPLETED","2027-01-01T18:30:00","2027-01-01T18:30:00",1),PaymentEvent.class));
        service.savePaymentEvent(json.readValue(body("REFUNDED","2027-01-02T01:30:00","2027-01-02T01:31:00",2),PaymentEvent.class));
        assertThat(state.get().getPaymentStatus()).isEqualTo("REFUNDED");
        assertThat(state.get().getPaidAt()).isEqualTo(LocalDateTime.of(2027,1,2,1,30));
        assertThat(state.get().getEventAt().toLocalDate()).isEqualTo(LocalDate.of(2027,1,2));
        // A repeated delivery from before the fix is still only ignored.
        service.savePaymentEvent(json.readValue(body("COMPLETED","2027-01-01T18:30:00","2027-01-01T18:30:00",1),PaymentEvent.class));
        assertThat(state.get().getPaymentStatus()).isEqualTo("REFUNDED");
        verify(payments,times(2)).save(any());
    }
    private String body(String state,String paidAt,String eventAt,long version) {
        return """
            {"bookingId":"%s","customerId":"%s","hotelId":"%s","checkInDate":"2027-01-10","checkOutDate":"2027-01-11","nights":1,"rooms":1,
             "numberOfGuests":1,"amount":10,"paymentStatus":"%s","paymentMethod":"VNPAY","paidAt":"%s","eventAt":"%s","eventVersion":%d,"eventId":"%s"}
            """.formatted(booking,customer,hotel,state,paidAt,eventAt,version,new UUID(0,version));
    }
}
