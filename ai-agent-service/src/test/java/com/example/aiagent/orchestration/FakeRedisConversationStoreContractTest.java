package com.example.aiagent.orchestration;

import java.time.Duration;

/** Shared + Redis-only contract against the Redis store over the offline script emulator (always runs). */
class FakeRedisConversationStoreContractTest extends RedisStoreContract {
    static final Duration LEASE = RedisConversationStore.LEASE_TTL;
    FakeRedisScripts fake;
    int capacity;
    @Override ConversationStore freshStore(int capacity) {
        fake = new FakeRedisScripts(); this.capacity = capacity;
        return new RedisConversationStore(fake, clock, RedisConversationStore.KEY_PREFIX, Duration.ofMinutes(30), capacity, LEASE);
    }
    @Override RedisConversationStore restarted() {
        return new RedisConversationStore(fake, clock, RedisConversationStore.KEY_PREFIX, Duration.ofMinutes(30), capacity, LEASE);
    }
    @Override void expireLeases() { fake.elapse(LEASE.plusMillis(1)); }
    @Override void putRaw(String key, String value) { fake.put(key, value); }
    @Override String raw(String key) { return fake.raw(key); }
}
