package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.GeneticPlanner.Settings;
import com.example.aiagent.itinerary.PlanningProblem.Window;
import com.example.aiagent.itinerary.Schedule.Stop;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

import static com.example.aiagent.itinerary.Problems.*;
import static org.assertj.core.api.Assertions.assertThat;

class PlannerAlgorithmTest {

    private static final Settings UNHURRIED = new Settings(100, 200, 0.1, 50, Duration.ofMinutes(5));

    private static Schedule inOrder(PlanningProblem problem) {
        Schedule schedule = ScheduleDecoder.decode(problem, IntStream.range(0, problem.sights().size()).toArray());
        assertThat(ScheduleValidator.violations(problem, schedule)).isEmpty();
        return schedule;
    }

    private static List<Integer> nodes(Schedule schedule, int day) {
        return schedule.days().get(day).stops().stream().map(Stop::node).toList();
    }

    @Test
    void closedDayIsLeftToTheNextDay() {
        var tuesdayToSunday = new ArrayList<>(ALWAYS);
        tuesdayToSunday.set(0, List.of());
        var schedule = inOrder(new Problems().day(480, 1260).day(480, 1260).sight(10, 0, 90, tuesdayToSunday).build());

        assertThat(nodes(schedule, 0)).isEmpty();
        assertThat(nodes(schedule, 1)).containsExactly(1);
    }

    @Test
    void visitLiesInsideOneOfTwoWindows() {
        var split = daily(new Window(at(8, 0), at(11, 30)), new Window(at(13, 30), at(17, 0)));

        assertThat(inOrder(new Problems().day(at(12, 50), 1260).sight(10, 0, 60, split).build()).days().getFirst().stops())
                .extracting(Stop::start).containsExactly(at(13, 30));
        assertThat(inOrder(new Problems().day(at(10, 45), 1260).sight(0, 0, 60, split).build()).sightCount())
                .as("no hour is left before the break and the wait after it is over an hour").isZero();
    }

    @Test
    void returnToBaseBoundsTheDay() {
        assertThat(inOrder(new Problems().day(480, 600).sight(30, 0, 60, ALWAYS).build()).days().getFirst().returnTime()).isEqualTo(600);
        assertThat(inOrder(new Problems().day(480, 599).sight(30, 0, 60, ALWAYS).build()).sightCount()).isZero();
    }

    @Test
    void waitIsCappedAtOneHour() {
        var fromNine = daily(new Window(at(9, 0), at(17, 0)));

        assertThat(inOrder(new Problems().day(480, 1260).sight(0, 0, 30, fromNine).build()).waitMinutes()).isEqualTo(60);
        assertThat(inOrder(new Problems().day(479, 1260).sight(0, 0, 30, fromNine).build()).sightCount()).isZero();
    }

    @Test
    void paceCapsSightsPerDay() {
        var problem = new Problems().day(480, 1260).day(480, 1260).pace(2);
        for (int i = 0; i < 5; i++) problem.sight(i, 0, 30, ALWAYS);

        var schedule = inOrder(problem.build());

        assertThat(nodes(schedule, 0)).containsExactly(1, 2);
        assertThat(nodes(schedule, 1)).containsExactly(3, 4);
    }

    @Test
    void mealsFallInTheirWindowsAndSparetimeIsNotWaiting() {
        var schedule = inOrder(new Problems().day(480, 1260).sight(10, 0, 60, ALWAYS).dining(5, 0, ALWAYS).dining(6, 0, ALWAYS).build());

        var stops = schedule.days().getFirst().stops();
        assertThat(stops).extracting(Stop::meal).containsExactly(null, MealType.LUNCH, MealType.DINNER);
        assertThat(stops.get(1).start()).isEqualTo(at(11, 0));
        assertThat(stops.get(2).start()).isEqualTo(at(17, 30));
        assertThat(schedule.waitMinutes()).isZero();
        assertThat(stops.get(1).free()).isPositive();
    }

    @Test
    void sightThatDidNotFitBeforeLunchIsTriedAgainAfterIt() {
        var afternoon = daily(new Window(at(13, 0), at(17, 0)));
        var schedule = inOrder(new Problems().day(480, 1080).sight(5, 0, 60, afternoon).sight(6, 0, 60, ALWAYS).dining(5, 5, ALWAYS).build());

        assertThat(schedule.days().getFirst().stops()).extracting(Stop::meal).containsExactly(null, MealType.LUNCH, null);
        assertThat(schedule.sightCount()).isEqualTo(2);
    }

    @Test
    void shortLastDayHasLunchAndNoDinnerWarning() {
        var day = inOrder(new Problems().day(480, at(12, 30)).sight(5, 0, 60, ALWAYS).dining(5, 0, ALWAYS).build()).days().getFirst();

        assertThat(day.stops()).extracting(Stop::meal).containsExactly(null, MealType.LUNCH);
        assertThat(day.missedMeals()).isEmpty();
    }

    @Test
    void missingRestaurantIsReportedAndSightsStay() {
        var day = inOrder(new Problems().day(480, 1260).sight(5, 0, 60, ALWAYS).meals().build()).days().getFirst();

        assertThat(day.stops()).hasSize(1);
        assertThat(day.missedMeals()).containsExactlyInAnyOrder(MealType.LUNCH, MealType.DINNER);
    }

    @Test
    void greedyFollowsTheNearestFeasibleSight() {
        // From the base: node 2 (4 min), then node 1 (6 away), then node 3; node 4 is nearest of all but closed.
        var problem = new Problems().day(480, 1260).sight(10, 0, 30, ALWAYS).sight(4, 0, 30, ALWAYS).sight(-20, 0, 30, ALWAYS)
                .sight(1, 0, 30, daily()).build();

        Schedule schedule = GreedyPlanner.plan(problem);

        assertThat(nodes(schedule, 0)).containsExactly(2, 1, 3);
        assertThat(schedule.travelMinutes()).isEqualTo(4 + 6 + 30 + 20);
        assertThat(GreedyPlanner.order(problem)).containsExactly(1, 0, 2, 3);
    }

    @Test
    void everyDecodedPlanIsValid() {
        for (long seed = 0; seed < 3000; seed++) {
            var problem = Problems.random(seed);
            int size = problem.sights().size();
            int[] order = IntStream.range(0, size).toArray();
            var random = new SplittableRandom(seed);
            for (int i = 0; i < size; i++) GeneticPlanner.swap(order, i, random.nextInt(size));

            assertThat(ScheduleValidator.violations(problem, ScheduleDecoder.decode(problem, order))).as("seed " + seed).isEmpty();
            assertThat(ScheduleValidator.violations(problem, GreedyPlanner.plan(problem))).as("greedy, seed " + seed).isEmpty();
        }
    }

    @Test
    void validatorRejectsTamperedSchedules() {
        var problem = new Problems().day(480, 1260).pace(1).sight(5, 0, 60, daily(new Window(480, 600))).build();
        var good = inOrder(problem).days().getFirst();
        var late = new Stop(1, null, 5, 485, 60, 0, 545, 605);
        var tampered = new Schedule(List.of(new Schedule.DaySchedule(0, List.of(late), 5, 610, good.missedMeals())));

        assertThat(ScheduleValidator.violations(problem, tampered)).containsExactly("day 0: node 1 is closed");
        var twice = new Schedule(List.of(new Schedule.DaySchedule(0, List.of(good.stops().getFirst(), good.stops().getFirst()), 5, 550, good.missedMeals())));
        assertThat(ScheduleValidator.violations(problem, twice)).anyMatch(v -> v.contains("twice")).anyMatch(v -> v.contains("too many"));
    }

    @Test
    void operatorsAlwaysGivePermutations() {
        var random = new SplittableRandom(7);
        for (int run = 0; run < 5000; run++) {
            int size = random.nextInt(1, 30);
            int[] first = IntStream.range(0, size).toArray();
            int[] second = first.clone();
            for (int i = 0; i < size; i++) {
                GeneticPlanner.swap(first, i, random.nextInt(size));
                GeneticPlanner.swap(second, i, random.nextInt(size));
            }
            int a = random.nextInt(size);
            int b = random.nextInt(size);
            int[] child = GeneticPlanner.orderCrossover(first, second, Math.min(a, b), Math.max(a, b));
            for (int i = Math.min(a, b); i <= Math.max(a, b); i++) assertThat(child[i]).isEqualTo(first[i]);
            GeneticPlanner.insert(first, a, b);
            GeneticPlanner.invert(second, Math.min(a, b), Math.max(a, b));
            for (int[] order : List.of(child, first, second)) {
                assertThat(IntStream.of(order).sorted().toArray()).isEqualTo(IntStream.range(0, size).toArray());
            }
        }
    }

    @Test
    void insertMovesOneGene() {
        int[] forward = {0, 1, 2, 3, 4};
        GeneticPlanner.insert(forward, 1, 3);
        assertThat(forward).containsExactly(0, 2, 3, 1, 4);
        int[] backward = {0, 1, 2, 3, 4};
        GeneticPlanner.insert(backward, 3, 1);
        assertThat(backward).containsExactly(0, 3, 1, 2, 4);
    }

    @Test
    void sameSeedGivesTheSamePlanAndNeverScoresBelowGreedy() {
        for (long seed = 0; seed < 60; seed++) {
            var problem = Problems.random(seed);
            var result = GeneticPlanner.plan(problem, UNHURRIED, seed, true);

            assertThat(ScheduleValidator.violations(problem, result.schedule())).isEmpty();
            assertThat(result.fitness()).isGreaterThanOrEqualTo(GreedyPlanner.plan(problem).fitness(problem));
            assertThat(GeneticPlanner.plan(problem, UNHURRIED, seed, true)).isEqualTo(result);
        }
    }

    @Test
    void findsTheOptimumOfSmallProblems() {
        int found = 0;
        for (int run = 0; run < 30; run++) {
            var problem = Problems.random(new SplittableRandom(1000 + run), 7, 2, 4, 3);
            double optimum = best(problem, IntStream.range(0, 7).toArray(), 0);
            double reached = GeneticPlanner.plan(problem, UNHURRIED, run, false).fitness();
            assertThat(reached).isLessThanOrEqualTo(optimum + 1e-6);
            if (reached >= optimum - 1e-6) found++;
        }
        assertThat(found).isGreaterThanOrEqualTo(27);
    }

    private static double best(PlanningProblem problem, int[] order, int fixed) {
        if (fixed == order.length) return ScheduleDecoder.decode(problem, order).fitness(problem);
        double best = Double.NEGATIVE_INFINITY;
        for (int i = fixed; i < order.length; i++) {
            GeneticPlanner.swap(order, fixed, i);
            best = Math.max(best, best(problem, order, fixed + 1));
            GeneticPlanner.swap(order, fixed, i);
        }
        return best;
    }

    @Test
    void timeLimitStillReturnsAValidPlan() {
        var problem = Problems.random(new SplittableRandom(5), 40, 5, 20, 6);
        var result = GeneticPlanner.plan(problem, new Settings(200, 100000, 0.1, 100000, Duration.ofMillis(50)), 1, true);

        assertThat(result.timeLimited()).isTrue();
        assertThat(ScheduleValidator.violations(problem, result.schedule())).isEmpty();
    }
}
