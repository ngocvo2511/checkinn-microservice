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
import com.example.bookingservice.integration.hotel.dto.HoldRequest;
import com.example.bookingservice.integration.hotel.dto.HoldResponse;
import com.example.bookingservice.messaging.BookingStatusSnapshots;
import com.example.bookingservice.messaging.HotelEventPublisher;
import com.example.bookingservice.messaging.OrderLegPayments;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Hotel rooms sold as one leg of an order. The booking id is both the hold_ref and the leg_ref. */
@Service
public class HotelLegService {

    public static final String CURRENCY = "VND";
    public static final int POLICY_VERSION = 1;

    public record Rooms(UUID hotelId, UUID roomTypeId, LocalDate checkIn, LocalDate checkOut, int quantity, int adults, int children) {}

    public record Quote(long unitPrice, long totalPrice, String currency, String policyCode, int policyVersion, Instant expiresAt) {}

    public record Contact(String name, String email, String phone) {}

    public record HoldCommand(UUID commandId, UUID orderId, UUID orderLegId, UUID ownerUserId, Rooms rooms, Quote quote,
                              Contact contact) {}

    public enum HoldOutcome { HELD, CONFLICT, NOT_SELLABLE, PRICE_CHANGED }

    public record HoldResult(HoldOutcome outcome, UUID holdRef, Instant expiresAt, Quote currentQuote) {}

    public enum ConfirmOutcome { CONFIRMED, HOLD_EXPIRED, CONFLICT }

    public enum ReleaseOutcome { RELEASED, ALREADY_CONFIRMED }

    public enum Initiator { GUEST, COMPENSATION }

    public record CancelResult(boolean cancelled, long refundable) {}

    public static final class UnknownLeg extends RuntimeException {
        public UnknownLeg() {
            super("Unknown leg reference");
        }
    }

    public static final class LegAlreadyHeld extends RuntimeException {
        public LegAlreadyHeld() {
            super("This order leg already has a booking");
        }
    }

    public static final class InvalidCommand extends RuntimeException {
        public InvalidCommand(String message) {
            super(message);
        }
    }

    /** A dependency outcome is unknown; the caller retries with the same command_id. */
    public static final class Unavailable extends RuntimeException {
        public Unavailable() {
            super("Hotel inventory unavailable");
        }
    }

    private static final Set<BookingStatus> CONFIRMED_STATES =
            Set.of(BookingStatus.CONFIRMED, BookingStatus.CHECKED_IN, BookingStatus.CHECKED_OUT, BookingStatus.NO_SHOW);

    private final BookingRepository bookings;
    private final BookingItemRepository items;
    private final BookingService bookingService;
    private final HotelAvailabilityClient inventory;
    private final CancellationPolicy policy;
    private final HotelEventPublisher events;
    private final LegPendingHolds pendingHolds;
    private final Duration quoteTtl;
    private final Clock clock;

    public HotelLegService(BookingRepository bookings, BookingItemRepository items, BookingService bookingService,
                           HotelAvailabilityClient inventory, CancellationPolicy policy, HotelEventPublisher events,
                           LegPendingHolds pendingHolds, @Value("${leg-provider.quote-ttl:PT15M}") Duration quoteTtl, Clock clock) {
        if (quoteTtl == null || quoteTtl.isNegative() || quoteTtl.isZero())
            throw new IllegalStateException("leg-provider.quote-ttl must be positive");
        this.bookings = bookings;
        this.items = items;
        this.bookingService = bookingService;
        this.inventory = inventory;
        this.policy = policy;
        this.events = events;
        this.pendingHolds = pendingHolds;
        this.quoteTtl = quoteTtl;
        this.clock = clock;
    }

    public Optional<Quote> quote(Rooms rooms) {
        return offer(rooms).map(Priced::quote);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public HoldResult hold(HoldCommand command) {
        // Taken after the command lock, never before it, so every path locks command then leg.
        bookings.lockCreationCommand("leg:" + command.orderLegId());
        if (bookings.findByOrderLegId(command.orderLegId()).isPresent()) throw new LegAlreadyHeld();
        Optional<Priced> found = offer(command.rooms());
        if (found.isEmpty()) return new HoldResult(HoldOutcome.NOT_SELLABLE, null, null, null);
        Priced current = found.get();
        Instant now = clock.instant();
        if (!matches(command.quote(), current.quote(), now))
            return new HoldResult(HoldOutcome.PRICE_CHANGED, null, null, current.quote());

        Rooms rooms = command.rooms();
        // Derived from command_id so a retry after a lost response gets hotel-service's original hold back.
        HoldResponse hold = takeRooms(rooms.roomTypeId(), rooms.checkIn(), rooms.checkOut(), rooms.quantity(),
                inventoryCommand("leg-hold", command.commandId()));
        if (hold == null) return new HoldResult(HoldOutcome.CONFLICT, null, null, null);
        Instant expiresAt = expiry(hold);
        if (!"HELD".equals(hold.status()) || !expiresAt.isAfter(now)) return new HoldResult(HoldOutcome.CONFLICT, null, null, null);

        Booking booking = Booking.builder()
                .userId(command.ownerUserId())
                .hotelId(rooms.hotelId())
                .hotelName(current.offer().hotel().name())
                .checkInDate(rooms.checkIn())
                .checkOutDate(rooms.checkOut())
                .adults(rooms.adults())
                .children(rooms.children())
                .status(BookingStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(current.quote().totalPrice()))
                .paidAmount(BigDecimal.ZERO)
                .voucherDiscount(BigDecimal.ZERO)
                .pointsDiscountAmount(BigDecimal.ZERO)
                .contactName(command.contact().name())
                .contactEmail(command.contact().email())
                .contactPhone(command.contact().phone())
                .holdId(hold.holdId())
                .holdExpiresAt(LocalDateTime.ofInstant(expiresAt, ZoneId.systemDefault()))
                .bookingMode(BookingMode.ORDER_BACKED)
                .orderId(command.orderId())
                .orderLegId(command.orderLegId())
                .build();
        policy.snapshot(booking, CancellationPolicy.VERSION);
        try {
            booking = bookings.saveAndFlush(booking);
        } catch (DataIntegrityViolationException duplicateLeg) {
            returnLapsedHold(hold.holdId());
            throw new LegAlreadyHeld();
        }
        BookingItem item = BookingItem.builder()
                .booking(booking)
                .roomTypeId(rooms.roomTypeId())
                .roomTypeName(current.offer().room().name())
                .ratePlanId(current.offer().room().id())
                .checkInDate(rooms.checkIn())
                .checkOutDate(rooms.checkOut())
                .quantity(rooms.quantity())
                .unitPrice(current.offer().unitPrice())
                .nights(current.offer().nights())
                .subtotal(current.offer().totalAmount())
                .taxFee(BigDecimal.ZERO)
                .cancellationPolicy(CancellationPolicy.VERSION)
                .build();
        items.save(item);
        booking.setItems(new ArrayList<>(List.of(item)));
        publish(booking);
        return new HoldResult(HoldOutcome.HELD, booking.getId(), expiresAt, current.quote());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public ConfirmOutcome confirm(UUID holdRef, UUID commandId, long paidAmount) {
        Booking booking = lockLeg(holdRef).orElseThrow(UnknownLeg::new);
        if (paidAmount < 0 || BigDecimal.valueOf(paidAmount).compareTo(booking.getTotalAmount()) > 0)
            throw new InvalidCommand("paid_amount must be between 0 and the quoted total");
        BigDecimal paid = paidAmount > 0 ? BigDecimal.valueOf(paidAmount) : booking.getTotalAmount();
        if (CONFIRMED_STATES.contains(booking.getStatus())) return ConfirmOutcome.CONFIRMED;
        if (booking.getOrderLegClosedAt() != null) return ConfirmOutcome.CONFLICT;

        if (booking.getStatus() == BookingStatus.PENDING) {
            try {
                bookingService.confirmBookingHold(booking.getId());
                return confirmed(booking, paid);
            } catch (BookingService.HoldConfirmationException failed) {
                if (!finalized(failed.getCause())) throw new Unavailable();
            }
        }

        // Paid at the last moment: the hold lapsed, so take the same rooms once more if they are still free.
        // hotel-service keeps counting a lapsed hold until its cleanup runs, so return those rooms first.
        returnLapsedHold(booking.getHoldId());
        BookingItem item = onlyItem(booking);
        HoldResponse rehold = takeRooms(item.getRoomTypeId(), booking.getCheckInDate(), booking.getCheckOutDate(),
                item.getQuantity(), inventoryCommand("leg-rehold", commandId));
        if (rehold == null || !Set.of("HELD", "CONFIRMED").contains(rehold.status())) return holdExpired(booking);
        booking.setHoldId(rehold.holdId());
        booking.setHoldExpiresAt(LocalDateTime.ofInstant(expiry(rehold), ZoneId.systemDefault()));
        pendingHolds.record(booking.getId(), rehold.holdId());
        try {
            inventory.confirmHold(rehold.holdId());
        } catch (HttpClientErrorException rejected) {
            if (!finalized(rejected)) throw new Unavailable();
            returnLapsedHold(rehold.holdId());
            pendingHolds.clear(booking.getId());
            return holdExpired(booking);
        } catch (RestClientException unavailable) {
            throw new Unavailable();
        }
        return confirmed(booking, paid);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public ReleaseOutcome release(UUID holdRef) {
        Optional<Booking> found = lockLeg(holdRef);
        if (found.isEmpty()) return ReleaseOutcome.RELEASED;
        Booking booking = found.get();
        if (wasConfirmed(booking)) return ReleaseOutcome.ALREADY_CONFIRMED;
        if (booking.getStatus() == BookingStatus.PENDING) {
            try {
                bookingService.releaseBookingHold(booking.getId());
            } catch (HttpClientErrorException rejected) {
                if (!finalized(rejected)) throw new Unavailable();
                freeConfirmedRemainder(booking.getHoldId());
            } catch (RestClientException unavailable) {
                throw new Unavailable();
            }
            booking.setStatus(BookingStatus.CANCELLED);
            publish(booking);
        }
        freePendingHolds(booking, null);
        if (booking.getOrderLegClosedAt() == null) booking.setOrderLegClosedAt(clock.instant());
        bookings.save(booking);
        return ReleaseOutcome.RELEASED;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public CancelResult cancel(UUID legRef, Initiator initiator) {
        if (initiator == null) throw new IllegalArgumentException("initiator is required");
        Booking booking = lockLeg(legRef).orElseThrow(UnknownLeg::new);
        if (booking.getStatus() == BookingStatus.CANCELLED && wasConfirmed(booking)) {
            BigDecimal stored = booking.getOrderRefundableAmount();
            return new CancelResult(true, stored == null ? 0 : wholeVnd(stored));
        }
        if (booking.getStatus() != BookingStatus.CONFIRMED) return new CancelResult(false, 0);
        long paid = wholeVnd(booking.getPaidAmount());
        if (initiator == Initiator.GUEST && (!policy.beforeCheckIn(booking) || !policy.freeCancellationAllowed(booking)))
            return new CancelResult(false, 0);
        long refundable = paid;
        try {
            inventory.cancelReservation(booking.getHoldId());
        } catch (HttpClientErrorException rejected) {
            if (!freed(holdStatus(booking.getHoldId()))) throw new Unavailable();
        } catch (RestClientException unavailable) {
            throw new Unavailable();
        }
        freePendingHolds(booking, booking.getHoldId());
        booking.setStatus(BookingStatus.CANCELLED);
        booking.setOrderLegClosedAt(clock.instant());
        booking.setOrderRefundableAmount(BigDecimal.valueOf(refundable));
        bookings.save(booking);
        publish(booking);
        if (refundable > 0)
            events.publishOrderLegPaymentRefunded(OrderLegPayments.refunded(booking, BigDecimal.valueOf(refundable), booking.getOrderLegClosedAt()));
        return new CancelResult(true, refundable);
    }

    private record Priced(BookingService.OrderLegOffer offer, Quote quote) {}

    private Optional<Priced> offer(Rooms rooms) {
        BookingService.OrderLegOffer offer;
        try {
            offer = bookingService.priceOrderLeg(rooms.hotelId(), rooms.roomTypeId(), rooms.checkIn(), rooms.checkOut(),
                    rooms.quantity(), rooms.adults(), rooms.children());
        } catch (IllegalArgumentException notSellable) {
            return Optional.empty();
        } catch (ResponseStatusException dependency) {
            if (dependency.getStatusCode().value() == HttpStatus.CONFLICT.value()) return Optional.empty();
            throw new Unavailable();
        }
        BigDecimal unit = offer.unitPrice(), total = offer.totalAmount();
        if (unit.stripTrailingZeros().scale() > 0 || total.stripTrailingZeros().scale() > 0) return Optional.empty();
        Quote quote = new Quote(unit.longValueExact(), total.longValueExact(), CURRENCY, CancellationPolicy.VERSION,
                POLICY_VERSION, clock.instant().plus(quoteTtl));
        return Optional.of(new Priced(offer, quote));
    }

    private static boolean matches(Quote offered, Quote current, Instant now) {
        return offered != null && offered.expiresAt() != null && offered.expiresAt().isAfter(now)
                && offered.unitPrice() == current.unitPrice() && offered.totalPrice() == current.totalPrice()
                && CURRENCY.equals(offered.currency()) && current.policyCode().equals(offered.policyCode())
                && offered.policyVersion() == current.policyVersion();
    }

    /** Returns null when hotel-service refused the rooms. */
    private HoldResponse takeRooms(UUID roomTypeId, LocalDate checkIn, LocalDate checkOut, int quantity, UUID inventoryCommand) {
        HoldResponse hold;
        try {
            hold = inventory.holdRooms(new HoldRequest(roomTypeId, checkIn, checkOut, quantity, inventoryCommand));
        } catch (HttpClientErrorException rejected) {
            if (rejected.getStatusCode().value() == HttpStatus.CONFLICT.value()) return null;
            throw new Unavailable();
        } catch (RestClientException unavailable) {
            throw new Unavailable();
        }
        if (hold == null || hold.holdId() == null || hold.status() == null) throw new Unavailable();
        return hold;
    }

    private ConfirmOutcome confirmed(Booking booking, BigDecimal paid) {
        booking.setStatus(BookingStatus.CONFIRMED);
        booking.setPaidAmount(paid);
        bookings.save(booking);
        pendingHolds.clear(booking.getId());
        publish(booking);
        events.publishOrderLegPaymentCompleted(OrderLegPayments.completed(booking, clock.instant()));
        return ConfirmOutcome.CONFIRMED;
    }

    private ConfirmOutcome holdExpired(Booking booking) {
        boolean changed = booking.getStatus() != BookingStatus.CANCELLED;
        booking.setStatus(BookingStatus.CANCELLED);
        booking.setOrderLegClosedAt(clock.instant());
        bookings.save(booking);
        if (changed) publish(booking);
        return ConfirmOutcome.HOLD_EXPIRED;
    }

    /** Frees re-holds whose Confirm transaction may have been lost, except the one the booking now owns. */
    private void freePendingHolds(Booking booking, UUID keep) {
        for (UUID holdId : pendingHolds.holdIds(booking.getId())) {
            if (holdId.equals(keep)) continue;
            String status = holdStatus(holdId);
            try {
                if ("HELD".equals(status)) inventory.releaseHold(holdId);
                else if ("CONFIRMED".equals(status)) inventory.cancelReservation(holdId);
            } catch (HttpClientErrorException alreadyFinal) {
                if (!freed(holdStatus(holdId))) throw new Unavailable();
            } catch (RestClientException unavailable) {
                throw new Unavailable();
            }
        }
        pendingHolds.clear(booking.getId());
    }

    /** hotel-service holds are HELD, CONFIRMED or RELEASED; an unknown hold holds nothing. */
    private static boolean freed(String holdStatus) {
        return holdStatus == null || "RELEASED".equals(holdStatus);
    }

    private void returnLapsedHold(UUID holdId) {
        if (holdId == null) return;
        try {
            inventory.releaseHold(holdId);
        } catch (HttpClientErrorException alreadyFinal) {
            if (!finalized(alreadyFinal)) throw new Unavailable();
        } catch (RestClientException unavailable) {
            throw new Unavailable();
        }
    }

    // A confirm can reach hotel-service and then lose its booking transaction; never leave those rooms sold.
    private void freeConfirmedRemainder(UUID holdId) {
        if (!"CONFIRMED".equals(holdStatus(holdId))) return;
        try {
            inventory.cancelReservation(holdId);
        } catch (RestClientException unavailable) {
            throw new Unavailable();
        }
    }

    private String holdStatus(UUID holdId) {
        try {
            HoldResponse hold = inventory.getHold(holdId);
            return hold == null ? null : hold.status();
        } catch (HttpClientErrorException.NotFound missing) {
            return null;
        } catch (RestClientException unavailable) {
            throw new Unavailable();
        }
    }

    private Optional<Booking> lockLeg(UUID bookingId) {
        return bookings.findByIdForUpdate(bookingId).filter(Booking::isOrderBacked);
    }

    private static boolean wasConfirmed(Booking booking) {
        return CONFIRMED_STATES.contains(booking.getStatus())
                || (booking.getStatus() == BookingStatus.CANCELLED && booking.getPaidAmount() != null && booking.getPaidAmount().signum() > 0);
    }

    private static boolean finalized(Throwable failure) {
        return failure instanceof HttpClientErrorException rejected
                && (rejected.getStatusCode().value() == HttpStatus.CONFLICT.value() || rejected.getStatusCode().value() == HttpStatus.NOT_FOUND.value());
    }

    private static BookingItem onlyItem(Booking booking) {
        if (booking.getItems() == null || booking.getItems().size() != 1) throw new IllegalStateException("Order-backed booking must have one item");
        return booking.getItems().getFirst();
    }

    private static Instant expiry(HoldResponse hold) {
        try {
            return Instant.parse(hold.expiresAt());
        } catch (DateTimeParseException | NullPointerException invalid) {
            throw new Unavailable();
        }
    }

    private static long wholeVnd(BigDecimal amount) {
        return amount == null ? 0 : amount.setScale(0, java.math.RoundingMode.UNNECESSARY).longValueExact();
    }

    private static UUID inventoryCommand(String step, UUID commandId) {
        return UUID.nameUUIDFromBytes((step + ":" + commandId).getBytes(StandardCharsets.UTF_8));
    }

    private void publish(Booking booking) {
        events.publishBookingStatus(BookingStatusSnapshots.from(booking));
    }
}
