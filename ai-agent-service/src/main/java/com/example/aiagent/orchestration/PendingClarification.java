package com.example.aiagent.orchestration;

import java.util.*;

/** Backend-generated single-slot question, never an assistant transcript or confirmation capability. */
public record PendingClarification(String conversationId, long revision, long criteriaRevision, Slot slot) {
    public enum Slot { DESTINATION, CHECK_IN, CHECK_OUT, ADULTS, CHILDREN, ROOMS }
    public boolean matches(ConversationState state) {
        return conversationId.equals(state.conversationId()) && revision == state.revision()
                && criteriaRevision == state.criteria().revision();
    }
    static PendingClarification next(String id, long revision, SearchCriteriaState criteria, String category) {
        Slot slot = null;
        if (category.equals("NEED_DESTINATION")) slot = Slot.DESTINATION;
        if (category.equals("NEED_DATES")) {
            if (criteria.confirmed("checkIn") != null) slot = Slot.CHECK_OUT;
            else if (criteria.confirmed("checkOut") != null) slot = Slot.CHECK_IN;
        }
        if (category.equals("NEED_OCCUPANCY")) {
            var missing = List.of("adults", "children", "rooms").stream().filter(k -> criteria.confirmed(k) == null).toList();
            if (missing.size() == 1) slot = Slot.valueOf(missing.getFirst().toUpperCase(Locale.ROOT));
        }
        return slot == null ? null : new PendingClarification(id, revision, criteria.revision(), slot);
    }
}
