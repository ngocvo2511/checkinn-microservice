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
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class TripItemService {

    private final TripRepository trips;
    private final TripDayRepository days;
    private final TripItemRepository items;
    private final TripItemValidator validator;
    private final ListingCatalog catalog;
    private final TripViews views;
    private final ObjectMapper mapper;

    public TripItemService(TripRepository trips, TripDayRepository days, TripItemRepository items,
                           TripItemValidator validator, ListingCatalog catalog, TripViews views, ObjectMapper mapper) {
        this.trips = trips;
        this.days = days;
        this.items = items;
        this.validator = validator;
        this.catalog = catalog;
        this.views = views;
        this.mapper = mapper;
    }

    @Transactional
    public TripItemView add(CurrentUser user, UUID tripId, UUID dayId, TripItemInput input) {
        Trip trip = ownedTrip(user, tripId);
        TripDay day = days.findByIdAndTripId(dayId, tripId).orElseThrow(ApiException::notFound);
        if (input == null) throw TripErrors.validation(Map.of("body", "is required"));
        TripItemType type = validator.parseType(input.type());
        validator.validateText(input.title(), input.note());
        validator.validateNote(type, input.note());
        Boolean required = validator.resolveRequired(type, input.required(), null);
        Parsed parsed = validator.parseSelection(type, input.selection(), trip.getStartDate(), trip.getEndDate());
        JsonNode display = lookup(type, parsed, trip);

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
        item.setDisplay(display);
        items.saveAndFlush(item);
        return views.item(item);
    }

    @Transactional
    public TripItemView update(CurrentUser user, UUID tripId, UUID itemId, TripItemUpdate update) {
        Trip trip = ownedTrip(user, tripId);
        TripItem item = items.findByIdAndTripId(itemId, tripId).orElseThrow(ApiException::notFound);
        if (update == null || update.version() == null) throw TripErrors.validation(Map.of("version", "is required"));
        if (update.type() != null && !update.type().equals(item.getItemType().name())) {
            throw ApiException.badRequest("ITEM_TYPE_IMMUTABLE", "The item type cannot be changed");
        }
        if (!update.version().equals(item.getVersion())) throw TripErrors.staleVersion();

        TripItemType type = item.getItemType();
        UUID previousDayId = item.getTripDayId();
        TripDay targetDay = update.dayId() == null ? null
                : days.findByIdAndTripId(update.dayId(), tripId).orElseThrow(ApiException::notFound);
        validator.validateText(update.title(), update.note());
        validator.validateNote(type, update.note());
        Boolean required = validator.resolveRequired(type, update.required(), item.getRequired());

        if (update.selection() != null) {
            Parsed parsed = validator.parseSelection(type, update.selection(), trip.getStartDate(), trip.getEndDate());
            item.setDisplay(lookup(type, parsed, trip));
            item.setSelection(parsed.selection());
            item.setListingId(parsed.listingId());
        }
        item.setRequired(required);
        item.setTitle(blankToNull(update.title()));
        item.setNote(blankToNull(update.note()));
        if (targetDay != null && !targetDay.getId().equals(previousDayId)) {
            int appended = nextSortOrder(targetDay.getId());
            item.setTripDayId(targetDay.getId());
            item.setSortOrder(appended);
        }
        items.saveAndFlush(item);
        if (!item.getTripDayId().equals(previousDayId)) renumber(previousDayId);
        return views.item(item);
    }

    @Transactional
    public void delete(CurrentUser user, UUID tripId, UUID itemId) {
        ownedTrip(user, tripId);
        TripItem item = items.findByIdAndTripId(itemId, tripId).orElseThrow(ApiException::notFound);
        UUID dayId = item.getTripDayId();
        items.delete(item);
        items.flush();
        renumber(dayId);
    }

    @Transactional
    public TripDayView reorder(CurrentUser user, UUID tripId, UUID dayId, ReorderRequest request) {
        ownedTrip(user, tripId);
        TripDay day = days.findByIdAndTripId(dayId, tripId).orElseThrow(ApiException::notFound);
        List<TripItem> dayItems = items.findByTripDayIdOrderBySortOrderAsc(dayId);
        List<UUID> requested = request == null ? null : request.itemIds();
        Set<UUID> existingIds = new HashSet<>();
        dayItems.forEach(item -> existingIds.add(item.getId()));
        if (requested == null || requested.size() != existingIds.size() || !existingIds.equals(new HashSet<>(requested))) {
            throw TripErrors.validation(Map.of("itemIds", "must list exactly the items of the day, once each"));
        }
        Map<UUID, TripItem> byId = new HashMap<>();
        dayItems.forEach(item -> byId.put(item.getId(), item));
        for (int index = 0; index < requested.size(); index++) {
            byId.get(requested.get(index)).setSortOrder(index);
        }
        items.saveAllAndFlush(dayItems);
        return views.day(day, dayItems);
    }

    private Trip ownedTrip(CurrentUser user, UUID tripId) {
        return OwnerAccess.owned(trips.findById(tripId), Trip::getOwnerUserId, user);
    }

    private JsonNode lookup(TripItemType type, Parsed parsed, Trip trip) {
        return switch (type) {
            case NOTE -> mapper.createObjectNode();
            case PLACE -> catalog.place(((PlaceSelection) parsed.typed()).placeId()).display();
            case HOTEL_STAY -> {
                HotelSelection hotel = (HotelSelection) parsed.typed();
                yield catalog.hotelRoom(hotel.hotelId(), hotel.roomTypeId()).display();
            }
            case BUS_DEPARTURE -> {
                ListingCatalog.BusListing bus = catalog.busDeparture(((BusSelection) parsed.typed()).departureId());
                if (!TripItemValidator.within(TripItemValidator.localDate(bus.departureAt()), trip.getStartDate(), trip.getEndDate())) {
                    throw TripErrors.itemOutsideTripDates();
                }
                yield bus.display();
            }
            case TOUR_DEPARTURE -> {
                ListingCatalog.TourListing tour = catalog.tourDeparture(((TourSelection) parsed.typed()).departureId());
                if (!TripItemValidator.within(tour.startDate(), trip.getStartDate(), trip.getEndDate())) {
                    throw TripErrors.itemOutsideTripDates();
                }
                yield tour.display();
            }
        };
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
}
