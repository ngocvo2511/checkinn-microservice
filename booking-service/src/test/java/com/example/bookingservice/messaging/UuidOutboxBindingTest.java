package com.example.bookingservice.messaging;

import java.util.Map;
import java.util.UUID;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.mockito.Mockito.*;

class UuidOutboxBindingTest {
    @Test void nativeBookingReferenceIsUuidWhileEventPayloadAndRoutingStayText() {
        UUID booking=UUID.fromString("d3616870-e674-310a-b1ee-6a282806ec94");
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(),eq(Long.class))).thenReturn(7L);
        var outbox=new BookingEventOutbox(jdbc,new ObjectMapper());
        outbox.enqueue(booking,"booking.status.changed",Map.of("bookingId",booking.toString()));
        verify(jdbc).update(startsWith("INSERT INTO booking_event_outbox"),any(UUID.class),eq(booking),eq(7L),isNull(),eq("booking.status.changed"),contains(booking.toString()));
    }

    @Test void orderLegCashUsesItsOwnRoutesWithADeterministicEventIdInsertedAtMostOnce() {
        UUID booking=UUID.fromString("d3616870-e674-310a-b1ee-6a282806ec94");
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(),eq(Long.class))).thenReturn(7L,8L);
        var publisher=new HotelEventPublisher(new BookingEventOutbox(jdbc,new ObjectMapper()));
        var event=com.example.bookingservice.messaging.event.PaymentEvent.builder().bookingId(booking.toString()).build();
        publisher.publishOrderLegPaymentCompleted(event);
        publisher.publishOrderLegPaymentCompleted(event);
        UUID eventId=OrderLegPayments.eventId("payment.order_leg_completed",booking);
        verify(jdbc,times(2)).update(contains("ON CONFLICT (id) DO NOTHING"),eq(eventId),eq(booking),anyLong(),isNull(),
                eq("payment.order_leg_completed"),contains(eventId.toString()));
        publisher.publishOrderLegPaymentRefunded(event);
        verify(jdbc).update(anyString(),eq(OrderLegPayments.eventId("payment.order_leg_refunded",booking)),eq(booking),anyLong(),isNull(),
                eq("payment.order_leg_refunded"),anyString());
    }

    @Test void unknownRoutesAreRejected() {
        var outbox=new BookingEventOutbox(mock(JdbcTemplate.class),new ObjectMapper());
        org.assertj.core.api.Assertions.assertThatThrownBy(()->outbox.enqueue(UUID.randomUUID(),"payment.order_leg",Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
