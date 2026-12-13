package com.example.authservice.service;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import java.security.Key;
import java.util.Date;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Short-lived service credential for calls into user-service; the audience stops it working anywhere else. */
@Component
public class ServiceTokenProvider {
    static final String SUBJECT = "auth-service";
    static final String ROLE = "AUTH_SERVICE";
    static final long LIFETIME_MILLIS = 300_000;

    private final Key key;

    public ServiceTokenProvider(@Value("${jwt.secret}") String secret) {
        if (secret == null || secret.isBlank()) throw new IllegalStateException("jwt.secret is missing or blank");
        this.key = Keys.hmacShaKeyFor(secret.getBytes());
    }

    public String authorizationFor(String audience) {
        long now = System.currentTimeMillis();
        return "Bearer " + Jwts.builder().setSubject(SUBJECT).claim("role", ROLE).claim("aud", audience)
                .setIssuedAt(new Date(now)).setExpiration(new Date(now + LIFETIME_MILLIS))
                .signWith(key, SignatureAlgorithm.HS256).compact();
    }
}
