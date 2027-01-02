package com.example.bookingservice.admission;

import java.time.Duration;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

@Component
public class RedisAdmissionLockStore implements AdmissionLockStore {
    private static final RedisScript<Long> RELEASE = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end", Long.class);

    private static final RedisScript<Long> ACQUIRE_UNLESS_MARKED = new DefaultRedisScript<>(
            "if redis.call('exists', KEYS[2]) == 1 then return 2 end "
                    + "if redis.call('set', KEYS[1], ARGV[1], 'NX', 'PX', ARGV[2]) then return 1 else return 0 end", Long.class);

    private final StringRedisTemplate redis;

    public RedisAdmissionLockStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public boolean tryAcquire(String key, String token, Duration lease) {
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, token, lease));
    }

    @Override
    public Attempt tryAcquireUnlessMarked(String key, String mark, String token, Duration lease) {
        Long result = redis.execute(ACQUIRE_UNLESS_MARKED, List.of(key, mark), token, Long.toString(lease.toMillis()));
        if (result == null) return Attempt.TAKEN;
        return result == 2 ? Attempt.MARKED : result == 1 ? Attempt.ACQUIRED : Attempt.TAKEN;
    }

    @Override
    public void release(String key, String token) {
        redis.execute(RELEASE, List.of(key), token);
    }

    @Override
    public void mark(String key, Duration ttl) {
        redis.opsForValue().set(key, "1", ttl);
    }
}
