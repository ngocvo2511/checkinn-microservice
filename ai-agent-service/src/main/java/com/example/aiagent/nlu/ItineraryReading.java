package com.example.aiagent.nlu;

import com.example.aiagent.itinerary.Pace;
import com.example.aiagent.itinerary.Theme;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * What one sentence says about an itinerary. A value that was not said is null or empty, never a default.
 *
 * @param dayChange  "thêm 1 ngày" / "bớt 1 ngày", relative to the current draft
 * @param unreadDate a time was mentioned that no rule turns into a date ("tháng sau", "31/2")
 * @param complete   every word was understood
 */
public record ItineraryReading(List<String> destinations, LocalDate start, LocalDate end, Integer days, Integer dayChange, Pace pace,
                               Set<Theme> interests, Set<Theme> dislikes, List<String> include, List<String> exclude, Boolean meals,
                               boolean unreadDate, boolean complete) {

    public ItineraryReading {
        destinations = List.copyOf(destinations);
        interests = Set.copyOf(interests);
        dislikes = Set.copyOf(dislikes);
        include = List.copyOf(include);
        exclude = List.copyOf(exclude);
    }

    /** Something that changes how a draft is planned, dates and destination aside. */
    public boolean adjusts() {
        return days != null || dayChange != null || pace != null || !interests.isEmpty() || !dislikes.isEmpty() || meals != null
                || !include.isEmpty() || !exclude.isEmpty();
    }

    public boolean isEmpty() {
        return !adjusts() && destinations.isEmpty() && start == null && end == null && !unreadDate;
    }

    static Set<Theme> union(Set<Theme> first, Set<Theme> second, Set<Theme> without) {
        var all = EnumSet.noneOf(Theme.class);
        all.addAll(first);
        all.addAll(second);
        all.removeAll(without);
        return all;
    }

    @Override
    public String toString() {
        return "ItineraryReading[complete=" + complete + "]";
    }
}
