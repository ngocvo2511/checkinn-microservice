package com.example.tourservice.security;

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
import java.util.List;

/** Short-lived identity for calls to user-service; the audience stops the token being replayed elsewhere. */
@Component
public class TourServiceTokenProvider {

    public static final String SUBJECT = "tour-service";
    public static final String ROLE = "TOUR_SERVICE";
    public static final String AUDIENCE = "user-service";
    private static final Duration LIFETIME = Duration.ofMinutes(5);

    private final JwtEncoder encoder;
    private final Clock clock;

    public TourServiceTokenProvider(@Value("${jwt.secret}") String secret, Clock clock) {
        if (secret == null || secret.isBlank()) throw new IllegalStateException("jwt.secret is missing or blank");
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(secret.getBytes(StandardCharsets.UTF_8)));
        this.clock = clock;
    }

    public String authorization() {
        Instant now = Instant.now(clock);
        return "Bearer " + encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder().subject(SUBJECT).claim("role", ROLE).audience(List.of(AUDIENCE))
                        .issuedAt(now).expiresAt(now.plus(LIFETIME)).build())).getTokenValue();
    }
}
