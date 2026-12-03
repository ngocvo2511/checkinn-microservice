package com.example.aiagent.api;

import jakarta.servlet.DispatcherType;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

/**
 * Verifies CheckInn user access tokens directly at this service (the Gateway is permitAll and forwards Authorization).
 * Contract from auth-service JwtService: HS256 with the shared {@code jwt.secret}, {@code sub} = user UUID, {@code role},
 * {@code sessionGeneration}, {@code exp}. No issuer/audience/typ claims exist in that contract, so none are invented.
 * Fails closed: a missing/short secret aborts startup; no anonymous fallback; identity headers are never read.
 * Batch 10B.5B-R: every verified token is then checked against CheckInn Redis revocation/session generation
 * ({@link AgentSessionValidation}); revoked/stale = 401, store unavailable = 503.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
class AgentApiSecurityConfiguration {
    static final Set<String> USER_ROLES = Set.of("CUSTOMER", "OWNER", "ADMIN");
    static final int MAX_BODY_BYTES = 16 * 1024;

    @Bean SecurityFilterChain agentApiSecurity(HttpSecurity http, AgentApiErrors errors, SessionStateLookup sessions,
            @Value("${app.token-revocation.key-prefix:auth:revoked-token:}") String revokedPrefix,
            @Value("${app.token-revocation.user-generation-prefix:auth:session-generation:}") String generationPrefix) throws Exception {
        var sessionValidation = new AgentSessionValidation(sessions, revokedPrefix, generationPrefix);
        AuthenticationEntryPoint unauthorized = (request, response, ex) -> {
            // Session store outage: fail closed like booking/hotel JwtFilter (503 DEPENDENCY_UNAVAILABLE), never 2xx.
            if (ex instanceof AgentSessionValidation.SessionStoreUnavailable) { errors.write(request, response, 503, "DEPENDENCY_UNAVAILABLE"); return; }
            response.setHeader("WWW-Authenticate", "Bearer");
            errors.write(request, response, 401, "UNAUTHORIZED");
        };
        AccessDeniedHandler forbidden = (request, response, ex) -> errors.write(request, response, 403, "FORBIDDEN");
        // Owner-only access is enforced per conversation; ADMIN gets no cross-user bypass in this batch.
        AuthorizationManager<RequestAuthorizationContext> userToken = (authentication, context) ->
                new AuthorizationDecision(authentication.get() instanceof JwtAuthenticationToken jwt
                        && USER_ROLES.contains(jwt.getToken().getClaimAsString("role")));
        var bearer = new DefaultBearerTokenResolver(); // Authorization header only: no query/form tokens.
        bearer.setAllowUriQueryParameter(false); bearer.setAllowFormEncodedBodyParameter(false);
        return http
                .csrf(csrf -> csrf.disable()) // stateless bearer only; no cookie/session authentication exists
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(b -> b.disable()).formLogin(f -> f.disable()).logout(l -> l.disable()).requestCache(c -> c.disable())
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/api/agent/**").access(userToken)
                        .anyRequest().denyAll())
                // Revocation + session generation run on every request, after JWT verification and before authorization.
                .oauth2ResourceServer(oauth -> oauth.bearerTokenResolver(bearer).jwt(jwt -> jwt.jwtAuthenticationConverter(sessionValidation))
                        .authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
                .exceptionHandling(e -> e.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
                // Body bound applies only after authentication/authorization succeeded; covers chunked bodies too.
                .addFilterAfter(new BoundedBodyFilter(MAX_BODY_BYTES, errors), AuthorizationFilter.class)
                .build();
    }

    /** Production session store: Boot's {@code StringRedisTemplate} (read-only use). Tests supply a {@code @Primary} fake. */
    @Bean SessionStateLookup redisSessionStateLookup(org.springframework.data.redis.core.StringRedisTemplate redis) {
        return AgentSessionValidation.redis(redis);
    }

    @Bean JwtDecoder jwtDecoder(@Value("${jwt.secret:}") String secret) {
        if (secret == null || secret.isBlank() || secret.getBytes(StandardCharsets.UTF_8).length < 32)
            throw new IllegalStateException("jwt.secret is missing or shorter than 256 bits");
        var decoder = NimbusJwtDecoder.withSecretKey(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"))
                .macAlgorithm(MacAlgorithm.HS256).build(); // only HS256; unsigned (alg=none) and other algorithms rejected
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(new JwtTimestampValidator(Duration.ofSeconds(60)),
                AgentApiSecurityConfiguration::userIdentity));
        return decoder;
    }

    /** Requires a stable user identity: canonical UUID {@code sub}, textual {@code role}, mandatory {@code exp}. */
    static OAuth2TokenValidatorResult userIdentity(Jwt jwt) {
        var invalid = OAuth2TokenValidatorResult.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, "Invalid user token", null));
        try {
            if (jwt.getExpiresAt() == null) return invalid;
            var subject = jwt.getClaims().get("sub");
            if (!(subject instanceof String text) || !UUID.fromString(text).toString().equalsIgnoreCase(text)) return invalid;
            var role = jwt.getClaims().get("role");
            if (!(role instanceof String r) || r.isBlank()) return invalid;
            var generation = jwt.getClaims().get("sessionGeneration");
            if (generation != null && (!(generation instanceof String g) || !g.isEmpty() && !UUID.fromString(g).toString().equalsIgnoreCase(g))) return invalid;
            return OAuth2TokenValidatorResult.success();
        } catch (IllegalArgumentException malformed) { return invalid; }
    }
}
