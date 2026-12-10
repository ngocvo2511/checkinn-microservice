package com.example.tourservice.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TourServiceTokenProviderTest {

    private static final String SECRET = "test-only-secret-key-with-at-least-32-bytes!!";

    @Test
    void mintsAFiveMinuteServiceTokenForUserService() {
        String header = new TourServiceTokenProvider(SECRET, Clock.systemUTC()).authorization();
        assertThat(header).startsWith("Bearer ");
        Jwt jwt = NimbusJwtDecoder.withSecretKey(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256")).build()
                .decode(header.substring(7));
        assertThat(jwt.getSubject()).isEqualTo("tour-service");
        assertThat(jwt.getClaimAsString("role")).isEqualTo("TOUR_SERVICE");
        assertThat(jwt.getAudience()).containsExactly("user-service");
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofMinutes(5));
        assertThat(Actor.optional(jwt)).isNull();
    }

    @Test
    void refusesABlankSecret() {
        assertThatThrownBy(() -> new TourServiceTokenProvider(" ", Clock.systemUTC())).isInstanceOf(IllegalStateException.class);
    }
}
