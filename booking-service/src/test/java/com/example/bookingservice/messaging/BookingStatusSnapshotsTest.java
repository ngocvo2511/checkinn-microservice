package com.example.bookingservice.messaging;

import static com.example.bookingservice.contract.TestIds.id;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.bookingservice.booking.entity.Booking;
import com.example.bookingservice.booking.enums.BookingStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class BookingStatusSnapshotsTest {
    @Test void eventAtIsVietnamLocalTimeEvenWhenTheClockIsUtc() {
        Booking booking = Booking.builder().id(id("booking")).hotelId(id("hotel")).status(BookingStatus.CANCELLED).build();
        var event = BookingStatusSnapshots.from(booking, Clock.fixed(Instant.parse("2026-06-04T17:30:00Z"), ZoneOffset.UTC));
        assertThat(event.getEventAt()).isEqualTo(LocalDateTime.of(2026, 6, 5, 0, 30));
    }
}
