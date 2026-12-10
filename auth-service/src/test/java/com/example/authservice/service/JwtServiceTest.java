package com.example.authservice.service;

import com.checkinn.user.grpc.UserResponse;
import com.example.authservice.dto.LoginRequestDto;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class JwtServiceTest {
    private static final String SECRET = "unit-only-access-ttl-signing-key-not-production-0123456789012345";

    private JwtService signer(Duration ttl) {
        var jwt = new JwtService();
        ReflectionTestUtils.setField(jwt, "secret", SECRET);
        if (ttl != null) ReflectionTestUtils.setField(jwt, "accessTtl", ttl);
        jwt.init();
        return jwt;
    }

    private long lifetimeSeconds(JwtService jwt) {
        var claims = jwt.parseToken(jwt.generateToken(UUID.randomUUID(), "CUSTOMER", UUID.randomUUID().toString())).getBody();
        return (claims.getExpiration().getTime() - claims.getIssuedAt().getTime()) / 1000;
    }

    @Test void accessTokensLastFifteenMinutesByDefault() {
        var jwt = signer(null);
        assertThat(jwt.getAccessTtlSeconds()).isEqualTo(900);
        assertThat(lifetimeSeconds(jwt)).isBetween(899L, 901L);
    }

    @Test void rollbackLifetimeOfOneDayIsHonoured() {
        var jwt = signer(Duration.parse("PT24H"));
        assertThat(jwt.getAccessTtlSeconds()).isEqualTo(86_400);
        assertThat(lifetimeSeconds(jwt)).isBetween(86_399L, 86_401L);
    }

    @Test void nonPositiveLifetimeIsRejectedAtStartup() {
        assertThatThrownBy(() -> signer(Duration.ZERO)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> signer(Duration.ofMinutes(-1))).isInstanceOf(IllegalStateException.class);
    }

    @Test void loginResponseReportsTheAccessLifetimeInSeconds() {
        var jwt = signer(Duration.ofMinutes(15));
        var client = mock(UserGrpcClient.class);
        when(client.login("synthetic-user", "synthetic-password")).thenReturn(UserResponse.newBuilder()
                .setId(UUID.randomUUID().toString()).setRole("CUSTOMER").setSessionGeneration(UUID.randomUUID().toString()).build());
        var request = new LoginRequestDto();
        request.setUsernameOrEmail("synthetic-user");
        request.setPassword("synthetic-password");
        var response = new AuthService(client, jwt, mock(TokenRevocationService.class),mock(RefreshTokenStore.class)).login(request).response();
        assertThat(response.getExpiresIn()).isEqualTo(900);
    }
}
