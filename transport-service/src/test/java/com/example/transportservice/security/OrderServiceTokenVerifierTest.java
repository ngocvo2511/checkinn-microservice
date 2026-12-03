package com.example.transportservice.security;

import com.example.transportservice.security.OrderServiceTokenVerifier.Result;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class OrderServiceTokenVerifierTest {

    private static final String SECRET = "unit-only-transport-signing-key-not-production-0123456789";
    private final OrderServiceTokenVerifier verifier = new OrderServiceTokenVerifier(SECRET, "transport-service", Clock.systemUTC());

    private static String token(String secret, String subject, String role, List<String> audience, Duration lifetime) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder().subject(subject).claim("role", role).issuedAt(now).expiresAt(now.plus(lifetime));
        if (audience != null) claims.audience(audience);
        var encoder = new NimbusJwtEncoder(new ImmutableSecret<>(secret.getBytes(StandardCharsets.UTF_8)));
        return "Bearer " + encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims.build())).getTokenValue();
    }

    @Test
    void acceptsOnlyOrderServiceForThisAudience() {
        assertThat(verifier.verify(token(SECRET, "order-service", "ORDER_SERVICE", List.of("transport-service"), Duration.ofMinutes(5))))
                .isEqualTo(Result.ACCEPTED);
    }

    @Test
    void userAndOtherServiceTokensAreForbidden() {
        assertThat(verifier.verify(token(SECRET, UUID.randomUUID().toString(), "CUSTOMER", List.of("transport-service"), Duration.ofMinutes(5))))
                .isEqualTo(Result.FORBIDDEN);
        assertThat(verifier.verify(token(SECRET, "revenue-service", "REVENUE_SERVICE", List.of("transport-service"), Duration.ofMinutes(5))))
                .isEqualTo(Result.FORBIDDEN);
        assertThat(verifier.verify(token(SECRET, "order-service", "ORDER_SERVICE", List.of("tour-service"), Duration.ofMinutes(5))))
                .isEqualTo(Result.FORBIDDEN);
        assertThat(verifier.verify(token(SECRET, "order-service", "ORDER_SERVICE", null, Duration.ofMinutes(5))))
                .isEqualTo(Result.FORBIDDEN);
    }

    @Test
    void forgedMissingOrLongLivedTokensAreUnauthenticated() {
        assertThat(verifier.verify(null)).isEqualTo(Result.UNAUTHENTICATED);
        assertThat(verifier.verify("Bearer not-a-token")).isEqualTo(Result.UNAUTHENTICATED);
        assertThat(verifier.verify(token("another-secret-that-is-long-enough-0123456789abcdef", "order-service", "ORDER_SERVICE",
                List.of("transport-service"), Duration.ofMinutes(5)))).isEqualTo(Result.UNAUTHENTICATED);
        assertThat(verifier.verify(token(SECRET, "order-service", "ORDER_SERVICE", List.of("transport-service"), Duration.ofHours(1))))
                .isEqualTo(Result.UNAUTHENTICATED);
    }
}
