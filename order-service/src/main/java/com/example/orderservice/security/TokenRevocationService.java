package com.example.orderservice.security;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/**
 * A user token is revoked when it was revoked individually or when its sessionGeneration no longer matches the
 * account's current generation (logout everywhere, password reset). Same Redis keys as auth-service and
 * booking-service.
 */
@Service
@RequiredArgsConstructor
public class TokenRevocationService {

    private final StringRedisTemplate redisTemplate;

    @Value("${app.token-revocation.key-prefix:auth:revoked-token:}")
    private String keyPrefix = "auth:revoked-token:";

    @Value("${app.token-revocation.user-generation-prefix:auth:session-generation:}")
    private String userGenerationPrefix = "auth:session-generation:";

    @Value("${app.token-revocation.fail-open:false}")
    private boolean failOpen;

    /** @throws IllegalStateException when the session store cannot be read for a user token */
    public boolean isRevoked(String token) {
        SessionClaims.Token metadata = SessionClaims.read(token);
        if (!metadata.valid()) return true;
        try {
            if (Boolean.TRUE.equals(redisTemplate.hasKey(keyPrefix + sha256(token)))) return true;
            if (metadata.user() == null) return false;
            return !currentUserGeneration(metadata.user().id()).equals(metadata.user().generation());
        } catch (RuntimeException unavailable) {
            // Never fail open for a user session, including after an account-wide reset.
            if (failOpen && metadata.user() == null) return false;
            throw new IllegalStateException("Token revocation storage is unavailable", unavailable);
        }
    }

    private String currentUserGeneration(UUID userId) {
        String value = redisTemplate.opsForValue().get(userGenerationPrefix + userId);
        if (value == null) return ""; // Accounts that never rotated keep their legacy, generation-less sessions.
        UUID.fromString(value);
        return value;
    }

    private static String sha256(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
