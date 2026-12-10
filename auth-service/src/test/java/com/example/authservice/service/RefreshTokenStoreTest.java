package com.example.authservice.service;

import com.example.authservice.service.RefreshTokenStore.Outcome;
import com.example.authservice.service.RefreshTokenStore.Status;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class RefreshTokenStoreTest {
    private static final String SECRET = "unit-only-refresh-store-signing-key-not-production-0123456789";

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static LettuceConnectionFactory factory;
    static StringRedisTemplate redis;

    final MutableClock clock = new MutableClock(Instant.now());
    RefreshTokenStore store;
    final UUID user = UUID.randomUUID();
    final String generation = UUID.randomUUID().toString();

    @BeforeAll static void connect() {
        factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)));
        factory.afterPropertiesSet();
        factory.start();
        redis = new StringRedisTemplate(factory);
    }

    @AfterAll static void disconnect() {
        if (factory != null) factory.destroy();
    }

    @BeforeEach void reset() {
        redis.execute(connection -> { connection.serverCommands().flushAll(); return null; }, true);
        store = new RefreshTokenStore(redis, SECRET, Duration.ofDays(7), Duration.ofDays(30), Duration.ofSeconds(30), clock);
    }

    @Test void issueStoresOnlyTheHashWithUserFamilyGenerationAndTtl() {
        var issued = store.issue(user, generation);
        assertThat(issued.value()).matches("[A-Za-z0-9_-]{43}");
        String key = RefreshTokenStore.RECORD_PREFIX + RefreshTokenStore.sha256(issued.value());
        assertThat(redis.<String, String>opsForHash().entries(key))
                .containsEntry("userId", user.toString())
                .containsEntry("familyId", issued.familyId())
                .containsEntry("generation", generation);
        assertThat(redis.keys("*")).noneMatch(k -> k.contains(issued.value()));
        assertThat(redis.getExpire(key)).isBetween(Duration.ofDays(7).minusMinutes(1).toSeconds(), Duration.ofDays(7).toSeconds());
        assertThat(redis.getExpire(RefreshTokenStore.FAMILY_PREFIX + issued.familyId())).isGreaterThan(Duration.ofDays(29).toSeconds());
        assertThat(issued.expiresAt()).isEqualTo(clock.instant().plus(Duration.ofDays(7)));

        Outcome inspected = store.inspect(issued.value());
        assertThat(inspected.status()).isEqualTo(Status.VALID);
        assertThat(inspected.session().userId()).isEqualTo(user);
        assertThat(inspected.session().sessionGeneration()).isEqualTo(generation);
        assertThat(inspected.session().familyId()).isEqualTo(issued.familyId());
    }

    @Test void inspectDoesNotConsumeARotation() {
        var issued = store.issue(user, generation);
        store.inspect(issued.value());
        store.inspect(issued.value());
        assertThat(store.rotate(issued.value(), "access-1").status()).isEqualTo(Status.ROTATED);
    }

    @Test void rotateIssuesASuccessorAndTheOldTokenIsNoLongerCurrent() {
        var issued = store.issue(user, generation);
        clock.advance(Duration.ofHours(1));
        Outcome rotated = store.rotate(issued.value(), "access-1");
        assertThat(rotated.status()).isEqualTo(Status.ROTATED);
        assertThat(rotated.refreshToken()).isNotEqualTo(issued.value()).matches("[A-Za-z0-9_-]{43}");
        assertThat(rotated.accessToken()).isEqualTo("access-1");
        assertThat(rotated.refreshExpiresAt()).isEqualTo(clock.instant().plus(Duration.ofDays(7)));
        assertThat(rotated.session().familyId()).isEqualTo(issued.familyId());
        assertThat(store.inspect(rotated.refreshToken()).status()).isEqualTo(Status.VALID);
        assertThat(redis.<String, String>opsForHash().get(RefreshTokenStore.FAMILY_PREFIX + issued.familyId(), "currentHash"))
                .isEqualTo(RefreshTokenStore.sha256(rotated.refreshToken()));
    }

    @Test void concurrentRotationsHaveOneWinnerAndAllReceiveTheSamePair() throws Exception {
        var issued = store.issue(user, generation);
        int callers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Outcome>> futures = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            String access = "access-" + i;
            futures.add(pool.submit((Callable<Outcome>) () -> { start.await(); return store.rotate(issued.value(), access); }));
        }
        start.countDown();
        List<Outcome> outcomes = new ArrayList<>();
        for (var future : futures) outcomes.add(future.get());
        pool.shutdown();

        assertThat(outcomes).filteredOn(o -> o.status() == Status.ROTATED).hasSize(1);
        assertThat(outcomes).filteredOn(o -> o.status() == Status.GRACE).hasSize(callers - 1);
        Outcome winner = outcomes.stream().filter(o -> o.status() == Status.ROTATED).findFirst().orElseThrow();
        assertThat(outcomes).allSatisfy(o -> {
            assertThat(o.refreshToken()).isEqualTo(winner.refreshToken());
            assertThat(o.accessToken()).isEqualTo(winner.accessToken());
        });
        assertThat(store.inspect(winner.refreshToken()).status()).isEqualTo(Status.VALID);
        assertThat(redis.keys(RefreshTokenStore.RECORD_PREFIX + "*")).hasSize(2);
    }

    @Test void replayWithinGraceReturnsTheSameSuccessorPair() {
        var issued = store.issue(user, generation);
        Outcome rotated = store.rotate(issued.value(), "access-1");
        clock.advance(Duration.ofSeconds(29));
        Outcome replay = store.inspect(issued.value());
        assertThat(replay.status()).isEqualTo(Status.GRACE);
        assertThat(replay.refreshToken()).isEqualTo(rotated.refreshToken());
        assertThat(replay.accessToken()).isEqualTo("access-1");
        assertThat(replay.refreshExpiresAt()).isEqualTo(rotated.refreshExpiresAt());
        assertThat(store.rotate(issued.value(), "access-2").accessToken()).isEqualTo("access-1");
        assertThat(store.inspect(rotated.refreshToken()).status()).isEqualTo(Status.VALID);
    }

    @Test void graceSecretsAreEncryptedAtRest() {
        var issued = store.issue(user, generation);
        Outcome rotated = store.rotate(issued.value(), "access-visible-marker");
        String payload = redis.opsForValue().get(RefreshTokenStore.GRACE_PREFIX + RefreshTokenStore.sha256(issued.value()));
        assertThat(payload).isNotNull().doesNotContain(rotated.refreshToken()).doesNotContain("access-visible-marker");
        assertThat(redis.getExpire(RefreshTokenStore.GRACE_PREFIX + RefreshTokenStore.sha256(issued.value()))).isBetween(1L, 30L);
    }

    @Test void replayAfterGraceRevokesTheWholeFamily() {
        var issued = store.issue(user, generation);
        Outcome rotated = store.rotate(issued.value(), "access-1");
        clock.advance(Duration.ofSeconds(31));
        assertThat(store.inspect(issued.value()).status()).isEqualTo(Status.REUSED);
        assertThat(redis.hasKey(RefreshTokenStore.FAMILY_PREFIX + issued.familyId())).isFalse();
        assertThat(store.inspect(rotated.refreshToken()).status()).isEqualTo(Status.INVALID);
        assertThat(store.rotate(rotated.refreshToken(), "access-2").status()).isEqualTo(Status.INVALID);
    }

    @Test void replayAfterTheGraceKeyExpiredRevokesTheFamily() {
        var issued = store.issue(user, generation);
        store.rotate(issued.value(), "access-1");
        redis.delete(RefreshTokenStore.GRACE_PREFIX + RefreshTokenStore.sha256(issued.value()));
        assertThat(store.rotate(issued.value(), "access-2").status()).isEqualTo(Status.REUSED);
        assertThat(redis.hasKey(RefreshTokenStore.FAMILY_PREFIX + issued.familyId())).isFalse();
    }

    @Test void replayOfAnOlderGenerationWithinGraceStillRevokesWhenSuccessorAlsoRotated() {
        var issued = store.issue(user, generation);
        Outcome first = store.rotate(issued.value(), "access-1");
        store.rotate(first.refreshToken(), "access-2");
        assertThat(store.inspect(issued.value()).status()).isEqualTo(Status.REUSED);
    }

    @Test void tokenUnusedForSevenDaysExpires() {
        var issued = store.issue(user, generation);
        clock.advance(Duration.ofDays(7).plusSeconds(1));
        assertThat(store.inspect(issued.value()).status()).isEqualTo(Status.INVALID);
        assertThat(store.rotate(issued.value(), "access").status()).isEqualTo(Status.INVALID);
    }

    @Test void dailyRefreshCannotExtendTheFamilyBeyondThirtyDays() {
        Instant login = clock.instant();
        var issued = store.issue(user, generation);
        String current = issued.value();
        Outcome last = null;
        for (int day = 1; day <= 29; day++) {
            clock.advance(Duration.ofDays(1));
            last = store.rotate(current, "access-" + day);
            assertThat(last.status()).isEqualTo(Status.ROTATED);
            current = last.refreshToken();
        }
        assertThat(last.refreshExpiresAt()).isEqualTo(login.plus(Duration.ofDays(30)));
        String key = RefreshTokenStore.RECORD_PREFIX + RefreshTokenStore.sha256(current);
        assertThat(redis.getExpire(key)).isBetween(Duration.ofDays(1).minusMinutes(1).toSeconds(), Duration.ofDays(1).toSeconds());
        clock.advance(Duration.ofDays(1));
        assertThat(store.inspect(current).status()).isEqualTo(Status.INVALID);
        assertThat(store.rotate(current, "access-30").status()).isEqualTo(Status.INVALID);
    }

    @Test void revokedFamilyRejectsItsCurrentToken() {
        var issued = store.issue(user, generation);
        store.revokeFamily(issued.familyId());
        assertThat(store.inspect(issued.value()).status()).isEqualTo(Status.INVALID);
    }

    @Test void malformedOrUnknownTokensAreInvalid() {
        assertThat(store.inspect(null).status()).isEqualTo(Status.INVALID);
        assertThat(store.inspect("not-a-token").status()).isEqualTo(Status.INVALID);
        assertThat(store.inspect("A".repeat(43)).status()).isEqualTo(Status.INVALID);
    }

    @Test void graceKeyDependsOnTheSigningSecret() {
        var issued = store.issue(user, generation);
        store.rotate(issued.value(), "access-1");
        var otherSecret = new RefreshTokenStore(redis, SECRET + "-other", Duration.ofDays(7), Duration.ofDays(30), Duration.ofSeconds(30), clock);
        assertThatThrownBy(() -> otherSecret.inspect(issued.value())).isInstanceOf(IllegalStateException.class);
    }

    @Test void redisDownFailsClosed() {
        var down = new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", 1),
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofMillis(500)).build());
        down.afterPropertiesSet();
        down.start();
        try {
            var unavailable = new RefreshTokenStore(new StringRedisTemplate(down), SECRET, Duration.ofDays(7), Duration.ofDays(30), Duration.ofSeconds(30), clock);
            assertThatThrownBy(() -> unavailable.issue(user, generation)).isInstanceOf(SessionStoreUnavailableException.class);
            String wellFormed = "A".repeat(43);
            assertThatThrownBy(() -> unavailable.inspect(wellFormed)).isInstanceOf(SessionStoreUnavailableException.class);
            assertThatThrownBy(() -> unavailable.rotate(wellFormed, "access")).isInstanceOf(SessionStoreUnavailableException.class);
            assertThatThrownBy(() -> unavailable.revokeFamily("family")).isInstanceOf(SessionStoreUnavailableException.class);
        } finally {
            down.destroy();
        }
    }

    static final class MutableClock extends Clock {
        private final AtomicLong millis;
        MutableClock(Instant start) { millis = new AtomicLong(start.toEpochMilli()); }
        void advance(Duration by) { millis.addAndGet(by.toMillis()); }
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(millis.get()); }
        @Override public long millis() { return millis.get(); }
    }
}
