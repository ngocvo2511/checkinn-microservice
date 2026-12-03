package com.example.tourservice.service;

import com.example.tourservice.client.CityClient;
import com.example.tourservice.client.PlaceClient;
import com.example.tourservice.config.TourProperties;
import com.example.tourservice.domain.OperatorProfile;
import com.example.tourservice.domain.Tour;
import com.example.tourservice.domain.TourDeparture;
import com.example.tourservice.domain.TourDepartureStatus;
import com.example.tourservice.domain.TourStatus;
import com.example.tourservice.repository.OperatorProfileRepository;
import com.example.tourservice.repository.SlotQueries;
import com.example.tourservice.repository.TourDepartureRepository;
import com.example.tourservice.repository.TourRepository;
import com.example.tourservice.security.Actor;
import com.example.tourservice.web.ApiException;
import com.example.tourservice.web.dto.PageResponse;
import com.example.tourservice.web.dto.TourDtos.DepartureRequest;
import com.example.tourservice.web.dto.TourDtos.OperatorDepartureView;
import com.example.tourservice.web.dto.TourDtos.ProfileRequest;
import com.example.tourservice.web.dto.TourDtos.ProfileView;
import com.example.tourservice.web.dto.TourDtos.TourRequest;
import com.example.tourservice.web.dto.TourDtos.TourView;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class TourCatalogService {

    static final long MAX_PRICE = 500_000_000L;
    private static final int MAX_PLACES = 20;
    private static final int MAX_IMAGES = 6;

    private final TourRepository tours;
    private final TourDepartureRepository departures;
    private final OperatorProfileRepository profiles;
    private final CityClient cities;
    private final PlaceClient places;
    private final SlotQueries slots;
    private final TourProperties properties;
    private final Clock clock;

    @Transactional(readOnly = true)
    public ProfileView profile(Actor actor) {
        return profiles.findById(actor.id()).map(TourCatalogService::view).orElseThrow(ApiException::notFound);
    }

    @Transactional
    public ProfileView saveProfile(Actor actor, ProfileRequest request) {
        String name = Text.required(request == null ? null : request.displayName(), "displayName", 120);
        String hotline = Text.optional(request.hotline(), "hotline", 30);
        Instant now = Instant.now(clock);
        OperatorProfile profile = profiles.findById(actor.id()).orElseGet(() -> {
            OperatorProfile created = new OperatorProfile();
            created.setOperatorId(actor.id());
            created.setCreatedAt(now);
            return created;
        });
        profile.setDisplayName(name);
        profile.setHotline(hotline);
        profile.setUpdatedAt(now);
        return view(profiles.save(profile));
    }

    @Transactional
    public TourView create(Actor actor, TourRequest request) {
        Tour tour = new Tour();
        tour.setId(UUID.randomUUID());
        tour.setOperatorId(actor.id());
        tour.setStatus(TourStatus.DRAFT);
        tour.setActive(true);
        tour.setCreatedAt(Instant.now(clock));
        apply(tour, request);
        return view(tours.save(tour));
    }

    @Transactional
    public TourView update(Actor actor, UUID tourId, TourRequest request) {
        Tour tour = owned(actor, tourId);
        if (!tour.editable()) throw ApiException.conflict("TOUR_NOT_EDITABLE", "Only draft or rejected tours can be edited");
        apply(tour, request);
        tour.setStatus(TourStatus.DRAFT);
        tour.setRejectionReason(null);
        return view(tour);
    }

    @Transactional
    public TourView setActive(Actor actor, UUID tourId, Boolean active) {
        if (active == null) throw ApiException.invalid("active", "active is required");
        Tour tour = owned(actor, tourId);
        tour.setActive(active);
        tour.setUpdatedAt(Instant.now(clock));
        return view(tour);
    }

    @Transactional
    public TourView submit(Actor actor, UUID tourId) {
        Tour tour = owned(actor, tourId);
        if (!tour.editable()) throw ApiException.conflict("TOUR_NOT_SUBMITTABLE", "Only draft or rejected tours can be submitted");
        if (!profiles.existsById(tour.getOperatorId()))
            throw ApiException.conflict("OPERATOR_PROFILE_REQUIRED", "Set the operator display name before submitting");
        tour.setStatus(TourStatus.PENDING_APPROVAL);
        tour.setRejectionReason(null);
        tour.setUpdatedAt(Instant.now(clock));
        return view(tour);
    }

    @Transactional
    public TourView approve(UUID tourId) {
        Tour tour = pending(tourId);
        tour.setStatus(TourStatus.APPROVED);
        tour.setUpdatedAt(Instant.now(clock));
        return view(tour);
    }

    @Transactional
    public TourView reject(UUID tourId, String reason) {
        String text = Text.required(reason, "reason", 1000);
        Tour tour = pending(tourId);
        tour.setStatus(TourStatus.REJECTED);
        tour.setRejectionReason(text);
        tour.setUpdatedAt(Instant.now(clock));
        return view(tour);
    }

    @Transactional(readOnly = true)
    public List<TourView> mine(Actor actor) {
        return tours.findByOperatorIdOrderByCreatedAtDesc(actor.id()).stream().map(TourCatalogService::view).toList();
    }

    @Transactional(readOnly = true)
    public TourView preview(Actor actor, UUID tourId) {
        Tour tour = tours.findById(tourId).orElseThrow(ApiException::notFound);
        actor.requireOwnerOrAdmin(tour.getOperatorId());
        return view(tour);
    }

    @Transactional(readOnly = true)
    public PageResponse<TourView> pendingApproval(int page, int size) {
        var result = tours.findByStatusOrderByUpdatedAtAsc(TourStatus.PENDING_APPROVAL, PageRequest.of(page, size));
        return new PageResponse<>(result.map(TourCatalogService::view).getContent(), page, size, result.getTotalElements());
    }

    @Transactional
    public OperatorDepartureView createDeparture(Actor actor, DepartureRequest request) {
        if (request == null || request.tourId() == null) throw ApiException.invalid("tourId", "tourId is required");
        if (request.startDate() == null) throw ApiException.invalid("startDate", "startDate is required");
        if (request.cutoffDate() == null) throw ApiException.invalid("cutoffDate", "cutoffDate is required");
        if (request.price() == null || request.price() <= 0 || request.price() > MAX_PRICE)
            throw ApiException.invalid("price", "price must be a positive VND amount");
        if (request.capacity() == null || request.capacity() < 1 || request.capacity() > 500)
            throw ApiException.invalid("capacity", "capacity must be between 1 and 500");
        if (request.minGroupSize() == null || request.minGroupSize() < 1 || request.minGroupSize() > request.capacity())
            throw ApiException.invalid("minGroupSize", "minGroupSize must be between 1 and the capacity");
        LocalDate today = LocalDate.now(clock.withZone(properties.zone()));
        if (!request.startDate().isAfter(today)) throw ApiException.invalid("startDate", "startDate must be in the future");
        if (!request.cutoffDate().isBefore(request.startDate()))
            throw ApiException.invalid("cutoffDate", "cutoffDate must be before startDate");
        if (request.cutoffDate().isBefore(today)) throw ApiException.invalid("cutoffDate", "cutoffDate must not be in the past");

        Tour tour = tours.findForUpdate(request.tourId()).orElseThrow(ApiException::notFound);
        actor.requireOwnerOrAdmin(tour.getOperatorId());
        if (tour.getStatus() != TourStatus.APPROVED)
            throw ApiException.conflict("TOUR_NOT_APPROVED", "Departures can only be added to approved tours");
        if (!tour.isActive()) throw ApiException.conflict("TOUR_INACTIVE", "Departures cannot be added to an inactive tour");
        if (departures.existsByTourIdAndStartDate(tour.getId(), request.startDate()))
            throw ApiException.conflict("DEPARTURE_EXISTS", "This tour already has a departure on that date");
        Instant now = Instant.now(clock);
        TourDeparture departure = new TourDeparture();
        departure.setId(UUID.randomUUID());
        departure.setTourId(tour.getId());
        departure.setOperatorId(tour.getOperatorId());
        departure.setStartDate(request.startDate());
        departure.setCutoffDate(request.cutoffDate());
        departure.setPrice(request.price());
        departure.setCapacity(request.capacity());
        departure.setMinGroupSize(request.minGroupSize());
        departure.setStatus(TourDepartureStatus.OPEN);
        departure.setCreatedAt(now);
        departure.setUpdatedAt(now);
        return view(departures.saveAndFlush(departure), now);
    }

    @Transactional(readOnly = true)
    public List<OperatorDepartureView> departures(Actor actor, UUID tourId) {
        Tour tour = tours.findById(tourId).orElseThrow(ApiException::notFound);
        actor.requireOwnerOrAdmin(tour.getOperatorId());
        Instant now = Instant.now(clock);
        return departures.findByTourIdOrderByStartDateAsc(tourId).stream().map(d -> view(d, now)).toList();
    }

    @Transactional(readOnly = true)
    public OperatorDepartureView departure(Actor actor, UUID departureId) {
        TourDeparture departure = departures.findById(departureId).orElseThrow(ApiException::notFound);
        actor.requireOwnerOrAdmin(departure.getOperatorId());
        return view(departure, Instant.now(clock));
    }

    private Tour owned(Actor actor, UUID tourId) {
        Tour tour = tours.findForUpdate(tourId).orElseThrow(ApiException::notFound);
        actor.requireOwnerOrAdmin(tour.getOperatorId());
        return tour;
    }

    private Tour pending(UUID tourId) {
        Tour tour = tours.findForUpdate(tourId).orElseThrow(ApiException::notFound);
        if (tour.getStatus() != TourStatus.PENDING_APPROVAL)
            throw ApiException.conflict("TOUR_NOT_PENDING", "Only tours pending approval can be reviewed");
        return tour;
    }

    private void apply(Tour tour, TourRequest request) {
        if (request == null) throw ApiException.badRequest("Request body is required");
        tour.setTitle(Text.required(request.title(), "title", 200));
        tour.setDescription(Text.optional(request.description(), "description", 5000));
        if (request.durationDays() == null || request.durationDays() < 1 || request.durationDays() > 30)
            throw ApiException.invalid("durationDays", "durationDays must be between 1 and 30");
        tour.setDurationDays(request.durationDays());
        if (request.destinationCityId() == null) throw ApiException.invalid("destinationCityId", "destinationCityId is required");
        CancellationPolicy policy = CancellationPolicy.latest(request.policyCode() == null ? "TOUR_FLEX" : request.policyCode())
                .orElseThrow(() -> ApiException.invalid("policyCode", "Unknown cancellation policy"));
        List<UUID> placeIds = request.placeIds() == null ? List.of() : List.copyOf(new java.util.LinkedHashSet<>(request.placeIds()));
        if (placeIds.size() > MAX_PLACES) throw ApiException.invalid("placeIds", "placeIds has too many items");
        if (placeIds.stream().anyMatch(java.util.Objects::isNull)) throw ApiException.invalid("placeIds", "placeIds must be UUIDs");
        String included = Lists.items(request.includedItems(), "includedItems", 30, 200);
        String excluded = Lists.items(request.excludedItems(), "excludedItems", 30, 200);
        String images = Lists.urls(request.imageUrls(), MAX_IMAGES);
        var city = cities.find(request.destinationCityId()).orElseThrow(() -> ApiException.invalid("destinationCityId", "Unknown city"));
        if (!placeIds.isEmpty() && !places.known(placeIds).containsAll(new HashSet<>(placeIds)))
            throw ApiException.invalid("placeIds", "Unknown place");
        tour.setDestinationCityId(city.id());
        tour.setDestinationCityName(city.name());
        tour.setIncludedItems(included);
        tour.setExcludedItems(excluded);
        tour.setPlaceIds(Lists.ids(placeIds));
        tour.setImageUrls(images);
        tour.setPolicyCode(policy.code());
        tour.setPolicyVersion(policy.version());
        tour.setUpdatedAt(Instant.now(clock));
    }

    private OperatorDepartureView view(TourDeparture d, Instant now) {
        var counts = slots.counts(d.getId(), now);
        return new OperatorDepartureView(d.getId(), d.getTourId(), d.getStartDate(), d.getCutoffDate(), d.getPrice(), d.getCapacity(),
                d.getMinGroupSize(), counts.held(), counts.sold(), counts.status(), d.getCancelReason());
    }

    static TourView view(Tour t) {
        return new TourView(t.getId(), t.getOperatorId(), t.getTitle(), t.getDescription(), t.getDestinationCityId(),
                t.getDestinationCityName(), t.getDurationDays(), Lists.split(t.getIncludedItems()), Lists.split(t.getExcludedItems()),
                Lists.splitIds(t.getPlaceIds()), Lists.split(t.getImageUrls()), t.getPolicyCode(), t.getStatus(),
                t.getRejectionReason(), t.isActive(), t.getCreatedAt(), t.getUpdatedAt());
    }

    private static ProfileView view(OperatorProfile p) {
        return new ProfileView(p.getOperatorId(), p.getDisplayName(), p.getHotline());
    }
}
