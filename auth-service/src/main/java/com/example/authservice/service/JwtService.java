package com.example.authservice.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.Key;
import java.time.Duration;
import java.util.Date;
import java.util.UUID;

@Service
public class JwtService {
    @Value("${jwt.secret}")
    private String secret; // 48+ chars

    @Value("${app.jwt.access-ttl:PT15M}")
    private Duration accessTtl = Duration.ofMinutes(15);

    private Key key;

    @PostConstruct
    void init() {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("jwt.secret is missing or blank");
        }
        if (accessTtl == null || accessTtl.isNegative() || accessTtl.isZero()) {
            throw new IllegalStateException("app.jwt.access-ttl must be positive");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes());
    }

    public String generateToken(UUID userId, String role, String sessionGeneration) {
        return Jwts.builder()
                .setId(UUID.randomUUID().toString())
                .setSubject(userId.toString())
                .claim("role", role)
                .claim("sessionGeneration",sessionGeneration)
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + accessTtl.toMillis()))
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }

    public Duration getAccessTtl() {
        return accessTtl;
    }

    public long getAccessTtlSeconds() {
        return accessTtl.toSeconds();
    }

    public String generateUserServiceToken() {
        return Jwts.builder().setSubject("auth-service").claim("role","AUTH_SERVICE")
                .setIssuedAt(new Date()).setExpiration(new Date(System.currentTimeMillis()+300_000))
                .signWith(key,SignatureAlgorithm.HS256).compact();
    }

    public Jws<Claims> parseToken(String token) {
        return Jwts.parserBuilder()
                .setSigningKey(key)
                .build()
                .parseClaimsJws(token);
    }

    public Date extractExpiration(String token) {
        return parseToken(token).getBody().getExpiration();
    }
}
