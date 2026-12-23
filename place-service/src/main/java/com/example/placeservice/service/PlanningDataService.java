package com.example.placeservice.service;

import com.example.placeservice.dto.osrm.Coordinate;
import com.example.placeservice.dto.osrm.RoadMetrics;
import com.example.placeservice.dto.response.PlanningCandidate;
import com.example.placeservice.dto.response.PlanningCandidate.HoursSource;
import com.example.placeservice.dto.response.TravelMatrix;
import com.example.placeservice.entity.Place;
import com.example.placeservice.enums.PlaceCategory;
import com.example.placeservice.enums.PlaceTheme;
import com.example.placeservice.repository.PlaceRepository;
import com.example.placeservice.service.OpeningHours.Window;
import com.example.placeservice.service.osrm.RoadDistanceService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Read model for itinerary planning: visit data per place and travel times between places. */
@Service
@RequiredArgsConstructor
public class PlanningDataService {

    public enum Kind {
        SIGHT(Set.of(PlaceCategory.ATTRACTION, PlaceCategory.HISTORICAL, PlaceCategory.ENTERTAINMENT)),
        DINING(Set.of(PlaceCategory.RESTAURANT, PlaceCategory.CAFE));

        private final Set<PlaceCategory> categories;

        Kind(Set<PlaceCategory> categories) {
            this.categories = categories;
        }
    }

    static final int MAX_CANDIDATES = 80;
    static final int MAX_POINTS = 80;
    static final double MAX_RADIUS_KM = 50;
    private static final double THEME_BONUS = 2.0;
    private static final double SIGHT_KM_PER_POINT = 10.0;
    private static final double DINING_KM_PER_POINT = 5.0;
    /** Dining choices are spread out so that a day trip away from the centre still finds a meal nearby. */
    private static final double DINING_SPACING_KM = 1.0;
    private static final double KM_PER_LATITUDE_DEGREE = 111.0;

    private final PlaceRepository placeRepository;
    private final RoadDistanceService roadDistanceService;

    private record Ranked(Place place, double score, double km) {
    }

    @Transactional(readOnly = true)
    public List<PlanningCandidate> around(Double latitude, Double longitude, double radiusKm, Kind kind,
                                          Set<PlaceTheme> themes, int limit) {
        requireCoordinate(latitude, longitude);
        if (kind == null) throw badRequest("kind is required");
        if (!(radiusKm > 0 && radiusKm <= MAX_RADIUS_KM)) throw badRequest("radiusKm must be above 0 and at most 50");
        if (limit < 1 || limit > MAX_CANDIDATES) throw badRequest("limit must be 1-" + MAX_CANDIDATES);

        double latDelta = radiusKm / KM_PER_LATITUDE_DEGREE;
        double lngDelta = latDelta / Math.max(0.1, Math.cos(Math.toRadians(latitude)));
        Set<PlaceTheme> wanted = themes == null ? Set.of() : themes;
        List<Ranked> ranked = placeRepository.findByHiddenFalseAndCategoryInAndLatitudeBetweenAndLongitudeBetween(
                        kind.categories, latitude - latDelta, latitude + latDelta, longitude - lngDelta, longitude + lngDelta)
                .stream()
                .map(place -> rank(place, latitude, longitude, kind, wanted))
                .filter(r -> r.km() <= radiusKm)
                .sorted(Comparator.comparingDouble(Ranked::score).reversed()
                        .thenComparingDouble(Ranked::km).thenComparing(r -> r.place().getId()))
                .toList();
        List<Ranked> chosen = kind == Kind.DINING ? spread(ranked, limit) : ranked.stream().limit(limit).toList();
        return chosen.stream().map(r -> candidate(r.place())).toList();
    }

    @Transactional(readOnly = true)
    public List<PlanningCandidate> byIds(List<UUID> ids) {
        Set<UUID> distinct = new LinkedHashSet<>(ids);
        if (distinct.isEmpty() || distinct.size() > MAX_CANDIDATES) {
            throw badRequest("ids must contain 1-" + MAX_CANDIDATES + " distinct ids");
        }
        return placeRepository.findAllById(distinct).stream()
                .sorted(Comparator.comparing(Place::getId)).map(PlanningDataService::candidate).toList();
    }

    public TravelMatrix matrix(List<Coordinate> points) {
        if (points == null || points.size() < 2 || points.size() > MAX_POINTS) {
            throw badRequest("points must contain 2-" + MAX_POINTS + " coordinates");
        }
        for (Coordinate point : points) {
            if (point == null) throw badRequest("points must not contain null");
            requireCoordinate(point.latitude(), point.longitude());
        }
        RoadMetrics[][] metrics = roadDistanceService.getMatrix(points);
        int n = points.size();
        TravelMatrix matrix = new TravelMatrix(new int[n][n], new double[n][n], new boolean[n][n]);
        for (int from = 0; from < n; from++) {
            for (int to = 0; to < n; to++) {
                matrix.minutes()[from][to] = metrics[from][to].getDurationMinutes();
                matrix.kilometers()[from][to] = metrics[from][to].getDistanceKm();
                matrix.estimated()[from][to] = metrics[from][to].isFallback();
            }
        }
        return matrix;
    }

    private static Ranked rank(Place place, double latitude, double longitude, Kind kind, Set<PlaceTheme> wanted) {
        double km = RoadDistanceService.haversineKm(latitude, longitude, place.getLatitude(), place.getLongitude());
        double score = priority(place) - km / (kind == Kind.DINING ? DINING_KM_PER_POINT : SIGHT_KM_PER_POINT);
        if (kind == Kind.SIGHT && wanted.contains(theme(place))) score += THEME_BONUS;
        return new Ranked(place, score, km);
    }

    private static List<Ranked> spread(List<Ranked> ranked, int limit) {
        List<Ranked> chosen = new ArrayList<>();
        List<Ranked> close = new ArrayList<>();
        for (Ranked next : ranked) {
            if (chosen.size() == limit) return chosen;
            boolean crowded = chosen.stream().anyMatch(c -> RoadDistanceService.haversineKm(
                    c.place().getLatitude(), c.place().getLongitude(),
                    next.place().getLatitude(), next.place().getLongitude()) < DINING_SPACING_KM);
            (crowded ? close : chosen).add(next);
        }
        close.stream().limit(limit - chosen.size()).forEach(chosen::add);
        return chosen;
    }

    private static PlanningCandidate candidate(Place place) {
        Optional<List<List<Window>>> recorded = "OSM".equals(place.getHoursSource()) || "REVIEWED".equals(place.getHoursSource())
                ? OpeningHours.parse(place.getOpeningHours()) : Optional.empty();
        boolean dining = Kind.DINING.categories.contains(place.getCategory());
        PlaceTheme theme = dining ? null : theme(place);
        return new PlanningCandidate(place.getId(), place.getName(), place.getCategory(), theme,
                place.getLatitude(), place.getLongitude(), priority(place),
                place.getVisitMinutes() == null ? 60 : place.getVisitMinutes(),
                recorded.isPresent() ? HoursSource.RECORDED : HoursSource.ASSUMED,
                place.getCoverImageUrl(), place.getDescriptionUrl(),
                recorded.orElseGet(() -> OpeningHours.assumed(place.getCategory(), theme)));
    }

    private static PlaceTheme theme(Place place) {
        if (place.getTheme() != null) return place.getTheme();
        return switch (place.getCategory()) {
            case HISTORICAL -> PlaceTheme.HISTORICAL;
            case ENTERTAINMENT -> PlaceTheme.ENTERTAINMENT;
            default -> PlaceTheme.ATTRACTION;
        };
    }

    private static int priority(Place place) {
        return place.getPriority() == null ? 2 : place.getPriority();
    }

    private static void requireCoordinate(Double latitude, Double longitude) {
        if (latitude == null || longitude == null || !(Math.abs(latitude) <= 90) || !(Math.abs(longitude) <= 180)) {
            throw badRequest("latitude and longitude are required and must be valid");
        }
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
