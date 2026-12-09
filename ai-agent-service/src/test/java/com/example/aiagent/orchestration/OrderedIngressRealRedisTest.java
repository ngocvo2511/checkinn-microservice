package com.example.aiagent.orchestration;

import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** OPT-IN: every OrderedIngressTest case, unchanged, against the Redis store on a real loopback Redis (see {@link RealRedis}). */
@EnabledIfEnvironmentVariable(named = RealRedis.GATE, matches = "true")
class OrderedIngressRealRedisTest extends OrderedIngressTest {
    final List<String> namespaces = new ArrayList<>();
    @Override IngressStore newInner() {
        String namespace = RealRedis.namespace(); namespaces.add(namespace);
        return IngressStore.of(new RedisConversationStore(RedisConversationStore.scripts(RealRedis.template()), PublicApiHarness.CLOCK, namespace,
                Duration.ofMinutes(30), 1000, RedisConversationStore.LEASE_TTL));
    }
    @AfterEach void cleanup() { namespaces.forEach(RealRedis::cleanup); }
}
