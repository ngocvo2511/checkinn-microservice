package com.example.bookingservice.leg;

import com.example.bookingservice.booking.entity.Booking;
import com.example.bookingservice.booking.entity.BookingItem;
import com.example.bookingservice.booking.enums.BookingMode;
import com.example.bookingservice.booking.enums.BookingStatus;
import com.example.bookingservice.booking.repository.BookingItemRepository;
import com.example.bookingservice.booking.repository.BookingRepository;
import com.example.bookingservice.booking.service.BookingService;
import com.example.bookingservice.booking.service.CancellationPolicy;
import com.example.bookingservice.integration.hotel.HotelAvailabilityClient;
import com.example.bookingservice.integration.hotel.HotelCatalogClient;
import com.example.bookingservice.integration.hotel.dto.HoldRequest;
import com.example.bookingservice.integration.hotel.dto.HoldResponse;
import com.example.bookingservice.leg.HotelLegService.ConfirmOutcome;
import com.example.bookingservice.leg.HotelLegService.HoldCommand;
import com.example.bookingservice.leg.HotelLegService.HoldOutcome;
import com.example.bookingservice.leg.HotelLegService.Initiator;
import com.example.bookingservice.leg.HotelLegService.Quote;
import com.example.bookingservice.leg.HotelLegService.ReleaseOutcome;
import com.example.bookingservice.leg.HotelLegService.Rooms;
import com.example.bookingservice.messaging.HotelEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.example.bookingservice.contract.TestIds.id;
import static com.example.bookingservice.contract.TestIds.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HotelLegServiceTest {

    private static final Instant NOW = Instant.parse("2027-01-10T03:00:00Z");
    private static final LocalDate CHECK_IN = LocalDate.of(2027, 1, 20);
    private static final LocalDate CHECK_OUT = LocalDate.of(2027, 1, 23);
    private static final Rooms ROOMS = new Rooms(id("hotel"), id("room"), CHECK_IN, CHECK_OUT, 1, 2, 0);
    private static final UUID COMMAND = id("command");

    private BookingRepository bookings;
    private BookingItemRepository items;
    private BookingService bookingService;
    private HotelAvailabilityClient inventory;
    private HotelEventPublisher events;
    private HotelLegService service;

    @BeforeEach
    void setUp() {
        bookings = mock(BookingRepository.class);
        items = mock(BookingItemRepository.class);
        bookingService = mock(BookingService.class);
        inventory = mock(HotelAvailabilityClient.class);
        events = mock(HotelEventPublisher.class);
        service = service(NOW);
        when(bookings.findByOrderLegId(any())).thenReturn(Optional.empty());
        when(bookings.save(any())).thenAnswer(call -> {
            Booking booking = call.getArgument(0);
            if (booking.getId() == null) booking.setId(id("booking"));
            return booking;
        });
        when(bookingService.priceOrderLeg(id("hotel"), id("room"), CHECK_IN, CHECK_OUT, 1, 2, 0)).thenReturn(offer("500000"));
    }

    private HotelLegService service(Instant now) {
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        return new HotelLegService(bookings, items, bookingService, inventory, new CancellationPolicy(clock), events,
                Duration.ofMinutes(15), clock);
    }

    private static BookingService.OrderLegOffer offer(String unitPrice) {
        BigDecimal unit = new BigDecimal(unitPrice);
        var hotel = new HotelCatalogClient.Hotel(text(id("hotel")), "Sa Pa Lodge", true, "APPROVED");
        var room = new HotelCatalogClient.Room(text(id("room")), id("hotel"), "Deluxe", unit,
                new HotelCatalogClient.Capacity(2, 1), true, 5);
        return new BookingService.OrderLegOffer(hotel, room, 3, unit, unit.multiply(BigDecimal.valueOf(3)));
    }

    private static Quote offered(long total) {
        return new Quote(500_000, total, "VND", CancellationPolicy.VERSION, 1, NOW.plus(Duration.ofMinutes(10)));
    }

    private static HoldCommand holdCommand(Quote quote) {
        return new HoldCommand(COMMAND, id("leg"), id("owner"), ROOMS, quote);
    }

    private static HttpClientErrorException status(HttpStatus status) {
        return HttpClientErrorException.create(status, status.getReasonPhrase(), HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);
    }

    private static UUID inventoryCommand(String step) {
        return UUID.nameUUIDFromBytes((step + ":" + COMMAND).getBytes(StandardCharsets.UTF_8));
    }

    private Booking leg(BookingStatus status, BigDecimal paid) {
        Booking booking = Booking.builder().id(id("booking")).bookingMode(BookingMode.ORDER_BACKED).orderLegId(id("leg"))
                .userId(id("owner")).hotelId(id("hotel")).checkInDate(CHECK_IN).checkOutDate(CHECK_OUT)
                .status(status).totalAmount(new BigDecimal("1500000")).paidAmount(paid).holdId(id("hold")).build();
        new CancellationPolicy(Clock.fixed(NOW, ZoneOffset.UTC)).snapshot(booking, CancellationPolicy.VERSION);
        booking.setItems(new ArrayList<>(List.of(BookingItem.builder().booking(booking).roomTypeId(id("room")).quantity(1).build())));
        when(bookings.findByIdForUpdate(id("booking"))).thenReturn(Optional.of(booking));
        return booking;
    }

    @Test
    void quotesAnApprovedRoomInWholeVnd() {
        Quote quote = service.quote(ROOMS).orElseThrow();
        assertThat(quote.unitPrice()).isEqualTo(500_000);
        assertThat(quote.totalPrice()).isEqualTo(1_500_000);
        assertThat(quote.currency()).isEqualTo("VND");
        assertThat(quote.policyCode()).isEqualTo(CancellationPolicy.VERSION);
        assertThat(quote.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
    }

    @Test
    void unpublishedOrUnreviewedOffersAreNotSellable() {
        when(bookingService.priceOrderLeg(any(), any(), any(), any(), anyInt(), anyInt(), anyInt()))
                .thenThrow(new IllegalArgumentException("Room does not belong to an active, approved hotel offer"));
        assertThat(service.quote(ROOMS)).isEmpty();

        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Inventory requires review"))
                .when(bookingService).priceOrderLeg(any(), any(), any(), any(), anyInt(), anyInt(), anyInt());
        assertThat(service.quote(ROOMS)).isEmpty();

        doReturn(offer("499999.50")).when(bookingService).priceOrderLeg(any(), any(), any(), any(), anyInt(), anyInt(), anyInt());
        assertThat(service.quote(ROOMS)).isEmpty();
    }

    @Test
    void catalogOutageIsRetryableNotUnsellable() {
        when(bookingService.priceOrderLeg(any(), any(), any(), any(), anyInt(), anyInt(), anyInt()))
                .thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Hotel catalog unavailable"));
        assertThatThrownBy(() -> service.quote(ROOMS)).isInstanceOf(HotelLegService.Unavailable.class);
    }

    @Test
    void holdCreatesAnOrderBackedPendingBookingWithTheHotelExpiry() {
        when(inventory.holdRooms(any())).thenReturn(new HoldResponse(id("hold"), "HELD", "2027-01-10T03:15:00Z"));

        var result = service.hold(holdCommand(offered(1_500_000)));

        assertThat(result.outcome()).isEqualTo(HoldOutcome.HELD);
        assertThat(result.holdRef()).isEqualTo(id("booking"));
        assertThat(result.expiresAt()).isEqualTo(Instant.parse("2027-01-10T03:15:00Z"));
        ArgumentCaptor<HoldRequest> hold = ArgumentCaptor.forClass(HoldRequest.class);
        verify(inventory).holdRooms(hold.capture());
        assertThat(hold.getValue().commandId()).isEqualTo(inventoryCommand("leg-hold"));
        assertThat(hold.getValue().quantity()).isEqualTo(1);
        ArgumentCaptor<Booking> saved = ArgumentCaptor.forClass(Booking.class);
        verify(bookings).save(saved.capture());
        Booking booking = saved.getValue();
        assertThat(booking.getBookingMode()).isEqualTo(BookingMode.ORDER_BACKED);
        assertThat(booking.getOrderLegId()).isEqualTo(id("leg"));
        assertThat(booking.getUserId()).isEqualTo(id("owner"));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING);
        assertThat(booking.getTotalAmount()).isEqualByComparingTo("1500000");
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("0");
        assertThat(booking.getHoldId()).isEqualTo(id("hold"));
        assertThat(booking.getCancellationPolicyVersion()).isEqualTo(CancellationPolicy.VERSION);
        assertThat(booking.getFreeCancellationUntil()).isNotNull();
        verify(items).save(any());
        verify(events).publishBookingStatus(any());
    }

    @Test
    void holdWithoutInventoryIsAConflict() {
        when(inventory.holdRooms(any())).thenThrow(status(HttpStatus.CONFLICT));
        assertThat(service.hold(holdCommand(offered(1_500_000))).outcome()).isEqualTo(HoldOutcome.CONFLICT);
        verify(bookings, never()).save(any());
    }

    @Test
    void holdAtAChangedPriceReturnsTheCurrentQuoteWithoutHolding() {
        var result = service.hold(holdCommand(offered(1_400_000)));
        assertThat(result.outcome()).isEqualTo(HoldOutcome.PRICE_CHANGED);
        assertThat(result.currentQuote().totalPrice()).isEqualTo(1_500_000);
        verify(inventory, never()).holdRooms(any());
    }

    @Test
    void holdWithAnExpiredQuoteIsPriceChanged() {
        Quote stale = new Quote(500_000, 1_500_000, "VND", CancellationPolicy.VERSION, 1, NOW.minusSeconds(1));
        assertThat(service.hold(holdCommand(stale)).outcome()).isEqualTo(HoldOutcome.PRICE_CHANGED);
        verify(inventory, never()).holdRooms(any());
    }

    @Test
    void holdOnAnUnpublishedHotelIsNotSellable() {
        when(bookingService.priceOrderLeg(any(), any(), any(), any(), anyInt(), anyInt(), anyInt()))
                .thenThrow(new IllegalArgumentException("not approved"));
        assertThat(service.hold(holdCommand(offered(1_500_000))).outcome()).isEqualTo(HoldOutcome.NOT_SELLABLE);
        verify(inventory, never()).holdRooms(any());
    }

    @Test
    void aLegMapsToAtMostOneBooking() {
        when(bookings.findByOrderLegId(id("leg"))).thenReturn(Optional.of(new Booking()));
        assertThatThrownBy(() -> service.hold(holdCommand(offered(1_500_000)))).isInstanceOf(HotelLegService.LegAlreadyHeld.class);
        verify(inventory, never()).holdRooms(any());
    }

    @Test
    void confirmMarksTheBookingConfirmedAndPrepaidAtTheQuotedTotal() {
        Booking booking = leg(BookingStatus.PENDING, BigDecimal.ZERO);
        assertThat(service.confirm(id("booking"), COMMAND)).isEqualTo(ConfirmOutcome.CONFIRMED);
        verify(bookingService).confirmBookingHold(id("booking"));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("1500000");
        verify(inventory, never()).holdRooms(any());
    }

    @Test
    void confirmAfterExpiryReholdsTheSameRoomsOnceAndConfirms() {
        Booking booking = leg(BookingStatus.PENDING, BigDecimal.ZERO);
        doThrow(new BookingService.HoldConfirmationException(status(HttpStatus.CONFLICT)))
                .when(bookingService).confirmBookingHold(id("booking"));
        when(inventory.holdRooms(any())).thenReturn(new HoldResponse(id("rehold"), "HELD", "2027-01-10T03:15:00Z"));

        assertThat(service.confirm(id("booking"), COMMAND)).isEqualTo(ConfirmOutcome.CONFIRMED);

        verify(inventory).releaseHold(id("hold"));
        ArgumentCaptor<HoldRequest> rehold = ArgumentCaptor.forClass(HoldRequest.class);
        verify(inventory).holdRooms(rehold.capture());
        assertThat(rehold.getValue().commandId()).isEqualTo(inventoryCommand("leg-rehold"));
        assertThat(rehold.getValue().checkInDate()).isEqualTo(CHECK_IN);
        verify(inventory).confirmHold(id("rehold"));
        assertThat(booking.getHoldId()).isEqualTo(id("rehold"));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("1500000");
    }

    @Test
    void confirmAfterTheSchedulerExpiredTheBookingStillTriesTheRehold() {
        Booking booking = leg(BookingStatus.CANCELLED, BigDecimal.ZERO);
        when(inventory.holdRooms(any())).thenReturn(new HoldResponse(id("rehold"), "HELD", "2027-01-10T03:15:00Z"));
        assertThat(service.confirm(id("booking"), COMMAND)).isEqualTo(ConfirmOutcome.CONFIRMED);
        verify(bookingService, never()).confirmBookingHold(any());
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    void confirmAfterExpiryWithRoomsGoneReturnsHoldExpiredAndCancelsTheBooking() {
        Booking booking = leg(BookingStatus.PENDING, BigDecimal.ZERO);
        doThrow(new BookingService.HoldConfirmationException(status(HttpStatus.CONFLICT)))
                .when(bookingService).confirmBookingHold(id("booking"));
        when(inventory.holdRooms(any())).thenThrow(status(HttpStatus.CONFLICT));

        assertThat(service.confirm(id("booking"), COMMAND)).isEqualTo(ConfirmOutcome.HOLD_EXPIRED);

        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(booking.getOrderLegClosedAt()).isEqualTo(NOW);
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("0");
        verify(inventory, never()).confirmHold(any());
    }

    @Test
    void confirmWithUnknownInventoryOutcomeIsRetryable() {
        leg(BookingStatus.PENDING, BigDecimal.ZERO);
        doThrow(new BookingService.HoldConfirmationException(new ResourceAccessException("timeout")))
                .when(bookingService).confirmBookingHold(id("booking"));
        assertThatThrownBy(() -> service.confirm(id("booking"), COMMAND)).isInstanceOf(HotelLegService.Unavailable.class);
        verify(inventory, never()).holdRooms(any());
    }

    @Test
    void confirmOfAReleasedLegIsAConflict() {
        Booking booking = leg(BookingStatus.CANCELLED, BigDecimal.ZERO);
        booking.setOrderLegClosedAt(NOW);
        assertThat(service.confirm(id("booking"), COMMAND)).isEqualTo(ConfirmOutcome.CONFLICT);
        verify(inventory, never()).holdRooms(any());
    }

    @Test
    void standaloneBookingsAreInvisibleToLegOperations() {
        Booking standalone = Booking.builder().id(id("booking")).status(BookingStatus.PENDING).holdId(id("hold")).build();
        when(bookings.findByIdForUpdate(id("booking"))).thenReturn(Optional.of(standalone));
        assertThatThrownBy(() -> service.confirm(id("booking"), COMMAND)).isInstanceOf(HotelLegService.UnknownLeg.class);
        assertThatThrownBy(() -> service.cancel(id("booking"), Initiator.COMPENSATION)).isInstanceOf(HotelLegService.UnknownLeg.class);
        assertThat(service.release(id("booking"))).isEqualTo(ReleaseOutcome.RELEASED);
        verify(bookingService, never()).releaseBookingHold(any());
        assertThat(standalone.getStatus()).isEqualTo(BookingStatus.PENDING);
    }

    @Test
    void releaseBeforeConfirmFreesTheHoldAndCancelsTheBooking() {
        Booking booking = leg(BookingStatus.PENDING, BigDecimal.ZERO);
        assertThat(service.release(id("booking"))).isEqualTo(ReleaseOutcome.RELEASED);
        verify(bookingService).releaseBookingHold(id("booking"));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(booking.getOrderLegClosedAt()).isEqualTo(NOW);
    }

    @Test
    void releaseAfterConfirmReportsAlreadyConfirmed() {
        Booking booking = leg(BookingStatus.CONFIRMED, new BigDecimal("1500000"));
        assertThat(service.release(id("booking"))).isEqualTo(ReleaseOutcome.ALREADY_CONFIRMED);
        verify(bookingService, never()).releaseBookingHold(any());
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    void releaseFreesRoomsThatHotelServiceConfirmedForALostTransaction() {
        leg(BookingStatus.PENDING, BigDecimal.ZERO);
        doThrow(status(HttpStatus.CONFLICT)).when(bookingService).releaseBookingHold(id("booking"));
        when(inventory.getHold(id("hold"))).thenReturn(new HoldResponse(id("hold"), "CONFIRMED", "2027-01-10T03:15:00Z"));
        assertThat(service.release(id("booking"))).isEqualTo(ReleaseOutcome.RELEASED);
        verify(inventory).cancelReservation(id("hold"));
    }

    @Test
    void guestCancelInsideTheCapturedFreeWindowRefundsWhatWasPaid() {
        Booking booking = leg(BookingStatus.CONFIRMED, new BigDecimal("1500000"));
        var result = service.cancel(id("booking"), Initiator.GUEST);
        assertThat(result.cancelled()).isTrue();
        assertThat(result.refundable()).isEqualTo(1_500_000);
        verify(inventory).cancelReservation(id("hold"));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(booking.getOrderRefundableAmount()).isEqualByComparingTo("1500000");
    }

    @Test
    void guestCancelAfterTheFreeWindowIsNotCancellable() {
        Booking booking = leg(BookingStatus.CONFIRMED, new BigDecimal("1500000"));
        var result = service(Instant.parse("2027-01-19T08:00:00Z")).cancel(id("booking"), Initiator.GUEST);
        assertThat(result.cancelled()).isFalse();
        assertThat(result.refundable()).isZero();
        verify(inventory, never()).cancelReservation(any());
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    void compensationCancelRefundsInFullEvenAfterTheFreeWindow() {
        Booking booking = leg(BookingStatus.CONFIRMED, new BigDecimal("1500000"));
        var result = service(Instant.parse("2027-01-19T08:00:00Z")).cancel(id("booking"), Initiator.COMPENSATION);
        assertThat(result.cancelled()).isTrue();
        assertThat(result.refundable()).isEqualTo(1_500_000);
        verify(inventory).cancelReservation(id("hold"));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
    }

    @Test
    void cancelOfAStartedStayOrUnconfirmedLegIsNotCancellable() {
        leg(BookingStatus.CHECKED_IN, new BigDecimal("1500000"));
        assertThat(service.cancel(id("booking"), Initiator.COMPENSATION).cancelled()).isFalse();
        leg(BookingStatus.PENDING, BigDecimal.ZERO);
        assertThat(service.cancel(id("booking"), Initiator.GUEST).cancelled()).isFalse();
        verify(inventory, never()).cancelReservation(any());
    }

    @Test
    void cancelOfAnAlreadyCancelledLegReturnsTheStoredRefundable() {
        Booking booking = leg(BookingStatus.CANCELLED, new BigDecimal("1500000"));
        booking.setOrderLegClosedAt(NOW);
        booking.setOrderRefundableAmount(new BigDecimal("1500000"));
        var result = service.cancel(id("booking"), Initiator.COMPENSATION);
        assertThat(result.cancelled()).isTrue();
        assertThat(result.refundable()).isEqualTo(1_500_000);
        verify(inventory, never()).cancelReservation(any());
    }
}
