package com.example.userservice.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.SignatureAlgorithm;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Date;
import java.util.Map;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Guards the endpoints that must not be reachable with just a network path: OTP issue and verification accept only
 * auth-service's service token, and the user count accepts only an admin's session token. Signature, expiry and
 * revocation come from {@link JwtService}; audience, lifetime and algorithm are checked here because user tokens and
 * service tokens share one key.
 */
public class AccountEndpointAuthFilter extends OncePerRequestFilter {
    static final String AUTH_SERVICE_SUBJECT = "auth-service";
    static final String AUTH_SERVICE_ROLE = "AUTH_SERVICE";
    static final String AUDIENCE = "user-service";
    static final Duration MAX_LIFETIME = Duration.ofMinutes(5);
    static final Duration MAX_CLOCK_SKEW = Duration.ofSeconds(30);

    private final JwtService jwtService;
    private final Clock clock;
    private final ObjectMapper mapper = new ObjectMapper();

    public AccountEndpointAuthFilter(JwtService jwtService) { this(jwtService, Clock.systemUTC()); }

    AccountEndpointAuthFilter(JwtService jwtService, Clock clock) {
        this.jwtService = jwtService;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return "OPTIONS".equalsIgnoreCase(request.getMethod()) || !(isOtp(request) || isCount(request));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            reject(response, 401, "UNAUTHORIZED", "Bearer token required");
            return;
        }
        Jws<Claims> token;
        try {
            token = jwtService.parseToken(header.substring(7));
        } catch (SessionStoreUnavailableException outage) {
            reject(response, 503, "DEPENDENCY_UNAVAILABLE", "Token verification unavailable");
            return;
        } catch (RuntimeException invalid) {
            reject(response, 401, "UNAUTHORIZED", "Invalid bearer token");
            return;
        }
        Claims claims = token.getBody();
        boolean allowed = isOtp(request) ? isAuthService(token) : "ADMIN".equals(claims.get("role"));
        if (!allowed) {
            reject(response, 403, "FORBIDDEN", "Access denied");
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean isAuthService(Jws<Claims> token) {
        Claims claims = token.getBody();
        return AUTH_SERVICE_SUBJECT.equals(claims.getSubject()) && AUTH_SERVICE_ROLE.equals(claims.get("role"))
                && SignatureAlgorithm.HS256.getValue().equals(token.getHeader().getAlgorithm())
                && audienceIncludesUserService(claims)
                && acceptableLifetime(claims.getIssuedAt(), claims.getExpiration());
    }

    private boolean audienceIncludesUserService(Claims claims) {
        Object audience = claims.get(Claims.AUDIENCE);
        if (audience instanceof String single) return AUDIENCE.equals(single);
        return audience instanceof Collection<?> many && many.contains(AUDIENCE);
    }

    private boolean acceptableLifetime(Date issuedAt, Date expiresAt) {
        if (issuedAt == null || expiresAt == null) return false;
        Instant issued = issuedAt.toInstant();
        Instant expires = expiresAt.toInstant();
        return expires.isAfter(issued) && Duration.between(issued, expires).compareTo(MAX_LIFETIME) <= 0
                && !issued.isAfter(clock.instant().plus(MAX_CLOCK_SKEW));
    }

    private static boolean isOtp(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.equals("/api/otp") || path.startsWith("/api/otp/");
    }

    private static boolean isCount(HttpServletRequest request) {
        return request.getRequestURI().equals("/api/user/count");
    }

    private void reject(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        mapper.writeValue(response.getWriter(), Map.of("code", code, "message", message));
    }
}
