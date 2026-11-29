package com.example.aiagent.api;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import static org.assertj.core.api.Assertions.*;

/** Unit-level contract of the session check with a fake store (no Spring, no Redis). */
class AgentSessionValidationTest {
    static final String USER = "aaaaaaaa-0000-4000-8000-00000000000a", GEN = "a1a1a1a1-1111-4111-8111-11111111111a";

    static final class Store implements SessionStateLookup {
        final Map<String, String> data = new HashMap<>(); final List<String> keys = new ArrayList<>(); final AtomicInteger calls = new AtomicInteger();
        RuntimeException failure;
        public boolean exists(String key) { calls.incrementAndGet(); keys.add(key); if (failure != null) throw failure; return data.containsKey(key); }
        public String get(String key) { calls.incrementAndGet(); keys.add(key); if (failure != null) throw failure; return data.get(key); }
    }
    static Jwt jwt(String raw, String sub, Object generation) {
        var b = Jwt.withTokenValue(raw).header("alg", "HS256").subject(sub).claim("role", "CUSTOMER").expiresAt(Instant.now().plusSeconds(60));
        if (generation != null) b.claim("sessionGeneration", generation);
        return b.build();
    }
    static AgentSessionValidation validation(Store s) { return new AgentSessionValidation(s, "auth:revoked-token:", "auth:session-generation:"); }

    @Test void hashIsLowercaseHexSha256OfRawCompactToken() {
        // FIPS 180-2 test vector: same recipe as auth-service TokenRevocationService.sha256 (UTF-8, HexFormat lowercase).
        assertThat(AgentSessionValidation.sha256("abc")).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test void exactKeysAndShortCircuitOnRevocation() {
        var s = new Store(); s.data.put("auth:session-generation:" + USER, GEN);
        var token = validation(s).convert(jwt("raw.token.value", USER.toUpperCase(Locale.ROOT), GEN));
        assertThat(token).isInstanceOf(JwtAuthenticationToken.class);
        // Upper-case subject still maps to the canonical lowercase generation key, like auth-service UUID.toString().
        assertThat(s.keys).containsExactly("auth:revoked-token:" + AgentSessionValidation.sha256("raw.token.value"), "auth:session-generation:" + USER);
        s.keys.clear(); s.data.put("auth:revoked-token:" + AgentSessionValidation.sha256("raw.token.value"), "revoked");
        assertThatThrownBy(() -> validation(s).convert(jwt("raw.token.value", USER, GEN))).isInstanceOf(InvalidBearerTokenException.class);
        assertThat(s.keys).hasSize(1); // revoked: generation never read
    }

    @Test void generationSemanticsMatchAuthService() {
        var s = new Store();
        // Legacy (no key): absent or empty claim valid; any UUID claim invalid.
        assertThat(validation(s).convert(jwt("t1", USER, null))).isNotNull();
        assertThat(validation(s).convert(jwt("t2", USER, ""))).isNotNull();
        assertThatThrownBy(() -> validation(s).convert(jwt("t3", USER, GEN))).isInstanceOf(InvalidBearerTokenException.class);
        // Rotated: only the exact stored value is valid.
        s.data.put("auth:session-generation:" + USER, GEN);
        assertThat(validation(s).convert(jwt("t4", USER, GEN))).isNotNull();
        for (Object stale : new Object[] {null, "", UUID.randomUUID().toString(), GEN.toUpperCase(Locale.ROOT)})
            assertThatThrownBy(() -> validation(s).convert(jwt("t5", USER, stale))).as(String.valueOf(stale)).isInstanceOf(InvalidBearerTokenException.class);
    }

    @Test void storeFailuresAndMalformedStoredValuesFailClosed() {
        var s = new Store();
        for (String bad : List.of("garbage", "", " "))  {
            s.data.put("auth:session-generation:" + USER, bad);
            assertThatThrownBy(() -> validation(s).convert(jwt("t", USER, GEN))).isInstanceOf(AgentSessionValidation.SessionStoreUnavailable.class);
        }
        s.data.clear(); s.failure = new RuntimeException("synthetic");
        assertThatThrownBy(() -> validation(s).convert(jwt("t", USER, ""))).isInstanceOf(AgentSessionValidation.SessionStoreUnavailable.class)
                .hasMessage("Session validation temporarily unavailable");
        assertThatThrownBy(() -> new AgentSessionValidation(s, "", "x")).isInstanceOf(IllegalStateException.class);
    }

    @Test void redisAdapterNeverReadsNullExistsAsAbsent() {
        var template = new org.springframework.data.redis.core.StringRedisTemplate() {
            @Override public Boolean hasKey(String key) { return null; }
        };
        assertThatThrownBy(() -> AgentSessionValidation.redis(template).exists("k")).isInstanceOf(IllegalStateException.class);
    }
}
