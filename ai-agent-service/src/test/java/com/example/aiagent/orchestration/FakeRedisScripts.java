package com.example.aiagent.orchestration;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

/**
 * Offline stand-in for Redis behind {@link RedisConversationStore.RedisScripts}: a Java emulation of each Lua script
 * (same branches, same order) over an in-process key space, plus a recording of every script call and key. Physical key
 * expiry (PX / PEXPIRE) runs on its own clock, advanced only by {@link #elapse}, as real Redis time is independent of
 * the store's (test) logical clock. Lua correctness itself is proven only by the opt-in real Redis suites.
 */
final class FakeRedisScripts implements RedisConversationStore.RedisScripts {
    record Call(RedisConversationStore.Script script, List<String> keys) {}
    private static final Pattern HEADER = Pattern.compile("^\\{\"v\":(\\d+),\"owner\":\"([0-9a-fA-F]+)\",\"revision\":(\\d+),\"expiresAtMs\":(\\d+),\"state\":");
    final List<Call> calls = new CopyOnWriteArrayList<>();
    private final Map<String, String> strings = new HashMap<>();
    private final Map<String, TreeMap<String, Double>> zsets = new HashMap<>();
    private final Map<String, Long> deadlines = new HashMap<>();
    private long physicalMs = 1_000_000;
    volatile RuntimeException failure;

    synchronized void elapse(Duration duration) { physicalMs += duration.toMillis(); }
    synchronized String raw(String key) { purge(); return strings.get(key); }
    synchronized void put(String key, String value) { strings.put(key, value); deadlines.remove(key); }
    synchronized Set<String> keys() { purge(); var all = new TreeSet<>(strings.keySet()); all.addAll(zsets.keySet()); return all; }
    synchronized long pttl(String key) { purge(); return pttlOf(key); }

    @Override public synchronized List<String> eval(RedisConversationStore.Script script, List<String> keys, List<String> args) {
        calls.add(new Call(script, List.copyOf(keys)));
        var f = failure; if (f != null) throw f;
        purge();
        return switch (script) {
            case CREATE -> create(keys, args);
            case FIND -> {
                String raw = strings.get(keys.get(0));
                yield raw == null ? List.of("MISSING") : List.of("FOUND", raw, strings.containsKey(keys.get(1)) ? "1" : "0");
            }
            case ACQUIRE -> acquire(keys, args);
            case COMMIT -> commit(keys, args);
            case DELETE -> delete(keys, args);
            case RELEASE -> {
                if (args.get(0).equals(strings.get(keys.get(0)))) { del(keys.get(0)); yield List.of("RELEASED"); }
                yield List.of("NOT_HELD");
            }
        };
    }
    private List<String> create(List<String> k, List<String> a) {
        long now = Long.parseLong(a.get(0));
        removeExpiredScores(k.get(0), now); removeExpiredScores(k.get(1), now);
        if (zcard(k.get(0)) >= Long.parseLong(a.get(1))) return List.of("SESSION_CAPACITY");
        if (zcard(k.get(1)) >= Long.parseLong(a.get(2))) return List.of("OWNER_CAPACITY");
        if (strings.containsKey(k.get(2))) return List.of("DUPLICATE");
        set(k.get(2), a.get(3), Long.parseLong(a.get(4)));
        zadd(k.get(0), Double.parseDouble(a.get(5)), a.get(6)); zadd(k.get(1), Double.parseDouble(a.get(5)), a.get(6));
        pexpire(k.get(0), Long.parseLong(a.get(7))); pexpire(k.get(1), Long.parseLong(a.get(7)));
        return List.of("OK");
    }
    private List<String> acquire(List<String> k, List<String> a) {
        String raw = strings.get(k.get(0));
        if (raw == null) return List.of("NOT_FOUND");
        var m = HEADER.matcher(raw);
        if (!m.find() || !m.group(1).equals("1")) return List.of("CORRUPT");
        if (!m.group(2).equals(a.get(0))) return List.of("NOT_FOUND");
        long now = Long.parseLong(a.get(2));
        boolean busy = strings.containsKey(k.get(1));
        if (Long.parseLong(m.group(4)) <= now && !busy) return List.of("NOT_FOUND");
        if (busy) return List.of("SESSION_BUSY");
        if (!m.group(3).equals(a.get(1))) return List.of("REVISION_CONFLICT");
        long lease = Long.parseLong(a.get(4));
        set(k.get(1), a.get(3), lease);
        if (pttlOf(k.get(0)) < lease) pexpire(k.get(0), lease);
        double floor = now + lease;
        for (int i = 2; i <= 3; i++) {
            Double score = zsets.getOrDefault(k.get(i), new TreeMap<>()).get(a.get(5));
            if (score == null || score < floor) zadd(k.get(i), floor, a.get(5));
            if (pttlOf(k.get(i)) < Long.parseLong(a.get(6))) pexpire(k.get(i), Long.parseLong(a.get(6)));
        }
        return List.of("OK", raw);
    }
    private List<String> commit(List<String> k, List<String> a) {
        if (!a.get(0).equals(strings.get(k.get(1)))) return List.of("LEASE_LOST");
        String raw = strings.get(k.get(0));
        if (raw == null) return List.of("NOT_FOUND");
        var m = HEADER.matcher(raw);
        if (!m.find() || !m.group(1).equals("1")) return List.of("CORRUPT");
        if (!m.group(2).equals(a.get(7))) return List.of("NOT_FOUND");
        if (!m.group(3).equals(a.get(1))) return List.of("REVISION_CONFLICT");
        set(k.get(0), a.get(2), Long.parseLong(a.get(3)));
        for (int i = 2; i <= 3; i++) {
            zadd(k.get(i), Double.parseDouble(a.get(4)), a.get(5));
            if (pttlOf(k.get(i)) < Long.parseLong(a.get(6))) pexpire(k.get(i), Long.parseLong(a.get(6)));
        }
        del(k.get(1));
        return List.of("OK");
    }
    private List<String> delete(List<String> k, List<String> a) {
        String raw = strings.get(k.get(0));
        if (raw == null) return List.of("NOT_FOUND");
        var m = HEADER.matcher(raw);
        if (!m.find() || !m.group(1).equals("1")) return List.of("CORRUPT");
        if (!m.group(2).equals(a.get(0))) return List.of("NOT_FOUND");
        boolean busy = strings.containsKey(k.get(1));
        if (Long.parseLong(m.group(4)) <= Long.parseLong(a.get(1)) && !busy) return List.of("NOT_FOUND");
        if (busy) return List.of("SESSION_BUSY");
        del(k.get(0));
        zrem(k.get(2), a.get(2)); zrem(k.get(3), a.get(2));
        return List.of("DELETED");
    }
    // ---- primitive emulation (Redis semantics used by the scripts)
    private void purge() {
        deadlines.entrySet().removeIf(e -> {
            if (e.getValue() > physicalMs) return false;
            strings.remove(e.getKey()); zsets.remove(e.getKey()); return true;
        });
    }
    private void set(String key, String value, long px) { zsets.remove(key); strings.put(key, value); deadlines.put(key, physicalMs + px); }
    private void del(String key) { strings.remove(key); zsets.remove(key); deadlines.remove(key); }
    private boolean exists(String key) { return strings.containsKey(key) || zsets.containsKey(key); }
    private long pttlOf(String key) {
        if (!exists(key)) return -2;
        var d = deadlines.get(key); return d == null ? -1 : d - physicalMs;
    }
    private void pexpire(String key, long ms) { if (exists(key)) deadlines.put(key, physicalMs + ms); }
    private void zadd(String key, double score, String member) { zsets.computeIfAbsent(key, x -> new TreeMap<>()).put(member, score); }
    private void zrem(String key, String member) {
        var z = zsets.get(key); if (z == null) return;
        z.remove(member);
        if (z.isEmpty()) del(key); // Redis deletes an empty sorted set
    }
    private long zcard(String key) { var z = zsets.get(key); return z == null ? 0 : z.size(); }
    private void removeExpiredScores(String key, long now) {
        var z = zsets.get(key); if (z == null) return;
        z.values().removeIf(score -> score <= now);
        if (z.isEmpty()) del(key); // Redis deletes an empty sorted set
    }
}
