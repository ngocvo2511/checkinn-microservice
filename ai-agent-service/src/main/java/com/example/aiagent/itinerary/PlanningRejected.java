package com.example.aiagent.itinerary;

import java.util.Map;

/** A request the planner cannot answer. Carries a fixed code and field names with fixed messages, never upstream text. */
public final class PlanningRejected extends RuntimeException {

    public enum Code {
        MALFORMED_JSON(400), VALIDATION_ERROR(400), NO_CANDIDATES(422), PLANNER_BUSY(503), PLACES_UNAVAILABLE(503);

        private final int status;

        Code(int status) {
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    private final Code code;
    private final transient Map<String, String> fields;

    PlanningRejected(Code code) {
        this(code, Map.of());
    }

    PlanningRejected(Code code, Map<String, String> fields) {
        super(code.name(), null, false, false);
        this.code = code;
        this.fields = Map.copyOf(fields);
    }

    static PlanningRejected field(String name, String message) {
        return new PlanningRejected(Code.VALIDATION_ERROR, Map.of(name, message));
    }

    public Code code() {
        return code;
    }

    public Map<String, String> fields() {
        return fields;
    }
}
