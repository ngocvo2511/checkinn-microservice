package com.example.bookingservice.admission;

import static org.assertj.core.api.Assertions.*;

import com.example.bookingservice.resilience.CircuitBreakers;
import com.example.bookingservice.resilience.TestBreakers;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class HoldAdmissionTest {
    static final class FakePacer implements HoldAdmission.Pacer {
        long now;
        int sleeps;
        Runnable onSleep = () -> {};

        @Override public long nanoTime() { return now; }

        @Override public void sleep(Duration pause) {
            sleeps++;
            now += pause.toNanos();
            onSleep.run();
        }
    }

    private final FakePacer pacer = new FakePacer();
    private final InMemoryLockStore store = new InMemoryLockStore(pacer::nanoTime);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final CircuitBreakerRegistry registry = TestBreakers.registry();
    private final String roomType = UUID.randomUUID().toString();
    private final String key = HoldAdmission.KEY_PREFIX + roomType;

    private HoldAdmission admission(boolean enabled) {
        return new HoldAdmission(store, new CircuitBreakers(registry, true), meters, pacer, enabled,
                Duration.ofSeconds(2), Duration.ofSeconds(10));
    }

    private double count(String result) {
        var counter = meters.find("booking.hold_admission").tag("result", result).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test void holdsTheRoomTypeOnlyWhileTheWorkRuns() {
        String seen = admission(true).withRoomType(roomType, () -> store.holder(key));
        assertThat(seen).isNotNull();
        assertThat(store.holder(key)).isNull();
        assertThat(count("acquired")).isEqualTo(1);
    }

    @Test void keysAndValuesCarryOnlyThePrefixTheRoomTypeAndAnOpaqueToken() {
        admission(true).withRoomType(roomType, () -> {
            assertThat(store.keys()).containsOnlyKeys("booking:hold-admission:room-type:" + roomType);
            assertThat(UUID.fromString(store.keys().get(key))).isNotNull();
            return null;
        });
    }

    @Test void givesUpAfterTheWaitBudgetWithoutRunningTheWork() {
        store.tryAcquire(key, "other", Duration.ofSeconds(30));
        var ran = new AtomicInteger();
        assertThatThrownBy(() -> admission(true).withRoomType(roomType, ran::incrementAndGet))
                .isInstanceOfSatisfying(InventoryBusyException.class, busy -> {
                    assertThat(busy.getStatusCode().value()).isEqualTo(429);
                    assertThat(busy.getHeaders().getFirst("Retry-After")).isEqualTo("1");
                });
        assertThat(ran).hasValue(0);
        assertThat(pacer.now).isBetween(Duration.ofSeconds(2).toNanos(), Duration.ofMillis(2_100).toNanos());
        assertThat(store.holder(key)).isEqualTo("other");
        assertThat(count("busy")).isEqualTo(1);
    }

    @Test void waitsInLineAndRunsWhenTheHolderFinishes() {
        store.tryAcquire(key, "other", Duration.ofSeconds(30));
        pacer.onSleep = () -> { if (pacer.sleeps == 3) store.release(key, "other"); };
        assertThat(admission(true).withRoomType(roomType, () -> "created")).isEqualTo("created");
        assertThat(pacer.sleeps).isEqualTo(3);
        assertThat(meters.find("booking.hold_admission.wait").timer().count()).isEqualTo(1);
    }

    @Test void differentRoomTypesDoNotWaitForEachOther() {
        store.tryAcquire(HoldAdmission.KEY_PREFIX + UUID.randomUUID(), "other", Duration.ofSeconds(30));
        assertThat(admission(true).withRoomType(roomType, () -> "created")).isEqualTo("created");
        assertThat(pacer.sleeps).isZero();
    }

    @Test void aLapsedLeaseLetsTheNextRequestInAndTheLateReleaseKeepsItsLock() {
        var admission = admission(true);
        String[] second = new String[1];
        admission.withRoomType(roomType, () -> {
            pacer.now += Duration.ofSeconds(11).toNanos();
            second[0] = UUID.randomUUID().toString();
            assertThat(store.tryAcquire(key, second[0], Duration.ofSeconds(10))).isTrue();
            return null;
        });
        assertThat(store.holder(key)).isEqualTo(second[0]);
    }

    @Test void storeOutageRunsTheWorkWithoutTheLock() {
        store.down = true;
        assertThat(admission(true).withRoomType(roomType, () -> "created")).isEqualTo("created");
        assertThat(count("fail_open")).isEqualTo(1);
        assertThat(count("acquired")).isZero();
    }

    @Test void repeatedOutagesOpenTheStoreBreakerSoRequestsStopPayingTheRedisTimeout() {
        store.down = true;
        var admission = admission(true);
        for (int i = 0; i < 10; i++) admission.withRoomType(roomType, () -> null);
        assertThat(registry.circuitBreaker(CircuitBreakers.HOLD_ADMISSION_STORE).getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int calls = store.calls;
        assertThat(admission.withRoomType(roomType, () -> "created")).isEqualTo("created");
        assertThat(store.calls).isEqualTo(calls);
        assertThat(count("fail_open")).isEqualTo(11);
    }

    @Test void releaseFailureDoesNotFailTheRequest() {
        var admission = admission(true);
        assertThat(admission.withRoomType(roomType, () -> { store.down = true; return "created"; })).isEqualTo("created");
    }

    @Test void failedWorkStillReleasesTheLock() {
        assertThatThrownBy(() -> admission(true).withRoomType(roomType, () -> { throw new IllegalStateException("rolled back"); }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(store.holder(key)).isNull();
    }

    @Test void disabledAdmissionNeverTouchesTheStore() {
        assertThat(admission(false).withRoomType(roomType, () -> "created")).isEqualTo("created");
        assertThat(store.calls).isZero();
    }

    @Test void missingOrInvalidRoomTypeSkipsTheLock() {
        var admission = admission(true);
        assertThat(admission.withRoomType(null, () -> "a")).isEqualTo("a");
        assertThat(admission.withRoomType("not-a-uuid", () -> "b")).isEqualTo("b");
        assertThat(store.calls).isZero();
    }

    @Test void interruptedWaitGivesUpWithoutRunningTheWork() {
        store.tryAcquire(key, "other", Duration.ofSeconds(30));
        HoldAdmission.Pacer interrupting = new HoldAdmission.Pacer() {
            @Override public long nanoTime() { return pacer.now; }

            @Override public void sleep(Duration pause) throws InterruptedException { throw new InterruptedException(); }
        };
        var admission = new HoldAdmission(store, new CircuitBreakers(registry, true), meters, interrupting, true,
                Duration.ofSeconds(2), Duration.ofSeconds(10));
        try {
            assertThatThrownBy(() -> admission.withRoomType(roomType, () -> "created")).isInstanceOf(InventoryBusyException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }
}
