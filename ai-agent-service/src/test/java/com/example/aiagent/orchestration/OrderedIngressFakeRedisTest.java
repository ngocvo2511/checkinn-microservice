package com.example.aiagent.orchestration;

import java.time.Duration;

/** Every OrderedIngressTest case, unchanged, against the Redis store over the offline script emulator (always runs). */
class OrderedIngressFakeRedisTest extends OrderedIngressTest {
    @Override IngressStore newInner() {
        return IngressStore.of(new RedisConversationStore(new FakeRedisScripts(), PublicApiHarness.CLOCK, RedisConversationStore.KEY_PREFIX,
                Duration.ofMinutes(30), 1000, RedisConversationStore.LEASE_TTL));
    }
}
