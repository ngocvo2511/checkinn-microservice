package com.example.bookingservice.messaging;

import static com.example.bookingservice.contract.UuidContract.*;
import com.example.bookingservice.messaging.event.BookingStatusEvent;
import com.example.bookingservice.messaging.event.PaymentEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Public producer API now persists snapshots; broker I/O belongs to the committed outbox worker. */
@Component
@RequiredArgsConstructor
public class HotelEventPublisher {
    public static final String ORDER_LEG_COMPLETED="payment.order_leg_completed";
    public static final String ORDER_LEG_REFUNDED="payment.order_leg_refunded";
    private final BookingEventOutbox outbox;
    public void publishPaymentCompleted(PaymentEvent event) { outbox.enqueue(required(event.getBookingId()),"payment.completed",event); }
    public void publishPaymentRefunded(PaymentEvent event) { outbox.enqueue(required(event.getBookingId()),"payment.refunded",event); }
    public void publishBookingStatus(BookingStatusEvent event) { outbox.enqueue(required(event.getBookingId()),"booking.status.changed",event); }
    // Never payment.completed: notification-service binds it and would send a second confirmation next to order.confirmed.
    public void publishOrderLegPaymentCompleted(PaymentEvent event) {
        outbox.enqueue(required(event.getBookingId()),ORDER_LEG_COMPLETED,event,OrderLegPayments.eventId(ORDER_LEG_COMPLETED,required(event.getBookingId())));
    }
    public void publishOrderLegPaymentRefunded(PaymentEvent event) {
        outbox.enqueue(required(event.getBookingId()),ORDER_LEG_REFUNDED,event,OrderLegPayments.eventId(ORDER_LEG_REFUNDED,required(event.getBookingId())));
    }
}
