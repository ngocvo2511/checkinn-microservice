package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.ItineraryView.*;
import com.example.aiagent.itinerary.PlanRequest.Base;
import com.example.aiagent.itinerary.PlanningProblem.Window;
import com.example.aiagent.itinerary.PlanningRejected.Code;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static com.example.aiagent.itinerary.FakePlaces.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ItineraryServiceTest {

    private static final Duration BUDGET = Duration.ofSeconds(60);
    private static final LocalDate SUNDAY = LocalDate.of(2027, 1, 10);
    private static final Base BASE = new Base(FakePlaces.LAT, FakePlaces.LNG, "Đà Lạt");

    private final FakePlaces places = new FakePlaces();
    private final ItineraryService service = new ItineraryService(places,
            new GeneticPlanner.Settings(60, 100, 0.1, 30, Duration.ofSeconds(50)), PlannerWeights.DEFAULT);

    @AfterEach
    void close() {
        service.close();
    }

    private static PlanRequest days(int count) {
        return PlanRequest.of(BASE, SUNDAY, SUNDAY.plusDays(count - 1));
    }

    private static PlanRequest requiring(PlanRequest r, String... names) {
        return r.with(r.endDate(), r.pace(), r.interests(), ids(names), r.excluded(), r.meals());
    }

    private static Set<UUID> ids(String... names) {
        return java.util.Arrays.stream(names).map(FakePlaces::id).collect(java.util.stream.Collectors.toSet());
    }

    private static List<StopView> stops(ItineraryView view) {
        return view.days().stream().flatMap(d -> d.stops().stream()).toList();
    }

    private static PlanRequest.Evaluation order(PlanRequest request, List<List<StopView>> days) {
        return new PlanRequest.Evaluation(request, days.stream().map(day -> day.stream()
                .map(s -> new PlanRequest.OrderedStop(s.placeId(), s.kind() == Kind.MEAL, s.mealType())).toList()).toList());
    }

    @Test
    void minimalRequestUsesDefaultsAndIsRepeatable() {
        places.city();

        var view = service.plan(days(3), BUDGET);

        assertThat(view.days()).extracting(DayView::date).containsExactly("2027-01-10", "2027-01-11", "2027-01-12");
        assertThat(view.pace()).isEqualTo(Pace.BALANCED);
        assertThat(view.days()).allSatisfy(day -> {
            assertThat(day.startTime()).isEqualTo("08:00");
            assertThat(day.stops()).filteredOn(s -> s.kind() == Kind.SIGHT).hasSizeBetween(1, 4);
            assertThat(day.stops()).filteredOn(s -> s.kind() == Kind.MEAL).extracting(StopView::mealType).containsExactly(MealType.LUNCH, MealType.DINNER);
        });
        assertThat(view.warnings()).isEmpty();
        assertThat(view.timeLimited()).isFalse();
        assertThat(service.plan(days(3), BUDGET)).isEqualTo(view);
    }

    @Test
    void interestsNeverReduceMatchingSights() {
        places.city();
        for (int i = 0; i < 6; i++) places.sight("Beach " + i, Theme.BEACH, 8 + i, 0);
        var plain = days(2);

        long before = stops(service.plan(plain, BUDGET)).stream().filter(s -> s.theme() == Theme.BEACH).count();
        long after = stops(service.plan(plain.with(plain.endDate(), plain.pace(), Set.of(Theme.BEACH), Set.of(), Set.of(), true), BUDGET)).stream()
                .filter(s -> s.theme() == Theme.BEACH).count();

        assertThat(after).isGreaterThanOrEqualTo(before).isPositive();
    }

    @Test
    void mustVisitIsPlannedOrExplained() {
        places.city().sight("Far but fine", Theme.NATURE, 60, 0).sight("Too far", Theme.NATURE, 400, 0);
        places.add("Closed", "ATTRACTION", Theme.MUSEUM, 1, 1, 60, true, weekdaysOnly());

        var view = service.plan(requiring(PlanRequest.of(BASE, SUNDAY, SUNDAY), "Far but fine", "Too far", "Closed"), BUDGET);

        assertThat(stops(view)).extracting(StopView::name).contains("Far but fine").doesNotContain("Too far", "Closed");
        assertThat(view.unscheduled()).extracting(Unscheduled::name, Unscheduled::reason).containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple("Too far", Reason.TOO_FAR), org.assertj.core.groups.Tuple.tuple("Closed", Reason.CLOSED_ON_TRIP_DATES));
    }

    @Test
    void mustVisitBeyondThePaceIsNotEnoughTime() {
        places.city();
        var relaxed = days(1).with(SUNDAY, Pace.RELAXED, Set.of(), ids("Sight 1", "Sight 2", "Sight 3", "Sight 4"), Set.of(), true);

        var view = service.plan(relaxed, BUDGET);

        assertThat(view.totals().sights()).isEqualTo(3);
        assertThat(stops(view)).filteredOn(s -> s.kind() == Kind.SIGHT).extracting(StopView::name)
                .isSubsetOf("Sight 1", "Sight 2", "Sight 3", "Sight 4");
        assertThat(view.unscheduled()).singleElement().extracting(Unscheduled::reason).isEqualTo(Reason.NOT_ENOUGH_TIME);
    }

    @Test
    void excludedPlacesNeverAppear() {
        places.city();
        var first = stops(service.plan(days(1), BUDGET));
        var excluded = Set.copyOf(first.stream().map(StopView::placeId).toList());

        var second = stops(service.plan(days(1).with(SUNDAY, Pace.BALANCED, Set.of(), Set.of(), excluded, true), BUDGET));

        assertThat(second).isNotEmpty().noneMatch(s -> excluded.contains(s.placeId()));
    }

    @Test
    void lockedPlaceStaysWhenReplanning() {
        places.city();
        var base = days(1);
        var locked = new PlanRequest(BASE, SUNDAY, SUNDAY, 480, 1260, null, null, Pace.BALANCED, Set.of(), Set.of(), ids("Sight 0"), ids("Sight 23"), true, 20);

        assertThat(stops(service.plan(locked, BUDGET))).extracting(StopView::name).contains("Sight 23").doesNotContain("Sight 0");
        assertThat(base.locked()).isEmpty();
    }

    @Test
    void fewSightsGiveAShorterPlanWithAWarning() {
        for (int i = 0; i < 4; i++) places.sight("Only " + i, Theme.NATURE, i, 0);

        var view = service.plan(days(3), BUDGET);

        assertThat(view.totals().sights()).isEqualTo(4);
        assertThat(view.warnings()).extracting(Warning::code)
                .contains(WarningCode.FEW_CANDIDATES, WarningCode.LUNCH_NOT_PLANNED, WarningCode.DINNER_NOT_PLANNED);
    }

    @Test
    void noSightIsRejected() {
        places.restaurant("Lonely", 1, 0);

        assertThatThrownBy(() -> service.plan(days(1), BUDGET)).isInstanceOfSatisfying(PlanningRejected.class,
                r -> assertThat(r.code()).isEqualTo(Code.NO_CANDIDATES));
    }

    @Test
    void marksAssumedHoursAndEstimatedTravel() {
        places.city().add("Unverified", "ATTRACTION", Theme.NATURE, 1, 0, 60, false, FakePlaces.DAYTIME);
        places.routingDown = true;

        var view = service.plan(requiring(days(1), "Unverified"), BUDGET);

        assertThat(stops(view)).allMatch(StopView::travelEstimated);
        assertThat(view.days().getFirst().returnTravelEstimated()).isTrue();
        assertThat(stops(view)).allSatisfy(s -> assertThat(s.hoursSource())
                .isEqualTo(s.name().equals("Unverified") ? HoursSource.ASSUMED : HoursSource.RECORDED));
    }

    @Test
    void rejectsUnknownAndDiningMustVisitPlaces() {
        places.city();

        for (String name : List.of("Nowhere", "Restaurant 1")) {
            assertThatThrownBy(() -> service.plan(requiring(days(1), name), BUDGET)).isInstanceOfSatisfying(PlanningRejected.class,
                    r -> assertThat(r.fields()).containsKey("mustVisitPlaceIds"));
        }
    }

    @Test
    void evaluatingAGeneratedPlanChangesNothing() {
        places.city();
        var request = days(2);
        var plan = service.plan(request, BUDGET);

        var again = service.evaluate(order(request, plan.days().stream().map(DayView::stops).toList()));

        assertThat(again).isEqualTo(plan);
    }

    @Test
    void evaluateKeepsTheOrderAndReportsEachViolation() {
        places.sight("A", Theme.NATURE, 1, 0).sight("B", Theme.NATURE, 2, 0).sight("C", Theme.NATURE, 3, 0).sight("D", Theme.NATURE, 4, 0);
        places.add("Morning museum", "ATTRACTION", Theme.MUSEUM, 1, 1, 60, true, Problems.daily(new Window(480, 600)));
        places.add("Night market", "ATTRACTION", Theme.MARKET, 1, 2, 60, true, Problems.daily(new Window(1200, 1380)));
        var request = days(1).with(SUNDAY, Pace.RELAXED, Set.of(), Set.of(), Set.of(), false);
        var names = List.of("A", "B", "Morning museum", "C", "D", "Night market");

        var view = service.evaluate(new PlanRequest.Evaluation(request, List.of(names.stream()
                .map(n -> new PlanRequest.OrderedStop(id(n), false, null)).toList())));

        var day = view.days().getFirst();
        assertThat(day.stops()).extracting(StopView::name).containsExactlyElementsOf(names);
        assertThat(day.stops().get(2).violations()).containsExactly(Violation.CLOSED);
        assertThat(day.stops().get(5).violations()).containsExactly(Violation.WAIT_TOO_LONG);
        assertThat(day.stops().get(0).violations()).isEmpty();
        assertThat(day.violations()).containsExactly(Violation.DAY_END_EXCEEDED, Violation.PACE_EXCEEDED);
        assertThat(day.endTime()).isGreaterThan("21:00");
    }

    @Test
    void evaluateAcceptsEmptyDaysAndRejectsUnknownPlaces() {
        assertThat(service.evaluate(new PlanRequest.Evaluation(days(1), List.of(List.of()))).days().getFirst().stops()).isEmpty();
        assertThatThrownBy(() -> service.evaluate(new PlanRequest.Evaluation(days(1),
                List.of(List.of(new PlanRequest.OrderedStop(id("Nowhere"), false, null)))))).isInstanceOf(PlanningRejected.class);
    }

    @Test
    void fullQueueIsBusyAndExpiredWorkLeavesTheQueue() {
        places.city();
        var slow = new ItineraryService(places, new GeneticPlanner.Settings(200, 1_000_000, 0.1, 1_000_000, Duration.ofSeconds(2)), PlannerWeights.DEFAULT);
        try {
            var calls = new ArrayList<CompletableFuture<ItineraryView>>();
            try (var threads = java.util.concurrent.Executors.newFixedThreadPool(8)) {
                for (int i = 0; i < 8; i++) calls.add(CompletableFuture.supplyAsync(() -> slow.plan(days(1), Duration.ofMillis(1500)), threads));
                assertThat(calls).allSatisfy(call -> assertThatThrownBy(call::join).isInstanceOf(CompletionException.class)
                        .hasCauseInstanceOf(PlanningRejected.class).hasMessageContaining("PLANNER_BUSY"));
            }
            assertThat(slow.plan(days(1), BUDGET).timeLimited()).isTrue();
        } finally {
            slow.close();
        }
    }

    private static List<List<Window>> weekdaysOnly() {
        var week = new ArrayList<>(FakePlaces.DAYTIME);
        week.set(5, List.of());
        week.set(6, List.of());
        return week;
    }
}
