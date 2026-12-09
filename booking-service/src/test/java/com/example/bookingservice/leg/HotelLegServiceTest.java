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
import com.example.bookingservice.messaging.OrderLegPayments;
import com.example.bookingservice.messaging.event.PaymentEvent;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HotelLegServiceTest {

    private static final Instant NOW = Instant.parse("2027-01-10T03:00:00Z");
    private static final LocalDate CHECK_IN = LocalDate.of(2027, 1, 20);
    private static final LocalDate CHECK_OUT = LocalDate.of(2027, 1, 23);
    private static final Rooms ROOMS = new Rooms(id("hotel"), id("room"), CHECK_IN, CHECK_OUT, 1, 2, 0);
    private static final UUID COMMAND = id("command");
    private static final HotelLegService.Contact CONTACT = new HotelLegService.Contact("Nguyen Van A", "guest@example.test", "0901234567");

    private BookingRepository bookings;
    private BookingItemRepository items;
    private BookingService bookingService;
    private HotelAvailabilityClient inventory;
    private HotelEventPublisher events;
    private final java.util.Map<UUID, UUID> pending = new java.util.LinkedHashMap<>();
    private LegPendingHolds pendingHolds;
    private HotelLegService service;

    @BeforeEach
    void setUp() {
        bookings = mock(BookingRepository.class);
        items = mock(BookingItemRepository.class);
        bookingService = mock(BookingService.class);
        inventory = mock(HotelAvailabilityClient.class);
        events = mock(HotelEventPublisher.class);
        pendingHolds = mock(LegPendingHolds.class);
        org.mockito.Mockito.doAnswer(call -> pending.put(call.getArgument(1), call.getArgument(0)))
                .when(pendingHolds).record(any(), any());
        when(pendingHolds.holdIds(any())).thenAnswer(call -> pending.entrySet().stream()
                .filter(entry -> entry.getValue().equals(call.getArgument(0))).map(java.util.Map.Entry::getKey).toList());
        org.mockito.Mockito.doAnswer(call -> pending.values().removeIf(booking -> booking.equals(call.getArgument(0))))
                .when(pendingHolds).clear(any());
        service = service(NOW);
        when(bookings.findByOrderLegId(any())).thenReturn(Optional.empty());
        when(bookings.saveAndFlush(any())).thenAnswer(call -> {
            Booking booking = call.getArgument(0);
            if (booking.getId() == null) booking.setId(id("booking"));
            return booking;
        });
        when(bookings.save(any())).thenAnswer(call -> {
            Booking booking = call.getArgument(0);
            if (booking.getId() == null) booking.setId(id("booking"));
            return booking;
        });
        when(bookingService.priceOrderLeg(id("hotel"), id("room"), CHECK_IN, CHECK_OUT, 1, 2, 0)).thenReturn(offer("500000"));
    }

    private HotelLegService service(Instant now) {
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        return new HotelLegService(bookings, items, bookingService, inventory, new CancellationPolicy(clock), events, pendingHolds,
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
        return new HoldCommand(COMMAND, id("order"), id("leg"), id("owner"), ROOMS, quote, CONTACT);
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
        verify(bookings).saveAndFlush(saved.capture());
        Booking booking = saved.getValue();
        assertThat(booking.getBookingMode()).isEqualTo(BookingMode.ORDER_BACKED);
        assertThat(booking.getOrderLegId()).isEqualTo(id("leg"));
        assertThat(booking.getOrderId()).isEqualTo(id("order"));
        assertThat(booking.getContactName()).isEqualTo("Nguyen Van A");
        assertThat(booking.getContactEmail()).isEqualTo("guest@example.test");
        assertThat(booking.getContactPhone()).isEqualTo("0901234567");
        var locks = org.mockito.Mockito.inOrder(bookings);
        locks.verify(bookings).lockCreationCommand("leg:" + id("leg"));
        locks.verify(bookings).findByOrderLegId(id("leg"));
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
        verify(bookings, never()).saveAndFlush(any());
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
        assertThat(service.confirm(id("booking"), COMMAND, 0)).isEqualTo(ConfirmOutcome.CONFIRMED);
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

        assertThat(service.confirm(id("booking"), COMMAND, 0)).isEqualTo(ConfirmOutcome.CONFIRMED);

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
        assertThat(service.confirm(id("booking"), COMMAND, 0)).isEqualTo(ConfirmOutcome.CONFIRMED);
        verify(bookingService, never()).confirmBookingHold(any());
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    void confirmAfterExpiryWithRoomsGoneReturnsHoldExpiredAndCancelsTheBooking() {
        Booking booking = leg(BookingStatus.PENDING, BigDecimal.ZERO);
        doThrow(new BookingService.HoldConfirmationException(status(HttpStatus.CONFLICT)))
                .when(bookingService).confirmBookingHold(id("booking"));
        when(inventory.holdRooms(any())).thenThrow(status(HttpStatus.CONFLICT));

        assertThat(service.confirm(id("booking"), COMMAND, 0)).isEqualTo(ConfirmOutcome.HOLD_EXPIRED);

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
        assertThatThrownBy(() -> service.confirm(id("booking"), COMMAND, 0)).isInstanceOf(HotelLegService.Unavailable.class);
        verify(inventory, never()).holdRooms(any());
    }

    @Test
    void confirmOfAReleasedLegIsAConflict() {
        Booking booking = leg(BookingStatus.CANCELLED, BigDecimal.ZERO);
        booking.setOrderLegClosedAt(NOW);
        assertThat(service.confirm(id("booking"), COMMAND, 0)).isEqualTo(ConfirmOutcome.CONFLICT);
        verify(inventory, never()).holdRooms(any());
    }

    @Test
    void standaloneBookingsAreInvisibleToLegOperations() {
        Booking standalone = Booking.builder().id(id("booking")).status(BookingStatus.PENDING).holdId(id("hold")).build();
        when(bookings.findByIdForUpdate(id("booking"))).thenReturn(Optional.of(standalone));
        assertThatThrownBy(() -> service.confirm(id("booking"), COMMAND, 0)).isInstanceOf(HotelLegService.UnknownLeg.class);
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

    @Test
    void confirmRecordsTheOrderAllocationAsThePaidAmount() {
        Booking booking = leg(BookingStatus.PENDING, BigDecimal.ZERO);
        assertThat(service.confirm(id("booking"), COMMAND, 1_200_000)).isEqualTo(ConfirmOutcome.CONFIRMED);
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("1200000");
    }

    @Test
    void confirmRejectsAPaidAmountAboveTheQuotedTotal() {
        Booking booking = leg(BookingStatus.PENDING, BigDecimal.ZERO);
        assertThatThrownBy(() -> service.confirm(id("booking"), COMMAND, 1_500_001)).isInstanceOf(HotelLegService.InvalidCommand.class);
        verify(bookingService, never()).confirmBookingHold(any());
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING);
    }

    @Test
    void aReholdWhoseConfirmTransactionRolledBackIsFreedByRelease() {
        Booking booking = leg(BookingStatus.PENDING, BigDecimal.ZERO);
        doThrow(new BookingService.HoldConfirmationException(status(HttpStatus.CONFLICT)))
                .when(bookingService).confirmBookingHold(id("booking"));
        when(inventory.holdRooms(any())).thenReturn(new HoldResponse(id("rehold"), "HELD", "2027-01-10T03:15:00Z"));
        assertThat(service.confirm(id("booking"), COMMAND, 0)).isEqualTo(ConfirmOutcome.CONFIRMED);
        verify(pendingHolds).record(id("booking"), id("rehold"));
        verify(inventory).confirmHold(id("rehold"));

        // The outer transaction rolls back: the booking row returns to its old state, but the REQUIRES_NEW record stays.
        pending.put(id("rehold"), id("booking"));
        booking.setStatus(BookingStatus.PENDING);
        booking.setHoldId(id("hold"));
        booking.setPaidAmount(BigDecimal.ZERO);
        when(inventory.getHold(id("rehold"))).thenReturn(new HoldResponse(id("rehold"), "CONFIRMED", "2027-01-10T03:15:00Z"));

        assertThat(service.release(id("booking"))).isEqualTo(ReleaseOutcome.RELEASED);
        verify(bookingService).releaseBookingHold(id("booking"));
        verify(inventory).cancelReservation(id("rehold"));
        assertThat(pending).isEmpty();
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
    }

    @Test
    void aSuccessfulReholdClearsItsPendingRecord() {
        leg(BookingStatus.CANCELLED, BigDecimal.ZERO);
        when(inventory.holdRooms(any())).thenReturn(new HoldResponse(id("rehold"), "HELD", "2027-01-10T03:15:00Z"));
        assertThat(service.confirm(id("booking"), COMMAND, 0)).isEqualTo(ConfirmOutcome.CONFIRMED);
        verify(pendingHolds).record(id("booking"), id("rehold"));
        assertThat(pending).isEmpty();
    }

    @Test
    void cancelFreesALeftoverReholdButKeepsTheOneTheBookingOwns() {
        Booking booking = leg(BookingStatus.CONFIRMED, new BigDecimal("1500000"));
        pending.put(id("hold"), id("booking"));
        pending.put(id("lost-rehold"), id("booking"));
        when(inventory.getHold(id("lost-rehold"))).thenReturn(new HoldResponse(id("lost-rehold"), "HELD", "2027-01-10T03:15:00Z"));
        assertThat(service.cancel(id("booking"), Initiator.COMPENSATION).cancelled()).isTrue();
        verify(inventory).cancelReservation(id("hold"));
        verify(inventory).releaseHold(id("lost-rehold"));
        verify(inventory, never()).getHold(id("hold"));
        assertThat(pending).isEmpty();
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"RELEASED", "MISSING"})
    void cancelTreatsAnAlreadyReleasedOrUnknownHotelHoldAsFreed(String hotelState) {
        Booking booking = leg(BookingStatus.CONFIRMED, new BigDecimal("1500000"));
        doThrow(status(HttpStatus.CONFLICT)).when(inventory).cancelReservation(id("hold"));
        if ("MISSING".equals(hotelState)) when(inventory.getHold(id("hold"))).thenThrow(status(HttpStatus.NOT_FOUND));
        else when(inventory.getHold(id("hold"))).thenReturn(new HoldResponse(id("hold"), hotelState, "2027-01-10T03:15:00Z"));
        var result = service.cancel(id("booking"), Initiator.COMPENSATION);
        assertThat(result.cancelled()).isTrue();
        assertThat(result.refundable()).isEqualTo(1_500_000);
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
    }

    @Test
    void cancelWithTheHotelHoldStillConfirmedIsRetryable() {
        Booking booking = leg(BookingStatus.CONFIRMED, new BigDecimal("1500000"));
        doThrow(status(HttpStatus.CONFLICT)).when(inventory).cancelReservation(id("hold"));
        when(inventory.getHold(id("hold"))).thenReturn(new HoldResponse(id("hold"), "CONFIRMED", "2027-01-10T03:15:00Z"));
        assertThatThrownBy(() -> service.cancel(id("booking"), Initiator.COMPENSATION)).isInstanceOf(HotelLegService.Unavailable.class);
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    void aConcurrentHoldForTheSameLegReleasesTheRoomsItTook() {
        when(inventory.holdRooms(any())).thenReturn(new HoldResponse(id("hold"), "HELD", "2027-01-10T03:15:00Z"));
        doThrow(new org.springframework.dao.DataIntegrityViolationException("bookings_order_leg_id_unique"))
                .when(bookings).saveAndFlush(any());
        assertThatThrownBy(() -> service.hold(holdCommand(offered(1_500_000)))).isInstanceOf(HotelLegService.LegAlreadyHeld.class);
        verify(inventory).releaseHold(id("hold"));
        verify(items, never()).save(any());
    }

    @Test
    void confirmPublishesTheOrderLegCashOnceWithTheAllocatedAmount() {
        leg(BookingStatus.PENDING, BigDecimal.ZERO);
        assertThat(service.confirm(id("booking"), COMMAND, 588_000)).isEqualTo(ConfirmOutcome.CONFIRMED);
        assertThat(service.confirm(id("booking"), COMMAND, 588_000)).isEqualTo(ConfirmOutcome.CONFIRMED);

        ArgumentCaptor<PaymentEvent> cash = ArgumentCaptor.forClass(PaymentEvent.class);
        verify(events, times(1)).publishOrderLegPaymentCompleted(cash.capture());
        PaymentEvent event = cash.getValue();
        assertThat(event.getAmount()).isEqualByComparingTo("588000");
        assertThat(event.getPaymentStatus()).isEqualTo("COMPLETED");
        assertThat(event.getPaymentMethod()).isEqualTo("ORDER");
        assertThat(event.getPaymentId()).isEqualTo(text(OrderLegPayments.paymentId(id("booking"))));
        assertThat(event.getTransactionId()).isEqualTo("order-leg:" + id("booking"));
        assertThat(event.getTransactionAt()).isEqualTo(NOW);
        assertThat(event.getCustomerId()).isEqualTo(text(id("owner")));
        assertThat(event.getUserId()).isEqualTo(text(id("owner")));
        assertThat(event.getHotelId()).isEqualTo(text(id("hotel")));
        assertThat(event.getRoomTypeId()).isEqualTo(text(id("room")));
        assertThat(event.getNights()).isEqualTo(3);
        assertThat(event.getRooms()).isEqualTo(1);
        assertThat(event.getBookingStatus()).isEqualTo("CONFIRMED");
        assertThat(event.getExecutionMode()).isNull();
        verify(events, never()).publishPaymentCompleted(any());
    }

    @Test
    void legOutcomesWithoutCashPublishNoOrderLegPayment() {
        leg(BookingStatus.PENDING, BigDecimal.ZERO);
        doThrow(new BookingService.HoldConfirmationException(status(HttpStatus.CONFLICT)))
                .when(bookingService).confirmBookingHold(id("booking"));
        when(inventory.holdRooms(any())).thenThrow(status(HttpStatus.CONFLICT));
        assertThat(service.confirm(id("booking"), COMMAND, 0)).isEqualTo(ConfirmOutcome.HOLD_EXPIRED);
        leg(BookingStatus.PENDING, BigDecimal.ZERO);
        service.release(id("booking"));
        verify(events, never()).publishOrderLegPaymentCompleted(any());
        verify(events, never()).publishOrderLegPaymentRefunded(any());
    }

    @Test
    void cancelPublishesTheRefundOnceAndItsReplayPublishesNothing() {
        leg(BookingStatus.CONFIRMED, new BigDecimal("588000"));
        assertThat(service.cancel(id("booking"), Initiator.COMPENSATION).refundable()).isEqualTo(588_000);
        assertThat(service.cancel(id("booking"), Initiator.COMPENSATION).refundable()).isEqualTo(588_000);
        assertThat(service.cancel(id("booking"), Initiator.GUEST).refundable()).isEqualTo(588_000);

        ArgumentCaptor<PaymentEvent> cash = ArgumentCaptor.forClass(PaymentEvent.class);
        verify(events, times(1)).publishOrderLegPaymentRefunded(cash.capture());
        PaymentEvent event = cash.getValue();
        assertThat(event.getAmount()).isEqualByComparingTo("588000");
        assertThat(event.getPaymentStatus()).isEqualTo("REFUNDED");
        assertThat(event.getPaymentMethod()).isEqualTo("ORDER");
        assertThat(event.getPaymentId()).isEqualTo(text(OrderLegPayments.paymentId(id("booking"))));
        assertThat(event.getTransactionId()).isEqualTo("order-leg-refund:" + id("booking"));
        assertThat(event.getTransactionAt()).isEqualTo(NOW);
        assertThat(event.getBookingStatus()).isEqualTo("CANCELLED");
        verify(events, never()).publishPaymentRefunded(any());
    }

    @Test
    void guestCancelWithNothingRefundablePublishesNoRefund() {
        leg(BookingStatus.CONFIRMED, BigDecimal.ZERO);
        var result = service.cancel(id("booking"), Initiator.GUEST);
        assertThat(result.cancelled()).isTrue();
        assertThat(result.refundable()).isZero();
        verify(events, never()).publishOrderLegPaymentRefunded(any());
    }

    @Test
    void refusedCancelPublishesNoRefund() {
        leg(BookingStatus.CONFIRMED, new BigDecimal("1500000"));
        assertThat(service(Instant.parse("2027-01-19T08:00:00Z")).cancel(id("booking"), Initiator.GUEST).cancelled()).isFalse();
        verify(events, never()).publishOrderLegPaymentRefunded(any());
    }
}
