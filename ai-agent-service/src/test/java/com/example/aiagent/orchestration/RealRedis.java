package com.example.aiagent.orchestration;

import java.net.InetAddress;
import java.security.SecureRandom;
import java.util.*;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * OPT-IN real Redis for the conversation store suites: CHECKINN_AGENT_REDIS_TEST=true and CHECKINN_AGENT_REDIS_PORT=
 * a dedicated, test-owned instance (never 6379); CHECKINN_AGENT_REDIS_HOST defaults to 127.0.0.1 and must be loopback.
 * Every run writes only below a random {@code agent:conversation:test-<hex>:} namespace, and cleanup scans and deletes
 * exactly that namespace (the only SCAN anywhere). Never a hosted Redis or one holding real sessions.
 */
final class RealRedis {
    private RealRedis() {}
    static final String GATE = "CHECKINN_AGENT_REDIS_TEST";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate template;

    static synchronized StringRedisTemplate template() {
        if (template != null) return template;
        String host = Objects.requireNonNullElse(System.getenv("CHECKINN_AGENT_REDIS_HOST"), "127.0.0.1");
        int port = Integer.parseInt(Objects.requireNonNull(System.getenv("CHECKINN_AGENT_REDIS_PORT"), "CHECKINN_AGENT_REDIS_PORT is required"));
        try {
            if (!InetAddress.getByName(host).isLoopbackAddress()) throw new IllegalStateException("Refusing a non-loopback Redis host");
        } catch (java.net.UnknownHostException e) { throw new IllegalStateException("Unknown Redis host"); }
        if (port == 6379) throw new IllegalStateException("Refusing the default shared Redis port; use a dedicated test instance");
        factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port)); factory.afterPropertiesSet();
        template = new StringRedisTemplate(factory); template.afterPropertiesSet();
        return template;
    }
    static String namespace() {
        var bytes = new byte[8]; RANDOM.nextBytes(bytes);
        return RedisConversationStore.KEY_PREFIX + "test-" + HexFormat.of().formatHex(bytes) + ":";
    }
    /** Deletes the keys of one run namespace only. */
    static int cleanup(String namespace) {
        if (!namespace.matches("agent:conversation:test-[0-9a-f]{16}:")) throw new IllegalArgumentException("Not a test namespace");
        var keys = new ArrayList<String>();
        try (var cursor = template().scan(ScanOptions.scanOptions().match(namespace + "*").count(100).build())) { cursor.forEachRemaining(keys::add); }
        for (String key : keys) if (!key.startsWith(namespace)) throw new IllegalStateException("Scan returned a foreign key");
        if (!keys.isEmpty()) template().delete(keys);
        return keys.size();
    }
}
