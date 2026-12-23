package com.example.aiagent.itinerary;

import java.util.List;
import java.util.UUID;

/** The itinerary as returned to the web app and kept in a conversation. Times are {@code HH:mm}, dates ISO. */
public record ItineraryView(PlanRequest.Base base, String startDate, String endDate, Pace pace, List<DayView> days, Totals totals,
                            List<Unscheduled> unscheduled, List<Warning> warnings, boolean timeLimited) {

    public enum Reason { CLOSED_ON_TRIP_DATES, NOT_ENOUGH_TIME, TOO_FAR }

    public enum Violation { CLOSED, WAIT_TOO_LONG, DAY_END_EXCEEDED, PACE_EXCEEDED }

    public enum WarningCode { FEW_CANDIDATES, LUNCH_NOT_PLANNED, DINNER_NOT_PLANNED }

    public enum HoursSource { RECORDED, ASSUMED }

    public enum Kind { SIGHT, MEAL }

    public record DayView(String date, String startTime, String endTime, int travelMinutes, int waitMinutes, int returnTravelMinutes,
                          boolean returnTravelEstimated, List<Violation> violations, List<StopView> stops) {
    }

    public record StopView(UUID placeId, Kind kind, MealType mealType, String name, String category, Theme theme, double latitude,
                           double longitude, String coverImageUrl, String descriptionUrl, String arrival, String start, String end,
                           int travelMinutes, double travelKm, int waitMinutes, int freeMinutes, HoursSource hoursSource,
                           boolean travelEstimated, List<Violation> violations) {
    }

    public record Totals(int sights, int travelMinutes, int waitMinutes) {
    }

    public record Unscheduled(UUID placeId, String name, Reason reason) {
    }

    public record Warning(WarningCode code, String date) {
    }

    /** An edited day can run past midnight; it is then shown as ending at 23:59 and carries {@code DAY_END_EXCEEDED}. */
    static String time(int minutes) {
        int shown = Math.min(minutes, 24 * 60 - 1);
        return "%02d:%02d".formatted(shown / 60, shown % 60);
    }
}
