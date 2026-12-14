package com.example.aiagent.orchestration;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

/**
 * Redis-only cases on top of the shared contract: what only a store that outlives the process can show (restart, lease
 * recovery after a crash, stale-lease commits, unreadable stored state, masked text at rest).
 */
abstract class RedisStoreContract extends ConversationStoreContract {
    /** A new store instance over the same backend and namespace: a service restart. */
    abstract RedisConversationStore restarted();
    /** Lets every lease TTL elapse in the backend (Redis time, not the logical clock). */
    abstract void expireLeases() throws InterruptedException;
    abstract void putRaw(String key, String value);
    abstract String raw(String key);
    RedisConversationStore redis() { return (RedisConversationStore) store; }

    @Override long generation(ConversationStore s, String id) { return ((RedisConversationStore) s).ingressGeneration(id); }
    @Override boolean pending(ConversationStore s, String id) { return ((RedisConversationStore) s).messagePending(id); }

    @Test void aRestartedStoreReadsTheSameStateAndContinuesTheConversation() {
        String id = store.create(A).conversationId();
        var rich = ConversationStateFixtures.rich(id, 1, clock.instant());
        try (var lease = store.beginOwned(id, A, 0)) { lease.commit(rich); }
        var expected = ConversationCommitRules.committed(id, rich, clock.instant(), Duration.ofMinutes(30));
        var after = restarted();
        ConversationStateFixtures.assertSameState(after.findOwned(id, A).orElseThrow(), expected);
        assertThat(after.findOwned(id, B)).isEmpty();
        var ticket = new MessageIngress(Duration.ofSeconds(1));
        try (var lease = after.beginOwnedMessage(id, A, 1, ticket)) { lease.commit(next(lease.state(), "after restart")); }
        assertThat(ticket.generation()).isEqualTo(1); // ordering is process-local (single instance)
        assertThat(store.findOwned(id, A).orElseThrow().revision()).isEqualTo(2);
    }

    @Test void anAbandonedLeaseBlocksUntilItsTtlThenTheNextTurnEnters() throws Exception {
        String id = store.create(A).conversationId();
        store.beginOwned(id, A, 0); // the process "crashes" mid-turn: never committed, never closed
        var after = restarted();
        stop(() -> after.beginOwned(id, A, 0), "SESSION_BUSY");
        stop(() -> after.beginOwnedMessage(id, A, 0, new MessageIngress(Duration.ofMillis(200))), "SESSION_BUSY");
        assertThat(after.findOwned(id, A)).isPresent();
        expireLeases();
        try (var lease = after.beginOwned(id, A, 0)) { lease.commit(next(lease.state(), "recovered")); }
        assertThat(lastText(after.findOwned(id, A).orElseThrow())).isEqualTo("recovered");
    }

    @Test void aCommitWithAnExpiredLeaseFailsAndNeverOverwrites() throws Exception {
        String id = store.create(A).conversationId();
        var stale = store.beginOwned(id, A, 0);
        expireLeases();
        var after = restarted();
        try (var lease = after.beginOwned(id, A, 0)) { lease.commit(next(lease.state(), "winner")); }
        stop(() -> stale.commit(next(stale.state(), "stale")), "REVISION_CONFLICT");
        stale.close();
        var stored = after.findOwned(id, A).orElseThrow();
        assertThat(stored.revision()).isEqualTo(1); assertThat(lastText(stored)).isEqualTo("winner");
    }

    @Test void anUnreadableOrUnknownVersionStateIsNotFoundAndLeftInPlace() {
        String id = store.create(A).conversationId();
        String key = redis().key("s", id), good = raw(key);
        assertThat(good).startsWith("{\"v\":1,\"owner\":\"");
        for (String bad : List.of("{not json", good.replaceFirst("\\{\"v\":1,", "{\"v\":2,"), "{\"v\":1}",
                good.replace("\"revision\":0,\"totalMessages\"", "\"revision\":3,\"totalMessages\""),
                good.replace("\"recentMessages\":[]", "\"recentMessages\":7"))) {
            putRaw(key, bad);
            assertThat(store.findOwned(id, A)).isEmpty();
            assertThat(store.findById(id)).isEmpty();
            stop(() -> store.beginOwned(id, A, 0), "NOT_FOUND");
            stop(() -> store.beginOwnedMessage(id, A, 0, new MessageIngress(Duration.ofMillis(100))), "NOT_FOUND");
            assertThat(raw(key)).isEqualTo(bad); // never deleted by the store; its TTL cleans it up
            assertThat(raw(redis().key("l", id))).isNull(); // no lease left behind
        }
        putRaw(key, good);
        assertThat(store.findOwned(id, A)).isPresent();
    }

    @Test void messageTextIsStoredWithPhoneAndEmailMasked() {
        String id = store.create(A).conversationId();
        try (var lease = store.beginOwned(id, A, 0)) {
            lease.commit(next(lease.state(), "Gọi 0912 345 678 hoặc gửi thư tới khach.thu@example.com nhé"));
        }
        String stored = raw(redis().key("s", id));
        assertThat(stored).doesNotContain("0912 345 678", "345 678", "khach.thu@example.com").contains("[SĐT]", "[EMAIL]");
        assertThat(lastText(restarted().findOwned(id, A).orElseThrow())).isEqualTo("Gọi [SĐT] hoặc gửi thư tới [EMAIL] nhé");
    }

    /**
     * Phase 9: a turn whose process stalled past its lease TTL cannot resurrect a conversation its owner deleted meanwhile:
     * the commit script refuses a lost lease (and a missing state) before writing anything.
     */
    @Test void aStalledTurnNeverResurrectsADeletedConversation() throws Exception {
        String id = store.create(A).conversationId();
        var stalled = store.beginOwned(id, A, 0);
        var after = restarted(); // the delete arrives through an instance that does not hold the stalled lease
        stop(() -> after.deleteOwned(id, A), "SESSION_BUSY");
        expireLeases();
        assertThat(after.deleteOwned(id, A)).isTrue();
        assertThat(raw(redis().key("s", id))).isNull();
        stop(() -> stalled.commit(next(stalled.state(), "zombie")), "REVISION_CONFLICT");
        stalled.close();
        assertThat(raw(redis().key("s", id))).isNull();
        assertThat(after.findOwned(id, A)).isEmpty();
        assertThat(store.findOwned(id, A)).isEmpty();
    }

    @Test void anUnreadableStateIsNotDeletedByTheOwnerDelete() {
        String id = store.create(A).conversationId();
        String key = redis().key("s", id);
        putRaw(key, "{not json");
        assertThat(store.deleteOwned(id, A)).isFalse();
        assertThat(raw(key)).isEqualTo("{not json"); // left for its TTL, as for every other operation
    }
}
