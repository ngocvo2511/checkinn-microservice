package com.example.aiagent.orchestration;

import com.example.aiagent.nlu.PiiRedactor;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * Phase 5 step 1 (plan decision D2): conversation state in Redis so a restart does not lose conversations.
 * <ul>
 * <li><b>Single instance only.</b> Message ordering (generation, active/pending ticket, bounded handoff wait) stays in
 * this process, keyed by conversation ID, exactly like {@link InMemoryConversationStore}; Redis holds the state and an
 * exclusive lease per turn. Two service instances on one Redis are not supported in this step.</li>
 * <li><b>Keys</b> (database 0, Boot's {@link StringRedisTemplate}): {@code agent:conversation:s:{id}} state envelope,
 * {@code agent:conversation:l:{id}} lease token, {@code agent:conversation:o:{sha256(owner)}} owner index (ZSET),
 * {@code agent:conversation:index} global index (ZSET). Every key is built by {@link #key} under the constant
 * {@link #KEY_PREFIX}; nothing else in Redis is read or written, and no SCAN/KEYS/FLUSH is ever issued.</li>
 * <li><b>Atomicity</b>: create, admission (lease), commit, lease release and owner delete are each one Lua script.</li>
 * <li><b>Fail closed</b>: any Redis failure is {@link ConversationStoreUnavailable} (HTTP 503 DEPENDENCY_UNAVAILABLE),
 * never NOT_FOUND, never a 2xx, never a fallback to process memory. A corrupt or unknown-version envelope is NOT_FOUND
 * (WARN with a code only) and is left for its TTL.</li>
 * <li><b>Privacy</b>: message text is stored with phone numbers and e-mail addresses masked ({@link PiiRedactor}).</li>
 * </ul>
 */
public final class RedisConversationStore implements ConversationStore {
    private static final Logger log = LoggerFactory.getLogger(RedisConversationStore.class);
    /** The only key namespace this store touches. Not configurable. */
    public static final String KEY_PREFIX = "agent:conversation:";
    /**
     * Turn bound: TurnBudget deadline (approved maximum 30 s, started before admission) + MessageIngress.MAX_HANDOFF
     * (10 s) + two Redis command timeouts (2 s each) = 44 s; 60 s leaves a 16 s margin. A live process never loses its
     * lease within a turn; expiry only recovers a lease of a process that died mid-turn.
     */
    static final Duration LEASE_TTL = Duration.ofSeconds(60);
    /** Serialized envelope ceiling (UTF-8 bytes); see AI_AGENT_REDIS_CONVERSATION_STORE_V1.md for the measurement. */
    static final int MAX_STATE_BYTES = 1024 * 1024;
    private static final Pattern NAMESPACE = Pattern.compile("agent:conversation:(test-[a-z0-9]{1,40}:)?");
    private static final Pattern KEY = Pattern.compile("agent:conversation:(test-[a-z0-9]{1,40}:)?(index|[slo]:[A-Za-z0-9_-]{1,100})");

    private static final String HEADER = "'^{\"v\":(%d+),\"owner\":\"(%x+)\",\"revision\":(%d+),\"expiresAtMs\":(%d+),\"state\":'";
    /** One Lua script per atomic operation. Scripts address keys only through KEYS[n]. */
    enum Script {
        /** KEYS: index, owner set, state. ARGV: nowMs, capacity, ownerCapacity, envelope, ttlMs, scoreMs, id, setTtlMs. */
        CREATE("""
                local now = tonumber(ARGV[1])
                redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now)
                redis.call('ZREMRANGEBYSCORE', KEYS[2], '-inf', now)
                if redis.call('ZCARD', KEYS[1]) >= tonumber(ARGV[2]) then return {'SESSION_CAPACITY'} end
                if redis.call('ZCARD', KEYS[2]) >= tonumber(ARGV[3]) then return {'OWNER_CAPACITY'} end
                if not redis.call('SET', KEYS[3], ARGV[4], 'NX', 'PX', ARGV[5]) then return {'DUPLICATE'} end
                redis.call('ZADD', KEYS[1], ARGV[6], ARGV[7])
                redis.call('ZADD', KEYS[2], ARGV[6], ARGV[7])
                redis.call('PEXPIRE', KEYS[1], ARGV[8])
                redis.call('PEXPIRE', KEYS[2], ARGV[8])
                return {'OK'}
                """),
        /** KEYS: state, lease. Read-only. */
        FIND("""
                local raw = redis.call('GET', KEYS[1])
                if not raw then return {'MISSING'} end
                return {'FOUND', raw, tostring(redis.call('EXISTS', KEYS[2]))}
                """),
        /**
         * KEYS: state, lease, index, owner set. ARGV: ownerHash, expectedRevision, nowMs, token, leaseMs, id, setTtlMs.
         * Order as in memory: missing/foreign/expired → NOT_FOUND, then busy, then revision.
         */
        ACQUIRE("""
                local raw = redis.call('GET', KEYS[1])
                if not raw then return {'NOT_FOUND'} end
                local v, owner, rev, exp = string.match(raw, %s)
                if v ~= '1' then return {'CORRUPT'} end
                if owner ~= ARGV[1] then return {'NOT_FOUND'} end
                local now = tonumber(ARGV[3])
                local busy = redis.call('EXISTS', KEYS[2]) == 1
                if tonumber(exp) <= now and not busy then return {'NOT_FOUND'} end
                if busy then return {'SESSION_BUSY'} end
                if rev ~= ARGV[2] then return {'REVISION_CONFLICT'} end
                local lease = tonumber(ARGV[5])
                redis.call('SET', KEYS[2], ARGV[4], 'PX', lease)
                if redis.call('PTTL', KEYS[1]) < lease then redis.call('PEXPIRE', KEYS[1], lease) end
                local floor = now + lease
                for i = 3, 4 do
                  local score = redis.call('ZSCORE', KEYS[i], ARGV[6])
                  if not score or tonumber(score) < floor then redis.call('ZADD', KEYS[i], floor, ARGV[6]) end
                  if redis.call('PTTL', KEYS[i]) < tonumber(ARGV[7]) then redis.call('PEXPIRE', KEYS[i], ARGV[7]) end
                end
                return {'OK', raw}
                """.formatted(HEADER)),
        /**
         * KEYS: state, lease, index, owner set. ARGV: token, expectedRevision, envelope, ttlMs, scoreMs, id, setTtlMs, ownerHash.
         * Writes only while the lease token still matches and the stored revision is the one the turn started from.
         */
        COMMIT("""
                if redis.call('GET', KEYS[2]) ~= ARGV[1] then return {'LEASE_LOST'} end
                local raw = redis.call('GET', KEYS[1])
                if not raw then return {'NOT_FOUND'} end
                local v, owner, rev = string.match(raw, %s)
                if v ~= '1' then return {'CORRUPT'} end
                if owner ~= ARGV[8] then return {'NOT_FOUND'} end
                if rev ~= ARGV[2] then return {'REVISION_CONFLICT'} end
                redis.call('SET', KEYS[1], ARGV[3], 'PX', ARGV[4])
                for i = 3, 4 do
                  redis.call('ZADD', KEYS[i], ARGV[5], ARGV[6])
                  if redis.call('PTTL', KEYS[i]) < tonumber(ARGV[7]) then redis.call('PEXPIRE', KEYS[i], ARGV[7]) end
                end
                redis.call('DEL', KEYS[2])
                return {'OK'}
                """.formatted(HEADER)),
        /**
         * Phase 9. KEYS: state, lease, index, owner set. ARGV: ownerHash, nowMs, id. Same order as ACQUIRE: missing/foreign/
         * expired → NOT_FOUND, then busy (lease held: nothing deleted). Deletes the state and both index entries together.
         */
        DELETE("""
                local raw = redis.call('GET', KEYS[1])
                if not raw then return {'NOT_FOUND'} end
                local v, owner, rev, exp = string.match(raw, %s)
                if v ~= '1' then return {'CORRUPT'} end
                if owner ~= ARGV[1] then return {'NOT_FOUND'} end
                local busy = redis.call('EXISTS', KEYS[2]) == 1
                if tonumber(exp) <= tonumber(ARGV[2]) and not busy then return {'NOT_FOUND'} end
                if busy then return {'SESSION_BUSY'} end
                redis.call('DEL', KEYS[1])
                redis.call('ZREM', KEYS[3], ARGV[3])
                redis.call('ZREM', KEYS[4], ARGV[3])
                return {'DELETED'}
                """.formatted(HEADER)),
        /** KEYS: lease. ARGV: token. Compare-and-delete: an old lease never releases a newer one. */
        RELEASE("""
                if redis.call('GET', KEYS[1]) == ARGV[1] then
                  redis.call('DEL', KEYS[1])
                  return {'RELEASED'}
                end
                return {'NOT_HELD'}
                """);
        final String lua;
        Script(String lua) { this.lua = lua; }
    }
    /** Script transport. Production: Lua on Boot's StringRedisTemplate; offline tests: a recording emulator. */
    @FunctionalInterface interface RedisScripts {
        List<String> eval(Script script, List<String> keys, List<String> args);
    }
    @SuppressWarnings({"rawtypes", "unchecked"})
    static RedisScripts scripts(StringRedisTemplate template) {
        Objects.requireNonNull(template);
        var compiled = new EnumMap<Script, RedisScript<List>>(Script.class);
        for (var script : Script.values()) compiled.put(script, new DefaultRedisScript<>(script.lua, List.class));
        return (script, keys, args) -> {
            List<?> reply = template.execute(compiled.get(script), keys, args.toArray());
            if (reply == null) return null;
            var out = new ArrayList<String>(reply.size());
            for (Object item : reply) out.add(item == null ? null : item.toString());
            return out;
        };
    }

    /** Per-conversation ordering state; never authorization. Guarded by its own monitor. */
    private static final class Coordination {
        long generation;
        MessageIngress active, pending;
        /** Token of the single lease this process holds for the conversation; null = none. */
        String lease;
        /** Last known logical expiry; an idle coordination is dropped once the conversation can no longer be live. */
        Instant expiresAt = Instant.MIN;
        boolean retired;
        boolean idle() { return active == null && pending == null && lease == null; }
    }
    private record Snapshot(ConversationStateCodec.Envelope envelope, boolean busy) {}

    private final RedisScripts redis;
    private final Clock clock;
    private final String namespace;
    private final Duration ttl, leaseTtl;
    private final int capacity;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Coordination> ingress = new ConcurrentHashMap<>();
    /**
     * The application adapter binds a criteria confirmation to the state object it read (TrustedCriteriaConfirmation compares by
     * identity, so a copied or forged state is no authority). A decode of the same stored bytes for the same conversation therefore
     * returns the instance this process already decoded; any change in Redis gives a new instance. Small bounded LRU, per process.
     */
    static final int DECODED_CACHE = 256;
    private record Decoded(String raw, ConversationStateCodec.Envelope envelope) {}
    private final Map<String, Decoded> decoded = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Decoded> eldest) { return size() > DECODED_CACHE; }
    });

    public RedisConversationStore(StringRedisTemplate template, Clock clock) {
        this(scripts(template), clock, KEY_PREFIX, ConversationCommitRules.MAX_TTL, ConversationCommitRules.MAX_CAPACITY, LEASE_TTL);
    }
    /** Tests only: a run-unique sub-namespace {@code agent:conversation:test-<id>:} and shorter bounds. */
    RedisConversationStore(RedisScripts redis, Clock clock, String namespace, Duration ttl, int capacity, Duration leaseTtl) {
        ConversationCommitRules.checkBounds(ttl, capacity);
        if (namespace == null || !NAMESPACE.matcher(namespace).matches()) throw new IllegalArgumentException("Namespace outside " + KEY_PREFIX);
        if (leaseTtl == null || leaseTtl.toMillis() < 1 || leaseTtl.compareTo(Duration.ofMinutes(5)) > 0) throw new IllegalArgumentException("Unsafe lease bound");
        this.redis = Objects.requireNonNull(redis); this.clock = Objects.requireNonNull(clock);
        this.namespace = namespace; this.ttl = ttl; this.capacity = capacity; this.leaseTtl = leaseTtl;
    }

    // ------------------------------------------------------------------ keys
    /** The single key builder: constant prefix, fixed kinds, validated suffix. */
    String key(String kind, String suffix) {
        String key = namespace + kind + (suffix == null ? "" : ":" + suffix);
        if (!key.startsWith(KEY_PREFIX) || !KEY.matcher(key).matches()) throw new IllegalStateException("Key outside the agent conversation namespace");
        return key;
    }
    private List<String> leaseKeys(String id, String ownerHash) {
        return List.of(key("s", id), key("l", id), key("index", null), key("o", ownerHash));
    }
    static String ownerHash(String owner) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(owner.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException("SHA-256 unavailable"); }
    }

    // ------------------------------------------------------------------ reads
    @Override public Optional<ConversationState> findById(String id) {
        if (!ConversationCommitRules.validId(id)) return Optional.empty();
        var snapshot = read(id);
        return live(snapshot) ? Optional.of(snapshot.envelope().state()) : Optional.empty();
    }
    @Override public Optional<ConversationState> findOwned(String id, String owner) {
        if (owner == null || !ConversationCommitRules.validId(id)) return Optional.empty();
        var snapshot = read(id);
        return owned(snapshot, owner) ? Optional.of(snapshot.envelope().state()) : Optional.empty();
    }
    private ConversationStateCodec.Envelope decode(String raw, String id) {
        var hit = decoded.get(id);
        if (hit != null && hit.raw().equals(raw)) return hit.envelope();
        var envelope = ConversationStateCodec.decode(raw, id);
        decoded.put(id, new Decoded(raw, envelope));
        return envelope;
    }
    private Snapshot read(String id) {
        var reply = eval(Script.FIND, List.of(key("s", id), key("l", id)), List.of());
        if (reply.getFirst().equals("MISSING")) return null;
        if (!reply.getFirst().equals("FOUND") || reply.size() != 3) throw new ConversationStoreUnavailable("UNEXPECTED_REPLY");
        try { return new Snapshot(decode(reply.get(1), id), "1".equals(reply.get(2))); }
        catch (ConversationStateCodec.Corrupt corrupt) { corrupt(corrupt.code()); return null; }
    }
    /** Busy conversations are never expired mid-turn (same as in memory). */
    private boolean live(Snapshot s) { return s != null && (s.busy() || clock.instant().isBefore(s.envelope().state().expiresAt())); }
    private boolean owned(Snapshot s, String owner) { return live(s) && s.envelope().ownerHash().equals(ownerHash(owner)); }

    // ------------------------------------------------------------------ create
    @Override public ConversationState create(String owner) {
        if (owner == null || owner.isBlank()) throw new IllegalArgumentException("Owner required");
        String hash = ownerHash(owner);
        for (int attempt = 0; attempt < 8; attempt++) {
            Instant now = clock.instant();
            String id = ConversationCommitRules.newId(random);
            var state = ConversationCommitRules.fresh(id, now, ttl);
            long nowMs = now.toEpochMilli(), expiresMs = state.expiresAt().toEpochMilli();
            var reply = eval(Script.CREATE, List.of(key("index", null), key("o", hash), key("s", id)),
                    List.of(Long.toString(nowMs), Integer.toString(capacity), Integer.toString(ConversationCommitRules.OWNER_CAPACITY),
                            storable(hash, state), Long.toString(Math.max(1, expiresMs - nowMs)), Long.toString(expiresMs), id, setTtl()));
            switch (reply.getFirst()) {
                case "OK" -> { return state; }
                case "SESSION_CAPACITY", "OWNER_CAPACITY" -> throw new TurnBudget.Stop(reply.getFirst());
                case "DUPLICATE" -> { /* 128-bit collision: draw again */ }
                default -> throw new ConversationStoreUnavailable("UNEXPECTED_REPLY");
            }
        }
        throw new TurnBudget.Stop("SESSION_CAPACITY");
    }

    // ------------------------------------------------------------------ admission
    /** Unowned local conversations exist only in the in-memory test store; public conversations are always owned. */
    @Override public Lease begin(String id, long expectedRevision) { throw new TurnBudget.Stop("NOT_FOUND"); }

    @Override public Lease beginOwned(String id, String owner, long expectedRevision) {
        if (owner == null || !ConversationCommitRules.validId(id)) throw new TurnBudget.Stop("NOT_FOUND");
        String hash = ownerHash(owner);
        return withCoordination(id, c -> {
            // Owner first: a foreign or missing conversation is NOT_FOUND even while this one is busy.
            if (c.pending != null || c.lease != null) {
                if (!owned(read(id), owner)) throw new TurnBudget.Stop("NOT_FOUND");
                throw new TurnBudget.Stop("SESSION_BUSY"); // a trusted UI event never bypasses a waiting message
            }
            return acquire(c, id, hash, expectedRevision, null);
        });
    }

    @Override public Lease beginOwnedMessage(String id, String owner, long expectedRevision, MessageIngress ticket) {
        if (owner == null || ticket == null || !ConversationCommitRules.validId(id)) throw new TurnBudget.Stop("NOT_FOUND");
        prune();
        String hash = ownerHash(owner);
        // Authority checks first: a foreign, missing, expired or stale request changes no ordering state.
        var snapshot = read(id);
        if (!owned(snapshot, owner)) throw new TurnBudget.Stop("NOT_FOUND");
        if (snapshot.envelope().state().revision() != expectedRevision) throw new TurnBudget.Stop("REVISION_CONFLICT");
        return withCoordination(id, c -> {
            if (c.generation == Long.MAX_VALUE) throw new TurnBudget.Stop("SESSION_CAPACITY"); // never wrap
            ticket.admit(++c.generation);
            if (snapshot.envelope().state().expiresAt().isAfter(c.expiresAt)) c.expiresAt = snapshot.envelope().state().expiresAt();
            // Latest admissible message wins: older uncommitted message turns of this conversation are cancelled.
            if (c.pending != null) c.pending.supersede();
            if (c.active != null) c.active.supersede();
            c.pending = ticket;
            c.notifyAll();
            long deadline = System.nanoTime() + ticket.handoff().toNanos();
            boolean acquired = false;
            try {
                while (true) {
                    if (ticket.superseded()) { ticket.event("SUPERSEDED_BEFORE_LEASE"); throw new TurnBudget.Stop("SUPERSEDED"); }
                    boolean heldElsewhere = false;
                    if (c.lease == null) {
                        try {
                            var lease = acquire(c, id, hash, expectedRevision, ticket);
                            c.active = ticket; acquired = true; ticket.event("LEASE_ACQUIRED");
                            return lease;
                        } catch (TurnBudget.Stop stop) {
                            // A lease this process does not hold: a turn of a process that died; recovered by its TTL.
                            if (!stop.category().equals("SESSION_BUSY")) throw stop;
                            heldElsewhere = true;
                        }
                    }
                    long remaining = deadline - System.nanoTime();
                    // The previous execution has not terminated cooperatively: its lease is never force-released.
                    if (remaining <= 0) { ticket.event("HANDOFF_TIMEOUT"); throw new TurnBudget.Stop("SESSION_BUSY"); }
                    TimeUnit.NANOSECONDS.timedWait(c, heldElsewhere ? Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(50)) : remaining);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt(); throw new TurnBudget.Stop("CANCELLED");
            } finally {
                if (c.pending == ticket) c.pending = null;
                if (!acquired) c.notifyAll();
            }
        });
    }

    // ------------------------------------------------------------------ delete
    @Override public boolean deleteOwned(String id, String owner) {
        if (owner == null || !ConversationCommitRules.validId(id)) return false;
        String hash = ownerHash(owner);
        return withCoordination(id, c -> {
            // Owner first, as for admission: a foreign or missing conversation is NOT_FOUND even while this one is busy.
            if (c.pending != null || c.lease != null) {
                if (!owned(read(id), owner)) return false;
                throw new TurnBudget.Stop("SESSION_BUSY");
            }
            var reply = eval(Script.DELETE, leaseKeys(id, hash), List.of(hash, Long.toString(clock.instant().toEpochMilli()), id));
            switch (reply.getFirst()) {
                case "DELETED" -> {
                    decoded.remove(id);
                    c.expiresAt = Instant.MIN; // nothing left to order: the coordination retires with this call
                    return true;
                }
                case "NOT_FOUND" -> { return false; }
                case "SESSION_BUSY" -> throw new TurnBudget.Stop("SESSION_BUSY");
                case "CORRUPT" -> { corrupt("HEADER"); return false; }
                default -> throw new ConversationStoreUnavailable("UNEXPECTED_REPLY");
            }
        });
    }

    /** Called under the coordination monitor with no local lease held. */
    private Lease acquire(Coordination c, String id, String hash, long expectedRevision, MessageIngress ticket) {
        String token = ConversationCommitRules.newId(random);
        Instant now = clock.instant();
        var reply = eval(Script.ACQUIRE, leaseKeys(id, hash), List.of(hash, Long.toString(expectedRevision), Long.toString(now.toEpochMilli()),
                token, Long.toString(leaseTtl.toMillis()), id, setTtl()));
        switch (reply.getFirst()) {
            case "OK" -> { }
            case "NOT_FOUND", "SESSION_BUSY", "REVISION_CONFLICT" -> throw new TurnBudget.Stop(reply.getFirst());
            case "CORRUPT" -> { corrupt("HEADER"); throw new TurnBudget.Stop("NOT_FOUND"); }
            default -> throw new ConversationStoreUnavailable("UNEXPECTED_REPLY");
        }
        c.lease = token;
        ConversationState state;
        try {
            if (reply.size() != 2) throw new ConversationStateCodec.Corrupt("REPLY");
            state = decode(reply.get(1), id).state();
        } catch (ConversationStateCodec.Corrupt corrupt) {
            corrupt(corrupt.code()); release(c, id, token); throw new TurnBudget.Stop("NOT_FOUND");
        }
        // Exact (sub-millisecond) expiry, as in memory: an expired idle conversation is gone.
        if (!now.isBefore(state.expiresAt())) { release(c, id, token); throw new TurnBudget.Stop("NOT_FOUND"); }
        if (state.expiresAt().isAfter(c.expiresAt)) c.expiresAt = state.expiresAt();
        return new RedisLease(c, id, hash, expectedRevision, state, token, ticket);
    }
    private void release(Coordination c, String id, String token) {
        if (token.equals(c.lease)) c.lease = null;
        try { eval(Script.RELEASE, List.of(key("l", id)), List.of(token)); }
        catch (ConversationStoreUnavailable unavailable) { log.warn("agent_conversation_store outcome=LEASE_RELEASE_FAILED"); }
    }

    private final class RedisLease implements Lease {
        private final Coordination c;
        private final String id, ownerHash, token;
        private final long expectedRevision;
        private final ConversationState state;
        private final MessageIngress ticket;
        private boolean closed, committed;
        RedisLease(Coordination c, String id, String ownerHash, long expectedRevision, ConversationState state, String token, MessageIngress ticket) {
            this.c = c; this.id = id; this.ownerHash = ownerHash; this.expectedRevision = expectedRevision; this.state = state; this.token = token; this.ticket = ticket;
        }
        @Override public ConversationState state() { return state; }
        @Override public void commit(ConversationState next) { commit(next, () -> false); }
        @Override public void commit(ConversationState next, BooleanSupplier cancelled) {
            synchronized (c) {
                // Linearization point: supersession (same monitor) and the Redis write cannot interleave.
                if (cancelled.getAsBoolean() || ticket != null && ticket.superseded()) {
                    if (ticket != null) ticket.event("COMMIT_REJECTED_CANCELLED");
                    throw new TurnBudget.Stop("CANCELLED");
                }
                if (closed || committed || !token.equals(c.lease) || !ConversationCommitRules.admissible(id, expectedRevision, next))
                    throw new TurnBudget.Stop("REVISION_CONFLICT");
                Instant now = clock.instant();
                // An ordered message turn never resurrects a conversation whose TTL elapsed during execution.
                if (ticket != null && !now.isBefore(state.expiresAt())) { ticket.event("COMMIT_REJECTED_EXPIRED"); throw new TurnBudget.Stop("EXPIRED"); }
                // The owner is carried from admission, never from the next state or the caller.
                var stored = ConversationCommitRules.committed(id, next, now, ttl);
                long nowMs = now.toEpochMilli(), expiresMs = stored.expiresAt().toEpochMilli();
                var reply = eval(Script.COMMIT, leaseKeys(id, ownerHash), List.of(token, Long.toString(expectedRevision), storable(ownerHash, stored),
                        Long.toString(Math.max(1, expiresMs - nowMs)), Long.toString(expiresMs), id, setTtl(), ownerHash));
                switch (reply.getFirst()) {
                    case "OK" -> { }
                    // Lost or foreign lease, changed revision, missing or foreign state: never overwritten.
                    case "LEASE_LOST", "REVISION_CONFLICT", "NOT_FOUND" -> throw new TurnBudget.Stop("REVISION_CONFLICT");
                    case "CORRUPT" -> { corrupt("HEADER"); throw new TurnBudget.Stop("REVISION_CONFLICT"); }
                    default -> throw new ConversationStoreUnavailable("UNEXPECTED_REPLY");
                }
                committed = true;
                c.expiresAt = stored.expiresAt();
                if (ticket != null) ticket.markCommitted();
            }
        }
        @Override public void close() {
            synchronized (c) {
                if (closed) return;
                closed = true;
                if (token.equals(c.lease)) {
                    // A committed lease was already deleted by the commit script.
                    if (committed) c.lease = null; else release(c, id, token);
                }
                if (ticket != null) { if (c.active == ticket) c.active = null; ticket.event("LEASE_RELEASED"); }
                c.notifyAll(); // wake a bounded pending message waiting for this lease
                retireIfIdle(id, c);
            }
        }
    }

    // ------------------------------------------------------------------ ordering coordination
    private <T> T withCoordination(String id, Function<Coordination, T> body) {
        while (true) {
            var c = ingress.computeIfAbsent(id, k -> new Coordination());
            synchronized (c) {
                if (c.retired) continue;
                try { return body.apply(c); }
                finally { retireIfIdle(id, c); }
            }
        }
    }
    /** Under c's monitor. Coordination never outlives its conversation: no ticket, no lease, and nothing ordered or expired. */
    private void retireIfIdle(String id, Coordination c) {
        if (!c.retired && c.idle() && (c.generation == 0 || !clock.instant().isBefore(c.expiresAt))) {
            c.retired = true; ingress.remove(id, c);
        }
    }
    /** Never called while holding a coordination monitor (one monitor at a time). */
    private void prune() {
        for (var e : ingress.entrySet()) synchronized (e.getValue()) { retireIfIdle(e.getKey(), e.getValue()); }
    }
    /** Package-private diagnostics for tests/evidence only (never exposed over HTTP), as in memory. */
    long ingressGeneration(String id) { var c = ingress.get(id); if (c == null) return 0; synchronized (c) { return c.generation; } }
    boolean messagePending(String id) { var c = ingress.get(id); if (c == null) return false; synchronized (c) { return c.pending != null; } }
    int coordinationEntries() { prune(); return ingress.size(); }

    // ------------------------------------------------------------------ support
    private String setTtl() { return Long.toString(ttl.toMillis() + leaseTtl.toMillis()); }
    /** Masked message text, bounded size; never truncated. */
    private String storable(String ownerHash, ConversationState state) {
        var messages = state.recentMessages().stream().map(m -> new ConversationState.Message(m.user(), PiiRedactor.redact(m.text()), m.withheld())).toList();
        var redacted = new ConversationState(state.conversationId(), state.revision(), state.totalMessages(), messages, state.criteria(),
                state.evidence(), state.lastActivity(), state.expiresAt(), state.selection(), state.resultSet(), state.confirmationEvents(),
                state.lastConfirmationAt(), state.pendingClarification(), state.personal(), state.itinerary());
        String value;
        try { value = ConversationStateCodec.encode(ownerHash, redacted); }
        catch (IllegalArgumentException unsupported) { throw new TurnBudget.Stop("STATE_NOT_STORABLE"); }
        if (value.getBytes(StandardCharsets.UTF_8).length > MAX_STATE_BYTES) throw new TurnBudget.Stop("STATE_TOO_LARGE");
        return value;
    }
    private List<String> eval(Script script, List<String> keys, List<String> args) {
        for (String k : keys) if (!k.startsWith(KEY_PREFIX)) throw new IllegalStateException("Key outside the agent conversation namespace");
        List<String> reply;
        try { reply = redis.eval(script, keys, args); }
        catch (RuntimeException failure) {
            // Category only: never the key, ID, owner, state or driver message.
            log.warn("agent_conversation_store outcome=DEPENDENCY_UNAVAILABLE operation={} category={}", script, failure.getClass().getSimpleName());
            throw new ConversationStoreUnavailable("REDIS_UNAVAILABLE");
        }
        if (reply == null || reply.isEmpty() || reply.stream().anyMatch(Objects::isNull)) throw new ConversationStoreUnavailable("UNEXPECTED_REPLY");
        return reply;
    }
    private static void corrupt(String code) { log.warn("agent_conversation_store outcome=STATE_UNREADABLE code={}", code); }
    @Override public String toString() { return "RedisConversationStore[singleInstance=true]"; }
}
