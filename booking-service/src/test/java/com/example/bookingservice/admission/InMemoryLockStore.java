package com.example.bookingservice.admission;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;
import org.springframework.data.redis.RedisConnectionFailureException;

/** Emulates SET NX PX and the compare-and-delete script, with leases measured on a supplied clock. */
public class InMemoryLockStore implements AdmissionLockStore {
    private record Entry(String token, long expiresAt) {}

    private final Map<String, Entry> entries = new HashMap<>();
    private final LongSupplier clock;
    public boolean down;
    public int calls;

    public InMemoryLockStore() {
        this(System::nanoTime);
    }

    public InMemoryLockStore(LongSupplier clock) {
        this.clock = clock;
    }

    @Override
    public synchronized boolean tryAcquire(String key, String token, Duration lease) {
        calls++;
        if (down) throw new RedisConnectionFailureException("synthetic outage");
        Entry current = live(key);
        if (current != null) return false;
        entries.put(key, new Entry(token, clock.getAsLong() + lease.toNanos()));
        return true;
    }

    @Override
    public synchronized void release(String key, String token) {
        calls++;
        if (down) throw new RedisConnectionFailureException("synthetic outage");
        Entry current = live(key);
        if (current != null && current.token().equals(token)) entries.remove(key);
    }

    @Override
    public synchronized void mark(String key, Duration ttl) {
        calls++;
        if (down) throw new RedisConnectionFailureException("synthetic outage");
        entries.put(key, new Entry("1", clock.getAsLong() + ttl.toNanos()));
    }

    @Override
    public synchronized Attempt tryAcquireUnlessMarked(String key, String mark, String token, Duration lease) {
        if (!down && live(mark) != null) {
            calls++;
            return Attempt.MARKED;
        }
        return tryAcquire(key, token, lease) ? Attempt.ACQUIRED : Attempt.TAKEN;
    }

    public synchronized String holder(String key) {
        Entry current = live(key);
        return current == null ? null : current.token();
    }

    public synchronized Map<String, String> keys() {
        Map<String, String> live = new HashMap<>();
        entries.keySet().forEach(key -> { Entry e = live(key); if (e != null) live.put(key, e.token()); });
        return live;
    }

    private Entry live(String key) {
        Entry current = entries.get(key);
        if (current != null && current.expiresAt() <= clock.getAsLong()) {
            entries.remove(key);
            return null;
        }
        return current;
    }
}
