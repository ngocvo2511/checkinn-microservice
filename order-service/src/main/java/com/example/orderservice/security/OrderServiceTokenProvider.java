package com.example.orderservice.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Issues the ORDER_SERVICE service JWT. Each token names exactly one callee as audience, so a token captured by one
 * provider cannot be replayed against another. Verifiers reject lifetimes above five minutes.
 */
@Component
public class OrderServiceTokenProvider {

    public static final String SUBJECT = "order-service";
    public static final String ROLE = "ORDER_SERVICE";
    static final Duration LIFETIME = Duration.ofMinutes(5);
    static final Duration RENEW_BEFORE_EXPIRY = Duration.ofSeconds(60);

    private record Issued(String bearer, Instant expiresAt) {}

    private final JwtEncoder encoder;
    private final Clock clock;
    private final ConcurrentMap<String, Issued> cache = new ConcurrentHashMap<>();

    public OrderServiceTokenProvider(@Value("${jwt.secret}") String secret, Clock clock) {
        if (secret == null || secret.isBlank()) throw new IllegalStateException("jwt.secret is missing or blank");
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(secret.getBytes(StandardCharsets.UTF_8)));
        this.clock = clock;
    }

    /** {@code Authorization} header value for a call to the service registered as {@code audience}. */
    public String tokenFor(String audience) {
        if (audience == null || audience.isBlank()) throw new IllegalArgumentException("audience is required");
        Instant now = clock.instant();
        return cache.compute(audience, (key, current) ->
                current != null && now.isBefore(current.expiresAt().minus(RENEW_BEFORE_EXPIRY)) ? current : issue(key, now)
        ).bearer();
    }

    private Issued issue(String audience, Instant now) {
        // JWT timestamps have second precision; truncating keeps exp - iat exactly at the five-minute limit.
        Instant issuedAt = now.truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = issuedAt.plus(LIFETIME);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(SUBJECT)
                .claim("role", ROLE)
                .audience(List.of(audience))
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .id(UUID.randomUUID().toString())
                .build();
        String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        return new Issued("Bearer " + token, expiresAt);
    }
}
