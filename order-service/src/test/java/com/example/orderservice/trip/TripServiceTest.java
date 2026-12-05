package com.example.orderservice.trip;

import com.example.orderservice.domain.Trip;
import com.example.orderservice.domain.TripDay;
import com.example.orderservice.domain.TripItem;
import com.example.orderservice.domain.TripItemType;
import com.example.orderservice.repository.TripDayRepository;
import com.example.orderservice.repository.TripItemRepository;
import com.example.orderservice.repository.TripRepository;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.trip.dto.TripDtos.TripDetail;
import com.example.orderservice.trip.dto.TripDtos.TripRequest;
import com.example.orderservice.web.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TripServiceTest {

    final UUID owner = UUID.randomUUID();
    final CurrentUser user = new CurrentUser(owner, "USER");
    final TripRepository trips = mock(TripRepository.class);
    final TripDayRepository days = mock(TripDayRepository.class);
    final TripItemRepository items = mock(TripItemRepository.class);
    final TripReadRepository reads = mock(TripReadRepository.class);
    TripService service;

    @BeforeEach
    void setUp() {
        when(trips.saveAndFlush(any(Trip.class))).thenAnswer(call -> call.getArgument(0));
        when(days.saveAll(any())).thenAnswer(call -> call.getArgument(0));
        when(reads.findActiveOrders(anyCollection(), anyCollection())).thenReturn(List.of());
        service = new TripService(trips, days, items, new TripItemValidator(TripFixtures.MAPPER), new TripViews(reads));
    }

    TripRequest request(String start, String end, Long version) {
        return new TripRequest("  Da Nang  ", "Da Nang", LocalDate.parse(start), LocalDate.parse(end), version);
    }

    ApiException fails(Runnable action) {
        try {
            action.run();
        } catch (ApiException expected) {
            return expected;
        }
        throw new AssertionError("Expected an ApiException");
    }

    List<TripDay> existingDays(Trip trip) {
        List<TripDay> result = new ArrayList<>();
        for (int i = 0; i <= trip.getEndDate().toEpochDay() - trip.getStartDate().toEpochDay(); i++) {
            TripDay day = new TripDay();
            day.setTripId(trip.getId());
            day.setDayIndex(i);
            day.setDayDate(trip.getStartDate().plusDays(i));
            result.add(day);
        }
        return result;
    }

    TripItem itemOn(TripDay day, TripItemType type, String selection) throws Exception {
        TripItem item = new TripItem();
        item.setTripId(day.getTripId());
        item.setTripDayId(day.getId());
        item.setItemType(type);
        item.setRequired(type.sellable() ? true : null);
        item.setSelection(TripFixtures.MAPPER.readTree(selection));
        item.setDisplay(TripFixtures.MAPPER.readTree("{}"));
        return item;
    }

    Trip tripWith(String start, String end, List<TripDay> existing, List<TripItem> existingItems) {
        Trip trip = TripFixtures.trip(owner, start, end);
        when(trips.findById(trip.getId())).thenReturn(Optional.of(trip));
        when(trips.findByIdForUpdate(trip.getId())).thenReturn(Optional.of(trip));
        when(days.findByTripIdOrderByDayIndexAsc(trip.getId())).thenReturn(existing);
        when(items.findByTripIdOrderBySortOrderAsc(trip.getId())).thenReturn(existingItems);
        return trip;
    }

    @Test
    void createGeneratesOneDayPerDateAndTrimsText() {
        TripDetail detail = service.create(user, request("2027-01-10", "2027-01-13", null));
        assertThat(detail.days()).extracting(d -> d.date().toString())
                .containsExactly("2027-01-10", "2027-01-11", "2027-01-12", "2027-01-13");
        assertThat(detail.dayCount()).isEqualTo(4);
        assertThat(detail.title()).isEqualTo("Da Nang");
        ArgumentCaptor<Trip> saved = ArgumentCaptor.forClass(Trip.class);
        verify(trips).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getOwnerUserId()).isEqualTo(owner);
    }

    @Test
    void createRejectsInvalidRangeAndBlankFields() {
        ApiException error = fails(() -> service.create(user,
                new TripRequest(" ", "", LocalDate.parse("2027-01-10"), LocalDate.parse("2027-01-09"), null)));
        assertThat(error.getCode()).isEqualTo("VALIDATION_FAILED");
        assertThat(error.getFields()).containsKeys("title", "destination", "endDate");
        assertThat(fails(() -> service.create(user, new TripRequest("t", "d", null, null, null))).getFields())
                .containsKeys("startDate", "endDate");
    }

    @Test
    void createRejectsTripsLongerThanThirtyDays() {
        assertThat(fails(() -> service.create(user, request("2027-01-01", "2027-01-31", null))).getCode()).isEqualTo("TRIP_TOO_LONG");
        assertThat(service.create(user, request("2027-01-01", "2027-01-30", null)).days()).hasSize(30);
    }

    @Test
    void listRejectsBadPaging() {
        assertThat(fails(() -> service.list(user, 0, 51)).getFields()).containsKey("size");
        assertThat(fails(() -> service.list(user, -1, 10)).getFields()).containsKey("page");
        assertThat(fails(() -> service.list(user, 0, 0)).getFields()).containsKey("size");
    }

    @Test
    void anotherUsersTripIsNotFoundButAdminMayRead() {
        Trip trip = tripWith("2027-01-10", "2027-01-11", null, List.of());
        when(days.findByTripIdOrderByDayIndexAsc(trip.getId())).thenReturn(existingDays(trip));
        assertThat(fails(() -> service.get(new CurrentUser(UUID.randomUUID(), "USER"), trip.getId())).getStatus().value()).isEqualTo(404);
        assertThat(service.get(new CurrentUser(UUID.randomUUID(), "ADMIN"), trip.getId()).days()).hasSize(2);
    }

    @Test
    void adminCannotUpdateOrDelete() {
        Trip trip = tripWith("2027-01-10", "2027-01-11", List.of(), List.of());
        CurrentUser admin = new CurrentUser(UUID.randomUUID(), "ADMIN");
        assertThat(fails(() -> service.update(admin, trip.getId(), request("2027-01-10", "2027-01-11", 3L))).getStatus().value()).isEqualTo(404);
        assertThat(fails(() -> service.delete(admin, trip.getId())).getStatus().value()).isEqualTo(404);
        verify(trips, never()).delete(any());
    }

    @Test
    void updateWithStaleVersionConflicts() {
        Trip trip = tripWith("2027-01-10", "2027-01-13", List.of(), List.of());
        ApiException error = fails(() -> service.update(user, trip.getId(), request("2027-01-10", "2027-01-13", 2L)));
        assertThat(error.getStatus().value()).isEqualTo(409);
        assertThat(error.getCode()).isEqualTo("STALE_VERSION");
        assertThat(fails(() -> service.update(user, trip.getId(), request("2027-01-10", "2027-01-13", null))).getFields())
                .containsKey("version");
    }

    @Test
    void shrinkingRangeOverDayWithItemsIsRejected() throws Exception {
        List<TripDay> existing = existingDays(TripFixtures.trip(owner, "2027-01-10", "2027-01-13"));
        Trip trip = tripWith("2027-01-10", "2027-01-13", existing, List.of(itemOn(existing.get(3), TripItemType.NOTE, "{}")));
        ApiException error = fails(() -> service.update(user, trip.getId(), request("2027-01-10", "2027-01-12", 3L)));
        assertThat(error.getStatus().value()).isEqualTo(409);
        assertThat(error.getCode()).isEqualTo("TRIP_DAYS_NOT_EMPTY");
        verify(days, never()).deleteAll(any());
    }

    @Test
    void shrinkingOverEmptyDaysDropsThemAndKeepsTheRest() {
        List<TripDay> existing = existingDays(TripFixtures.trip(owner, "2027-01-10", "2027-01-13"));
        Trip trip = tripWith("2027-01-10", "2027-01-13", existing, List.of());
        service.update(user, trip.getId(), request("2027-01-10", "2027-01-11", 3L));
        ArgumentCaptor<List<TripDay>> removed = ArgumentCaptor.forClass(List.class);
        verify(days).deleteAll(removed.capture());
        assertThat(removed.getValue()).containsExactlyInAnyOrder(existing.get(2), existing.get(3));
        assertThat(trip.getEndDate()).isEqualTo(LocalDate.parse("2027-01-11"));
    }

    @Test
    void movingStartReindexesKeptDaysAndAddsNewOnes() {
        List<TripDay> existing = existingDays(TripFixtures.trip(owner, "2027-01-10", "2027-01-12"));
        Trip trip = tripWith("2027-01-10", "2027-01-12", existing, List.of());
        service.update(user, trip.getId(), request("2027-01-09", "2027-01-12", 3L));
        assertThat(existing).extracting(TripDay::getDayIndex).containsExactly(1, 2, 3);
        ArgumentCaptor<List<TripDay>> added = ArgumentCaptor.forClass(List.class);
        verify(days).saveAll(added.capture());
        assertThat(added.getValue()).singleElement().satisfies(day -> {
            assertThat(day.getDayDate()).isEqualTo(LocalDate.parse("2027-01-09"));
            assertThat(day.getDayIndex()).isZero();
        });
    }

    @Test
    void keptHotelItemFallingOutsideNewRangeIsRejected() throws Exception {
        List<TripDay> existing = existingDays(TripFixtures.trip(owner, "2027-01-10", "2027-01-13"));
        TripItem hotel = itemOn(existing.get(1), TripItemType.HOTEL_STAY,
                "{\"checkInDate\":\"2027-01-10\",\"checkOutDate\":\"2027-01-13\"}");
        Trip trip = tripWith("2027-01-10", "2027-01-13", existing, List.of(hotel));
        assertThat(fails(() -> service.update(user, trip.getId(), request("2027-01-11", "2027-01-13", 3L))).getCode())
                .isEqualTo("ITEM_OUTSIDE_TRIP_DATES");
    }

    @Test
    void deleteRemovesOwnedTrip() {
        Trip trip = tripWith("2027-01-10", "2027-01-11", List.of(), List.of());
        service.delete(user, trip.getId());
        verify(trips).delete(trip);
    }
}
