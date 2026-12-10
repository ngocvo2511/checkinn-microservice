package com.example.transportservice.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.time.Instant;
import java.util.List;

/** Short-lived service identity presented to user-service. */
@Component
public class ServiceTokenProvider {
    static final String SUBJECT = "transport-service";
    static final String ROLE = "TRANSPORT_SERVICE";
    static final String AUDIENCE = "user-service";

    private final JwtEncoder encoder;
    private final Clock clock;

    @Autowired
    public ServiceTokenProvider(@Value("${jwt.secret}") String secret) {
        this(secret, Clock.systemUTC());
    }

    ServiceTokenProvider(String secret, Clock clock) {
        if (secret == null || secret.isBlank()) throw new IllegalStateException("JWT secret required");
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(secret.getBytes(StandardCharsets.UTF_8)));
        this.clock = clock;
    }

    public String authorization() {
        Instant now = clock.instant();
        return "Bearer " + encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder().subject(SUBJECT).claim("role", ROLE).audience(List.of(AUDIENCE))
                        .issuedAt(now).expiresAt(now.plusSeconds(300)).build())).getTokenValue();
    }
}
