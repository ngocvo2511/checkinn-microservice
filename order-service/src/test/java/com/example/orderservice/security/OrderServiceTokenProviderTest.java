package com.example.orderservice.security;

import com.example.orderservice.support.MutableClock;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderServiceTokenProviderTest {

    private static final String SECRET = "unit-only-order-signing-key-not-production-0123456789";
    private final MutableClock clock = new MutableClock(Instant.parse("2027-01-10T01:00:00.750Z"));
    private final OrderServiceTokenProvider provider = new OrderServiceTokenProvider(SECRET, clock);

    /**
     * The acceptance rules of transport-service/tour-service OrderServiceTokenVerifier, applied to what we issue:
     * HS256 with the shared secret, iat and exp present, lifetime at most five minutes, iat not in the future,
     * sub order-service, role ORDER_SERVICE, aud containing the callee.
     */
    private static boolean providerAccepts(String header, String audience, Instant verifierNow) {
        if (header == null || !header.startsWith("Bearer ")) return false;
        JwtDecoder decoder = NimbusJwtDecoder.withSecretKey(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256")).build();
        Jwt jwt;
        try {
            jwt = decoder.decode(header.substring(7));
        } catch (JwtException invalid) {
            return false;
        }
        Instant issued = jwt.getIssuedAt(), expires = jwt.getExpiresAt();
        if (issued == null || expires == null) return false;
        if (Duration.between(issued, expires).compareTo(Duration.ofMinutes(5)) > 0
                || issued.isAfter(verifierNow.plus(Duration.ofSeconds(30)))) return false;
        return "order-service".equals(jwt.getSubject()) && "ORDER_SERVICE".equals(jwt.getClaimAsString("role"))
                && jwt.getAudience() != null && jwt.getAudience().contains(audience);
    }

    private static Jwt decode(String header) {
        return NimbusJwtDecoder.withSecretKey(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"))
                .build().decode(header.substring(7));
    }

    @Test
    void tokenIsAcceptedByTheProviderVerifierForItsAudienceOnly() {
        OrderServiceTokenProvider live = new OrderServiceTokenProvider(SECRET, Clock.systemUTC());
        String transport = live.tokenFor("transport-service");
        assertThat(providerAccepts(transport, "transport-service", Instant.now())).isTrue();
        assertThat(providerAccepts(transport, "tour-service", Instant.now())).isFalse();
        assertThat(providerAccepts(live.tokenFor("booking-service"), "booking-service", Instant.now())).isTrue();
        assertThat(providerAccepts(live.tokenFor("user-service"), "user-service", Instant.now())).isTrue();
    }

    @Test
    void claimsNameOrderServiceWithOneAudienceAndAFiveMinuteLifetime() {
        Jwt jwt = decode(provider.tokenFor("tour-service"));
        assertThat(jwt.getSubject()).isEqualTo("order-service");
        assertThat(jwt.getClaimAsString("role")).isEqualTo("ORDER_SERVICE");
        assertThat(jwt.getAudience()).containsExactly("tour-service");
        assertThat(jwt.getIssuedAt()).isEqualTo(Instant.parse("2027-01-10T01:00:00Z"));
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofMinutes(5));
        assertThat(jwt.getId()).isNotBlank();
    }

    @Test
    void tokensAreCachedPerAudienceUntilAMinuteBeforeExpiry() {
        String first = provider.tokenFor("transport-service");
        String other = provider.tokenFor("tour-service");
        assertThat(other).isNotEqualTo(first);

        clock.advance(Duration.ofMinutes(3).plusSeconds(58));
        assertThat(provider.tokenFor("transport-service")).isEqualTo(first);

        clock.advance(Duration.ofSeconds(2));
        String renewed = provider.tokenFor("transport-service");
        assertThat(renewed).isNotEqualTo(first);
        assertThat(decode(renewed).getId()).isNotEqualTo(decode(first).getId());
    }

    @Test
    void everyIssuedTokenHasAUniqueId() {
        Set<String> ids = new HashSet<>();
        for (String audience : List.of("a", "b", "c", "d")) {
            ids.add(decode(new OrderServiceTokenProvider(SECRET, Clock.systemUTC()).tokenFor(audience)).getId());
        }
        assertThat(ids).hasSize(4);
    }

    @Test
    void rejectsMissingSecretAndAudience() {
        assertThatThrownBy(() -> new OrderServiceTokenProvider(" ", clock)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> provider.tokenFor("")).isInstanceOf(IllegalArgumentException.class);
    }
}
