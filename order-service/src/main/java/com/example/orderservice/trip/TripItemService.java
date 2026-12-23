package com.example.orderservice.trip;

import com.example.orderservice.domain.Trip;
import com.example.orderservice.domain.TripDay;
import com.example.orderservice.domain.TripItem;
import com.example.orderservice.domain.TripItemType;
import com.example.orderservice.repository.TripDayRepository;
import com.example.orderservice.repository.TripItemRepository;
import com.example.orderservice.repository.TripRepository;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.security.OwnerAccess;
import com.example.orderservice.trip.TripItemValidator.BusSelection;
import com.example.orderservice.trip.TripItemValidator.HotelSelection;
import com.example.orderservice.trip.TripItemValidator.Parsed;
import com.example.orderservice.trip.TripItemValidator.PlaceSelection;
import com.example.orderservice.trip.TripItemValidator.TourSelection;
import com.example.orderservice.trip.catalog.ListingCatalog;
import com.example.orderservice.trip.dto.TripDtos.ReorderRequest;
import com.example.orderservice.trip.dto.TripDtos.TripDayView;
import com.example.orderservice.trip.dto.TripDtos.TripItemInput;
import com.example.orderservice.trip.dto.TripDtos.TripItemUpdate;
import com.example.orderservice.trip.dto.TripDtos.TripItemView;
import com.example.orderservice.web.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Add and update call the public catalog, so they are not one transaction: a short read, then the provider calls
 * with no connection or lock held, then a short write that takes the trip row lock and re-checks everything the
 * read phase assumed. Every mutation locks the trip row first, then days and items.
 */
@Service
public class TripItemService {

    private final TripRepository trips;
    private final TripDayRepository days;
    private final TripItemRepository items;
    private final TripItemValidator validator;
    private final ListingCatalog catalog;
    private final TripViews views;
    private final ObjectMapper mapper;
    private final TransactionTemplate readTx;
    private final TransactionTemplate writeTx;

    public TripItemService(TripRepository trips, TripDayRepository days, TripItemRepository items,
                           TripItemValidator validator, ListingCatalog catalog, TripViews views, ObjectMapper mapper,
                           PlatformTransactionManager transactionManager) {
        this.trips = trips;
        this.days = days;
        this.items = items;
        this.validator = validator;
        this.catalog = catalog;
        this.views = views;
        this.mapper = mapper;
        this.readTx = new TransactionTemplate(transactionManager);
        this.readTx.setReadOnly(true);
        this.writeTx = new TransactionTemplate(transactionManager);
    }

    private record TripRange(LocalDate start, LocalDate end) {}

    private record ExistingItem(TripItemType type, Long version, TripRange range) {}

    /** Display snapshot plus the provider date a bus or tour is checked against the trip with. */
    private record Resolved(JsonNode display, LocalDate date) {}

    public TripItemView add(CurrentUser user, UUID tripId, UUID dayId, TripItemInput input) {
        TripRange range = readTx.execute(status -> {
            Trip trip = ownedTrip(user, tripId, false);
            days.findByIdAndTripId(dayId, tripId).orElseThrow(ApiException::notFound);
            return new TripRange(trip.getStartDate(), trip.getEndDate());
        });
        if (input == null) throw TripErrors.validation(Map.of("body", "is required"));
        TripItemType type = validator.parseType(input.type());
        validator.validateText(input.title(), input.note());
        validator.validateNote(type, input.note());
        validator.validatePlannedTimes(type, input.plannedStart(), input.plannedEnd());
        Boolean required = validator.resolveRequired(type, input.required(), null);
        Parsed parsed = validator.parseSelection(type, input.selection(), range.start(), range.end());
        Resolved resolved = resolve(type, parsed);
        checkRange(type, parsed, resolved, range);

        return writeTx.execute(status -> {
            Trip trip = ownedTrip(user, tripId, true);
            TripDay day = days.findByIdAndTripId(dayId, tripId).orElseThrow(ApiException::notFound);
            checkRange(type, parsed, resolved, new TripRange(trip.getStartDate(), trip.getEndDate()));

            TripItem item = new TripItem();
            item.setTripId(tripId);
            item.setTripDayId(day.getId());
            item.setItemType(type);
            item.setSortOrder(nextSortOrder(day.getId()));
            item.setTitle(blankToNull(input.title()));
            item.setNote(blankToNull(input.note()));
            item.setListingId(parsed.listingId());
            item.setRequired(required);
            item.setSelection(parsed.selection());
            item.setDisplay(resolved.display());
            item.setPlannedStart(input.plannedStart());
            item.setPlannedEnd(input.plannedEnd());
            items.saveAndFlush(item);
            return views.item(item);
        });
    }

    public TripItemView update(CurrentUser user, UUID tripId, UUID itemId, TripItemUpdate update) {
        ExistingItem existing = readTx.execute(status -> {
            Trip trip = ownedTrip(user, tripId, false);
            TripItem item = items.findByIdAndTripId(itemId, tripId).orElseThrow(ApiException::notFound);
            if (update == null || update.version() == null) throw TripErrors.validation(Map.of("version", "is required"));
            if (update.type() != null && !update.type().equals(item.getItemType().name())) {
                throw ApiException.badRequest("ITEM_TYPE_IMMUTABLE", "The item type cannot be changed");
            }
            if (!update.version().equals(item.getVersion())) throw TripErrors.staleVersion();
            if (update.dayId() != null) days.findByIdAndTripId(update.dayId(), tripId).orElseThrow(ApiException::notFound);
            return new ExistingItem(item.getItemType(), item.getVersion(), new TripRange(trip.getStartDate(), trip.getEndDate()));
        });
        TripItemType type = existing.type();
        validator.validateText(update.title(), update.note());
        validator.validatePlannedTimes(type, update.plannedStart(), update.plannedEnd());
        Boolean requiredGiven = update.required();
        validator.resolveRequired(type, requiredGiven, null);

        Parsed parsed = null;
        Resolved resolved = null;
        if (update.selection() != null) {
            parsed = validator.parseSelection(type, update.selection(), existing.range().start(), existing.range().end());
            resolved = resolve(type, parsed);
            checkRange(type, parsed, resolved, existing.range());
        }
        Parsed finalParsed = parsed;
        Resolved finalResolved = resolved;

        return writeTx.execute(status -> {
            Trip trip = ownedTrip(user, tripId, true);
            TripItem item = items.findByIdAndTripId(itemId, tripId).orElseThrow(ApiException::notFound);
            if (!existing.version().equals(item.getVersion())) throw TripErrors.staleVersion();
            TripDay targetDay = update.dayId() == null ? null
                    : days.findByIdAndTripId(update.dayId(), tripId).orElseThrow(ApiException::notFound);

            String title = merge(update.title(), item.getTitle());
            String note = merge(update.note(), item.getNote());
            validator.validateNote(type, note);
            if (finalParsed != null) {
                checkRange(type, finalParsed, finalResolved, new TripRange(trip.getStartDate(), trip.getEndDate()));
                item.setDisplay(finalResolved.display());
                item.setSelection(finalParsed.selection());
                item.setListingId(finalParsed.listingId());
            }
            item.setRequired(validator.resolveRequired(type, requiredGiven, item.getRequired()));
            item.setTitle(title);
            item.setNote(note);
            UUID previousDayId = item.getTripDayId();
            if (targetDay != null && !targetDay.getId().equals(previousDayId)) {
                int appended = nextSortOrder(targetDay.getId());
                item.setTripDayId(targetDay.getId());
                item.setSortOrder(appended);
                item.clearPlannedTimes();
            }
            if (update.plannedStart() != null) {
                item.setPlannedStart(update.plannedStart());
                item.setPlannedEnd(update.plannedEnd());
            }
            items.saveAndFlush(item);
            if (!item.getTripDayId().equals(previousDayId)) renumber(previousDayId);
            return views.item(item);
        });
    }

    public void delete(CurrentUser user, UUID tripId, UUID itemId) {
        writeTx.executeWithoutResult(status -> {
            ownedTrip(user, tripId, true);
            TripItem item = items.findByIdAndTripId(itemId, tripId).orElseThrow(ApiException::notFound);
            UUID dayId = item.getTripDayId();
            items.delete(item);
            items.flush();
            renumber(dayId);
        });
    }

    public TripDayView reorder(CurrentUser user, UUID tripId, UUID dayId, ReorderRequest request) {
        return writeTx.execute(status -> {
            ownedTrip(user, tripId, true);
            TripDay day = days.findByIdAndTripId(dayId, tripId).orElseThrow(ApiException::notFound);
            List<TripItem> dayItems = items.findByTripDayIdOrderBySortOrderAsc(dayId);
            List<UUID> requested = request == null ? null : request.itemIds();
            Set<UUID> existingIds = new HashSet<>();
            dayItems.forEach(item -> existingIds.add(item.getId()));
            if (requested == null || requested.size() != existingIds.size() || !existingIds.equals(new HashSet<>(requested))) {
                throw TripErrors.validation(Map.of("itemIds", "must list exactly the items of the day, once each"));
            }
            // The old times describe the old route through the day.
            if (!requested.equals(dayItems.stream().map(TripItem::getId).toList())) dayItems.forEach(TripItem::clearPlannedTimes);
            Map<UUID, TripItem> byId = new HashMap<>();
            dayItems.forEach(item -> byId.put(item.getId(), item));
            for (int index = 0; index < requested.size(); index++) {
                byId.get(requested.get(index)).setSortOrder(index);
            }
            items.saveAllAndFlush(dayItems);
            return views.day(day, dayItems);
        });
    }

    private Trip ownedTrip(CurrentUser user, UUID tripId, boolean lock) {
        return OwnerAccess.owned(lock ? trips.findByIdForUpdate(tripId) : trips.findById(tripId), Trip::getOwnerUserId, user);
    }

    private Resolved resolve(TripItemType type, Parsed parsed) {
        return switch (type) {
            case NOTE -> new Resolved(mapper.createObjectNode(), null);
            case PLACE -> new Resolved(catalog.place(((PlaceSelection) parsed.typed()).placeId()).display(), null);
            case HOTEL_STAY -> {
                HotelSelection hotel = (HotelSelection) parsed.typed();
                yield new Resolved(catalog.hotelRoom(hotel.hotelId(), hotel.roomTypeId()).display(), null);
            }
            case BUS_DEPARTURE -> {
                ListingCatalog.BusListing bus = catalog.busDeparture(((BusSelection) parsed.typed()).departureId());
                yield new Resolved(bus.display(), TripItemValidator.localDate(bus.departureAt()));
            }
            case TOUR_DEPARTURE -> {
                ListingCatalog.TourListing tour = catalog.tourDeparture(((TourSelection) parsed.typed()).departureId());
                yield new Resolved(tour.display(), tour.startDate());
            }
        };
    }

    private static void checkRange(TripItemType type, Parsed parsed, Resolved resolved, TripRange range) {
        boolean fits = switch (type) {
            case HOTEL_STAY -> {
                HotelSelection hotel = (HotelSelection) parsed.typed();
                yield TripItemValidator.nightsWithin(hotel.checkInDate(), hotel.checkOutDate(), range.start(), range.end());
            }
            case BUS_DEPARTURE, TOUR_DEPARTURE -> TripItemValidator.within(resolved.date(), range.start(), range.end());
            case PLACE, NOTE -> true;
        };
        if (!fits) throw TripErrors.itemOutsideTripDates();
    }

    private int nextSortOrder(UUID dayId) {
        return items.findByTripDayIdOrderBySortOrderAsc(dayId).stream().mapToInt(TripItem::getSortOrder).max().orElse(-1) + 1;
    }

    private void renumber(UUID dayId) {
        List<TripItem> remaining = items.findByTripDayIdOrderBySortOrderAsc(dayId);
        for (int index = 0; index < remaining.size(); index++) remaining.get(index).setSortOrder(index);
        items.saveAllAndFlush(remaining);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /** Null keeps the current value; an empty string clears it. */
    private static String merge(String given, String current) {
        return given == null ? current : blankToNull(given);
    }
}
