package com.example.userservice.security;

import com.example.userservice.dto.order.OrderLoyaltyErrorCode;
import com.example.userservice.exception.OrderLoyaltyException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.SignatureAlgorithm;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Date;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Accepts only order-service's short-lived service token scoped to user-service. Signature, expiry and revocation
 * come from {@link JwtService}; audience, lifetime and algorithm are checked here because user tokens and other
 * service tokens share the same key.
 */
@Component
public class OrderServiceTokenVerifier {
    static final String SUBJECT = "order-service";
    static final String ROLE = "ORDER_SERVICE";
    static final String AUDIENCE = "user-service";
    static final Duration MAX_LIFETIME = Duration.ofMinutes(5);
    static final Duration MAX_CLOCK_SKEW = Duration.ofSeconds(30);

    private final JwtService jwtService;
    private final Clock clock;

    @Autowired
    public OrderServiceTokenVerifier(JwtService jwtService) { this(jwtService, Clock.systemUTC()); }

    OrderServiceTokenVerifier(JwtService jwtService, Clock clock) {
        this.jwtService = jwtService;
        this.clock = clock;
    }

    public void verify(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            throw new OrderLoyaltyException(OrderLoyaltyErrorCode.UNAUTHORIZED, "Bearer token required");
        }
        Jws<Claims> token;
        try {
            token = jwtService.parseToken(authorization.substring(7));
        } catch (SessionStoreUnavailableException outage) {
            throw new OrderLoyaltyException(OrderLoyaltyErrorCode.DEPENDENCY_UNAVAILABLE, "Token verification unavailable");
        } catch (RuntimeException invalid) {
            throw new OrderLoyaltyException(OrderLoyaltyErrorCode.UNAUTHORIZED, "Invalid bearer token");
        }
        Claims claims = token.getBody();
        if (!SUBJECT.equals(claims.getSubject()) || !ROLE.equals(claims.get("role"))) {
            throw new OrderLoyaltyException(OrderLoyaltyErrorCode.FORBIDDEN, "Order service identity required");
        }
        if (!SignatureAlgorithm.HS256.getValue().equals(token.getHeader().getAlgorithm()) || !audienceIncludesUserService(claims)
                || !acceptableLifetime(claims.getIssuedAt(), claims.getExpiration())) {
            throw new OrderLoyaltyException(OrderLoyaltyErrorCode.UNAUTHORIZED, "Invalid order service token");
        }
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
}
