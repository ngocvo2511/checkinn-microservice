package com.example.bookingservice.messaging;

import static com.example.bookingservice.contract.UuidContract.*;
import com.example.bookingservice.booking.entity.Booking;
import com.example.bookingservice.booking.entity.BookingItem;
import com.example.bookingservice.booking.service.CancellationPolicy;
import com.example.bookingservice.messaging.event.PaymentEvent;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * Cash snapshots for an ORDER_BACKED booking, which has no Payment row: order-service collected the money,
 * and revenue-service needs the leg's share. Identities are derived from the booking so every replay names
 * the same payment and the same event.
 */
public final class OrderLegPayments {
    public static final String METHOD = "ORDER";

    private OrderLegPayments() {}

    public static UUID paymentId(UUID bookingId) {
        return nameUuid("order-leg-payment:" + bookingId);
    }

    static UUID eventId(String route, UUID bookingId) {
        return nameUuid(route + ":" + bookingId);
    }

    public static PaymentEvent completed(Booking booking, Instant confirmedAt) {
        Instant at = confirmedAt.truncatedTo(ChronoUnit.MICROS);
        return base(booking, at).amount(booking.getPaidAmount()).paymentStatus("COMPLETED")
                .paidAt(local(at)).transactionId("order-leg:" + booking.getId()).transactionAt(at).build();
    }

    public static PaymentEvent refunded(Booking booking, BigDecimal refundable, Instant cancelledAt) {
        Instant at = cancelledAt.truncatedTo(ChronoUnit.MICROS);
        return base(booking, at).amount(refundable).paymentStatus("REFUNDED")
                .transactionId("order-leg-refund:" + booking.getId()).transactionAt(at).build();
    }

    private static PaymentEvent.PaymentEventBuilder base(Booking booking, Instant at) {
        BookingItem first = booking.getItems() == null || booking.getItems().isEmpty() ? null : booking.getItems().getFirst();
        int rooms = booking.getItems() == null ? 0 : booking.getItems().stream()
                .mapToInt(item -> item.getQuantity() == null ? 0 : item.getQuantity()).sum();
        int guests = (booking.getAdults() == null ? 0 : booking.getAdults()) + (booking.getChildren() == null ? 0 : booking.getChildren());
        return PaymentEvent.builder()
                .bookingId(text(booking.getId()))
                .customerId(text(booking.getUserId()))
                .userId(text(booking.getUserId()))
                .hotelId(text(booking.getHotelId()))
                .hotelName(booking.getHotelName())
                .roomTypeId(first == null ? null : text(first.getRoomTypeId()))
                .roomType(first == null ? null : first.getRoomTypeName())
                .userName(booking.getContactName())
                .userEmail(booking.getContactEmail())
                .checkInDate(booking.getCheckInDate())
                .checkOutDate(booking.getCheckOutDate())
                .nights(Math.toIntExact(ChronoUnit.DAYS.between(booking.getCheckInDate(), booking.getCheckOutDate())))
                .rooms(rooms)
                .numberOfGuests(guests)
                .bookingStatus(booking.getStatus().name())
                .paymentMethod(METHOD)
                .paymentId(text(paymentId(booking.getId())))
                .eventAt(local(at));
    }

    // Vietnam time, for the same reason as BookingStatusSnapshots.
    private static LocalDateTime local(Instant at) {
        return LocalDateTime.ofInstant(at, CancellationPolicy.ZONE);
    }

    private static UUID nameUuid(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }
}
