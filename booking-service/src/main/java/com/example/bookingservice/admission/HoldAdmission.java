package com.example.bookingservice.admission;

import com.example.bookingservice.resilience.CircuitBreakers;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Lets one booking creation per room type run at a time across all instances, so waiting requests hold no database
 * connection. It only limits contention: hotel-service row locks still decide availability, which is why a lapsed
 * lease or a Redis outage is safe and the work simply runs without the lock.
 */
@Slf4j
@Component
public class HoldAdmission {
    static final String KEY_PREFIX = "booking:hold-admission:room-type:";
    private static final long WARN_INTERVAL_NANOS = TimeUnit.MINUTES.toNanos(1);

    interface Pacer {
        long nanoTime();

        void sleep(Duration pause) throws InterruptedException;
    }

    private static final Pacer SYSTEM = new Pacer() {
        @Override public long nanoTime() { return System.nanoTime(); }

        @Override public void sleep(Duration pause) throws InterruptedException { Thread.sleep(pause); }
    };

    private final AdmissionLockStore store;
    private final CircuitBreakers breakers;
    private final MeterRegistry meters;
    private final Pacer pacer;
    private final boolean enabled;
    private final Duration wait;
    private final Duration lease;
    private final Timer waitTimer;
    private final AtomicLong lastWarning = new AtomicLong(Long.MIN_VALUE);

    @Autowired
    public HoldAdmission(AdmissionLockStore store, CircuitBreakers breakers, MeterRegistry meters,
                         @Value("${booking.hold-admission.enabled:true}") boolean enabled,
                         @Value("${booking.hold-admission.wait:2s}") Duration wait,
                         @Value("${booking.hold-admission.lease:10s}") Duration lease) {
        this(store, breakers, meters, SYSTEM, enabled, wait, lease);
    }

    HoldAdmission(AdmissionLockStore store, CircuitBreakers breakers, MeterRegistry meters, Pacer pacer,
                  boolean enabled, Duration wait, Duration lease) {
        if (wait.isNegative() || lease.isNegative() || lease.isZero()) throw new IllegalArgumentException("Invalid hold admission timing");
        this.store = store;
        this.breakers = breakers;
        this.meters = meters;
        this.pacer = pacer;
        this.enabled = enabled;
        this.wait = wait;
        this.lease = lease;
        this.waitTimer = Timer.builder("booking.hold_admission.wait").register(meters);
    }

    public <T> T withRoomType(String roomTypeId, Supplier<T> work) {
        UUID roomType = parse(roomTypeId);
        if (!enabled || roomType == null) return work.get();
        String key = KEY_PREFIX + roomType;
        String token = UUID.randomUUID().toString();
        if (!acquire(key, token)) return work.get();
        try {
            return work.get();
        } finally {
            release(key, token);
        }
    }

    /** True when the lock is held; false when the store failed and the work must run without it. */
    private boolean acquire(String key, String token) {
        long started = pacer.nanoTime();
        long deadline = started + wait.toNanos();
        long pauseMillis = 25;
        while (true) {
            boolean acquired;
            try {
                acquired = breakers.call(CircuitBreakers.HOLD_ADMISSION_STORE, () -> store.tryAcquire(key, token, lease));
            } catch (RuntimeException unavailable) {
                failOpen(unavailable);
                return false;
            }
            long now = pacer.nanoTime();
            if (acquired) {
                waitTimer.record(now - started, TimeUnit.NANOSECONDS);
                count("acquired");
                return true;
            }
            if (now >= deadline) {
                waitTimer.record(now - started, TimeUnit.NANOSECONDS);
                count("busy");
                throw new InventoryBusyException();
            }
            long jittered = ThreadLocalRandom.current().nextLong(pauseMillis / 2, pauseMillis + 1);
            long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - now);
            try {
                pacer.sleep(Duration.ofMillis(Math.max(1, Math.min(jittered, remaining))));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                count("busy");
                throw new InventoryBusyException();
            }
            pauseMillis = Math.min(100, pauseMillis * 2);
        }
    }

    private void release(String key, String token) {
        try {
            breakers.call(CircuitBreakers.HOLD_ADMISSION_STORE, () -> {
                store.release(key, token);
                return null;
            });
        } catch (RuntimeException unavailable) {
            log.debug("Hold admission lock left to expire (type={})", unavailable.getClass().getSimpleName());
        }
    }

    private void failOpen(RuntimeException cause) {
        count("fail_open");
        long now = pacer.nanoTime();
        long last = lastWarning.get();
        if ((last == Long.MIN_VALUE || now - last >= WARN_INTERVAL_NANOS) && lastWarning.compareAndSet(last, now)) {
            log.warn("Hold admission store unavailable; continuing without the room-type lock (type={})", cause.getClass().getSimpleName());
        }
    }

    private void count(String result) {
        meters.counter("booking.hold_admission", "result", result).increment();
    }

    private static UUID parse(String roomTypeId) {
        if (roomTypeId == null) return null;
        try {
            return UUID.fromString(roomTypeId.strip());
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
