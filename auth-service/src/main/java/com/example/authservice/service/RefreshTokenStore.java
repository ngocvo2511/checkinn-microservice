package com.example.authservice.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Refresh tokens live only in Redis, keyed by the SHA-256 of their value. Neither the value nor its hash
 * may be logged.
 */
@Service
public class RefreshTokenStore {

    public enum Status { VALID, ROTATED, GRACE, REUSED, INVALID }

    public record Session(UUID userId, String familyId, String sessionGeneration,
                          Instant familyStartedAt, Instant expiresAt) {
    }

    public record IssuedToken(String value, String familyId, Instant expiresAt) {
    }

    /**
     * For ROTATED and GRACE, {@code refreshToken}/{@code accessToken} are the pair the caller must return;
     * for VALID only {@code session} is set; REUSED means the family has already been revoked.
     */
    public record Outcome(Status status, Session session, String refreshToken, String accessToken,
                          Instant refreshExpiresAt) {
        static Outcome invalid() {
            return new Outcome(Status.INVALID, null, null, null, null);
        }
    }

    static final String RECORD_PREFIX = "auth:refresh:";
    static final String FAMILY_PREFIX = "auth:refresh-family:";
    static final String GRACE_PREFIX = "auth:refresh-grace:";

    private static final Pattern TOKEN_SHAPE = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final String GRACE_KEY_LABEL = "checkinn/auth/refresh-grace/v1";
    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;

    private static final DefaultRedisScript<Long> ISSUE = new DefaultRedisScript<>("""
            redis.call('HSET', KEYS[2], 'userId', ARGV[1], 'currentHash', ARGV[3], 'startedAt', ARGV[4], 'expiresAt', ARGV[6])
            redis.call('PEXPIRE', KEYS[2], ARGV[8])
            redis.call('HSET', KEYS[1], 'userId', ARGV[1], 'familyId', ARGV[2], 'generation', ARGV[5],
              'familyStartedAt', ARGV[4], 'expiresAt', ARGV[7])
            redis.call('PEXPIRE', KEYS[1], ARGV[9])
            return 1
            """, Long.class);

    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> REFRESH = refreshScript();

    private final StringRedisTemplate redis;
    private final SecretKeySpec graceKey;
    private final Duration idleTtl;
    private final Duration maxTtl;
    private final Duration grace;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public RefreshTokenStore(StringRedisTemplate redis,
                             @Value("${jwt.secret}") String secret,
                             @Value("${app.refresh.idle-ttl:P7D}") Duration idleTtl,
                             @Value("${app.refresh.max-ttl:P30D}") Duration maxTtl,
                             @Value("${app.refresh.grace:PT30S}") Duration grace) {
        this(redis, secret, idleTtl, maxTtl, grace, Clock.systemUTC());
    }

    RefreshTokenStore(StringRedisTemplate redis, String secret, Duration idleTtl, Duration maxTtl,
                      Duration grace, Clock clock) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("jwt.secret is missing or blank");
        }
        requirePositive(idleTtl, "app.refresh.idle-ttl");
        requirePositive(maxTtl, "app.refresh.max-ttl");
        requirePositive(grace, "app.refresh.grace");
        this.redis = redis;
        this.graceKey = new SecretKeySpec(deriveGraceKey(secret), "AES");
        this.idleTtl = idleTtl;
        this.maxTtl = maxTtl;
        this.grace = grace;
        this.clock = clock;
    }

    public IssuedToken issue(UUID userId, String sessionGeneration) {
        String value = newTokenValue();
        String familyId = UUID.randomUUID().toString();
        long now = clock.millis();
        long familyEnd = now + maxTtl.toMillis();
        long expiresAt = Math.min(now + idleTtl.toMillis(), familyEnd);
        try {
            redis.execute(ISSUE, List.of(RECORD_PREFIX + sha256(value), FAMILY_PREFIX + familyId),
                    userId.toString(), familyId, sha256(value), Long.toString(now),
                    sessionGeneration == null ? "" : sessionGeneration,
                    Long.toString(familyEnd), Long.toString(expiresAt),
                    Long.toString(familyEnd - now), Long.toString(expiresAt - now));
        } catch (RuntimeException error) {
            throw new SessionStoreUnavailableException();
        }
        return new IssuedToken(value, familyId, Instant.ofEpochMilli(expiresAt));
    }

    /**
     * Validates the token and its family without rotating, so the caller can check the account first.
     * A replay of a rotated token outside the grace window revokes the family here.
     */
    public Outcome inspect(String token) {
        if (!wellFormed(token)) return Outcome.invalid();
        String hash = sha256(token);
        return toOutcome(run(hash, "inspect"), hash);
    }

    /**
     * Atomically rotates {@code token}. When another request has just rotated it, the pair from that
     * rotation is returned instead of {@code accessToken}.
     */
    public Outcome rotate(String token, String accessToken) {
        if (!wellFormed(token)) return Outcome.invalid();
        String hash = sha256(token);
        String successor = newTokenValue();
        String payload = encrypt(successor + " " + accessToken, hash);
        List<String> reply = run(hash, "rotate", sha256(successor), Long.toString(idleTtl.toMillis()),
                Long.toString(maxTtl.toMillis()), payload);
        if (!reply.isEmpty() && Status.ROTATED.name().equals(reply.get(0))) {
            return new Outcome(Status.ROTATED, session(reply), successor, accessToken, epoch(reply.get(6)));
        }
        return toOutcome(reply, hash);
    }

    public void revokeFamily(String familyId) {
        try {
            redis.delete(FAMILY_PREFIX + familyId);
        } catch (RuntimeException error) {
            throw new SessionStoreUnavailableException();
        }
    }

    @SuppressWarnings("unchecked")
    private List<String> run(String hash, String mode, String... rotateArgs) {
        String[] args = new String[5 + rotateArgs.length];
        args[0] = mode;
        args[1] = RECORD_PREFIX;
        args[2] = FAMILY_PREFIX;
        args[3] = Long.toString(clock.millis());
        args[4] = Long.toString(grace.toMillis());
        System.arraycopy(rotateArgs, 0, args, 5, rotateArgs.length);
        List<String> reply;
        try {
            reply = redis.execute(REFRESH, List.of(RECORD_PREFIX + hash, GRACE_PREFIX + hash), (Object[]) args);
        } catch (RuntimeException error) {
            throw new SessionStoreUnavailableException();
        }
        if (reply == null) throw new SessionStoreUnavailableException();
        return reply;
    }

    private Outcome toOutcome(List<String> reply, String hash) {
        if (reply.isEmpty()) return Outcome.invalid();
        Status status = Status.valueOf(reply.get(0));
        return switch (status) {
            case VALID, REUSED -> new Outcome(status, session(reply), null, null, null);
            case GRACE -> {
                String[] pair = decrypt(reply.get(6), hash).split(" ", 2);
                yield new Outcome(Status.GRACE, session(reply), pair[0], pair[1], epoch(reply.get(7)));
            }
            default -> Outcome.invalid();
        };
    }

    private static Session session(List<String> reply) {
        String generation = reply.get(3);
        return new Session(UUID.fromString(reply.get(1)), reply.get(2), generation.isEmpty() ? null : generation,
                epoch(reply.get(4)), epoch(reply.get(5)));
    }

    private static Instant epoch(String millis) {
        return Instant.ofEpochMilli(Long.parseLong(millis));
    }

    private String newTokenValue() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static boolean wellFormed(String token) {
        return token != null && TOKEN_SHAPE.matcher(token).matches();
    }

    private String encrypt(String plain, String boundHash) {
        try {
            byte[] iv = new byte[GCM_IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, graceKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(boundHash.getBytes(StandardCharsets.US_ASCII));
            byte[] sealed = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(ByteBuffer.allocate(iv.length + sealed.length).put(iv).put(sealed).array());
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("Refresh grace encryption failed", error);
        }
    }

    private String decrypt(String payload, String boundHash) {
        try {
            byte[] raw = Base64.getUrlDecoder().decode(payload);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, graceKey, new GCMParameterSpec(GCM_TAG_BITS, raw, 0, GCM_IV_BYTES));
            cipher.updateAAD(boundHash.getBytes(StandardCharsets.US_ASCII));
            return new String(cipher.doFinal(raw, GCM_IV_BYTES, raw.length - GCM_IV_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException error) {
            throw new IllegalStateException("Refresh grace decryption failed", error);
        }
    }

    private static byte[] deriveGraceKey(String secret) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(GRACE_KEY_LABEL.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            return digest.digest(secret.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is not available", error);
        }
    }

    static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is not available", error);
        }
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalStateException(name + " must be positive");
        }
    }

    @SuppressWarnings("rawtypes")
    private static DefaultRedisScript<List> refreshScript() {
        DefaultRedisScript<List> script = new DefaultRedisScript<>();
        script.setScriptSource(new ResourceScriptSource(new ClassPathResource("redis/refresh-token.lua")));
        script.setResultType(List.class);
        return script;
    }
}
