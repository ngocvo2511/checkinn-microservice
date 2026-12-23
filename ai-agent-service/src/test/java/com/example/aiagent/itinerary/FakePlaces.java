package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.PlanningProblem.Window;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;

/** In-memory place data around the Đà Lạt centre; travel is a straight line at 30 km/h. */
public class FakePlaces implements PlanningPlaces {

    public static final double LAT = 11.94;
    public static final double LNG = 108.45;
    static final List<List<Window>> DAYTIME = Problems.daily(new Window(480, 1080));
    static final List<List<Window>> EVENING = Problems.daily(new Window(600, 1320));

    public final List<PlanningPlace> places = Collections.synchronizedList(new ArrayList<>());
    public volatile boolean routingDown;
    public volatile boolean unavailable;
    volatile CountDownLatch matrixGate;

    public static UUID id(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes());
    }

    public FakePlaces sight(String name, Theme theme, double kmEast, double kmNorth) {
        return add(name, "ATTRACTION", theme, kmEast, kmNorth, 60, true, DAYTIME);
    }

    public FakePlaces restaurant(String name, double kmEast, double kmNorth) {
        return add(name, "RESTAURANT", null, kmEast, kmNorth, 60, true, EVENING);
    }

    FakePlaces add(String name, String category, Theme theme, double kmEast, double kmNorth, int visit, boolean recorded, List<List<Window>> hours) {
        places.add(new PlanningPlace(id(name), name, category, theme, LAT + kmNorth / 111.2, LNG + kmEast / 108.8, 3, visit, recorded, null, null, hours));
        return this;
    }

    public FakePlaces city() {
        Theme[] themes = Theme.values();
        for (int i = 0; i < 24; i++) sight("Sight " + i, themes[i % themes.length], Math.cos(i) * (1 + i % 7), Math.sin(i) * (1 + i % 5));
        for (int i = 0; i < 8; i++) restaurant("Restaurant " + i, Math.cos(i * 2) * 2, Math.sin(i * 2) * 2);
        return this;
    }

    private List<PlanningPlace> around(Point center, double radiusKm, boolean dining, int limit) {
        if (unavailable) throw new PlanningRejected(PlanningRejected.Code.PLACES_UNAVAILABLE);
        return places.stream().filter(p -> p.isDining() == dining && km(center, new Point(p.latitude(), p.longitude())) <= radiusKm).limit(limit).toList();
    }

    @Override
    public List<PlanningPlace> sights(Point center, double radiusKm, Set<Theme> interests, int limit) {
        return around(center, radiusKm, false, limit);
    }

    @Override
    public List<PlanningPlace> dining(Point center, double radiusKm, int limit) {
        return around(center, radiusKm, true, limit);
    }

    @Override
    public List<PlanningPlace> byIds(Collection<UUID> ids) {
        return places.stream().filter(p -> ids.contains(p.id())).toList();
    }

    @Override
    public TravelMatrix matrix(List<Point> points) {
        if (matrixGate != null) {
            try {
                matrixGate.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        int n = points.size();
        var matrix = new TravelMatrix(new int[n][n], new double[n][n], new boolean[n][n]);
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                matrix.kilometers()[i][j] = km(points.get(i), points.get(j));
                matrix.minutes()[i][j] = (int) Math.ceil(matrix.kilometers()[i][j] * 2);
                matrix.estimated()[i][j] = i != j && routingDown;
            }
        }
        return matrix;
    }

    private static double km(Point a, Point b) {
        return Math.hypot((a.latitude() - b.latitude()) * 111.2, (a.longitude() - b.longitude()) * 108.8);
    }
}
