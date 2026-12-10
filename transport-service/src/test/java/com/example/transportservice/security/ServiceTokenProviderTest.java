package com.example.transportservice.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class ServiceTokenProviderTest {
    @Test
    void tokenHasTransportServiceIdentityUserServiceAudienceAndFiveMinuteLifetime() {
        String secret = "synthetic-unit-test-key-never-a-production-credential-00000000";
        String bearer = new ServiceTokenProvider(secret).authorization();
        var jwt = NimbusJwtDecoder.withSecretKey(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256")).build()
                .decode(bearer.substring(7));
        assertThat(jwt.getSubject()).isEqualTo("transport-service");
        assertThat(jwt.getClaimAsString("role")).isEqualTo("TRANSPORT_SERVICE");
        assertThat(jwt.getAudience()).containsExactly("user-service");
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofMinutes(5));
    }
}
