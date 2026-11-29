package com.example.aiagent.api;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.convert.converter.Converter;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

/**
 * CheckInn token revocation and session-generation parity, applied to every authenticated Agent API request after the
 * JWT signature, algorithm, timestamps and identity claims were verified (an invalid JWT never reaches Redis).
 * Mirrors auth-service {@code TokenRevocationService.isRevoked} and the booking/hotel resource-service filters:
 * <ul>
 *   <li>revoked: key {@code auth:revoked-token:<lowercase hex SHA-256 of the raw compact JWT, UTF-8>} exists;</li>
 *   <li>generation: {@code GET auth:session-generation:<canonical lowercase sub UUID>}; absent key = "" (legacy, valid
 *       only until the account's first rotation); a stored value must parse as a UUID; the claim (absent/null = "")
 *       must equal it exactly;</li>
 *   <li>any lookup failure or malformed stored value: {@link SessionStoreUnavailable} (503), never signature-only.</li>
 * </ul>
 * Read-only: no writes, no SCAN/KEYS, no caching of decisions, no retries (client command timeout bounds each call).
 */
final class AgentSessionValidation implements Converter<Jwt, AbstractAuthenticationToken> {
    private static final Logger log = LoggerFactory.getLogger(AgentSessionValidation.class);
    private final SessionStateLookup lookup;
    private final String revokedPrefix, generationPrefix;
    private final JwtAuthenticationConverter authorities = new JwtAuthenticationConverter();

    AgentSessionValidation(SessionStateLookup lookup, String revokedPrefix, String generationPrefix) {
        if (revokedPrefix == null || revokedPrefix.isBlank() || generationPrefix == null || generationPrefix.isBlank())
            throw new IllegalStateException("token revocation key prefixes are required");
        this.lookup = lookup; this.revokedPrefix = revokedPrefix; this.generationPrefix = generationPrefix;
    }

    /** Session store could not confirm validity: authentication fails closed as a dependency outage (HTTP 503). */
    static final class SessionStoreUnavailable extends AuthenticationException {
        SessionStoreUnavailable() { super("Session validation temporarily unavailable"); }
    }

    @Override public AbstractAuthenticationToken convert(Jwt jwt) {
        // userIdentity() already guaranteed a UUID subject and a null/""/UUID-string generation claim.
        UUID user = UUID.fromString(jwt.getSubject());
        Object claim = jwt.getClaims().get("sessionGeneration");
        String claimed = claim == null ? "" : (String) claim;
        boolean rejected;
        try {
            if (lookup.exists(revokedPrefix + sha256(jwt.getTokenValue()))) rejected = true;
            else {
                String current = lookup.get(generationPrefix + user);
                if (current == null) current = "";
                else UUID.fromString(current); // malformed authoritative state is a store fault, not a valid session
                rejected = !current.equals(claimed);
            }
        } catch (RuntimeException failure) {
            // Category only: never the key, hash, generation, host or exception message.
            log.warn("agent_api_auth outcome=SESSION_STORE_UNAVAILABLE category={}", failure.getClass().getSimpleName());
            throw new SessionStoreUnavailable();
        }
        if (rejected) {
            log.info("agent_api_auth outcome=SESSION_REJECTED");
            throw new InvalidBearerTokenException("Invalid or revoked user token");
        }
        return authorities.convert(jwt);
    }

    static String sha256(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException("SHA-256 is not available", e); }
    }

    /** Production adapter over the Boot-configured {@link StringRedisTemplate} (UTF-8 string serializer, database 0). */
    static SessionStateLookup redis(StringRedisTemplate redis) {
        return new SessionStateLookup() {
            @Override public boolean exists(String key) {
                Boolean found = redis.hasKey(key);
                if (found == null) throw new IllegalStateException("EXISTS returned no reply"); // never read as "absent"
                return found;
            }
            @Override public String get(String key) { return redis.opsForValue().get(key); }
        };
    }
}
