package com.example.aiagent.orchestration;

import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** OPT-IN: shared + Redis-only contract against a real loopback Redis (see {@link RealRedis}). Lua runs for real here. */
@EnabledIfEnvironmentVariable(named = RealRedis.GATE, matches = "true")
class RealRedisConversationStoreContractTest extends RedisStoreContract {
    /** Short so lease-expiry cases run fast; every case finishes a lease well within it. */
    static final Duration LEASE = Duration.ofMillis(1500);
    final List<String> namespaces = new ArrayList<>();
    String namespace;
    int capacity;
    @Override ConversationStore freshStore(int capacity) {
        namespace = RealRedis.namespace(); namespaces.add(namespace); this.capacity = capacity;
        return new RedisConversationStore(RedisConversationStore.scripts(RealRedis.template()), clock, namespace, Duration.ofMinutes(30), capacity, LEASE);
    }
    @Override RedisConversationStore restarted() {
        return new RedisConversationStore(RedisConversationStore.scripts(RealRedis.template()), clock, namespace, Duration.ofMinutes(30), capacity, LEASE);
    }
    @Override void expireLeases() throws InterruptedException { Thread.sleep(LEASE.plusMillis(400).toMillis()); }
    @Override void putRaw(String key, String value) {
        if (!key.startsWith(namespace)) throw new IllegalArgumentException("Outside the run namespace");
        RealRedis.template().opsForValue().set(key, value, Duration.ofMinutes(5));
    }
    @Override String raw(String key) { return RealRedis.template().opsForValue().get(key); }
    @AfterEach void cleanup() { namespaces.forEach(RealRedis::cleanup); }
}
