package com.example.bookingservice.booking.service;

import com.example.bookingservice.booking.repository.BookingItemRepository;
import com.example.bookingservice.booking.repository.BookingRepository;
import com.example.bookingservice.integration.hotel.HotelAvailabilityClient;
import com.example.bookingservice.integration.hotel.HotelCatalogClient;
import com.example.bookingservice.integration.loyalty.LoyaltyPointsClient;
import com.example.bookingservice.messaging.HotelEventPublisher;
import com.example.bookingservice.payment.refund.RefundRequestService;
import com.example.bookingservice.payment.repository.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static com.example.bookingservice.contract.TestIds.id;
import static com.example.bookingservice.contract.TestIds.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OrderLegPricingTest {

    private static final LocalDate CHECK_IN = LocalDate.of(2027, 1, 20);
    private HotelCatalogClient catalog;
    private BookingService service;

    @BeforeEach
    void setUp() {
        catalog = mock(HotelCatalogClient.class);
        Clock clock = Clock.fixed(Instant.parse("2027-01-10T03:00:00Z"), ZoneOffset.UTC);
        service = new BookingService(mock(BookingRepository.class), mock(BookingItemRepository.class), mock(PaymentRepository.class),
                mock(HotelAvailabilityClient.class), mock(HotelEventPublisher.class), mock(LoyaltyPointsClient.class), catalog,
                new CancellationPolicy(clock), mock(RefundRequestService.class), mock(BookingCreationLock.class));
        room(true);
        hotel(true, "APPROVED");
    }

    private void room(boolean active) {
        when(catalog.getRoom(text(id("room")))).thenReturn(new HotelCatalogClient.Room(text(id("room")), id("hotel"), "Deluxe",
                new BigDecimal("500000"), new HotelCatalogClient.Capacity(2, 1), active, 5));
    }

    private void hotel(boolean active, String approval) {
        when(catalog.getHotel(text(id("hotel")))).thenReturn(new HotelCatalogClient.Hotel(text(id("hotel")), "Sa Pa Lodge", active, approval));
    }

    @Test
    void pricesAnApprovedActiveRoomForTheWholeStay() {
        var offer = service.priceOrderLeg(id("hotel"), id("room"), CHECK_IN, CHECK_IN.plusDays(3), 2, 3, 1);
        assertThat(offer.nights()).isEqualTo(3);
        assertThat(offer.unitPrice()).isEqualByComparingTo("500000");
        assertThat(offer.totalAmount()).isEqualByComparingTo("3000000");
        assertThat(offer.hotel().name()).isEqualTo("Sa Pa Lodge");
    }

    @Test
    void unpublishedHotelsInactiveRoomsAndInvalidStaysAreNotSellable() {
        hotel(true, "PENDING");
        assertThatThrownBy(() -> service.priceOrderLeg(id("hotel"), id("room"), CHECK_IN, CHECK_IN.plusDays(3), 1, 2, 0))
                .isInstanceOf(IllegalArgumentException.class);
        hotel(false, "APPROVED");
        assertThatThrownBy(() -> service.priceOrderLeg(id("hotel"), id("room"), CHECK_IN, CHECK_IN.plusDays(3), 1, 2, 0))
                .isInstanceOf(IllegalArgumentException.class);
        hotel(true, "APPROVED");
        room(false);
        assertThatThrownBy(() -> service.priceOrderLeg(id("hotel"), id("room"), CHECK_IN, CHECK_IN.plusDays(3), 1, 2, 0))
                .isInstanceOf(IllegalArgumentException.class);
        room(true);
        assertThatThrownBy(() -> service.priceOrderLeg(id("hotel"), id("room"), LocalDate.of(2027, 1, 9), CHECK_IN, 1, 2, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.priceOrderLeg(id("hotel"), id("room"), CHECK_IN, CHECK_IN, 1, 2, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.priceOrderLeg(id("hotel"), id("room"), CHECK_IN, CHECK_IN.plusDays(2), 1, 5, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
