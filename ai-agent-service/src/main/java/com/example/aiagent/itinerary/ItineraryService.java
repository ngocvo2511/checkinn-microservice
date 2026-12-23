package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.ItineraryView.*;
import com.example.aiagent.itinerary.PlanningPlaces.Point;
import com.example.aiagent.itinerary.PlanningProblem.Site;
import com.example.aiagent.itinerary.PlanningRejected.Code;
import com.example.aiagent.itinerary.ScheduleEvaluator.Evaluated;
import com.example.aiagent.itinerary.ScheduleEvaluator.Visit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Loads places and travel times, runs the search on its own single thread and turns the result into a view. */
public final class ItineraryService implements ItineraryPlanner, AutoCloseable {

    static final int SIGHTS = 40;
    static final int DINING = 25;
    static final int QUEUE = 4;
    /** Read more dining places than needed: cafés are only used where restaurants run out. */
    private static final int DINING_READ = 60;
    private static final int MAX_READ = 80;
    private static final Logger log = LoggerFactory.getLogger(ItineraryService.class);

    private final PlanningPlaces places;
    private final GeneticPlanner.Settings settings;
    private final PlannerWeights weights;
    private final ThreadPoolExecutor worker;

    private record Loaded(List<PlanningPlace> places, PlanningProblem problem) {
        PlanningPlace at(int node) {
            return places.get(node - 1);
        }
    }

    public ItineraryService(PlanningPlaces places, GeneticPlanner.Settings settings, PlannerWeights weights) {
        this.places = places;
        this.settings = settings;
        this.weights = weights;
        this.worker = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(QUEUE),
                Thread.ofPlatform().daemon().name("itinerary-planner").factory(), new ThreadPoolExecutor.AbortPolicy());
        this.worker.allowCoreThreadTimeOut(true);
    }

    @Override
    public ItineraryView plan(PlanRequest request, Duration budget) {
        long started = System.nanoTime();
        Loaded loaded = load(request);
        var problem = loaded.problem();
        var result = search(problem, seed(request), budget);
        var view = view(request, loaded, new Evaluated(result.schedule(), null, null), unscheduled(loaded, result.schedule()), result.timeLimited());
        log.info("itinerary_plan outcome=PLANNED days={} candidates={} sights={} generations={} timeLimited={} ms={}", problem.days().size(),
                problem.sights().size(), view.totals().sights(), result.generations(), result.timeLimited(), (System.nanoTime() - started) / 1_000_000);
        return view;
    }

    public ItineraryView evaluate(PlanRequest.Evaluation evaluation) {
        PlanRequest request = evaluation.request();
        List<PlanRequest.OrderedStop> stops = evaluation.days().stream().flatMap(List::stream).toList();
        Map<UUID, PlanningPlace> found = byId(places.byIds(stops.stream().map(PlanRequest.OrderedStop::placeId).toList()));
        List<PlanningPlace> sights = new ArrayList<>();
        List<PlanningPlace> dining = new ArrayList<>();
        for (var stop : stops) {
            PlanningPlace place = found.get(stop.placeId());
            if (place == null) throw PlanningRejected.field("days", "contains an unknown place");
            if (place.isDining() != stop.meal()) throw PlanningRejected.field("days", "has a stop of the wrong kind");
            (stop.meal() ? dining : sights).add(place);
        }
        Loaded loaded = problem(request, sights, dining);
        Map<UUID, Integer> nodes = new HashMap<>();
        for (int i = 0; i < loaded.places().size(); i++) nodes.put(loaded.places().get(i).id(), i + 1);
        List<List<Visit>> order = evaluation.days().stream()
                .map(day -> day.stream().map(s -> new Visit(nodes.get(s.placeId()), s.meal(), s.mealType())).toList()).toList();
        return view(request, loaded, ScheduleEvaluator.evaluate(loaded.problem(), order), List.of(), false);
    }

    private Loaded load(PlanRequest request) {
        Set<UUID> required = request.required();
        List<PlanningPlace> chosen = new ArrayList<>(places.byIds(required));
        if (chosen.size() != required.size()) throw PlanningRejected.field("mustVisitPlaceIds", "contains an unknown place");
        if (chosen.stream().anyMatch(PlanningPlace::isDining)) throw PlanningRejected.field("mustVisitPlaceIds", "must contain sights only");
        var center = new Point(request.base().latitude(), request.base().longitude());
        int margin = request.excluded().size() + required.size();
        for (var place : places.sights(center, request.radiusKm(), request.interests(), Math.min(MAX_READ, SIGHTS + margin))) {
            if (chosen.size() >= SIGHTS) break;
            if (!required.contains(place.id()) && !request.excluded().contains(place.id()) && !place.isDining()) chosen.add(place);
        }
        if (chosen.isEmpty()) throw new PlanningRejected(Code.NO_CANDIDATES);
        List<PlanningPlace> dining = !request.meals() ? List.of()
                : mealPlaces(places.dining(center, request.radiusKm(), Math.min(MAX_READ, DINING_READ + request.excluded().size())), request.excluded());
        return problem(request, chosen, dining);
    }

    /** Restaurants first; the order given by the catalog is kept within each kind. */
    static List<PlanningPlace> mealPlaces(List<PlanningPlace> found, Set<UUID> excluded) {
        return found.stream().filter(p -> p.isDining() && !excluded.contains(p.id()))
                .sorted(Comparator.comparing(PlanningPlace::isRestaurant).reversed()).limit(DINING).toList();
    }

    private Loaded problem(PlanRequest request, List<PlanningPlace> sights, List<PlanningPlace> dining) {
        List<PlanningPlace> all = new ArrayList<>(sights);
        all.addAll(dining);
        List<Point> points = new ArrayList<>();
        points.add(new Point(request.base().latitude(), request.base().longitude()));
        all.forEach(p -> points.add(new Point(p.latitude(), p.longitude())));
        TravelMatrix matrix = points.size() == 1 ? new TravelMatrix(new int[1][1], new double[1][1], new boolean[1][1]) : places.matrix(points);
        return new Loaded(all, problem(request.days(), sights, dining, matrix, request.pace(), request.meals(), request.interests(), request.required(), weights));
    }

    /** Package-private so that the experiments score places exactly as the service does. */
    static PlanningProblem problem(List<PlanningProblem.Day> days, List<PlanningPlace> sights, List<PlanningPlace> dining, TravelMatrix matrix,
                                   Pace pace, boolean meals, Set<Theme> interests, Set<UUID> required, PlannerWeights weights) {
        List<Site> sightSites = sights.stream().map(p -> new Site(p.id().toString(), p.visitMinutes(), p.hours(),
                weights.sight(p.priority(), interests.contains(p.theme())), required.contains(p.id()))).toList();
        List<Site> diningSites = dining.stream().map(p -> new Site(p.id().toString(), MealType.DURATION_MINUTES, p.hours(), 0, false)).toList();
        return new PlanningProblem(days, sightSites, diningSites, matrix, pace.sightsPerDay(), meals, weights);
    }

    private GeneticPlanner.Result search(PlanningProblem problem, long seed, Duration budget) {
        Future<GeneticPlanner.Result> future;
        try {
            future = worker.submit(() -> GeneticPlanner.plan(problem, settings, seed, true));
        } catch (RejectedExecutionException full) {
            log.warn("itinerary_plan outcome=BUSY");
            throw new PlanningRejected(Code.PLANNER_BUSY);
        }
        try {
            return future.get(Math.max(1, budget.toMillis()), TimeUnit.MILLISECONDS);
        } catch (TimeoutException late) {
            future.cancel(false);
            worker.purge();
            throw new PlanningRejected(Code.PLANNER_BUSY);
        } catch (InterruptedException interrupted) {
            future.cancel(false);
            worker.purge();
            Thread.currentThread().interrupt();
            throw new PlanningRejected(Code.PLANNER_BUSY);
        } catch (ExecutionException failure) {
            throw new IllegalStateException("Planning failed", failure.getCause());
        }
    }

    /** Same request, same seed: a repeated request gives the same plan on unchanged data. */
    static long seed(PlanRequest request) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(request.toJson().toString().getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.wrap(digest).getLong();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static List<Unscheduled> unscheduled(Loaded loaded, Schedule schedule) {
        var problem = loaded.problem();
        Set<Integer> planned = new HashSet<>();
        schedule.days().forEach(d -> d.stops().forEach(s -> planned.add(s.node())));
        List<Unscheduled> missing = new ArrayList<>();
        for (int i = 0; i < problem.sights().size(); i++) {
            int node = problem.sightNode(i);
            Site site = problem.sights().get(i);
            if (!site.required() || planned.contains(node)) continue;
            int there = problem.travel(0, node);
            int back = problem.travel(node, 0);
            boolean open = problem.days().stream().anyMatch(day -> site.windows(day.date()).stream().anyMatch(w -> w.close() - w.open() >= site.visitMinutes()));
            boolean near = problem.days().stream().anyMatch(day -> day.end() - day.start() >= there + site.visitMinutes() + back);
            missing.add(new Unscheduled(loaded.at(node).id(), loaded.at(node).name(),
                    !open ? Reason.CLOSED_ON_TRIP_DATES : !near ? Reason.TOO_FAR : Reason.NOT_ENOUGH_TIME));
        }
        return missing;
    }

    private static ItineraryView view(PlanRequest request, Loaded loaded, Evaluated evaluated, List<Unscheduled> unscheduled, boolean timeLimited) {
        var problem = loaded.problem();
        var matrix = problem.matrix();
        List<DayView> days = new ArrayList<>();
        List<Warning> warnings = new ArrayList<>();
        boolean emptyDay = false;
        for (var planned : evaluated.schedule().days()) {
            int index = planned.day();
            String date = problem.days().get(index).date().toString();
            List<StopView> stops = new ArrayList<>();
            int from = 0;
            int travel = planned.returnTravel();
            int waiting = 0;
            boolean hasSight = false;
            for (int i = 0; i < planned.stops().size(); i++) {
                var stop = planned.stops().get(i);
                var place = loaded.at(stop.node());
                stops.add(new StopView(place.id(), stop.meal() == null ? Kind.SIGHT : Kind.MEAL, stop.meal(), place.name(), place.category(),
                        place.theme(), place.latitude(), place.longitude(), place.coverImageUrl(), place.descriptionUrl(),
                        ItineraryView.time(stop.arrival()), ItineraryView.time(stop.start()), ItineraryView.time(stop.end()), stop.travel(),
                        matrix.kilometers()[from][stop.node()], stop.waiting(), stop.free(),
                        place.hoursRecorded() ? HoursSource.RECORDED : HoursSource.ASSUMED, matrix.estimated()[from][stop.node()],
                        evaluated.stopViolations() == null ? List.of() : evaluated.stopViolations().get(index).get(i)));
                travel += stop.travel();
                waiting += stop.waiting();
                hasSight |= stop.meal() == null;
                from = stop.node();
            }
            emptyDay |= !hasSight;
            days.add(new DayView(date, ItineraryView.time(problem.days().get(index).start()), ItineraryView.time(planned.returnTime()), travel, waiting,
                    planned.returnTravel(), !planned.stops().isEmpty() && matrix.estimated()[from][0],
                    evaluated.dayViolations() == null ? List.of() : evaluated.dayViolations().get(index), stops));
            if (planned.missedMeals().contains(MealType.LUNCH)) warnings.add(new Warning(WarningCode.LUNCH_NOT_PLANNED, date));
            if (planned.missedMeals().contains(MealType.DINNER)) warnings.add(new Warning(WarningCode.DINNER_NOT_PLANNED, date));
        }
        boolean generated = evaluated.stopViolations() == null;
        int wanted = problem.maxSightsPerDay() * problem.days().size();
        int sights = evaluated.schedule().sightCount();
        if (generated && sights < wanted && (emptyDay || problem.sights().size() < wanted)) warnings.addFirst(new Warning(WarningCode.FEW_CANDIDATES, null));
        return new ItineraryView(request.base(), request.startDate().toString(), request.endDate().toString(), request.pace(), days,
                new Totals(sights, evaluated.schedule().travelMinutes(), evaluated.schedule().waitMinutes()), unscheduled, warnings, timeLimited);
    }

    private static Map<UUID, PlanningPlace> byId(List<PlanningPlace> found) {
        Map<UUID, PlanningPlace> map = new HashMap<>();
        found.forEach(p -> map.put(p.id(), p));
        return map;
    }

    @Override
    public void close() {
        worker.shutdownNow();
    }
}
