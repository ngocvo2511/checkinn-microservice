package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.PlanningProblem.Day;
import com.example.aiagent.itinerary.PlanningProblem.Site;
import com.example.aiagent.itinerary.PlanningProblem.Window;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.SplittableRandom;

/** Hand-built and random planning problems. Places sit on a plane where one unit is one travel minute. */
public final class Problems {

    static final LocalDate MONDAY = LocalDate.of(2027, 1, 11);
    static final List<List<Window>> ALWAYS = daily(new Window(0, 1440));

    private final List<Day> days = new ArrayList<>();
    private final List<Site> sights = new ArrayList<>();
    private final List<Site> dining = new ArrayList<>();
    private final List<int[]> sightPoints = new ArrayList<>();
    private final List<int[]> diningPoints = new ArrayList<>();
    private int pace = 6;
    private boolean meals;

    static List<List<Window>> daily(Window... windows) {
        return Collections.nCopies(7, List.of(windows));
    }

    static int at(int hour, int minute) {
        return hour * 60 + minute;
    }

    Problems day(int start, int end) {
        days.add(new Day(MONDAY.plusDays(days.size()), start, end));
        return this;
    }

    Problems sight(int x, int y, int visit, List<List<Window>> hours) {
        return sight(x, y, visit, hours, 50, false);
    }

    Problems sight(int x, int y, int visit, List<List<Window>> hours, double score, boolean required) {
        sights.add(new Site("s" + sights.size(), visit, hours, score, required));
        sightPoints.add(new int[]{x, y});
        return this;
    }

    Problems dining(int x, int y, List<List<Window>> hours) {
        dining.add(new Site("d" + dining.size(), 60, hours, 0, false));
        diningPoints.add(new int[]{x, y});
        meals = true;
        return this;
    }

    Problems meals() {
        meals = true;
        return this;
    }

    Problems pace(int value) {
        pace = value;
        return this;
    }

    PlanningProblem build() {
        List<int[]> points = new ArrayList<>();
        points.add(new int[]{0, 0});
        points.addAll(sightPoints);
        points.addAll(diningPoints);
        int n = points.size();
        int[][] minutes = new int[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                minutes[i][j] = (int) Math.ceil(Math.hypot(points.get(i)[0] - points.get(j)[0], points.get(i)[1] - points.get(j)[1]));
            }
        }
        return new PlanningProblem(days, sights, dining, new TravelMatrix(minutes, new double[n][n], new boolean[n][n]),
                pace, meals, PlannerWeights.DEFAULT);
    }

    static PlanningProblem random(long seed) {
        var random = new SplittableRandom(seed);
        return random(random, random.nextInt(1, 25), random.nextInt(1, 6), random.nextInt(0, 8), random.nextInt(2, 7));
    }

    static PlanningProblem random(SplittableRandom random, int sights, int days, int dining, int pace) {
        var problem = new Problems().pace(pace);
        for (int i = 0; i < days; i++) {
            int start = random.nextInt(at(6, 0), at(11, 0));
            problem.day(start, random.nextInt(start + 120, at(23, 0)));
        }
        for (int i = 0; i < sights; i++) {
            problem.sight(random.nextInt(-40, 41), random.nextInt(-40, 41), 15 * random.nextInt(2, 13), hours(random),
                    30 + 5 * random.nextInt(1, 6), random.nextInt(6) == 0);
        }
        for (int i = 0; i < dining; i++) problem.dining(random.nextInt(-40, 41), random.nextInt(-40, 41), hours(random));
        return random.nextBoolean() ? problem.meals().build() : problem.build();
    }

    private static List<List<Window>> hours(SplittableRandom random) {
        List<List<Window>> week = new ArrayList<>();
        int open = 30 * random.nextInt(10, 22);
        int kind = random.nextInt(4);
        for (int day = 0; day < 7; day++) {
            if (random.nextInt(6) == 0) week.add(List.of());
            else if (kind == 0) week.add(List.of(new Window(0, 1440)));
            else if (kind == 1) week.add(List.of(new Window(open, 690), new Window(810, 1020)));
            else week.add(List.of(new Window(open, open + 60 * random.nextInt(3, 12))));
        }
        return week;
    }
}
