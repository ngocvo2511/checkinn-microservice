package com.example.bookingservice.admission;

import com.example.bookingservice.booking.dto.CreateBookingRequest;
import java.time.LocalDate;
import java.util.Objects;

/** The room type, nights and room count a booking asks for. Fields of an invalid request may be null. */
public record Stay(String roomTypeId, LocalDate checkIn, LocalDate checkOut, int quantity) {
    public static Stay of(CreateBookingRequest request) {
        var items = request.getItems();
        if (items == null || items.isEmpty() || items.get(0) == null) return new Stay(null, null, null, 0);
        int quantity = items.stream().filter(Objects::nonNull)
                .mapToInt(item -> item.getQuantity() == null ? 0 : item.getQuantity()).sum();
        return new Stay(items.get(0).getRoomTypeId(), request.getCheckInDate(), request.getCheckOutDate(), quantity);
    }
}
