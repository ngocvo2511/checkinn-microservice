package com.example.userservice.security;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import java.util.Date;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class AccountEndpointAuthFilterTest {
    private static final String SECRET = "unit-only-account-endpoint-key-not-production-0123456789";
    private final TokenRevocationService revocation = mock(TokenRevocationService.class);
    private final AccountEndpointAuthFilter filter = new AccountEndpointAuthFilter(new JwtService(revocation, SECRET));

    private String token(String subject, String role, String audience, long lifetimeSeconds) {
        var builder = Jwts.builder().setSubject(subject).claim("role", role)
                .setIssuedAt(new Date()).setExpiration(new Date(System.currentTimeMillis() + lifetimeSeconds * 1000));
        if (audience != null) builder.claim("aud", audience);
        return builder.signWith(Keys.hmacShaKeyFor(SECRET.getBytes()), SignatureAlgorithm.HS256).compact();
    }

    private int status(String method, String path, String bearer) throws Exception {
        var request = new MockHttpServletRequest(method, path);
        if (bearer != null) request.addHeader("Authorization", "Bearer " + bearer);
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        return chain.getRequest() != null ? 200 : response.getStatus();
    }

    @Test void otpWithoutTokenIs401() throws Exception {
        assertEquals(401, status("POST", "/api/otp/verify", null));
        assertEquals(401, status("POST", "/api/otp/resend", "not-a-jwt"));
    }

    @Test void otpWithOtherRolesIs403() throws Exception {
        assertEquals(403, status("POST", "/api/otp/verify", token(UUID.randomUUID().toString(), "ADMIN", null, 300)));
        assertEquals(403, status("POST", "/api/otp/verify", token("order-service", "ORDER_SERVICE", "user-service", 300)));
        assertEquals(403, status("POST", "/api/otp/verify", token("hotel-service", "HOTEL_SERVICE", "user-service", 300)));
    }

    @Test void otpWithAuthServiceTokenIsAllowed() throws Exception {
        assertEquals(200, status("POST", "/api/otp/verify", token("auth-service", "AUTH_SERVICE", "user-service", 300)));
        assertEquals(200, status("POST", "/api/otp/generate", token("auth-service", "AUTH_SERVICE", "user-service", 300)));
    }

    @Test void authServiceTokenWithoutAudienceOrWithLongLifetimeIsRefused() throws Exception {
        assertEquals(403, status("POST", "/api/otp/verify", token("auth-service", "AUTH_SERVICE", null, 300)));
        assertEquals(403, status("POST", "/api/otp/verify", token("auth-service", "AUTH_SERVICE", "user-service", 3600)));
    }

    @Test void revokedTokenIs401() throws Exception {
        when(revocation.isRevoked(anyString())).thenReturn(true);
        assertEquals(401, status("POST", "/api/otp/verify", token("auth-service", "AUTH_SERVICE", "user-service", 300)));
    }

    @Test void userCountRequiresAdmin() throws Exception {
        assertEquals(401, status("GET", "/api/user/count", null));
        assertEquals(403, status("GET", "/api/user/count", token(UUID.randomUUID().toString(), "CUSTOMER", null, 3600)));
        assertEquals(403, status("GET", "/api/user/count", token("auth-service", "AUTH_SERVICE", "user-service", 300)));
        assertEquals(200, status("GET", "/api/user/count", token(UUID.randomUUID().toString(), "ADMIN", null, 3600)));
    }

    @Test void otherPathsAreNotFiltered() throws Exception {
        assertEquals(200, status("POST", "/api/user/login", null));
    }
}
