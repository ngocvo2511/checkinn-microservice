package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.ItineraryInstance.Purpose;
import com.example.aiagent.itinerary.PlanningPlaces.Point;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * Freezes the areas of {@code Docs/itinerary/CONFIRMATION_PROTOCOL.md}: no sight appears in two areas or in an earlier instance.
 * Usage: {@code ConfirmationExporter <origin> <areas csv> <earlier instances> <new directory>}.
 */
public final class ConfirmationExporter {

    private record Area(String key, String name, Point center) {
    }

    static final int MIN_SIGHTS = 8;
    private static final int SIGHTS_PER_DAY_OFFERED = 8;
    private static final int MAX_DAYS = 5;
    private static final int LIMIT = 60;
    private static final double RADIUS_KM = 30;
    private static final LocalDate START = LocalDate.of(2027, 1, 11);
    private static final Set<Theme> INTERESTS = Set.of(Theme.HISTORICAL, Theme.NATURE);

    private ConfirmationExporter() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 4) throw new IllegalArgumentException("Usage: <origin> <areas csv> <earlier instances> <new directory>");
        Path directory = Path.of(args[3]);
        if (Files.exists(directory)) throw new IllegalArgumentException("Frozen instances are never overwritten: " + directory);
        var used = new HashSet<UUID>();
        for (var earlier : ItineraryInstance.load(Path.of(args[2]))) earlier.sights().forEach(p -> used.add(p.id()));
        var areas = new LinkedHashMap<String, Area>();
        Files.readAllLines(Path.of(args[1])).stream().skip(1).map(line -> line.split(","))
                .forEach(c -> areas.put(c[0], new Area(c[0], c[1], new Point(Double.parseDouble(c[2]), Double.parseDouble(c[3])))));
        var instances = new ArrayList<ItineraryInstance>();
        try (var places = new GatewayPlanningPlaces(URI.create(args[0]), Duration.ofSeconds(3), Duration.ofSeconds(30))) {
            var found = new LinkedHashMap<String, List<PlanningPlace>>();
            for (var area : areas.values()) {
                found.put(area.key(), places.sights(area.center(), RADIUS_KM, INTERESTS, LIMIT).stream().filter(p -> !used.contains(p.id())).toList());
            }
            for (var chosen : disjoint(found).entrySet()) instances.add(export(places, areas.get(chosen.getKey()), chosen.getValue()));
        }
        for (var i : instances) {
            long estimated = Arrays.stream(i.matrix().estimated()).mapToLong(row -> IntStream.range(0, row.length).filter(c -> row[c]).count()).sum();
            System.out.printf("%-16s sights=%d days=%d dining=%d recordedHours=%d estimatedLegs=%d%n", i.name(), i.sights().size(), i.days().size(), i.dining().size(),
                    i.sights().stream().filter(PlanningPlace::hoursRecorded).count(), estimated);
            int nodes = i.matrix().estimated().length;
            if (estimated * 100 > (long) nodes * nodes) throw new IllegalStateException("Routing engine unavailable: " + i.name());
        }
        ItineraryInstance.freeze(directory, instances);
    }

    /** Repeatedly takes the area with the most sights left, the earlier one on a tie, and removes its sights from the others. */
    static Map<String, List<PlanningPlace>> disjoint(Map<String, List<PlanningPlace>> found) {
        var left = new LinkedHashMap<>(found);
        var chosen = new LinkedHashMap<String, List<PlanningPlace>>();
        while (true) {
            String largest = null;
            for (var area : left.entrySet()) if (largest == null || area.getValue().size() > left.get(largest).size()) largest = area.getKey();
            if (largest == null || left.get(largest).size() < MIN_SIGHTS) return chosen;
            var sights = left.remove(largest);
            chosen.put(largest, sights);
            left.replaceAll((key, others) -> others.stream().filter(p -> sights.stream().noneMatch(s -> s.id().equals(p.id()))).toList());
        }
    }

    static int days(int sights) {
        return Math.clamp(sights / SIGHTS_PER_DAY_OFFERED, 1, MAX_DAYS);
    }

    private static ItineraryInstance export(PlanningPlaces places, Area area, List<PlanningPlace> sights) {
        var dining = ItineraryService.mealPlaces(places.dining(area.center(), RADIUS_KM, LIMIT), Set.of());
        var points = new ArrayList<Point>();
        points.add(area.center());
        for (var group : List.of(sights, dining)) group.forEach(p -> points.add(new Point(p.latitude(), p.longitude())));
        var days = IntStream.range(0, days(sights.size())).mapToObj(i -> new ItineraryInstance.Day(START.plusDays(i).toString(), 480, 1260)).toList();
        return new ItineraryInstance(area.key(), Purpose.CONFIRMATION, area.name(), sights.size(), days, Pace.BALANCED, INTERESTS, sights, dining, places.matrix(points));
    }
}
