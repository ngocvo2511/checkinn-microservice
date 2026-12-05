package com.example.orderservice.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TokenRevocationServiceTest {

    private static final String SECRET = "test-only-secret-key-with-at-least-32-bytes!!";
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final TokenRevocationService service = new TokenRevocationService(redis);
    private final UUID user = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(redis.opsForValue()).thenReturn(values);
        when(redis.hasKey(anyString())).thenReturn(false);
    }

    private static String token(String subject, Object generation) throws Exception {
        var claims = new JWTClaimsSet.Builder().subject(subject).claim("role", "CUSTOMER");
        if (generation != null) claims.claim("sessionGeneration", generation);
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims.build());
        jwt.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));
        return jwt.serialize();
    }

    @Test
    void tokenOfTheCurrentGenerationIsValid() throws Exception {
        String generation = UUID.randomUUID().toString();
        when(values.get("auth:session-generation:" + user)).thenReturn(generation);
        assertThat(service.isRevoked(token(user.toString(), generation))).isFalse();
    }

    @Test
    void tokenOfAnOlderGenerationIsRevoked() throws Exception {
        when(values.get("auth:session-generation:" + user)).thenReturn(UUID.randomUUID().toString());
        assertThat(service.isRevoked(token(user.toString(), UUID.randomUUID().toString()))).isTrue();
        assertThat(service.isRevoked(token(user.toString(), null))).isTrue();
    }

    @Test
    void legacyTokenStaysValidUntilTheFirstRotation() throws Exception {
        when(values.get("auth:session-generation:" + user)).thenReturn(null);
        assertThat(service.isRevoked(token(user.toString(), null))).isFalse();
    }

    @Test
    void individuallyRevokedAndMalformedTokensAreRevoked() throws Exception {
        when(redis.hasKey(anyString())).thenReturn(true);
        assertThat(service.isRevoked(token(user.toString(), null))).isTrue();
        assertThat(service.isRevoked("not-a-jwt")).isTrue();
        assertThat(service.isRevoked(token(user.toString(), 42))).isTrue();
    }

    @Test
    void serviceTokensSkipTheGenerationCheck() throws Exception {
        assertThat(service.isRevoked(token("order-service", null))).isFalse();
    }

    @Test
    void storeOutageNeverFailsOpenForUsers() throws Exception {
        when(values.get(anyString())).thenThrow(new RedisConnectionFailureException("down"));
        assertThatThrownBy(() -> service.isRevoked(token(user.toString(), UUID.randomUUID().toString())))
                .isInstanceOf(IllegalStateException.class);
    }
}
