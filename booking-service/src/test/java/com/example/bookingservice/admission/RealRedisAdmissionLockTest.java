package com.example.bookingservice.admission;

import static org.assertj.core.api.Assertions.*;

import com.example.bookingservice.resilience.TestBreakers;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Opt-in: runs only with CHECKINN_BOOKING_REDIS_TEST=true against a throwaway loopback Redis that is not on 6379.
 * Every key uses a fresh random room type, and only those keys are deleted afterwards.
 */
@EnabledIfEnvironmentVariable(named = "CHECKINN_BOOKING_REDIS_TEST", matches = "true")
class RealRedisAdmissionLockTest {
    private LettuceConnectionFactory connections;
    private StringRedisTemplate redis;
    private RedisAdmissionLockStore store;
    private final List<String> keys = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach void connect() {
        int port = Integer.parseInt(System.getenv().getOrDefault("CHECKINN_BOOKING_REDIS_PORT", "16391"));
        if (port == 6379) throw new IllegalStateException("Refusing to run against port 6379");
        connections = new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", port));
        connections.afterPropertiesSet();
        connections.start();
        redis = new StringRedisTemplate(connections);
        store = new RedisAdmissionLockStore(redis);
    }

    @AfterEach void cleanUp() {
        if (!keys.isEmpty()) redis.delete(keys);
        connections.destroy();
    }

    private String freshRoomType() {
        String roomType = UUID.randomUUID().toString();
        keys.add(HoldAdmission.KEY_PREFIX + roomType);
        return roomType;
    }

    @Test void twoThreadsNeverRunTheSameRoomTypeAtOnce() throws Exception {
        var admission = new HoldAdmission(store, TestBreakers.enabled(), new SimpleMeterRegistry(), true,
                Duration.ofSeconds(3), Duration.ofSeconds(10), Duration.ofSeconds(1));
        String roomType = freshRoomType();
        List<long[]> intervals = Collections.synchronizedList(new ArrayList<>());
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        for (int i = 0; i < 2; i++) {
            pool.submit(() -> {
                start.await();
                return admission.withRoomType(roomType, () -> {
                    long began = System.nanoTime();
                    try { Thread.sleep(300); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    intervals.add(new long[]{began, System.nanoTime()});
                    return null;
                });
            });
        }
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        assertThat(intervals).hasSize(2);
        intervals.sort((a, b) -> Long.compare(a[0], b[0]));
        assertThat(intervals.get(1)[0]).isGreaterThanOrEqualTo(intervals.get(0)[1]);
        assertThat(redis.hasKey(HoldAdmission.KEY_PREFIX + roomType)).isFalse();
    }

    @Test void leaseExpiresInRedisAndLetsTheNextHolderIn() throws Exception {
        String key = HoldAdmission.KEY_PREFIX + freshRoomType();
        assertThat(store.tryAcquire(key, "first", Duration.ofMillis(200))).isTrue();
        assertThat(store.tryAcquire(key, "second", Duration.ofSeconds(5))).isFalse();
        Thread.sleep(400);
        assertThat(store.tryAcquire(key, "second", Duration.ofSeconds(5))).isTrue();
    }

    @Test void soldOutMarkExpiresInRedis() throws Exception {
        String mark = HoldAdmission.SOLD_OUT_PREFIX + UUID.randomUUID();
        keys.add(mark);
        String key = HoldAdmission.KEY_PREFIX + freshRoomType();
        store.mark(mark, Duration.ofMillis(200));
        assertThat(store.tryAcquireUnlessMarked(key, mark, "first", Duration.ofMillis(300))).isEqualTo(AdmissionLockStore.Attempt.MARKED);
        assertThat(redis.hasKey(key)).isFalse();
        Thread.sleep(400);
        assertThat(store.tryAcquireUnlessMarked(key, mark, "first", Duration.ofMillis(300))).isEqualTo(AdmissionLockStore.Attempt.ACQUIRED);
        assertThat(store.tryAcquireUnlessMarked(key, mark, "second", Duration.ofMillis(300))).isEqualTo(AdmissionLockStore.Attempt.TAKEN);
        Thread.sleep(500);
        assertThat(store.tryAcquireUnlessMarked(key, mark, "second", Duration.ofMillis(300))).isEqualTo(AdmissionLockStore.Attempt.ACQUIRED);
    }

    @Test void releaseOnlyDeletesItsOwnToken() {
        String key = HoldAdmission.KEY_PREFIX + freshRoomType();
        assertThat(store.tryAcquire(key, "owner", Duration.ofSeconds(5))).isTrue();
        store.release(key, "someone-else");
        assertThat(redis.opsForValue().get(key)).isEqualTo("owner");
        store.release(key, "owner");
        assertThat(redis.hasKey(key)).isFalse();
    }

    @Test void leaseIsSetOnTheKey() {
        String key = HoldAdmission.KEY_PREFIX + freshRoomType();
        assertThat(store.tryAcquire(key, "owner", Duration.ofSeconds(10))).isTrue();
        assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(1L, 10_000L);
    }
}
