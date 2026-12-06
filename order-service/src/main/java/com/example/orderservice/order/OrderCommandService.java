package com.example.orderservice.order;

import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.LegType;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.Trip;
import com.example.orderservice.domain.TripItemType;
import com.example.orderservice.repository.OrderLegRepository;
import com.example.orderservice.repository.OrderRepository;
import com.example.orderservice.repository.TripRepository;
import com.example.orderservice.saga.LegRequests;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.saga.OrderLocks;
import com.example.orderservice.saga.OrderSagaService;
import com.example.orderservice.saga.SagaEngine;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.security.OwnerAccess;
import com.example.orderservice.trip.TripErrors;
import com.example.orderservice.trip.TripItemValidator;
import com.example.orderservice.trip.TripItemValidator.BusSelection;
import com.example.orderservice.trip.TripItemValidator.HotelSelection;
import com.example.orderservice.trip.TripItemValidator.TourSelection;
import com.example.orderservice.trip.catalog.ListingCatalog;
import com.example.orderservice.web.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/** Owner actions on an order (O4, O5, O11 before payment). Each mutation takes the order lock first. */
@Service
public class OrderCommandService {

    private final OrderLocks locks;
    private final SagaEngine engine;
    private final OrderQueryService queries;
    private final OrderRepository orders;
    private final OrderLegRepository legs;
    private final TripRepository trips;
    private final TripItemValidator validator;
    private final ListingCatalog catalog;
    private final TransactionTemplate readTx;
    private final TransactionTemplate writeTx;
    private final Clock clock;

    public OrderCommandService(OrderLocks locks, SagaEngine engine, OrderQueryService queries, OrderRepository orders,
                               OrderLegRepository legs, TripRepository trips, TripItemValidator validator,
                               ListingCatalog catalog, PlatformTransactionManager transactionManager, Clock clock) {
        this.locks = locks;
        this.engine = engine;
        this.queries = queries;
        this.orders = orders;
        this.legs = legs;
        this.trips = trips;
        this.validator = validator;
        this.catalog = catalog;
        this.readTx = new TransactionTemplate(transactionManager);
        this.readTx.setReadOnly(true);
        this.writeTx = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    private record Target(LegType legType, LocalDate tripStart, LocalDate tripEnd) {}

    /** The replacement's display and service times come from the catalog, never from the leg it replaces. */
    private record Candidate(JsonNode selection, JsonNode display) {}

    /**
     * Same phases as trip item edits: a short read, the catalog call with no connection or lock held, then the
     * order lock and a re-check of everything the read assumed.
     */
    public OrderViews.OrderDetail replace(UUID orderId, UUID legId, JsonNode selection, CurrentUser user) {
        Target target = readTx.execute(status -> {
            Order order = OwnerAccess.owned(orders.findById(orderId), Order::getOwnerUserId, user);
            OrderLeg failed = legs.findById(legId).filter(l -> l.getOrderId().equals(orderId)).orElseThrow(ApiException::notFound);
            // Orders outlive their trip; without it only the provider's own rules apply.
            Optional<Trip> trip = Optional.ofNullable(order.getTripId()).flatMap(trips::findById);
            return new Target(failed.getLegType(), trip.map(Trip::getStartDate).orElse(LocalDate.MIN),
                    trip.map(Trip::getEndDate).orElse(LocalDate.MAX));
        });
        Candidate candidate = resolve(target, selection);

        return writeTx.execute(status -> {
            LockedOrder locked = locks.lockOwned(orderId, user);
            Order order = locked.order();
            OrderLeg failed = locked.findLeg(legId).orElseThrow(ApiException::notFound);
            Optional<OrderLeg> existing = locked.replacementOf(failed);
            if (existing.isPresent() && existing.get().getProviderItem().equals(candidate.selection())) return queries.detail(order);
            requireNotExpired(order);
            if (order.getState() != OrderState.NEEDS_REPLACEMENT || failed.getState() != LegState.HOLD_FAILED || existing.isPresent()) {
                throw ApiException.conflict("LEG_NOT_REPLACEABLE", "Only a failed leg of an order waiting for a replacement can be replaced");
            }
            if (order.getReplacementsUsed() >= Order.MAX_REPLACEMENTS) {
                throw ApiException.conflict("REPLACEMENT_LIMIT_REACHED", "This order has used all its replacements");
            }
            engine.replace(locked, failed, candidate.selection(), candidate.display());
            return queries.detail(order);
        });
    }

    private Candidate resolve(Target target, JsonNode selection) {
        TripItemType itemType = switch (target.legType()) {
            case HOTEL -> TripItemType.HOTEL_STAY;
            case BUS -> TripItemType.BUS_DEPARTURE;
            case TOUR -> TripItemType.TOUR_DEPARTURE;
        };
        TripItemValidator.Parsed parsed = validator.parseSelection(itemType, selection, target.tripStart(), target.tripEnd());
        try {
            LegRequests.item(target.legType(), parsed.selection());
        } catch (IllegalArgumentException invalid) {
            throw ApiException.invalid("selection", invalid.getMessage());
        }
        JsonNode display;
        LocalDate serviceDate;
        switch (target.legType()) {
            case HOTEL -> {
                HotelSelection hotel = (HotelSelection) parsed.typed();
                display = catalog.hotelRoom(hotel.hotelId(), hotel.roomTypeId()).display();
                serviceDate = null;
            }
            case BUS -> {
                ListingCatalog.BusListing bus = catalog.busDeparture(((BusSelection) parsed.typed()).departureId());
                display = bus.display();
                serviceDate = TripItemValidator.localDate(bus.departureAt());
            }
            case TOUR -> {
                ListingCatalog.TourListing tour = catalog.tourDeparture(((TourSelection) parsed.typed()).departureId());
                display = tour.display();
                serviceDate = tour.startDate();
            }
            default -> throw new IllegalStateException();
        }
        if (serviceDate != null && !TripItemValidator.within(serviceDate, target.tripStart(), target.tripEnd())) {
            throw TripErrors.itemOutsideTripDates();
        }
        return new Candidate(parsed.selection(), display);
    }

    @Transactional
    public OrderViews.OrderDetail drop(UUID orderId, UUID legId, CurrentUser user) {
        LockedOrder locked = locks.lockOwned(orderId, user);
        Order order = locked.order();
        OrderLeg leg = locked.findLeg(legId).orElseThrow(ApiException::notFound);
        if (leg.getState() == LegState.DROPPED) return queries.detail(order);
        requireNotExpired(order);
        if (order.getState() != OrderState.NEEDS_REPLACEMENT || leg.getState() != LegState.HOLD_FAILED
                || locked.replacementOf(leg).isPresent()) {
            throw ApiException.conflict("LEG_NOT_DROPPABLE", "Only a failed leg of an order waiting for a replacement can be dropped");
        }
        if (leg.isRequired()) throw ApiException.conflict("LEG_REQUIRED", "A required leg cannot be dropped; replace it or cancel the order");
        if (locked.currentLegs().size() <= 1) throw ApiException.conflict("NO_LEGS_LEFT", "Dropping this leg would leave no leg; cancel instead");
        engine.drop(locked, leg);
        return queries.detail(order);
    }

    /** Before payment only; cancelling confirmed legs is the per-leg cancellation flow. */
    @Transactional
    public OrderViews.OrderDetail cancel(UUID orderId, CurrentUser user) {
        LockedOrder locked = locks.lockOwned(orderId, user);
        Order order = locked.order();
        if (order.getState() == OrderState.CANCELLED) return queries.detail(order);
        if (!SagaEngine.PRE_PAYMENT.contains(order.getState())) {
            throw ApiException.conflict("ORDER_NOT_CANCELLABLE", "The order cannot be cancelled in its current state");
        }
        if (locked.hasCapturedPaymentUnderReview()) {
            throw ApiException.conflict("PAYMENT_IN_PROGRESS", "A payment of this order is under review");
        }
        engine.abandon(locked, OrderState.CANCELLED, "OWNER_CANCELLED");
        return queries.detail(order);
    }

    /** The same deadlines the expiry job uses, so a guest cannot act on an order it is about to expire. */
    private void requireNotExpired(Order order) {
        if (order.getState() == OrderState.EXPIRED || OrderSagaService.expired(order, clock.instant())) {
            throw ApiException.conflict("ORDER_EXPIRED", "The order has expired");
        }
    }
}
