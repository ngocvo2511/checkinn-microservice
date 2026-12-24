package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.ItineraryInstance.Purpose;
import com.example.aiagent.itinerary.PlanningPlaces.Point;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * Reads places and travel times from a running place-service (or the Gateway) and freezes them as experiment instances.
 * Usage: {@code ItineraryInstanceExporter <origin> <new directory>}.
 */
public final class ItineraryInstanceExporter {

    private record City(String key, String name, double latitude, double longitude) {
    }

    private record Size(int sights, int days) {
    }

    private static final double RADIUS_KM = 20;
    /** A Monday, when many museums are closed. */
    private static final LocalDate START = LocalDate.of(2027, 1, 11);
    private static final Set<Theme> INTERESTS = Set.of(Theme.HISTORICAL, Theme.NATURE);
    private static final List<City> COMPARISON = List.of(new City("ha-noi", "Hà Nội", 21.0285, 105.8542), new City("da-nang", "Đà Nẵng", 16.0544, 108.2022),
            new City("hue", "Huế", 16.4637, 107.5909), new City("ho-chi-minh", "Hồ Chí Minh", 10.7769, 106.7009), new City("da-lat", "Đà Lạt", 11.9404, 108.4583));
    private static final List<City> TUNING = List.of(new City("ninh-binh", "Ninh Bình", 20.2506, 105.9745), new City("nha-trang", "Nha Trang", 12.2388, 109.1967));
    private static final List<Size> SIZES = List.of(new Size(10, 1), new Size(20, 3), new Size(40, 5));
    private static final List<Size> SMALL = List.of(new Size(8, 1), new Size(8, 2));

    private ItineraryInstanceExporter() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Usage: <origin> <new directory>");
        Path directory = Path.of(args[1]);
        if (Files.exists(directory)) throw new IllegalArgumentException("Frozen instances are never overwritten: " + directory);
        var instances = new ArrayList<ItineraryInstance>();
        try (var places = new GatewayPlanningPlaces(URI.create(args[0]), Duration.ofSeconds(3), Duration.ofSeconds(30))) {
            for (var city : TUNING) for (var size : SIZES) instances.add(export(places, city, size, Purpose.TUNING));
            for (var city : COMPARISON) for (var size : SIZES) instances.add(export(places, city, size, Purpose.COMPARISON));
            for (var city : COMPARISON) for (var size : SMALL) instances.add(export(places, city, size, Purpose.EXACT));
        }
        for (var i : instances) {
            long estimated = IntStream.range(0, i.matrix().estimated().length).mapToLong(row -> IntStream.range(0, i.matrix().estimated().length)
                    .filter(column -> i.matrix().estimated()[row][column]).count()).sum();
            System.out.printf("%-22s %-10s sights=%d/%d dining=%d recordedHours=%d estimatedLegs=%d%n", i.name(), i.purpose(), i.sights().size(), i.requestedSights(),
                    i.dining().size(), i.sights().stream().filter(PlanningPlace::hoursRecorded).count(), estimated);
            // A single pair without a road route is normal data; more means the routing engine did not answer.
            if (estimated * 100 > (long) i.matrix().estimated().length * i.matrix().estimated().length) throw new IllegalStateException("Routing engine unavailable: " + i.name());
        }
        ItineraryInstance.freeze(directory, instances);
    }

    private static ItineraryInstance export(PlanningPlaces places, City city, Size size, Purpose purpose) {
        var center = new Point(city.latitude(), city.longitude());
        var sights = places.sights(center, RADIUS_KM, INTERESTS, size.sights());
        var dining = ItineraryService.mealPlaces(places.dining(center, RADIUS_KM, 60), Set.of());
        var points = new ArrayList<Point>();
        points.add(center);
        for (var group : List.of(sights, dining)) group.forEach(p -> points.add(new Point(p.latitude(), p.longitude())));
        var days = IntStream.range(0, size.days()).mapToObj(i -> new ItineraryInstance.Day(START.plusDays(i).toString(), 480, 1260)).toList();
        return new ItineraryInstance("%s-%02d-%dd".formatted(city.key(), size.sights(), size.days()), purpose, city.name(), size.sights(), days, Pace.BALANCED,
                INTERESTS, sights, dining, places.matrix(points));
    }
}
