package com.example.aiagent.orchestration;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;

/**
 * A criteria confirmation is bound by object identity to the state the application adapter read. With the Redis store every
 * read decodes the stored bytes again, so the store must hand back the instance it already decoded while the bytes are unchanged;
 * otherwise no UI confirmation (occupancy, dates, destination, filters) is ever admitted in Docker/dev. A copy is still no authority.
 */
class RedisConfirmationIdentityTest {
    static final String A = ConversationStoreContract.A;
    final OrchestrationTest f = new OrchestrationTest();
    final FakeRedisScripts fake = new FakeRedisScripts();
    RedisConversationStore redis;
    AgentOrchestrator agent;

    @BeforeEach void start() throws Exception {
        f.start();
        redis = new RedisConversationStore(fake, f.clock, RedisConversationStore.KEY_PREFIX, Duration.ofMinutes(30), 100, RedisConversationStore.LEASE_TTL);
        agent = new AgentOrchestrator(OrchestrationTest.limits(), (request, control) -> { throw new AssertionError("no model call"); },
                f.registry, redis, f.clock, f.meters);
    }
    @AfterEach void close() throws Exception { agent.close(); f.close(); }

    String seed() {
        String id = redis.create(A).conversationId();
        try (var lease = redis.beginOwned(id, A, 0)) {
            var s = lease.state();
            var criteria = s.criteria().update(OrchestrationTest.patch(OrchestrationTest.searchArgs().replace(",\"rooms\":1,\"adults\":2,\"children\":0", ""),
                    SearchCriteriaState.Origin.USER_PROVIDED), f.clock);
            lease.commit(new ConversationState(id, 1, 0, List.of(), criteria, List.of(), s.lastActivity(), s.expiresAt()));
        }
        return id;
    }
    TrustedCriteriaConfirmation occupancy(ConversationState state, String eventId) {
        return TrustedCriteriaConfirmation.explicitInternalAction(state, state.revision(), state.criteria().revision(), eventId, "explicit-ui-action",
                f.clock.instant(), OrchestrationTest.patch("{\"adults\":2,\"children\":0,\"rooms\":1}", SearchCriteriaState.Origin.USER_PROVIDED));
    }

    @Test void unchangedStoredBytesDecodeToTheSameInstanceAndAChangeToANewOne() {
        String id = seed();
        var read = redis.findOwned(id, A).orElseThrow();
        assertThat(redis.findOwned(id, A).orElseThrow()).isSameAs(read);
        try (var lease = redis.beginOwned(id, A, 1)) { assertThat(lease.state()).isSameAs(read); }
        try (var lease = redis.beginOwned(id, A, 1)) { lease.commit(ConversationStoreContract.next(lease.state(), "changed")); }
        assertThat(redis.findOwned(id, A).orElseThrow()).isNotSameAs(read);
    }

    @Test void aConfirmationBoundToTheStateReadFromRedisIsAdmitted() {
        String id = seed();
        var state = redis.findOwned(id, A).orElseThrow();
        assertThat(state.criteria().hasOccupancy()).isFalse();
        assertThat(agent.confirmCriteriaOwned(A, occupancy(state, "event1"))).isEqualTo(2);
        var next = redis.findOwned(id, A).orElseThrow();
        assertThat(next.criteria().hasOccupancy()).isTrue();
        assertThat(next.confirmationEvents()).containsExactly("event1");
    }

    @Test void anEqualCopyOfTheStoredStateIsStillNoAuthority() {
        String id = seed();
        var state = redis.findOwned(id, A).orElseThrow();
        var copy = ConversationStateCodec.decode(ConversationStateCodec.encode(RedisConversationStore.ownerHash(A), state), id).state();
        assertThat(copy).isNotSameAs(state);
        assertThatThrownBy(() -> agent.confirmCriteriaOwned(A, occupancy(copy, "event1"))).isInstanceOf(IllegalArgumentException.class);
        assertThat(redis.findOwned(id, A).orElseThrow()).isSameAs(state);
        assertThat(Map.copyOf(state.criteria().slots())).doesNotContainKey("adults");
    }
}
