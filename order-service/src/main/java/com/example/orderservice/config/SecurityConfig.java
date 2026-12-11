package com.example.orderservice.config;

import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.security.TokenRevocationService;
import com.example.orderservice.web.dto.ErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;

import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, ObjectMapper objectMapper) throws Exception {
        // A service token's subject is not a user id, so it never passes as a user or an admin here.
        AuthorizationManager<RequestAuthorizationContext> userOnly = (authentication, context) ->
                new AuthorizationDecision(CurrentUser.optional(authentication.get()) != null);
        AuthorizationManager<RequestAuthorizationContext> adminOnly = (authentication, context) -> {
            CurrentUser user = CurrentUser.optional(authentication.get());
            return new AuthorizationDecision(user != null && user.admin());
        };
        AuthenticationEntryPoint unauthorized = (request, response, ex) ->
                write(response, objectMapper, HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "A valid user token is required");
        AccessDeniedHandler forbidden = (request, response, ex) ->
                write(response, objectMapper, HttpStatus.FORBIDDEN, "FORBIDDEN", "You are not allowed to do this");

        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // VNPay calls these without a user token; the handlers verify the VNPay signature.
                        .requestMatchers(HttpMethod.GET, "/api/orders/payments/vnpay/ipn", "/api/orders/payments/vnpay/return").permitAll()
                        .requestMatchers("/api/admin/orders/**").access(adminOnly)
                        .requestMatchers("/api/trips", "/api/trips/**", "/api/orders", "/api/orders/**").access(userOnly)
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info", "/actuator/prometheus", "/actuator/circuitbreakers").permitAll()
                        .requestMatchers("/error").permitAll()
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> { })
                        .authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler(forbidden))
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler(forbidden))
                .addFilterAfter((request, response, chain) -> {
                    CurrentUser user = CurrentUser.optional(SecurityContextHolder.getContext().getAuthentication());
                    try {
                        if (user != null) MDC.put("userId", user.id().toString());
                        chain.doFilter(request, response);
                    } finally {
                        MDC.remove("userId");
                    }
                }, BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    public JwtDecoder jwtDecoder(@Value("${jwt.secret}") String secret, TokenRevocationService revocations) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("jwt.secret is missing or blank");
        }
        JwtDecoder signed = NimbusJwtDecoder
                .withSecretKey(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256")).build();
        // Signature first, so forged tokens never reach Redis; a revocation store outage is a 401, not a 500.
        return token -> {
            Jwt jwt = signed.decode(token);
            boolean revoked;
            try {
                revoked = revocations.isRevoked(token);
            } catch (RuntimeException unavailable) {
                throw new BadJwtException("Token revocation could not be checked", unavailable);
            }
            if (revoked) {
                throw new BadJwtException("Token has been revoked");
            }
            return jwt;
        };
    }

    private static void write(HttpServletResponse response, ObjectMapper objectMapper, HttpStatus status,
                              String code, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(), new ErrorResponse(status.value(), code, message, null));
    }
}
