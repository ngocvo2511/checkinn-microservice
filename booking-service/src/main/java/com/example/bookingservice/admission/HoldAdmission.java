package com.example.bookingservice.admission;

import com.example.bookingservice.admission.AdmissionLockStore.Attempt;
import com.example.bookingservice.resilience.CircuitBreakers;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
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
    static final String SOLD_OUT_PREFIX = "booking:hold-admission:sold-out:";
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
    private final Duration soldOutTtl;
    private final Timer waitTimer;
    private final AtomicLong lastWarning = new AtomicLong(Long.MIN_VALUE);

    @Autowired
    public HoldAdmission(AdmissionLockStore store, CircuitBreakers breakers, MeterRegistry meters,
                         @Value("${booking.hold-admission.enabled:true}") boolean enabled,
                         @Value("${booking.hold-admission.wait:2s}") Duration wait,
                         @Value("${booking.hold-admission.lease:10s}") Duration lease,
                         @Value("${booking.hold-admission.sold-out-ttl:1s}") Duration soldOutTtl) {
        this(store, breakers, meters, SYSTEM, enabled, wait, lease, soldOutTtl);
    }

    HoldAdmission(AdmissionLockStore store, CircuitBreakers breakers, MeterRegistry meters, Pacer pacer,
                  boolean enabled, Duration wait, Duration lease, Duration soldOutTtl) {
        if (wait.isNegative() || lease.isNegative() || lease.isZero() || soldOutTtl.isNegative()) throw new IllegalArgumentException("Invalid hold admission timing");
        this.store = store;
        this.breakers = breakers;
        this.meters = meters;
        this.pacer = pacer;
        this.enabled = enabled;
        this.wait = wait;
        this.lease = lease;
        this.soldOutTtl = soldOutTtl;
        this.waitTimer = Timer.builder("booking.hold_admission.wait").register(meters);
    }

    public <T> T withRoomType(String roomTypeId, Supplier<T> work) {
        UUID roomType = parse(roomTypeId);
        if (!enabled || roomType == null) return work.get();
        return locked(roomType, null, () -> false, work);
    }

    /**
     * Like {@link #withRoomType}, but while hotel-service's last answer for the same stay was "sold out", requests get
     * that answer without queueing. The answer is at most the sold-out time to live old, so a room freed meanwhile is
     * offered again shortly after. A request that already created its booking must get the booking, never this answer.
     */
    public <T> T withStay(Stay stay, BooleanSupplier alreadyCreated, Supplier<T> work) {
        UUID roomType = parse(stay.roomTypeId());
        if (!enabled || roomType == null) return work.get();
        if (soldOutTtl.isZero() || stay.checkIn() == null || stay.checkOut() == null || stay.quantity() < 1)
            return locked(roomType, null, alreadyCreated, work);
        String mark = SOLD_OUT_PREFIX + roomType + ":" + stay.checkIn() + ":" + stay.checkOut() + ":" + stay.quantity();
        return locked(roomType, mark, alreadyCreated, () -> {
            try {
                return work.get();
            } catch (SoldOutException soldOut) {
                // Before the lock is released, so the next in line already sees it.
                markSoldOut(mark);
                throw soldOut;
            }
        });
    }

    private <T> T locked(UUID roomType, String soldOutMark, BooleanSupplier alreadyCreated, Supplier<T> work) {
        String key = KEY_PREFIX + roomType;
        String token = UUID.randomUUID().toString();
        if (!acquire(key, token, soldOutMark, alreadyCreated)) return work.get();
        try {
            return work.get();
        } finally {
            release(key, token);
        }
    }

    /** True when the lock is held; false when the store failed and the work must run without it. */
    private boolean acquire(String key, String token, String soldOutMark, BooleanSupplier alreadyCreated) {
        long started = pacer.nanoTime();
        long deadline = started + wait.toNanos();
        long pauseMillis = 25;
        boolean checkMark = soldOutMark != null;
        while (true) {
            Attempt attempt;
            try {
                attempt = breakers.call(CircuitBreakers.HOLD_ADMISSION_STORE, checkMark
                        ? () -> store.tryAcquireUnlessMarked(key, soldOutMark, token, lease)
                        : () -> store.tryAcquire(key, token, lease) ? Attempt.ACQUIRED : Attempt.TAKEN);
            } catch (RuntimeException unavailable) {
                failOpen(unavailable);
                return false;
            }
            if (attempt == Attempt.MARKED) {
                if (!alreadyCreated.getAsBoolean()) {
                    count("sold_out");
                    throw new SoldOutException();
                }
                checkMark = false;
                continue;
            }
            long now = pacer.nanoTime();
            if (attempt == Attempt.ACQUIRED) {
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

    private void markSoldOut(String mark) {
        try {
            breakers.call(CircuitBreakers.HOLD_ADMISSION_STORE, () -> {
                store.mark(mark, soldOutTtl);
                return null;
            });
        } catch (RuntimeException unavailable) {
            log.debug("Sold-out mark not stored (type={})", unavailable.getClass().getSimpleName());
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
