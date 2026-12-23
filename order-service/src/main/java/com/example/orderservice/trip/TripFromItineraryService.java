package com.example.orderservice.trip;

import com.example.orderservice.domain.Trip;
import com.example.orderservice.domain.TripDay;
import com.example.orderservice.domain.TripItem;
import com.example.orderservice.domain.TripItemType;
import com.example.orderservice.repository.TripDayRepository;
import com.example.orderservice.repository.TripItemRepository;
import com.example.orderservice.repository.TripRepository;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.trip.TripItemValidator.Parsed;
import com.example.orderservice.trip.TripItemValidator.PlaceSelection;
import com.example.orderservice.trip.catalog.ListingCatalog;
import com.example.orderservice.trip.catalog.ListingCatalog.PlaceListing;
import com.example.orderservice.trip.dto.TripDtos.ItineraryDay;
import com.example.orderservice.trip.dto.TripDtos.ItineraryPlace;
import com.example.orderservice.trip.dto.TripDtos.TripDetail;
import com.example.orderservice.trip.dto.TripDtos.TripFromItinerary;
import com.example.orderservice.trip.dto.TripDtos.TripRequest;
import com.example.orderservice.web.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Saves a planned itinerary as one trip. The catalog is read before the transaction, so no lock is held across the network. */
@Service
public class TripFromItineraryService {

    static final int MAX_ITEMS = 40;

    private final TripRepository trips;
    private final TripDayRepository days;
    private final TripItemRepository items;
    private final TripService tripService;
    private final TripItemValidator validator;
    private final ListingCatalog catalog;
    private final TripViews views;
    private final ObjectMapper mapper;
    private final TransactionTemplate writeTx;

    public TripFromItineraryService(TripRepository trips, TripDayRepository days, TripItemRepository items, TripService tripService,
                                    TripItemValidator validator, ListingCatalog catalog, TripViews views, ObjectMapper mapper,
                                    PlatformTransactionManager transactionManager) {
        this.trips = trips;
        this.days = days;
        this.items = items;
        this.tripService = tripService;
        this.validator = validator;
        this.catalog = catalog;
        this.views = views;
        this.mapper = mapper;
        this.writeTx = new TransactionTemplate(transactionManager);
    }

    public record Saved(TripDetail trip, boolean created) {}

    public Saved save(CurrentUser user, TripFromItinerary request) {
        validate(request);
        String hash = hash(request);
        Optional<Saved> earlier = replay(user, request.requestId(), hash);
        if (earlier.isPresent()) return earlier.get();

        Map<UUID, PlaceListing> places = catalog.places(request.days().stream().flatMap(day -> day.items().stream())
                .map(ItineraryPlace::placeId).distinct().toList());
        try {
            return new Saved(writeTx.execute(status -> store(user, request, hash, places)), true);
        } catch (DataIntegrityViolationException concurrentSameRequest) {
            return replay(user, request.requestId(), hash).orElseThrow(() -> concurrentSameRequest);
        }
    }

    private Optional<Saved> replay(CurrentUser user, UUID requestId, String hash) {
        return trips.findByOwnerUserIdAndSourceRequestId(user.id(), requestId).map(trip -> {
            if (!hash.equals(trip.getSourceRequestHash())) {
                throw ApiException.conflict("REQUEST_ID_CONFLICT", "This request id was already used for another itinerary");
            }
            return new Saved(tripService.get(user, trip.getId()), false);
        });
    }

    private TripDetail store(CurrentUser user, TripFromItinerary request, String hash, Map<UUID, PlaceListing> places) {
        Trip trip = new Trip();
        trip.setOwnerUserId(user.id());
        trip.setTitle(request.title().strip());
        trip.setDestination(request.destination().strip());
        trip.setStartDate(request.startDate());
        trip.setEndDate(request.endDate());
        trip.setSourceRequestId(request.requestId());
        trip.setSourceRequestHash(hash);
        trips.saveAndFlush(trip);

        Map<LocalDate, List<ItineraryPlace>> planned = new HashMap<>();
        request.days().forEach(day -> planned.put(day.date(), day.items()));
        List<TripDay> tripDays = new ArrayList<>();
        List<TripItem> tripItems = new ArrayList<>();
        for (LocalDate date = trip.getStartDate(); !date.isAfter(trip.getEndDate()); date = date.plusDays(1)) {
            TripDay day = new TripDay();
            day.setTripId(trip.getId());
            day.setDayIndex(tripDays.size());
            day.setDayDate(date);
            tripDays.add(day);
            int order = 0;
            for (ItineraryPlace place : planned.getOrDefault(date, List.of())) {
                tripItems.add(item(trip, day, order++, place, places.get(place.placeId())));
            }
        }
        days.saveAllAndFlush(tripDays);
        items.saveAllAndFlush(tripItems);
        return views.detail(trip, tripDays, tripItems);
    }

    private TripItem item(Trip trip, TripDay day, int order, ItineraryPlace place, PlaceListing listing) {
        Parsed parsed = validator.parseSelection(TripItemType.PLACE, mapper.valueToTree(new PlaceSelection(place.placeId())),
                trip.getStartDate(), trip.getEndDate());
        TripItem item = new TripItem();
        item.setTripId(trip.getId());
        item.setTripDayId(day.getId());
        item.setItemType(TripItemType.PLACE);
        item.setSortOrder(order);
        item.setListingId(parsed.listingId());
        item.setSelection(parsed.selection());
        item.setDisplay(listing.display());
        item.setPlannedStart(place.plannedStart());
        item.setPlannedEnd(place.plannedEnd());
        return item;
    }

    private void validate(TripFromItinerary request) {
        if (request.requestId() == null) throw invalid("requestId", "is required");
        TripValidator.validate(new TripRequest(request.title(), request.destination(), request.startDate(), request.endDate(), null), false);
        if (request.days() == null || request.days().isEmpty()) throw invalid("days", "must not be empty");
        List<LocalDate> dates = new ArrayList<>();
        int count = 0;
        for (ItineraryDay day : request.days()) {
            if (day == null || day.date() == null || day.items() == null) throw invalid("days", "each day needs a date and items");
            if (!TripItemValidator.within(day.date(), request.startDate(), request.endDate())) throw invalid("days", "must fall inside the trip dates");
            if (dates.contains(day.date())) throw invalid("days", "must not repeat a date");
            dates.add(day.date());
            for (ItineraryPlace place : day.items()) {
                if (place == null || place.placeId() == null) throw invalid("days", "each item needs a placeId");
                validator.validatePlannedTimes(TripItemType.PLACE, place.plannedStart(), place.plannedEnd());
            }
            count += day.items().size();
        }
        if (count == 0 || count > MAX_ITEMS) throw invalid("days", "must hold 1 to " + MAX_ITEMS + " places");
    }

    private static ApiException invalid(String field, String message) {
        return TripErrors.validation(Map.of(field, message));
    }

    private String hash(TripFromItinerary request) {
        try {
            byte[] canonical = mapper.valueToTree(request).toString().getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
