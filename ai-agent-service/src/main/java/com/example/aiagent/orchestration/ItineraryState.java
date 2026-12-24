package com.example.aiagent.orchestration;

import com.example.aiagent.itinerary.ItineraryView;
import com.example.aiagent.itinerary.Pace;
import com.example.aiagent.itinerary.PlanRequest;
import com.example.aiagent.itinerary.Theme;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The itinerary part of a conversation: the current draft and, while the agent waits for an answer, what is known so far.
 *
 * @param revision the conversation revision of the last itinerary turn
 */
public record ItineraryState(long revision, Draft draft, Pending pending) {

    static final int MAX_NAMES = 10;
    static final int MAX_CHOICES = 5;

    /** The planner input and output of the last successful plan; {@code destination} is null for a plan around a hotel only. */
    public record Draft(String destination, PlanRequest request, ItineraryView plan) {
        @Override
        public String toString() {
            return "ItineraryDraft[days=" + plan.days().size() + "]";
        }
    }

    /** What the guest asked for, before names are turned into places. Unknown values are null or empty. */
    public record Wish(String destination, LocalDate start, LocalDate end, Integer days, Pace pace, Set<Theme> interests, Boolean meals,
                       List<String> include, List<String> exclude, List<UUID> chosen) {
        public Wish {
            interests = Set.copyOf(interests);
            include = List.copyOf(include);
            exclude = List.copyOf(exclude);
            chosen = List.copyOf(chosen);
            if (include.size() > MAX_NAMES || exclude.size() > MAX_NAMES || chosen.size() > PlanRequest.MAX_MUST_VISIT) throw new IllegalArgumentException("Itinerary wish bounds");
        }

        static Wish empty() {
            return new Wish(null, null, null, null, null, Set.of(), null, List.of(), List.of(), List.of());
        }

        @Override
        public String toString() {
            return "ItineraryWish[]";
        }
    }

    public record Choice(UUID id, String name) {
        @Override
        public String toString() {
            return "Choice[]";
        }
    }

    /**
     * An open question, answerable only in the next turn.
     *
     * @param adjusts the question belongs to a change of the draft, not to a new itinerary
     * @param choices places that match the first name of {@code wish.include}; empty when dates or a destination are missing
     */
    public record Pending(boolean adjusts, Wish wish, List<Choice> choices) {
        public Pending {
            choices = List.copyOf(choices);
            if (choices.size() > MAX_CHOICES) throw new IllegalArgumentException("Itinerary choice bounds");
        }
    }

    /** What the client receives. */
    public record View(com.fasterxml.jackson.databind.JsonNode request, ItineraryView plan) {
    }

    View view() {
        return draft == null ? null : new View(draft.request().toJson(), draft.plan());
    }
}
