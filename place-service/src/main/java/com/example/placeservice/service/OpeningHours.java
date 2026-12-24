package com.example.placeservice.service;

import com.example.placeservice.enums.PlaceCategory;
import com.example.placeservice.enums.PlaceTheme;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Weekly opening windows from the subset of the OSM {@code opening_hours} syntax the catalog uses.
 * Text outside that subset is rejected as a whole: a half-understood value could send a guest to a closed place.
 */
public final class OpeningHours {

    /** Minutes after midnight; {@code close} is at most 1440. */
    public record Window(int open, int close) {
    }

    private static final int DAY_MINUTES = 24 * 60;
    private static final List<String> DAYS = List.of("mo", "tu", "we", "th", "fr", "sa", "su");
    private static final String DAY = "(?:mo|tu|we|th|fr|sa|su|ph)";
    private static final String DAY_LIST = DAY + "(?:-" + DAY + ")?(?:," + DAY + "(?:-" + DAY + ")?)*";
    private static final String RANGE = "\\d{1,2}:\\d{2}-\\d{1,2}:\\d{2}";
    private static final Pattern RULE = Pattern.compile(
            "(?:(" + DAY_LIST + ") ?)?(" + RANGE + "(?:," + RANGE + ")*|24/7|off|closed)([;,]|$)");

    private OpeningHours() {
    }

    /** Seven lists, Monday first, or empty when any part of the text is not understood. */
    public static Optional<List<List<Window>>> parse(String text) {
        if (text == null) return Optional.empty();
        String rest = text.strip().toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ").replaceAll(" ?([-,;]) ?", "$1").replaceAll(";$", "");
        List<List<Window>> week = emptyWeek();
        boolean anyRule = false;
        boolean additive = false;
        Matcher rule = RULE.matcher(rest);
        int position = 0;
        while (position < rest.length()) {
            if (!rule.find(position) || rule.start() != position) return Optional.empty();
            Optional<List<Window>> windows = windows(rule.group(2));
            if (windows.isEmpty()) return Optional.empty();
            List<Integer> days = days(rule.group(1));
            for (int day : days) {
                // After ';' a rule replaces earlier ones for its days; after ',' it adds to them.
                if (!additive) week.get(day).clear();
                week.get(day).addAll(windows.get());
            }
            anyRule |= !days.isEmpty();
            additive = ",".equals(rule.group(3));
            position = rule.end();
        }
        if (!anyRule || week.stream().allMatch(List::isEmpty)) return Optional.empty();
        return Optional.of(week.stream().map(OpeningHours::merge).toList());
    }

    /** The category defaults the catalog build uses, for places whose own hours are missing or unreadable. */
    public static List<List<Window>> assumed(PlaceCategory category, PlaceTheme theme) {
        String range = switch (category) {
            case RESTAURANT -> "10:00-22:00";
            case CAFE -> "07:00-22:00";
            default -> switch (theme == null ? PlaceTheme.ATTRACTION : theme) {
                case MUSEUM -> "08:00-17:00";
                case HISTORICAL -> "07:30-17:30";
                case RELIGIOUS, MARKET -> "06:00-18:00";
                case BEACH -> "05:00-19:00";
                case NATURE -> "07:00-17:30";
                case VIEWPOINT -> "05:30-19:00";
                case PARK -> "05:00-22:00";
                case LANDMARK -> "00:00-24:00";
                case ENTERTAINMENT -> "08:30-21:00";
                case ATTRACTION -> "08:00-17:30";
            };
        };
        return parse(range).orElseThrow();
    }

    private static List<Integer> days(String spec) {
        List<Integer> result = new ArrayList<>();
        if (spec == null) {
            for (int day = 0; day < 7; day++) result.add(day);
            return result;
        }
        for (String part : spec.split(",")) {
            String[] ends = part.split("-");
            int from = DAYS.indexOf(ends[0]);
            int to = DAYS.indexOf(ends[ends.length - 1]);
            // Public holidays ("ph") are not modelled.
            if (from < 0 || to < 0) continue;
            for (int day = from; ; day = (day + 1) % 7) {
                if (!result.contains(day)) result.add(day);
                if (day == to) break;
            }
        }
        return result;
    }

    private static Optional<List<Window>> windows(String spec) {
        if (spec.equals("off") || spec.equals("closed")) return Optional.of(List.of());
        if (spec.equals("24/7")) return Optional.of(List.of(new Window(0, DAY_MINUTES)));
        List<Window> result = new ArrayList<>();
        for (String range : spec.split(",")) {
            String[] ends = range.split("-");
            int open = minutes(ends[0]);
            int close = minutes(ends[1]);
            if (open < 0 || close < 0 || open >= DAY_MINUTES || open == close) return Optional.empty();
            result.add(new Window(open, close < open ? DAY_MINUTES : Math.min(close, DAY_MINUTES)));
        }
        return Optional.of(result);
    }

    private static int minutes(String time) {
        String[] parts = time.split(":");
        int hour = Integer.parseInt(parts[0]);
        int minute = Integer.parseInt(parts[1]);
        return hour > 30 || minute > 59 ? -1 : hour * 60 + minute;
    }

    private static List<Window> merge(List<Window> windows) {
        List<Window> sorted = new ArrayList<>(windows);
        sorted.sort(Comparator.comparingInt(Window::open));
        List<Window> merged = new ArrayList<>();
        for (Window window : sorted) {
            Window last = merged.isEmpty() ? null : merged.getLast();
            if (last != null && window.open() <= last.close()) {
                merged.set(merged.size() - 1, new Window(last.open(), Math.max(last.close(), window.close())));
            } else {
                merged.add(window);
            }
        }
        return Collections.unmodifiableList(merged);
    }

    private static List<List<Window>> emptyWeek() {
        List<List<Window>> week = new ArrayList<>();
        for (int day = 0; day < 7; day++) week.add(new ArrayList<>());
        return week;
    }
}
