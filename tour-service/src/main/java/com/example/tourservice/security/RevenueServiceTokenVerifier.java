package com.example.tourservice.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;

/** Sales report facts are readable only by revenue-service, authenticated with a short-lived service token. */
public class RevenueServiceTokenVerifier {

    public static final String SUBJECT = "revenue-service";
    public static final String ROLE = "REVENUE_SERVICE";
    private static final Duration MAX_LIFETIME = Duration.ofMinutes(5);
    private static final Duration SKEW = Duration.ofSeconds(30);

    public enum Result { ACCEPTED, UNAUTHENTICATED, FORBIDDEN }

    private final JwtDecoder decoder;

    public RevenueServiceTokenVerifier(@Value("${jwt.secret}") String secret) {
        if (secret == null || secret.isBlank()) throw new IllegalStateException("jwt.secret is missing or blank");
        this.decoder = NimbusJwtDecoder.withSecretKey(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256")).build();
    }

    public Result verify(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) return Result.UNAUTHENTICATED;
        Jwt jwt;
        try {
            jwt = decoder.decode(authorizationHeader.substring(7));
        } catch (JwtException invalid) {
            return Result.UNAUTHENTICATED;
        }
        boolean identity = SUBJECT.equals(jwt.getSubject()) && ROLE.equals(jwt.getClaimAsString("role"));
        if (!identity) return Result.FORBIDDEN;
        Instant issued = jwt.getIssuedAt(), expires = jwt.getExpiresAt();
        if (issued == null || expires == null) return Result.UNAUTHENTICATED;
        if (Duration.between(issued, expires).compareTo(MAX_LIFETIME) > 0
                || issued.isAfter(Instant.now().plus(SKEW))) return Result.UNAUTHENTICATED;
        return Result.ACCEPTED;
    }
}
