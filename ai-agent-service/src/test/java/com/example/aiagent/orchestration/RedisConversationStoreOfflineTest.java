package com.example.aiagent.orchestration;

import com.example.aiagent.tools.ToolId;
import com.example.aiagent.tools.ToolResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.ThrowableAssert;
import org.junit.jupiter.api.*;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import static com.example.aiagent.orchestration.ConversationStateFixtures.*;
import static org.assertj.core.api.Assertions.*;

/**
 * Offline (no Redis) controls of the Redis store: envelope round trip, unreadable envelopes, size ceiling, masked text,
 * key namespace guard and fail-closed dependency errors. The script emulator stands in for Redis.
 */
class RedisConversationStoreOfflineTest {
    static final String A = ConversationStoreContract.A, B = ConversationStoreContract.B;
    final OrchestrationTest.MutableClock clock = new OrchestrationTest.MutableClock();
    final FakeRedisScripts fake = new FakeRedisScripts();
    final RedisConversationStore store = new RedisConversationStore(fake, clock, RedisConversationStore.KEY_PREFIX, Duration.ofMinutes(30), 1000, RedisConversationStore.LEASE_TTL);
    static final String OWNER = RedisConversationStore.ownerHash(A);

    // ------------------------------------------------------------------ codec
    @Test void everyFieldSurvivesTheRoundTripIncludingNullsEmptyListsAndJsonNodeTypes() {
        var rich = rich("abcdefghijklmnopqrstuv", 4, clock.instant());
        assertSameState(ConversationStateCodec.decode(ConversationStateCodec.encode(OWNER, rich), "abcdefghijklmnopqrstuv").state(), rich);
        var sparse = new ConversationState("abcdefghijklmnopqrstuv", 0, 0, List.of(), SearchCriteriaState.empty(), List.of(),
                null, clock.instant().plusSeconds(1800), null, null, List.of(), null, null);
        var decoded = ConversationStateCodec.decode(ConversationStateCodec.encode(OWNER, sparse), null);
        assertSameState(decoded.state(), sparse);
        assertThat(decoded.ownerHash()).isEqualTo(OWNER);
        // A room-less selection keeps its null room.
        var hotelOnly = new ConversationState("abcdefghijklmnopqrstuv", 1, 2, List.of(), SearchCriteriaState.empty(), List.of(), clock.instant(),
                clock.instant().plusSeconds(60), SelectedTarget.restore("abcdefghijklmnopqrstuv", "e-9", H, null, 3, 3, clock.instant()), null, List.of(), null);
        assertThat(ConversationStateCodec.decode(ConversationStateCodec.encode(OWNER, hotelOnly), null).state().selection().roomTypeId()).isNull();
    }

    @Test void embeddedJsonValuesKeepTheirExactNodeType() {
        List<JsonNode> values = List.of(IntNode.valueOf(7), LongNode.valueOf(7), ShortNode.valueOf((short) 7), BigIntegerNode.valueOf(BigInteger.valueOf(7)),
                DecimalNode.valueOf(new BigDecimal("7.00")), DecimalNode.valueOf(new BigDecimal("7")), DoubleNode.valueOf(7.0), FloatNode.valueOf(7.5f),
                DoubleNode.valueOf(Double.NaN), TextNode.valueOf("i:7"), TextNode.valueOf(""), BooleanNode.FALSE, NullNode.instance,
                F.arrayNode().add(1).add("x").addNull(), F.objectNode().put("s:", "key looks tagged").set("n", F.objectNode()));
        for (var value : values) {
            var back = ConversationStateCodec.untagged(ConversationStateCodec.tagged(value));
            assertThat(back).as(value.toString()).isEqualTo(value);
            assertThat(back.getClass()).as(value.toString()).isEqualTo(value.getClass());
        }
        assertThat(((DecimalNode) ConversationStateCodec.untagged(ConversationStateCodec.tagged(DecimalNode.valueOf(new BigDecimal("7.00"))))).decimalValue().scale()).isEqualTo(2);
        assertThatThrownBy(() -> ConversationStateCodec.tagged(new POJONode(new Object()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ConversationStateCodec.untagged(TextNode.valueOf("x:1"))).isInstanceOf(ConversationStateCodec.Corrupt.class);
        assertThatThrownBy(() -> ConversationStateCodec.untagged(TextNode.valueOf("i:1.5"))).isInstanceOf(ConversationStateCodec.Corrupt.class);
        assertThatThrownBy(() -> ConversationStateCodec.untagged(IntNode.valueOf(1))).isInstanceOf(ConversationStateCodec.Corrupt.class);
    }

    @Test void unreadableEnvelopesAreRejectedWithACodeOnly() {
        var state = rich("abcdefghijklmnopqrstuv", 4, clock.instant());
        String good = ConversationStateCodec.encode(OWNER, state);
        assertThat(good).startsWith("{\"v\":1,\"owner\":\"" + OWNER + "\",\"revision\":4,\"expiresAtMs\":" + state.expiresAt().toEpochMilli() + ",\"state\":{");
        Map<String, String> bad = new LinkedHashMap<>();
        bad.put("MALFORMED_JSON", "{not json");
        bad.put("NOT_OBJECT", "[1]");
        bad.put("VERSION", good.replaceFirst("\\{\"v\":1,", "{\"v\":2,"));
        bad.put("VERSION ", "{\"owner\":\"x\"}");
        bad.put("ENVELOPE_FIELDS", good.substring(0, good.length() - 1) + ",\"extra\":1}");
        bad.put("OWNER", good.replace(OWNER, "not-a-hash"));
        bad.put("HEADER", good.replaceFirst("\\{\"v\":1,\"owner\"", "{\"v\" : 1,\"owner\""));
        bad.put("HEADER_MISMATCH", good.replace("\"state\":{\"id\":\"abcdefghijklmnopqrstuv\",\"revision\":4", "\"state\":{\"id\":\"abcdefghijklmnopqrstuv\",\"revision\":5"));
        bad.put("FIELD", good.replace("\"recentMessages\":[", "\"recentMessagesX\":["));
        bad.put("ENUM", good.replace("\"toolId\":\"A01\"", "\"toolId\":\"Z99\""));
        bad.put("TAGGED_VALUE", good.replace("\"s:Đà Lạt\"", "\"Đà Lạt\""));
        bad.put("INSTANT", good.replace("\"lastConfirmationAt\":\"", "\"lastConfirmationAt\":\"x"));
        bad.forEach((code, raw) -> assertThatThrownBy(() -> ConversationStateCodec.decode(raw, "abcdefghijklmnopqrstuv"))
                .as(code).isInstanceOfSatisfying(ConversationStateCodec.Corrupt.class, c -> {
                    assertThat(c.code()).isEqualTo(code.trim());
                    assertThat(c.getMessage()).doesNotContain("abcdefghijklmnopqrstuv", OWNER, "Đà Lạt");
                }));
        assertThatThrownBy(() -> ConversationStateCodec.decode(good, "zzzzzzzzzzzzzzzzzzzzzz")).isInstanceOfSatisfying(ConversationStateCodec.Corrupt.class,
                c -> assertThat(c.code()).isEqualTo("ID_MISMATCH"));
        // A constructor-level invariant (at most 32 receipts) is also an unreadable state, never an exception leak.
        var receipts = new StringBuilder("\"confirmationEvents\":[");
        for (int i = 0; i < 33; i++) receipts.append(i == 0 ? "" : ",").append("\"r").append(i).append('"');
        assertThatThrownBy(() -> ConversationStateCodec.decode(good.replace("\"confirmationEvents\":[\"receipt-1\",\"receipt-2\"", receipts), null))
                .isInstanceOfSatisfying(ConversationStateCodec.Corrupt.class, c -> assertThat(c.code()).isEqualTo("INVALID_STATE"));
    }

    // ------------------------------------------------------------------ size ceiling
    /**
     * Worst case inside the current bounds: 8 messages, 24 evidence records at the 12 KiB projection cap, 32 receipts.
     * Phase 9C: a USER line is now the typed sentence (at most 4096 UTF-8 bytes; masking shortens a phone number and grows an
     * e-mail address by at most 7/5), so each is a 4096-byte sentence of the character JSON escapes the most (2 bytes each).
     */
    static ConversationState worstCase(String id, java.time.Instant now) {
        var messages = new ArrayList<ConversationState.Message>();
        for (int i = 0; i < 8; i++) messages.add(new ConversationState.Message(i % 2 == 0, i % 2 == 0 ? "\"".repeat(4096) : "Câu trả lời đã xác minh. ".repeat(160)));
        var evidence = new ArrayList<EvidenceLedger.Record>();
        for (int i = 0; i < 24; i++) evidence.add(new EvidenceLedger.Record(UUID.randomUUID().toString(), ToolId.A01, "a".repeat(64), "/hotels/search",
                UUID.randomUUID().toString(), now, now, 9, Set.of(H), Map.of(R, H), deepFacts(12 * 1024), ToolResult.Status.OK, UUID.randomUUID().toString()));
        var receipts = new ArrayList<String>();
        for (int i = 0; i < 32; i++) receipts.add(UUID.randomUUID().toString());
        var slots = new HashMap<String, SearchCriteriaState.Slot>();
        slots.put("cityName", new SearchCriteriaState.Slot(TextNode.valueOf("Đ".repeat(120)), SearchCriteriaState.Origin.USER_PROVIDED));
        slots.put("hotelName", new SearchCriteriaState.Slot(TextNode.valueOf("K".repeat(200)), SearchCriteriaState.Origin.USER_PROVIDED));
        var base = rich(id, 3, now);
        return new ConversationState(id, 3, 999, messages, new SearchCriteriaState(slots, 9), evidence, now, now.plusSeconds(1800),
                base.selection(), base.resultSet(), receipts, now, base.pendingClarification());
    }

    @Test void theLargestStateWithinTheCurrentBoundsFitsBelowTheCeiling() {
        var state = worstCase("abcdefghijklmnopqrstuv", clock.instant());
        int bytes = ConversationStateCodec.encode(OWNER, state).getBytes(StandardCharsets.UTF_8).length;
        int projections = state.evidence().stream().mapToInt(r -> r.facts().toString().getBytes(StandardCharsets.UTF_8).length).sum();
        System.out.println("agent_conversation_store worst_case_state_bytes=" + bytes + " evidence_projection_bytes=" + projections
                + " ceiling_bytes=" + RedisConversationStore.MAX_STATE_BYTES);
        assertThat(bytes).isLessThan(RedisConversationStore.MAX_STATE_BYTES / 2);
    }

    @Test void aStateAboveTheCeilingIsRejectedNotTruncated() {
        String id = store.create(A).conversationId();
        var lease = store.beginOwned(id, A, 0);
        var s = lease.state();
        var evidence = new ArrayList<EvidenceLedger.Record>();
        for (int i = 0; i < 24; i++) evidence.add(new EvidenceLedger.Record("e" + i, ToolId.A01, "a".repeat(64), "/r", "q", clock.instant(), null, 0,
                Set.of(), Map.of(), deepFacts(48 * 1024), ToolResult.Status.OK, "t"));
        var huge = new ConversationState(id, 1, 2, List.of(), s.criteria(), evidence, s.lastActivity(), s.expiresAt());
        assertThatThrownBy(() -> lease.commit(huge)).isInstanceOfSatisfying(TurnBudget.Stop.class, e -> assertThat(e.category()).isEqualTo("STATE_TOO_LARGE"));
        lease.commit(ConversationStoreContract.next(s, "small")); // the same lease can still commit an admissible state
        lease.close();
        assertThat(store.findOwned(id, A).orElseThrow().evidence()).isEmpty();
    }

    // ------------------------------------------------------------------ privacy
    @Test void phoneNumbersAndEmailsAreMaskedBeforeTheyReachRedis() {
        String id = store.create(A).conversationId();
        try (var lease = store.beginOwned(id, A, 0)) {
            var s = lease.state();
            lease.commit(new ConversationState(id, 1, 2, List.of(new ConversationState.Message(true, "SĐT +84 912 345 678, mail a.b@example.vn"),
                    new ConversationState.Message(false, "Đã ghi nhận 0912345678")), s.criteria(), List.of(), s.lastActivity(), s.expiresAt()));
        }
        String raw = fake.raw(store.key("s", id));
        assertThat(raw).doesNotContain("912 345 678", "0912345678", "a.b@example.vn", A).contains("[SĐT]", "[EMAIL]");
        assertThat(store.findOwned(id, A).orElseThrow().recentMessages()).extracting(ConversationState.Message::text)
                .containsExactly("SĐT [SĐT], mail [EMAIL]", "Đã ghi nhận [SĐT]");
    }

    // ------------------------------------------------------------------ namespace guard
    @Test void everyKeyIsInsideTheAgentNamespaceAndNoScanKeysOrFlushIsEverUsed() throws Exception {
        String id = store.create(A).conversationId(); store.create(B);
        store.findOwned(id, A); store.findById(id); store.findOwned(id, B);
        try (var lease = store.beginOwned(id, A, 0)) { lease.commit(ConversationStoreContract.next(lease.state(), "one")); }
        try (var lease = store.beginOwnedMessage(id, A, 1, new MessageIngress(Duration.ofSeconds(1)))) { lease.commit(ConversationStoreContract.next(lease.state(), "two")); }
        var open = store.beginOwned(id, A, 2); open.close();
        String closed = store.create(A).conversationId();
        assertThat(store.deleteOwned(closed, B)).isFalse(); assertThat(store.deleteOwned(closed, A)).isTrue(); // Phase 9
        for (int i = 0; i < 9; i++) store.create(A);
        assertThatThrownBy(() -> store.create(A)).isInstanceOf(TurnBudget.Stop.class);
        assertThat(fake.calls).extracting(FakeRedisScripts.Call::script).contains(RedisConversationStore.Script.values());
        var keys = fake.calls.stream().flatMap(c -> c.keys().stream()).toList();
        assertThat(keys).isNotEmpty().allSatisfy(k -> assertThat(k).startsWith("agent:conversation:").doesNotContain("auth:", A, B)
                .matches("agent:conversation:(index|[slo]:[A-Za-z0-9_-]+)"));
        assertThat(keys).contains("agent:conversation:index", "agent:conversation:o:" + OWNER, "agent:conversation:s:" + id, "agent:conversation:l:" + id);
        assertThat(fake.keys()).allSatisfy(k -> assertThat(k).startsWith(RedisConversationStore.KEY_PREFIX));
        for (var script : RedisConversationStore.Script.values()) {
            String lua = script.lua.toUpperCase(Locale.ROOT);
            assertThat(lua).as(script.name()).doesNotContain("'KEYS'", "SCAN", "FLUSH", "AUTH:", "AGENT:", "SELECT", "CONFIG", "EVAL");
            // Keys come only from KEYS[n]; redis.call never receives a concatenated or literal key.
            assertThat(script.lua).doesNotContainPattern("redis\\.call\\('[A-Z]+', *[^K'\\s]");
        }
        // The single key builder refuses anything outside the namespace.
        assertThatThrownBy(() -> store.key("auth", "x")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> store.key("s", "a:b")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> store.key("s", "*")).isInstanceOf(IllegalStateException.class);
        for (String namespace : List.of("auth:", "agent:conversation", "agent:conversation:other:", "agent:conversation:test-ABC:", "x:agent:conversation:"))
            assertThatThrownBy(() -> new RedisConversationStore(fake, clock, namespace, Duration.ofMinutes(30), 10, Duration.ofSeconds(60)))
                    .as(namespace).isInstanceOf(IllegalArgumentException.class);
        var test = new RedisConversationStore(fake, clock, "agent:conversation:test-ab12:", Duration.ofMinutes(30), 10, Duration.ofSeconds(60));
        assertThat(test.key("s", id)).isEqualTo("agent:conversation:test-ab12:s:" + id);
        // Production bounds cannot be loosened.
        assertThatThrownBy(() -> new RedisConversationStore(fake, clock, RedisConversationStore.KEY_PREFIX, Duration.ofMinutes(31), 10, Duration.ofSeconds(60))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RedisConversationStore(fake, clock, RedisConversationStore.KEY_PREFIX, Duration.ofMinutes(30), 1001, Duration.ofSeconds(60))).isInstanceOf(IllegalArgumentException.class);
    }

    // ------------------------------------------------------------------ fail closed
    @Test void anOwnerDeleteFailsClosedAndDeletesNothingWhenRedisFails() {
        String id = store.create(A).conversationId();
        fake.failure = new RedisConnectionFailureException("synthetic refused");
        assertThatThrownBy(() -> store.deleteOwned(id, A)).isInstanceOfSatisfying(ConversationStoreUnavailable.class,
                u -> assertThat(u.getMessage()).doesNotContain(id, A, "synthetic"));
        fake.failure = null;
        assertThat(store.findOwned(id, A)).isPresent();
        assertThat(fake.calls.stream().filter(c -> c.script() == RedisConversationStore.Script.DELETE).toList()).singleElement()
                .satisfies(c -> assertThat(c.keys()).containsExactly(store.key("s", id), store.key("l", id), store.key("index", null),
                        store.key("o", RedisConversationStore.ownerHash(A))));
        assertThat(store.deleteOwned(id, A)).isTrue();
    }

    @Test void everyOperationFailsClosedWithATypedErrorWhenRedisFails() {
        String id = store.create(A).conversationId();
        var lease = store.beginOwned(id, A, 0);
        for (RuntimeException failure : List.<RuntimeException>of(new RedisConnectionFailureException("synthetic refused"),
                new QueryTimeoutException("synthetic timeout"), new RedisSystemException("synthetic script error", new IllegalStateException()))) {
            fake.failure = failure;
            List<ThrowableAssert.ThrowingCallable> calls = List.of(() -> store.create(A), () -> store.findOwned(id, A), () -> store.findById(id),
                    () -> store.beginOwned(id, A, 0), () -> store.beginOwnedMessage(id, A, 0, new MessageIngress(Duration.ofMillis(100))),
                    () -> lease.commit(ConversationStoreContract.next(lease.state(), "x")));
            for (var call : calls) assertThatThrownBy(call).isInstanceOfSatisfying(ConversationStoreUnavailable.class, u -> {
                assertThat(u.category()).isEqualTo("REDIS_UNAVAILABLE");
                assertThat(u.getMessage()).doesNotContain(id, A, "synthetic");
            });
        }
        lease.close(); // never throws; the lease TTL recovers a lease that could not be released
        fake.failure = null;
        var after = new RedisConversationStore(fake, clock, RedisConversationStore.KEY_PREFIX, Duration.ofMinutes(30), 1000, RedisConversationStore.LEASE_TTL);
        assertThatThrownBy(() -> after.beginOwned(id, A, 0)).isInstanceOfSatisfying(TurnBudget.Stop.class, s -> assertThat(s.category()).isEqualTo("SESSION_BUSY"));
        fake.elapse(RedisConversationStore.LEASE_TTL.plusMillis(1));
        after.beginOwned(id, A, 0).close();
        // A reply the store does not understand is a dependency failure too, never a guess.
        var odd = new RedisConversationStore((script, keys, args) -> List.of("SURPRISE"), clock, RedisConversationStore.KEY_PREFIX,
                Duration.ofMinutes(30), 1000, RedisConversationStore.LEASE_TTL);
        assertThatThrownBy(() -> odd.create(A)).isInstanceOf(ConversationStoreUnavailable.class);
        assertThatThrownBy(() -> odd.findOwned(id, A)).isInstanceOf(ConversationStoreUnavailable.class);
        var none = new AtomicReference<List<String>>(null);
        var empty = new RedisConversationStore((script, keys, args) -> none.get(), clock, RedisConversationStore.KEY_PREFIX,
                Duration.ofMinutes(30), 1000, RedisConversationStore.LEASE_TTL);
        assertThatThrownBy(() -> empty.findById(id)).isInstanceOf(ConversationStoreUnavailable.class);
    }

    @Test void unownedLocalConversationsAreNotSupported() {
        assertThatThrownBy(() -> store.begin("abcdefghijklmnopqrstuv", 0)).isInstanceOfSatisfying(TurnBudget.Stop.class, s -> assertThat(s.category()).isEqualTo("NOT_FOUND"));
        assertThat(fake.calls).isEmpty();
    }
}
