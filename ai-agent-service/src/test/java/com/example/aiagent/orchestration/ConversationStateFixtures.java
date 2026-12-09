package com.example.aiagent.orchestration;

import com.example.aiagent.tools.ToolId;
import com.example.aiagent.tools.ToolResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Synthetic conversation states for the Redis store tests (no real user data). */
final class ConversationStateFixtures {
    private ConversationStateFixtures() {}
    static final JsonNodeFactory F = JsonNodeFactory.instance;
    static final String H = "11111111-1111-4111-8111-111111111111", R = "33333333-3333-4333-8333-333333333333";

    /** Every field set, every embedded JSON node type the codec supports, nulls inside JSON values. */
    static ConversationState rich(String id, long revision, Instant now) {
        var slots = new HashMap<String, SearchCriteriaState.Slot>();
        slots.put("cityName", new SearchCriteriaState.Slot(TextNode.valueOf("Đà Lạt"), SearchCriteriaState.Origin.USER_PROVIDED));
        slots.put("adults", new SearchCriteriaState.Slot(IntNode.valueOf(2), SearchCriteriaState.Origin.USER_CONFIRMED));
        slots.put("children", new SearchCriteriaState.Slot(LongNode.valueOf(0), SearchCriteriaState.Origin.MODEL_PROPOSED));
        slots.put("maxPrice", new SearchCriteriaState.Slot(DecimalNode.valueOf(new BigDecimal("1500000.50")), SearchCriteriaState.Origin.USER_PROVIDED));
        slots.put("referencePriceExclusive", new SearchCriteriaState.Slot(BooleanNode.TRUE, SearchCriteriaState.Origin.BACKEND_DERIVED));
        slots.put("amenityCodes", new SearchCriteriaState.Slot(F.arrayNode().add("POOL").add("WIFI"), SearchCriteriaState.Origin.USER_PROVIDED));
        slots.put("guestRatings", new SearchCriteriaState.Slot(F.arrayNode().add(DoubleNode.valueOf(8.5)).add(FloatNode.valueOf(9.25f)), SearchCriteriaState.Origin.USER_PROVIDED));
        var criteria = new SearchCriteriaState(slots, 7);
        ObjectNode facts = F.objectNode();
        facts.put("hotelId", H).put("name", "Khách sạn Thử nghiệm \"quoted\" \\ é 😀").putNull("checkedAt")
                .put("short", (short) 3).put("big", new BigInteger("123456789012345678901234567890")).put("long", 9_007_199_254_740_993L);
        facts.putArray("items").addObject().put("hotelId", H).putObject("offer").put("roomTypeId", R).put("unitPrice", 1200000)
                .put("price", new BigDecimal("1200000.00")).putNull("availableRooms");
        facts.putObject("empty"); facts.putArray("none");
        var full = new EvidenceLedger.Record("e-1", ToolId.A01, "f".repeat(64), "/hotels/search", "req-1", now.minusSeconds(5), now.minusSeconds(4),
                7, Set.of(H, "22222222-2222-4222-8222-222222222222"), Map.of(R, H), facts, ToolResult.Status.OK, "turn-1");
        var sparse = new EvidenceLedger.Record("e-2", ToolId.A02, "0".repeat(64), null, null, now.minusSeconds(3), null,
                6, Set.of(), Map.of(), NullNode.instance, ToolResult.Status.EMPTY, null);
        var selection = SelectedTarget.restore(id, "e-1", H, R, 6, 7, now.plusSeconds(25));
        var results = ResultSetReferences.restore(id, 7, now.plusSeconds(300),
                List.of(new ResultSetReferences.Identity(H, "Khách sạn A", 0), new ResultSetReferences.Identity("22222222-2222-4222-8222-222222222222", "B", 1)));
        return new ConversationState(id, revision, 12,
                List.of(new ConversationState.Message(true, "Yêu cầu READ: SEARCH"), new ConversationState.Message(false, "Có 2 khách sạn."),
                        new ConversationState.Message(true, null)),
                criteria, List.of(full, sparse), now.minusSeconds(1), now.plusSeconds(1800), selection, results,
                List.of("receipt-1", "receipt-2"), now.minusSeconds(60),
                new PendingClarification(id, revision, 7, PendingClarification.Slot.CHECK_OUT));
    }

    /** Field-by-field equality, including the classes without value equality (selection, result set). */
    static void assertSameState(ConversationState actual, ConversationState expected) {
        assertThat(actual.conversationId()).isEqualTo(expected.conversationId());
        assertThat(actual.revision()).isEqualTo(expected.revision());
        assertThat(actual.totalMessages()).isEqualTo(expected.totalMessages());
        assertThat(actual.recentMessages()).isEqualTo(expected.recentMessages());
        assertThat(actual.criteria()).isEqualTo(expected.criteria());
        for (var e : expected.criteria().slots().entrySet())
            assertThat(actual.criteria().slots().get(e.getKey()).value().getClass()).as(e.getKey()).isEqualTo(e.getValue().value().getClass());
        assertThat(actual.evidence()).isEqualTo(expected.evidence());
        assertThat(actual.lastActivity()).isEqualTo(expected.lastActivity());
        assertThat(actual.expiresAt()).isEqualTo(expected.expiresAt());
        assertThat(actual.confirmationEvents()).isEqualTo(expected.confirmationEvents());
        assertThat(actual.lastConfirmationAt()).isEqualTo(expected.lastConfirmationAt());
        assertThat(actual.pendingClarification()).isEqualTo(expected.pendingClarification());
        if (expected.selection() == null) assertThat(actual.selection()).isNull();
        else {
            var a = actual.selection(); var e = expected.selection();
            assertThat(List.of(a.conversationId(), a.evidenceId(), a.hotelId(), Objects.toString(a.roomTypeId()), a.identityRevision(), a.criteriaRevision(), a.expiresAt()))
                    .isEqualTo(List.of(e.conversationId(), e.evidenceId(), e.hotelId(), Objects.toString(e.roomTypeId()), e.identityRevision(), e.criteriaRevision(), e.expiresAt()));
        }
        if (expected.resultSet() == null) assertThat(actual.resultSet()).isNull();
        else {
            var a = actual.resultSet(); var e = expected.resultSet();
            assertThat(List.of(a.session(), a.criteriaRevision(), a.expiresAt(), a.entries())).isEqualTo(List.of(e.session(), e.criteriaRevision(), e.expiresAt(), e.entries()));
        }
    }
    static JsonNode deepFacts(int bytes) {
        var o = F.objectNode(); o.put("hotelId", H);
        var items = o.putArray("items"); int i = 0;
        while (o.toString().length() < bytes) items.addObject().put("hotelId", H).put("name", "Khách sạn số " + i++).put("unitPrice", 1000000 + i);
        return o;
    }
}
