package com.example.aiagent.orchestration;

import java.time.Instant;
import java.util.*;

/**
 * Safe storage boundary: recent messages (Phase 9C: a typed message's sentence with phone numbers and e-mail addresses
 * masked, otherwise fixed request labels, and the answers sent), explicit criteria, projected evidence only. Phase 8 {@code personal}
 * (nullable) holds opaque booking references, the pending cancellation and its receipts: never a credential. {@code itinerary}
 * (nullable) holds the itinerary draft and the open question about it.
 */
public record ConversationState(String conversationId, long revision, long totalMessages, List<Message> recentMessages,
                                SearchCriteriaState criteria, List<EvidenceLedger.Record> evidence,
                                Instant lastActivity, Instant expiresAt, SelectedTarget selection,
                                ResultSetReferences resultSet, List<String> confirmationEvents, Instant lastConfirmationAt,
                                PendingClarification pendingClarification, PersonalState personal, ItineraryState itinerary) {
    /** Pre-Phase-8 shape: no personal booking state. */
    public ConversationState(String conversationId, long revision, long totalMessages, List<Message> recentMessages,
                             SearchCriteriaState criteria, List<EvidenceLedger.Record> evidence, Instant lastActivity, Instant expiresAt,
                             SelectedTarget selection, ResultSetReferences resultSet, List<String> confirmationEvents, Instant lastConfirmationAt,
                             PendingClarification pendingClarification) {
        this(conversationId, revision, totalMessages, recentMessages, criteria, evidence, lastActivity, expiresAt, selection, resultSet,
                confirmationEvents, lastConfirmationAt, pendingClarification, null, null);
    }
    public ConversationState(String conversationId, long revision, long totalMessages, List<Message> recentMessages,
                             SearchCriteriaState criteria, List<EvidenceLedger.Record> evidence, Instant lastActivity, Instant expiresAt,
                             SelectedTarget selection, ResultSetReferences resultSet, List<String> confirmationEvents, Instant lastConfirmationAt) {
        this(conversationId, revision, totalMessages, recentMessages, criteria, evidence, lastActivity, expiresAt,
                selection, resultSet, confirmationEvents, lastConfirmationAt, null);
    }
    public ConversationState(String conversationId, long revision, long totalMessages, List<Message> recentMessages,
                             SearchCriteriaState criteria, List<EvidenceLedger.Record> evidence, Instant lastActivity, Instant expiresAt, SelectedTarget selection) {
        this(conversationId, revision, totalMessages, recentMessages, criteria, evidence, lastActivity, expiresAt, selection, null, List.of(), null);
    }
    public ConversationState(String conversationId, long revision, long totalMessages, List<Message> recentMessages,
                             SearchCriteriaState criteria, List<EvidenceLedger.Record> evidence, Instant lastActivity, Instant expiresAt) {
        this(conversationId, revision, totalMessages, recentMessages, criteria, evidence, lastActivity, expiresAt, null);
    }
    /** {@code withheld}: shown to the guest again, but never history for the model (content of hotels and help articles, refused sentences). */
    public record Message(boolean user, String text, boolean withheld) {
        public Message(boolean user, String text) { this(user, text, false); }
        @Override public String toString() { return "Message[user=" + user + "]"; }
    }
    public ConversationState {
        recentMessages = List.copyOf(recentMessages); evidence = List.copyOf(evidence); confirmationEvents = List.copyOf(confirmationEvents);
        if (confirmationEvents.size() > 32) throw new IllegalArgumentException("Too many confirmation receipts");
    }
    @Override public String toString() { return "ConversationState[revision=" + revision + ", totalMessages=" + totalMessages + "]"; }
}
