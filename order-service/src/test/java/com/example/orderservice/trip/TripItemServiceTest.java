package com.example.orderservice.trip;

import com.example.orderservice.domain.Trip;
import com.example.orderservice.domain.TripDay;
import com.example.orderservice.domain.TripItem;
import com.example.orderservice.domain.TripItemType;
import com.example.orderservice.repository.TripDayRepository;
import com.example.orderservice.repository.TripItemRepository;
import com.example.orderservice.repository.TripRepository;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.trip.dto.TripDtos.ReorderRequest;
import com.example.orderservice.trip.dto.TripDtos.TripItemInput;
import com.example.orderservice.trip.dto.TripDtos.TripItemUpdate;
import com.example.orderservice.trip.dto.TripDtos.TripItemView;
import com.example.orderservice.web.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TripItemServiceTest {

    final UUID owner = UUID.randomUUID();
    final CurrentUser user = new CurrentUser(owner, "USER");
    final TripRepository trips = mock(TripRepository.class);
    final TripDayRepository days = mock(TripDayRepository.class);
    final TripItemRepository items = mock(TripItemRepository.class);
    final TripReadRepository reads = mock(TripReadRepository.class);
    final FakeListingCatalog catalog = new FakeListingCatalog();
    final List<TripItem> stored = new ArrayList<>();
    TripItemService service;
    Trip trip;
    TripDay day;

    @BeforeEach
    void setUp() {
        trip = TripFixtures.trip(owner, "2027-01-10", "2027-01-13");
        day = new TripDay();
        day.setTripId(trip.getId());
        day.setDayIndex(0);
        day.setDayDate(LocalDate.parse("2027-01-10"));
        when(trips.findById(trip.getId())).thenReturn(Optional.of(trip));
        when(trips.findByIdForUpdate(trip.getId())).thenReturn(Optional.of(trip));
        when(days.findByIdAndTripId(day.getId(), trip.getId())).thenReturn(Optional.of(day));
        when(items.saveAndFlush(any(TripItem.class))).thenAnswer(call -> {
            TripItem item = call.getArgument(0);
            if (!stored.contains(item)) {
                stored.add(item);
                TripFixtures.setVersion(item, 0L);
            }
            return item;
        });
        when(items.findByTripDayIdOrderBySortOrderAsc(any())).thenAnswer(call ->
                stored.stream().filter(item -> item.getTripDayId().equals(call.getArgument(0))).toList());
        when(items.findByIdAndTripId(any(), any())).thenAnswer(call ->
                stored.stream().filter(item -> item.getId().equals(call.getArgument(0))).findFirst());
        when(reads.findActiveOrders(anyCollection(), anyCollection())).thenReturn(List.of());
        service = new TripItemService(trips, days, items, new TripItemValidator(TripFixtures.MAPPER), catalog,
                new TripViews(reads), TripFixtures.MAPPER, mock(PlatformTransactionManager.class));
    }

    JsonNode json(String raw) {
        try {
            return TripFixtures.MAPPER.readTree(raw);
        } catch (Exception ex) {
            throw new IllegalArgumentException(ex);
        }
    }

    TripItemView add(String type, Boolean required, String selection) {
        return service.add(user, trip.getId(), day.getId(), new TripItemInput(type, null, null, required, json(selection), null, null));
    }

    TripItemView addNote(String note) {
        return service.add(user, trip.getId(), day.getId(), new TripItemInput("NOTE", null, note, null, null, null, null));
    }

    String hotel(UUID room, String in, String out) {
        return "{\"hotelId\":\"%s\",\"roomTypeId\":\"%s\",\"checkInDate\":\"%s\",\"checkOutDate\":\"%s\",\"quantity\":1,\"adults\":2}"
                .formatted(UUID.randomUUID(), room, in, out);
    }

    String bus(UUID departure, String... seats) {
        return "{\"departureId\":\"%s\",\"seatCodes\":[%s]}".formatted(departure,
                String.join(",", java.util.Arrays.stream(seats).map(seat -> "\"" + seat + "\"").toList()));
    }

    String tour(UUID departure, int slots) {
        return "{\"departureId\":\"%s\",\"slots\":%d}".formatted(departure, slots);
    }

    ApiException fails(Runnable action) {
        try {
            action.run();
        } catch (ApiException expected) {
            return expected;
        }
        throw new AssertionError("Expected an ApiException");
    }

    @Test
    void hotelStayDefaultsToRequiredAndStoresDisplaySnapshot() {
        UUID room = UUID.randomUUID();
        catalog.rooms.put(room, true);
        TripItemView view = add("HOTEL_STAY", null, hotel(room, "2027-01-10", "2027-01-13"));
        assertThat(view.required()).isTrue();
        assertThat(view.display().path("hotelName").asText()).isEqualTo("Sea View");
        assertThat(view.selection().path("children").asInt()).isZero();
        assertThat(stored.get(0).getListingId()).isEqualTo(room);
    }

    @Test
    void tourDefaultsToOptionalAndBusToRequired() {
        UUID bus = UUID.randomUUID();
        UUID tour = UUID.randomUUID();
        catalog.buses.put(bus, Instant.parse("2027-01-10T01:00:00Z"));
        catalog.tours.put(tour, LocalDate.parse("2027-01-11"));
        assertThat(add("BUS_DEPARTURE", null, bus(bus, "A01", "A02")).required()).isTrue();
        assertThat(add("TOUR_DEPARTURE", null, tour(tour, 2)).required()).isFalse();
        assertThat(stored.get(1).getSortOrder()).isEqualTo(1);
    }

    @Test
    void explicitRequiredOverridesDefault() {
        UUID tour = UUID.randomUUID();
        catalog.tours.put(tour, LocalDate.parse("2027-01-11"));
        assertThat(add("TOUR_DEPARTURE", true, tour(tour, 2)).required()).isTrue();
    }

    @Test
    void requiredIsRejectedOnPlaceAndNote() {
        UUID place = UUID.randomUUID();
        catalog.places.put(place, true);
        ApiException placeError = fails(() -> add("PLACE", true, "{\"placeId\":\"%s\"}".formatted(place)));
        assertThat(placeError.getCode()).isEqualTo("VALIDATION_FAILED");
        assertThat(placeError.getFields()).containsKey("required");
        assertThat(fails(() -> service.add(user, trip.getId(), day.getId(), new TripItemInput("NOTE", null, "x", false, null, null, null))).getCode())
                .isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void placeAndNoteHaveNullRequired() {
        UUID place = UUID.randomUUID();
        catalog.places.put(place, true);
        assertThat(add("PLACE", null, "{\"placeId\":\"%s\"}".formatted(place)).required()).isNull();
        TripItemView note = addNote("Bring a hat");
        assertThat(note.required()).isNull();
        assertThat(note.type()).isEqualTo(TripItemType.NOTE);
    }

    @Test
    void blankNoteIsRejected() {
        assertThat(fails(() -> addNote(" ")).getFields()).containsKey("note");
    }

    @Test
    void missingListingIsNotFound() {
        ApiException error = fails(() -> add("PLACE", null, "{\"placeId\":\"%s\"}".formatted(UUID.randomUUID())));
        assertThat(error.getStatus().value()).isEqualTo(404);
        assertThat(error.getCode()).isEqualTo("LISTING_NOT_FOUND");
        assertThat(stored).isEmpty();
    }

    @Test
    void unpublishedTourIsNotFound() {
        assertThat(fails(() -> add("TOUR_DEPARTURE", null, tour(UUID.randomUUID(), 1))).getCode()).isEqualTo("LISTING_NOT_FOUND");
    }

    @Test
    void providerDownIsServiceUnavailableAndNothingIsStored() {
        catalog.down = true;
        ApiException error = fails(() -> add("BUS_DEPARTURE", null, bus(UUID.randomUUID(), "A01")));
        assertThat(error.getStatus().value()).isEqualTo(503);
        assertThat(error.getCode()).isEqualTo("DEPENDENCY_UNAVAILABLE");
        assertThat(stored).isEmpty();
    }

    @Test
    void hotelNightsOutsideTripAreRejectedBeforeAnyProviderCall() {
        catalog.down = true;
        assertThat(fails(() -> add("HOTEL_STAY", null, hotel(UUID.randomUUID(), "2027-01-12", "2027-01-15"))).getCode())
                .isEqualTo("ITEM_OUTSIDE_TRIP_DATES");
        assertThat(fails(() -> add("HOTEL_STAY", null, hotel(UUID.randomUUID(), "2027-01-09", "2027-01-11"))).getCode())
                .isEqualTo("ITEM_OUTSIDE_TRIP_DATES");
    }

    @Test
    void hotelCheckOutMustFollowCheckIn() {
        ApiException error = fails(() -> add("HOTEL_STAY", null, hotel(UUID.randomUUID(), "2027-01-12", "2027-01-12")));
        assertThat(error.getCode()).isEqualTo("VALIDATION_FAILED");
        assertThat(error.getFields()).containsKey("selection.checkOutDate");
    }

    @Test
    void hotelCheckOutOnDayAfterLastTripNightIsAllowed() {
        UUID room = UUID.randomUUID();
        catalog.rooms.put(room, true);
        assertThat(add("HOTEL_STAY", null, hotel(room, "2027-01-12", "2027-01-14")).selection().path("checkOutDate").asText())
                .isEqualTo("2027-01-14");
    }

    @Test
    void busAndTourDatesMustFallInTripRange() {
        UUID bus = UUID.randomUUID();
        UUID tour = UUID.randomUUID();
        catalog.buses.put(bus, Instant.parse("2027-01-14T00:00:00Z"));
        catalog.tours.put(tour, LocalDate.parse("2027-01-09"));
        assertThat(fails(() -> add("BUS_DEPARTURE", null, bus(bus, "A01"))).getCode()).isEqualTo("ITEM_OUTSIDE_TRIP_DATES");
        assertThat(fails(() -> add("TOUR_DEPARTURE", null, tour(tour, 1))).getCode()).isEqualTo("ITEM_OUTSIDE_TRIP_DATES");
    }

    @Test
    void busDepartureUsesVietnamLocalDate() {
        UUID bus = UUID.randomUUID();
        // 2027-01-13T20:00Z is already 2027-01-14 in Asia/Ho_Chi_Minh, one day after the trip ends.
        catalog.buses.put(bus, Instant.parse("2027-01-13T20:00:00Z"));
        assertThat(fails(() -> add("BUS_DEPARTURE", null, bus(bus, "A01"))).getCode()).isEqualTo("ITEM_OUTSIDE_TRIP_DATES");
    }

    @Test
    void invalidSelectionsAreValidationErrors() {
        UUID id = UUID.randomUUID();
        assertThat(fails(() -> add("BUS_DEPARTURE", null, bus(id, "a1"))).getFields()).containsKey("selection.seatCodes");
        assertThat(fails(() -> add("BUS_DEPARTURE", null, bus(id, "A1", "A1"))).getFields()).containsKey("selection.seatCodes");
        assertThat(fails(() -> add("TOUR_DEPARTURE", null, tour(id, 21))).getFields()).containsKey("selection.slots");
        assertThat(fails(() -> add("PLACE", null, "{}")).getFields()).containsKey("selection.placeId");
        assertThat(fails(() -> add("SPA", null, "{}")).getFields()).containsKey("type");
    }

    @Test
    void otherUsersTripIsNotFound() {
        CurrentUser stranger = new CurrentUser(UUID.randomUUID(), "USER");
        ApiException error = fails(() -> service.add(stranger, trip.getId(), day.getId(), new TripItemInput("NOTE", null, "x", null, null, null, null)));
        assertThat(error.getStatus().value()).isEqualTo(404);
    }

    @Test
    void adminCannotMutate() {
        CurrentUser admin = new CurrentUser(UUID.randomUUID(), "ADMIN");
        assertThat(fails(() -> service.add(admin, trip.getId(), day.getId(), new TripItemInput("NOTE", null, "x", null, null, null, null)))
                .getStatus().value()).isEqualTo(404);
    }

    @Test
    void unknownDayIsNotFound() {
        ApiException error = fails(() -> service.add(user, trip.getId(), UUID.randomUUID(), new TripItemInput("NOTE", null, "x", null, null, null, null)));
        assertThat(error.getStatus().value()).isEqualTo(404);
    }

    @Test
    void updateWithStaleVersionConflicts() {
        TripItemView note = addNote("x");
        ApiException error = fails(() -> service.update(user, trip.getId(), note.id(),
                new TripItemUpdate(7L, null, null, null, "y", null, null, null, null)));
        assertThat(error.getStatus().value()).isEqualTo(409);
        assertThat(error.getCode()).isEqualTo("STALE_VERSION");
    }

    @Test
    void updateCannotChangeType() {
        TripItemView note = addNote("x");
        assertThat(fails(() -> service.update(user, trip.getId(), note.id(),
                new TripItemUpdate(0L, "PLACE", null, null, "y", null, null, null, null))).getCode()).isEqualTo("ITEM_TYPE_IMMUTABLE");
    }

    @Test
    void updateRevalidatesSelectionAndKeepsRequiredWhenOmitted() {
        UUID bus = UUID.randomUUID();
        catalog.buses.put(bus, Instant.parse("2027-01-10T01:00:00Z"));
        TripItemView added = add("BUS_DEPARTURE", false, bus(bus, "A01"));
        TripItemView updated = service.update(user, trip.getId(), added.id(),
                new TripItemUpdate(0L, null, null, "Morning bus", null, null, json(bus(bus, "B01", "B02")), null, null));
        assertThat(updated.required()).isFalse();
        assertThat(updated.selection().path("seatCodes")).hasSize(2);
        catalog.buses.remove(bus);
        assertThat(fails(() -> service.update(user, trip.getId(), added.id(),
                new TripItemUpdate(0L, null, null, null, null, null, json(bus(bus, "B01")), null, null))).getCode()).isEqualTo("LISTING_NOT_FOUND");
    }

    @Test
    void reorderRequiresExactlyTheDaysItems() {
        TripItemView first = addNote("a");
        TripItemView second = addNote("b");
        when(items.saveAllAndFlush(anyList())).thenAnswer(call -> call.getArgument(0));
        assertThat(service.reorder(user, trip.getId(), day.getId(), new ReorderRequest(List.of(second.id(), first.id()))).items())
                .extracting(TripItemView::id).containsExactly(second.id(), first.id());
        assertThat(fails(() -> service.reorder(user, trip.getId(), day.getId(), new ReorderRequest(List.of(first.id())))).getCode())
                .isEqualTo("VALIDATION_FAILED");
        assertThat(fails(() -> service.reorder(user, trip.getId(), day.getId(), new ReorderRequest(List.of(first.id(), first.id())))).getCode())
                .isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void requiredToggleOnlyKeepsTitleAndNote() {
        UUID tour = UUID.randomUUID();
        catalog.tours.put(tour, LocalDate.parse("2027-01-11"));
        TripItemView added = service.add(user, trip.getId(), day.getId(),
                new TripItemInput("TOUR_DEPARTURE", "Sunset", "Meet at 5", null, json(tour(tour, 2)), null, null));
        TripItemView updated = service.update(user, trip.getId(), added.id(),
                new TripItemUpdate(0L, null, null, null, null, true, null, null, null));
        assertThat(updated.required()).isTrue();
        assertThat(updated.title()).isEqualTo("Sunset");
        assertThat(updated.note()).isEqualTo("Meet at 5");
        assertThat(updated.selection().path("slots").asInt()).isEqualTo(2);
    }

    @Test
    void emptyStringClearsTitleButNoteOnANoteItemCannotBeCleared() {
        TripItemView note = service.add(user, trip.getId(), day.getId(), new TripItemInput("NOTE", "Pack", "Hat", null, null, null, null));
        TripItemView cleared = service.update(user, trip.getId(), note.id(), new TripItemUpdate(0L, null, null, "", null, null, null, null, null));
        assertThat(cleared.title()).isNull();
        assertThat(cleared.note()).isEqualTo("Hat");
        assertThat(fails(() -> service.update(user, trip.getId(), note.id(),
                new TripItemUpdate(cleared.version(), null, null, null, "", null, null, null, null))).getFields()).containsKey("note");
    }

    @Test
    void writePhaseRechecksDatesAgainstTheLockedTrip() {
        UUID bus = UUID.randomUUID();
        catalog.buses.put(bus, Instant.parse("2027-01-13T01:00:00Z"));
        Trip shrunk = TripFixtures.trip(owner, "2027-01-10", "2027-01-11");
        when(trips.findById(trip.getId())).thenReturn(Optional.of(trip));
        when(trips.findByIdForUpdate(trip.getId())).thenReturn(Optional.of(shrunk));
        assertThat(fails(() -> add("BUS_DEPARTURE", null, bus(bus, "A01"))).getCode()).isEqualTo("ITEM_OUTSIDE_TRIP_DATES");
        assertThat(stored).isEmpty();
    }
}
