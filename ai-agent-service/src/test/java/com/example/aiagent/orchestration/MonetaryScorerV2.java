package com.example.aiagent.orchestration;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;

/** Evaluation-only exact decimal equivalence, restricted to monetary slot values. */
final class MonetaryScorerV2 {
    private static final Set<String> MONEY = Set.of("minPrice", "maxPrice");
    static boolean equalCriteria(JsonNode expected, JsonNode actual) {
        if (!expected.isObject() || !actual.isObject() || expected.size() != actual.size()) return false;
        if (!validMoney(expected) || !validMoney(actual)) return false;
        var fields = expected.fields();
        while (fields.hasNext()) {
            var e = fields.next(); var a = actual.get(e.getKey());
            if (a == null) return false;
            if (!MONEY.contains(e.getKey())) { if (!e.getValue().equals(a)) return false; continue; }
            var v = e.getValue();
            if (!v.isObject() || !a.isObject() || v.size() != a.size()) return false;
            var members = v.fields();
            while (members.hasNext()) {
                var m = members.next(); var av = a.get(m.getKey());
                if (av == null) return false;
                if (m.getKey().equals("value")) {
                    if (!exactNumber(m.getValue()) || !exactNumber(av)
                            || m.getValue().decimalValue().compareTo(av.decimalValue()) != 0) return false;
                } else if (!m.getValue().equals(av)) return false;
            }
        }
        return true;
    }
    private static boolean exactNumber(JsonNode value) {
        // Reject binary float/double nodes, even when a rounded display looks plausible.
        return value.isIntegralNumber() || value.isBigDecimal();
    }
    private static boolean validMoney(JsonNode state) {
        for (String key : MONEY) if (state.has(key)) {
            var value = state.path(key).path("value");
            if (!exactNumber(value) || value.decimalValue().signum() < 0) return false;
        }
        if (state.has("minPrice") && state.has("maxPrice")) {
            int cmp = state.path("minPrice").path("value").decimalValue().compareTo(state.path("maxPrice").path("value").decimalValue());
            if (cmp > 0 || cmp == 0 && state.path("referencePriceExclusive").path("value").asBoolean()) return false;
        }
        return true;
    }
}
