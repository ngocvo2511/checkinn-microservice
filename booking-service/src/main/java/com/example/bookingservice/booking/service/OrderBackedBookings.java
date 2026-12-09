package com.example.bookingservice.booking.service;

import com.example.bookingservice.booking.entity.Booking;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Order-backed bookings are paid, cancelled and refunded through order-service only. */
public final class OrderBackedBookings {
    public static final String CODE = "ORDER_BACKED_BOOKING";

    private OrderBackedBookings() {}

    public static void requireStandalone(Booking booking) {
        if (booking != null && booking.isOrderBacked()) throw new Rejected();
    }

    public static final class Rejected extends ResponseStatusException {
        public Rejected() {
            super(HttpStatus.CONFLICT, "This booking belongs to an order; manage it through the order");
        }
    }
}
