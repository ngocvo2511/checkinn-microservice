package com.example.orderservice.trip;

import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.trip.dto.TripDtos.*;
import com.example.orderservice.web.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Saving itineraries and planned times on a real PostgreSQL; opt-in like {@link TripConcurrencyDbTest}. */
@Import(TripFromItineraryService.class)
class TripFromItineraryDbTest extends TripConcurrencyDbTest {

    private static final LocalDate START = LocalDate.parse("2027-01-10");

    @Autowired TripFromItineraryService service;

    private final List<UUID> places = new ArrayList<>();

    @BeforeEach
    void somePlaces() {
        for (int i = 0; i < 12; i++) places.add(UUID.randomUUID());
        places.forEach(id -> catalog.places.put(id, true));
        catalog.batchCalls = 0;
    }

    private TripFromItinerary request(UUID requestId, String title) {
        List<ItineraryDay> plan = new ArrayList<>();
        for (int day = 0; day < 3; day++) {
            List<ItineraryPlace> stops = new ArrayList<>();
            for (int i = 0; i < 4; i++) stops.add(new ItineraryPlace(places.get(day * 4 + i), LocalTime.of(8 + 2 * i, 0), LocalTime.of(9 + 2 * i, 30)));
            plan.add(new ItineraryDay(START.plusDays(day), stops));
        }
        return new TripFromItinerary(requestId, title, "Đà Lạt", START, START.plusDays(2), plan);
    }

    private static List<LocalTime> starts(TripDayView day) {
        return day.items().stream().map(TripItemView::plannedStart).toList();
    }

    private void assertCode(String code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo(code));
    }

    @Test
    void savesAllDaysInOrderWithOneCatalogCall() {
        TripDetail saved = service.save(user, request(UUID.randomUUID(), "Trip")).trip();

        TripDetail read = tripService.get(user, saved.id());
        assertThat(catalog.batchCalls).isEqualTo(1);
        assertThat(read.itemCount()).isEqualTo(12);
        for (int day = 0; day < 3; day++) {
            assertThat(read.days().get(day).items()).extracting(i -> i.selection().path("placeId").asText())
                    .containsExactlyElementsOf(places.subList(day * 4, day * 4 + 4).stream().map(UUID::toString).toList());
            assertThat(starts(read.days().get(day))).containsExactly(LocalTime.of(8, 0), LocalTime.of(10, 0), LocalTime.of(12, 0), LocalTime.of(14, 0));
        }
    }

    @Test
    void repeatsReturnTheSameTripAndOtherUsersGetTheirOwn() {
        UUID requestId = UUID.randomUUID();
        var first = service.save(user, request(requestId, "Trip"));
        var second = service.save(user, request(requestId, "Trip"));
        var stranger = service.save(new CurrentUser(UUID.randomUUID(), "USER"), request(requestId, "Trip"));

        assertThat(first.created()).isTrue();
        assertThat(second.created()).isFalse();
        assertThat(second.trip().id()).isEqualTo(first.trip().id());
        assertThat(stranger.created()).isTrue();
        assertThat(stranger.trip().id()).isNotEqualTo(first.trip().id());
        assertCode("REQUEST_ID_CONFLICT", () -> service.save(user, request(requestId, "Other title")));
    }

    @Test
    void concurrentIdenticalRequestsCreateOneTrip() throws Exception {
        for (int round = 0; round < 5; round++) {
            var request = request(UUID.randomUUID(), "Trip");
            List<Object> outcomes = race(() -> service.save(user, request), () -> service.save(user, request));
            assertThat(outcomes).allMatch(o -> o instanceof TripFromItineraryService.Saved, outcomes.toString());
            assertThat(outcomes.stream().map(o -> ((TripFromItineraryService.Saved) o).trip().id()).distinct()).hasSize(1);
        }
    }

    @Test
    void anUnknownPlaceOrABadRequestStoresNothing() {
        long before = trips.count();
        var valid = request(UUID.randomUUID(), "Trip");
        catalog.places.remove(places.get(7));
        assertCode("LISTING_NOT_FOUND", () -> service.save(user, valid));
        catalog.places.put(places.get(7), true);

        var outside = new ArrayList<>(valid.days());
        outside.add(new ItineraryDay(START.plusDays(3), List.of()));
        var backwards = List.of(new ItineraryDay(START, List.of(new ItineraryPlace(places.get(0), LocalTime.of(10, 0), LocalTime.of(9, 0)))));
        var half = List.of(new ItineraryDay(START, List.of(new ItineraryPlace(places.get(0), LocalTime.of(10, 0), null))));
        var tooMany = List.of(new ItineraryDay(START, java.util.Collections.nCopies(41, new ItineraryPlace(places.get(0), null, null))));
        for (List<ItineraryDay> days : List.<List<ItineraryDay>>of(outside, backwards, half, tooMany, List.of(), List.of(valid.days().get(0), valid.days().get(0)))) {
            assertCode("VALIDATION_FAILED", () -> service.save(user, new TripFromItinerary(UUID.randomUUID(), "Trip", "Đà Lạt", START, START.plusDays(2), days)));
        }
        assertCode("VALIDATION_FAILED", () -> service.save(user, request(null, "Trip")));
        assertThat(trips.count()).isEqualTo(before);
    }

    @Test
    void plannedTimesAreClearedOnlyWhereTheyBecameWrong() {
        TripDetail trip = service.save(user, request(UUID.randomUUID(), "Trip")).trip();
        List<UUID> dayTwo = trip.days().get(1).items().stream().map(TripItemView::id).toList();

        itemService.reorder(user, trip.id(), trip.days().get(1).id(), new ReorderRequest(dayTwo));
        assertThat(starts(tripService.get(user, trip.id()).days().get(1))).as("unchanged order").doesNotContainNull();

        itemService.reorder(user, trip.id(), trip.days().get(1).id(), new ReorderRequest(dayTwo.reversed()));
        itemService.delete(user, trip.id(), trip.days().get(0).items().get(1).id());
        TripItemView moved = trip.days().get(0).items().get(0);
        itemService.update(user, trip.id(), moved.id(), new TripItemUpdate(moved.version(), null, trip.days().get(2).id(), null, null, null, null, null, null));

        TripDetail read = tripService.get(user, trip.id());
        assertThat(starts(read.days().get(0))).containsExactly(LocalTime.of(12, 0), LocalTime.of(14, 0));
        assertThat(starts(read.days().get(1))).containsOnlyNulls();
        assertThat(starts(read.days().get(2))).containsExactly(LocalTime.of(8, 0), LocalTime.of(10, 0), LocalTime.of(12, 0), LocalTime.of(14, 0), null);

        tripService.update(user, trip.id(), new TripRequest("Trip", "Đà Lạt", START, START.plusDays(3), read.version()));
        TripDetail longer = tripService.get(user, trip.id());
        assertThat(starts(longer.days().get(2))).contains(LocalTime.of(8, 0));

        tripService.update(user, trip.id(), new TripRequest("Trip", "Đà Lạt", START.minusDays(1), START.plusDays(3), longer.version()));
        assertThat(tripService.get(user, trip.id()).days()).allSatisfy(day -> assertThat(starts(day)).allMatch(java.util.Objects::isNull));
    }

    @Test
    void onlyPlacesAcceptPlannedTimes() {
        TripDetail trip = newTrip("2027-01-10", "2027-01-11");
        UUID day = trip.days().get(0).id();
        var selection = TripFixtures.MAPPER.createObjectNode().put("placeId", places.get(0).toString());

        assertCode("VALIDATION_FAILED", () -> itemService.add(user, trip.id(), day,
                new TripItemInput("NOTE", null, "x", null, null, LocalTime.of(9, 0), LocalTime.of(10, 0))));
        assertCode("VALIDATION_FAILED", () -> itemService.add(user, trip.id(), day,
                new TripItemInput("PLACE", null, null, null, selection, LocalTime.of(10, 0), LocalTime.of(9, 0))));
        TripItemView added = itemService.add(user, trip.id(), day, new TripItemInput("PLACE", null, null, null, selection, LocalTime.of(9, 0), LocalTime.of(10, 0)));
        assertThat(TripFixtures.MAPPER.valueToTree(added).path("plannedStart").asText()).isEqualTo("09:00");
    }
}
