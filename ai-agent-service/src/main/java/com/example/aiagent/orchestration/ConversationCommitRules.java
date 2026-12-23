package com.example.aiagent.orchestration;

import java.security.SecureRandom;
import java.time.*;
import java.util.*;

/**
 * Store-independent conversation bounds and commit invariants, shared by {@link InMemoryConversationStore} and
 * {@link RedisConversationStore} so both stores admit exactly the same states. No I/O, no locking: callers check these
 * inside their own commit critical section.
 */
final class ConversationCommitRules {
    /** Maximum concurrently live public conversations per authenticated owner (bounded memory per user). */
    static final int OWNER_CAPACITY = 10;
    static final int MAX_CAPACITY = 1000;
    static final Duration MAX_TTL = Duration.ofMinutes(30);
    static final int MAX_RECENT_MESSAGES = 8;
    static final int MAX_EVIDENCE = 24;
    private ConversationCommitRules() {}

    static void checkBounds(Duration ttl, int capacity) {
        if (ttl == null || ttl.isNegative() || ttl.isZero() || ttl.compareTo(MAX_TTL) > 0 || capacity < 1 || capacity > MAX_CAPACITY)
            throw new IllegalArgumentException("Unsafe state bounds");
    }
    static boolean validId(String id) { return id != null && id.matches("[A-Za-z0-9_-]{1,100}"); }
    /** 22 chars, 128-bit, server-generated. */
    static String newId(SecureRandom random) {
        var bytes = new byte[16]; random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    static ConversationState fresh(String id, Instant now, Duration ttl) {
        return new ConversationState(id, 0, 0, List.of(), SearchCriteriaState.empty(), List.of(), now, now.plus(ttl));
    }
    /** The next state of one lease: same conversation, exactly one revision ahead, bounded history and evidence. */
    static boolean admissible(String id, long expectedRevision, ConversationState next) {
        return next.conversationId().equals(id) && next.revision() == expectedRevision + 1
                && next.recentMessages().size() <= MAX_RECENT_MESSAGES && next.evidence().size() <= MAX_EVIDENCE;
    }
    /** Committed form: activity and sliding expiry are stamped by the store, never taken from the caller. */
    static ConversationState committed(String id, ConversationState next, Instant now, Duration ttl) {
        return new ConversationState(id, next.revision(), next.totalMessages(), next.recentMessages(), next.criteria(),
                next.evidence(), now, now.plus(ttl), next.selection(), next.resultSet(), next.confirmationEvents(), next.lastConfirmationAt(), next.pendingClarification(), next.personal(), next.itinerary());
    }
}
