package com.example.placeservice.service;

import com.example.placeservice.dto.osrm.Coordinate;
import com.example.placeservice.dto.osrm.OsrmTableResponse;
import com.example.placeservice.dto.response.PlanningCandidate;
import com.example.placeservice.dto.response.PlanningCandidate.HoursSource;
import com.example.placeservice.dto.response.TravelMatrix;
import com.example.placeservice.entity.Place;
import com.example.placeservice.enums.PlaceCategory;
import com.example.placeservice.enums.PlaceTheme;
import com.example.placeservice.repository.PlaceRepository;
import com.example.placeservice.service.PlanningDataService.Kind;
import com.example.placeservice.service.osrm.OsrmRoutingClient;
import com.example.placeservice.service.osrm.RoadDistanceService;
import com.example.placeservice.service.osrm.TravelEstimateModel;
import com.example.placeservice.service.osrm.TravelEstimateProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PlanningDataServiceTest {

    private static final double LAT = 11.94;
    private static final double LNG = 108.45;

    private final PlaceRepository repository = mock(PlaceRepository.class);
    private final OsrmRoutingClient osrm = mock(OsrmRoutingClient.class);
    private final PlanningDataService service = new PlanningDataService(repository, new RoadDistanceService(
            osrm, mock(StringRedisTemplate.class), new ObjectMapper(), new TravelEstimateModel(new TravelEstimateProperties())));

    private static Place place(String name, PlaceCategory category, PlaceTheme theme, double kmNorth, int priority) {
        return Place.builder().id(UUID.nameUUIDFromBytes(name.getBytes())).name(name).category(category).theme(theme)
                .latitude(LAT + kmNorth / 111.2).longitude(LNG).priority(priority).visitMinutes(45)
                .openingHours("Mo-Su 08:00-17:00").hoursSource("OSM").build();
    }

    private void inBox(Place... places) {
        when(repository.findByHiddenFalseAndCategoryInAndLatitudeBetweenAndLongitudeBetween(
                anyCollection(), anyDouble(), anyDouble(), anyDouble(), anyDouble())).thenReturn(List.of(places));
    }

    @Test
    void ranksByPriorityThemeAndDistanceAndCutsAtTheRadius() {
        inBox(place("far", PlaceCategory.ATTRACTION, PlaceTheme.NATURE, 21, 5),
                place("pagoda", PlaceCategory.ATTRACTION, PlaceTheme.RELIGIOUS, 1, 3),
                place("lake", PlaceCategory.ATTRACTION, PlaceTheme.NATURE, 2, 2));

        assertThat(service.around(LAT, LNG, 20, Kind.SIGHT, Set.of(), 40)).extracting(PlanningCandidate::name)
                .containsExactly("pagoda", "lake");
        assertThat(service.around(LAT, LNG, 20, Kind.SIGHT, Set.of(PlaceTheme.NATURE), 40)).extracting(PlanningCandidate::name)
                .containsExactly("lake", "pagoda");
        assertThat(service.around(LAT, LNG, 20, Kind.SIGHT, null, 1)).hasSize(1);
        verify(repository, times(3)).findByHiddenFalseAndCategoryInAndLatitudeBetweenAndLongitudeBetween(
                eq(Set.of(PlaceCategory.ATTRACTION, PlaceCategory.HISTORICAL, PlaceCategory.ENTERTAINMENT)),
                anyDouble(), anyDouble(), anyDouble(), anyDouble());
    }

    @Test
    void spreadsDiningPlacesBeforeFillingUpFromTheSameStreet() {
        inBox(place("a", PlaceCategory.RESTAURANT, null, 0.1, 4), place("b", PlaceCategory.RESTAURANT, null, 0.2, 4),
                place("c", PlaceCategory.CAFE, null, 6, 2));

        assertThat(service.around(LAT, LNG, 20, Kind.DINING, null, 2)).extracting(PlanningCandidate::name).containsExactly("a", "c");
        assertThat(service.around(LAT, LNG, 20, Kind.DINING, null, 3)).extracting(PlanningCandidate::name).containsExactly("a", "c", "b");
    }

    @Test
    void marksUnreadableOrCategoryHoursAsAssumed() {
        Place unreadable = place("unreadable", PlaceCategory.ATTRACTION, PlaceTheme.MUSEUM, 1, 3);
        unreadable.setOpeningHours("06:00-unknown");
        Place assumed = place("assumed", PlaceCategory.ATTRACTION, PlaceTheme.BEACH, 1, 3);
        assumed.setHoursSource("CATEGORY_DEFAULT");
        Place reviewed = place("reviewed", PlaceCategory.HISTORICAL, null, 1, 3);
        reviewed.setHoursSource("REVIEWED");
        when(repository.findAllById(any())).thenReturn(List.of(unreadable, assumed, reviewed));

        var byName = service.byIds(List.of(unreadable.getId(), assumed.getId(), reviewed.getId())).stream()
                .collect(java.util.stream.Collectors.toMap(PlanningCandidate::name, c -> c));

        assertThat(byName.get("unreadable").hoursSource()).isEqualTo(HoursSource.ASSUMED);
        assertThat(byName.get("unreadable").hours()).isEqualTo(OpeningHours.assumed(PlaceCategory.ATTRACTION, PlaceTheme.MUSEUM));
        assertThat(byName.get("assumed").hoursSource()).isEqualTo(HoursSource.ASSUMED);
        assertThat(byName.get("reviewed").hoursSource()).isEqualTo(HoursSource.RECORDED);
        assertThat(byName.get("reviewed").theme()).isEqualTo(PlaceTheme.HISTORICAL);
    }

    @Test
    void rejectsInvalidRequests() {
        assertThatThrownBy(() -> service.around(null, LNG, 20, Kind.SIGHT, null, 10)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.around(LAT, LNG, 20, null, null, 10)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.around(LAT, LNG, 51, Kind.SIGHT, null, 10)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.around(LAT, LNG, 20, Kind.SIGHT, null, 81)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.byIds(List.of())).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.matrix(Collections.nCopies(81, new Coordinate(LAT, LNG)))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.matrix(List.of(new Coordinate(LAT, LNG), new Coordinate(null, LNG)))).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void matrixUsesRoutesAndEstimatesOnlyMissingPairs() {
        List<Coordinate> points = List.of(new Coordinate(LAT, LNG), new Coordinate(LAT + 0.02, LNG));
        when(osrm.computeMatrix(points)).thenReturn(Optional.of(OsrmTableResponse.builder().code("Ok")
                .distances(List.of(List.of(0.0, 3000.0), Arrays.asList(null, 0.0)))
                .durations(List.of(List.of(0.0, 300.0), Arrays.asList(null, 0.0))).build()));

        TravelMatrix matrix = service.matrix(points);

        assertThat(matrix.minutes()[0][0]).isZero();
        assertThat(matrix.kilometers()[0][1]).isEqualTo(3.0);
        assertThat(matrix.estimated()[0][1]).isFalse();
        assertThat(matrix.estimated()[1][0]).isTrue();
        assertThat(matrix.minutes()[1][0]).isPositive();
    }

    @Test
    void matrixIsFullyEstimatedWhenRoutingIsDown() {
        when(osrm.computeMatrix(any())).thenReturn(Optional.empty());

        TravelMatrix matrix = service.matrix(List.of(new Coordinate(LAT, LNG), new Coordinate(LAT + 0.02, LNG)));

        assertThat(matrix.estimated()[0][1]).isTrue();
        assertThat(matrix.estimated()[1][0]).isTrue();
        assertThat(matrix.estimated()[0][0]).isFalse();
    }
}
