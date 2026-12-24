package com.example.orderservice.trip;

import com.example.orderservice.domain.Trip;
import com.example.orderservice.domain.TripDay;
import com.example.orderservice.domain.TripItem;
import com.example.orderservice.repository.TripDayRepository;
import com.example.orderservice.repository.TripItemRepository;
import com.example.orderservice.repository.TripRepository;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.security.OwnerAccess;
import com.example.orderservice.trip.dto.PageView;
import com.example.orderservice.trip.dto.TripDtos.TripDetail;
import com.example.orderservice.trip.dto.TripDtos.TripRequest;
import com.example.orderservice.trip.dto.TripDtos.TripSummary;
import com.example.orderservice.web.ApiException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class TripService {

    static final int MAX_PAGE_SIZE = 50;
    static final int DEFAULT_PAGE_SIZE = 20;
    // Above any real day index, so re-indexed days never collide with a not-yet-moved sibling.
    private static final int TEMP_INDEX_OFFSET = 1000;

    private final TripRepository trips;
    private final TripDayRepository days;
    private final TripItemRepository items;
    private final TripItemValidator itemValidator;
    private final TripViews views;

    public TripService(TripRepository trips, TripDayRepository days, TripItemRepository items,
                       TripItemValidator itemValidator, TripViews views) {
        this.trips = trips;
        this.days = days;
        this.items = items;
        this.itemValidator = itemValidator;
        this.views = views;
    }

    @Transactional
    public TripDetail create(CurrentUser user, TripRequest request) {
        TripValidator.validate(request, false);
        Trip trip = new Trip();
        trip.setOwnerUserId(user.id());
        apply(trip, request);
        trips.saveAndFlush(trip);
        List<TripDay> created = new ArrayList<>();
        for (LocalDate date = trip.getStartDate(); !date.isAfter(trip.getEndDate()); date = date.plusDays(1)) {
            created.add(newDay(trip, date));
        }
        days.saveAll(created);
        return views.detail(trip, created, List.of());
    }

    @Transactional(readOnly = true)
    public PageView<TripSummary> list(CurrentUser user, Integer page, Integer size) {
        int pageNumber = page == null ? 0 : page;
        int pageSize = size == null ? DEFAULT_PAGE_SIZE : size;
        if (pageNumber < 0 || pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw TripErrors.validation(Map.of(pageNumber < 0 ? "page" : "size",
                    pageNumber < 0 ? "must be at least 0" : "must be between 1 and " + MAX_PAGE_SIZE));
        }
        Page<Trip> found = trips.findByOwnerUserIdOrderByStartDateDescIdAsc(user.id(), PageRequest.of(pageNumber, pageSize));
        Map<UUID, long[]> counts = views.counts(found.getContent().stream().map(Trip::getId).toList());
        List<TripSummary> summaries = found.getContent().stream().map(trip -> {
            long[] count = counts.getOrDefault(trip.getId(), new long[]{0, 0});
            return views.summary(trip, count[0], count[1]);
        }).toList();
        return new PageView<>(summaries, pageNumber, pageSize, found.getTotalElements());
    }

    @Transactional(readOnly = true)
    public TripDetail get(CurrentUser user, UUID tripId) {
        Trip trip = OwnerAccess.readable(trips.findById(tripId), Trip::getOwnerUserId, user);
        return detail(trip);
    }

    @Transactional
    public TripDetail update(CurrentUser user, UUID tripId, TripRequest request) {
        Trip trip = OwnerAccess.owned(trips.findByIdForUpdate(tripId), Trip::getOwnerUserId, user);
        TripValidator.validate(request, true);
        if (!request.version().equals(trip.getVersion())) throw TripErrors.staleVersion();

        List<TripDay> existing = days.findByTripIdOrderByDayIndexAsc(tripId);
        List<TripItem> tripItems = items.findByTripIdOrderBySortOrderAsc(tripId);
        LocalDate start = request.startDate();
        LocalDate end = request.endDate();
        reconcileDays(trip, existing, tripItems, start, end);
        apply(trip, request);
        trips.saveAndFlush(trip);
        return detail(trip);
    }

    @Transactional
    public void delete(CurrentUser user, UUID tripId) {
        Trip trip = OwnerAccess.owned(trips.findByIdForUpdate(tripId), Trip::getOwnerUserId, user);
        trips.delete(trip);
    }

    private void reconcileDays(Trip trip, List<TripDay> existing, List<TripItem> tripItems, LocalDate start, LocalDate end) {
        List<TripDay> removed = existing.stream().filter(day -> day.getDayDate().isBefore(start) || day.getDayDate().isAfter(end)).toList();
        Set<UUID> removedIds = new HashSet<>();
        removed.forEach(day -> removedIds.add(day.getId()));
        if (tripItems.stream().anyMatch(item -> removedIds.contains(item.getTripDayId()))) {
            throw ApiException.conflict("TRIP_DAYS_NOT_EMPTY", "A day that would be removed still holds items");
        }
        for (TripItem item : tripItems) {
            if (item.getRequired() != null && !itemValidator.fitsTrip(item.getItemType(), item.getSelection(), item.getDisplay(), start, end)) {
                throw TripErrors.itemOutsideTripDates();
            }
        }

        if (!start.equals(trip.getStartDate())) {
            tripItems.forEach(TripItem::clearPlannedTimes);
            items.saveAll(tripItems);
        }
        days.deleteAll(removed);
        days.flush();
        List<TripDay> kept = existing.stream().filter(day -> !removedIds.contains(day.getId())).toList();
        List<TripDay> moved = kept.stream().filter(day -> indexOf(start, day.getDayDate()) != day.getDayIndex()).toList();
        moved.forEach(day -> day.setDayIndex(indexOf(start, day.getDayDate()) + TEMP_INDEX_OFFSET));
        days.flush();
        moved.forEach(day -> day.setDayIndex(indexOf(start, day.getDayDate())));
        days.flush();

        Map<LocalDate, TripDay> byDate = new HashMap<>();
        kept.forEach(day -> byDate.put(day.getDayDate(), day));
        List<TripDay> added = new ArrayList<>();
        for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(1)) {
            if (!byDate.containsKey(date)) added.add(newDay(trip, start, date));
        }
        days.saveAll(added);
        days.flush();
    }

    private TripDetail detail(Trip trip) {
        return views.detail(trip, days.findByTripIdOrderByDayIndexAsc(trip.getId()), items.findByTripIdOrderBySortOrderAsc(trip.getId()));
    }

    private static void apply(Trip trip, TripRequest request) {
        trip.setTitle(request.title().strip());
        trip.setDestination(request.destination().strip());
        trip.setStartDate(request.startDate());
        trip.setEndDate(request.endDate());
    }

    private static TripDay newDay(Trip trip, LocalDate date) {
        return newDay(trip, trip.getStartDate(), date);
    }

    private static TripDay newDay(Trip trip, LocalDate start, LocalDate date) {
        TripDay day = new TripDay();
        day.setTripId(trip.getId());
        day.setDayIndex(indexOf(start, date));
        day.setDayDate(date);
        return day;
    }

    private static int indexOf(LocalDate start, LocalDate date) {
        return (int) ChronoUnit.DAYS.between(start, date);
    }
}
