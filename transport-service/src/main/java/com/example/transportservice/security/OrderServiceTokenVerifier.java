package com.example.transportservice.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Leg provider calls are accepted only from order-service. The audience pins the token to this provider,
 * so a token minted for another provider cannot be replayed here.
 */
@Component
public class OrderServiceTokenVerifier {

    public static final String SUBJECT = "order-service";
    public static final String ROLE = "ORDER_SERVICE";
    private static final Duration MAX_LIFETIME = Duration.ofMinutes(5);
    private static final Duration SKEW = Duration.ofSeconds(30);

    public enum Result { ACCEPTED, UNAUTHENTICATED, FORBIDDEN }

    private final JwtDecoder decoder;
    private final String audience;
    private final Clock clock;

    public OrderServiceTokenVerifier(@Value("${jwt.secret}") String secret,
                                     @Value("${spring.application.name}") String audience, Clock clock) {
        if (secret == null || secret.isBlank()) throw new IllegalStateException("jwt.secret is missing or blank");
        this.decoder = NimbusJwtDecoder.withSecretKey(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256")).build();
        this.audience = audience;
        this.clock = clock;
    }

    public Result verify(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) return Result.UNAUTHENTICATED;
        Jwt jwt;
        try {
            jwt = decoder.decode(authorizationHeader.substring(7));
        } catch (JwtException invalid) {
            return Result.UNAUTHENTICATED;
        }
        Instant issued = jwt.getIssuedAt(), expires = jwt.getExpiresAt();
        if (issued == null || expires == null) return Result.UNAUTHENTICATED;
        if (Duration.between(issued, expires).compareTo(MAX_LIFETIME) > 0
                || issued.isAfter(Instant.now(clock).plus(SKEW))) return Result.UNAUTHENTICATED;
        boolean identity = SUBJECT.equals(jwt.getSubject()) && ROLE.equals(jwt.getClaimAsString("role"))
                && jwt.getAudience() != null && jwt.getAudience().contains(audience);
        return identity ? Result.ACCEPTED : Result.FORBIDDEN;
    }
}
