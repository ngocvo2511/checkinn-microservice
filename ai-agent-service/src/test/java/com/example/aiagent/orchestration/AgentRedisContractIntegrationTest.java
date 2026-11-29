package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import com.fasterxml.jackson.databind.node.*;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.*;
import org.springframework.http.MediaType;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import static com.example.aiagent.orchestration.PublicApiHarness.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * OPT-IN actual Redis protocol verification (CHECKINN_AGENT_REDIS_TEST=true, CHECKINN_AGENT_REDIS_PORT=<dedicated
 * test-owned loopback instance, never 6379>). Keys are written with the exact auth-service / user-service write
 * recipes (revocation: SET key "revoked" PX ttl via StringRedisTemplate; rotation: raw UTF-8 SET without TTL) for a
 * run-unique synthetic user, then the public API is called through the production Redis adapter. Only keys created
 * here are deleted; no FLUSHALL/FLUSHDB/SCAN/KEYS. Skipped (NOT_RUN) by the default Maven suite.
 */
@EnabledIfEnvironmentVariable(named = "CHECKINN_AGENT_REDIS_TEST", matches = "true")
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "jwt.secret=" + PublicApiHarness.SECRET, "checkinn.agent.enabled=true", "checkinn.agent.provider=FAKE",
        "spring.data.redis.host=127.0.0.1", "spring.data.redis.timeout=500ms", "spring.data.redis.connect-timeout=500ms"})
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import(PublicApiHarness.Core.class)
class AgentRedisContractIntegrationTest {
    static final ObjectNode REPORT = JSON.createObjectNode().put("transport", "actual Redis (test-owned loopback instance) via production adapter");
    static final ArrayNode ROWS = REPORT.putArray("rows");
    static int port() {
        int p = Integer.parseInt(System.getenv("CHECKINN_AGENT_REDIS_PORT"));
        if (p == 6379) throw new IllegalStateException("refusing the default shared Redis port; use a dedicated test instance");
        return p;
    }
    @DynamicPropertySource static void redis(DynamicPropertyRegistry registry) { registry.add("spring.data.redis.port", AgentRedisContractIntegrationTest::port); }

    @Autowired MockMvc mvc;
    static LettuceConnectionFactory factory; static StringRedisTemplate issuer;
    final String user = UUID.randomUUID().toString();
    final List<String> created = new ArrayList<>();

    @BeforeAll static void connect() {
        factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", port())); factory.afterPropertiesSet();
        issuer = new StringRedisTemplate(factory); issuer.afterPropertiesSet();
    }
    @AfterAll static void finish() throws Exception {
        factory.destroy();
        String dir = System.getProperty("rev.out");
        if (dir != null) Files.writeString(Path.of(dir).resolve("redis-integration-results-v1.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(REPORT));
    }
    @AfterEach void cleanup() { if (!created.isEmpty()) issuer.delete(created); }

    String token(Object generation) throws JOSEException {
        var now = Instant.now();
        var claims = new JWTClaimsSet.Builder().jwtID(UUID.randomUUID().toString()).subject(user).claim("role", "CUSTOMER")
                .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(600)));
        if (generation != null) claims.claim("sessionGeneration", generation);
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(), claims.build());
        jwt.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8))); return jwt.serialize();
    }
    /** user-service TokenRevocationService.rotateUserSessions recipe: raw UTF-8 SET, no TTL. */
    String rotate() {
        String generation = UUID.randomUUID().toString(), key = "auth:session-generation:" + user; created.add(key);
        issuer.execute((RedisCallback<Boolean>) c -> c.stringCommands().set(key.getBytes(StandardCharsets.UTF_8), generation.getBytes(StandardCharsets.UTF_8)));
        return generation;
    }
    /** auth-service TokenRevocationService.revoke recipe: opsForValue().set(key, "revoked", ttl-until-exp). */
    void revoke(String token) {
        String key = "auth:revoked-token:" + SyntheticSessions.sha256(token); created.add(key);
        issuer.opsForValue().set(key, "revoked", Duration.ofSeconds(600));
    }
    String create(String subcase, String token, int expect) throws Exception {
        long start = System.nanoTime();
        var r = mvc.perform(post("/api/agent/conversations").contentType(MediaType.APPLICATION_JSON).content("{}").header("Authorization", "Bearer " + token))
                .andReturn().getResponse();
        long elapsed = (System.nanoTime() - start) / 1_000_000;
        String body = r.getContentAsString(); String code = JSON.readTree(body).path("code").asText(null);
        boolean leak = body.contains(token) || body.contains(user) || body.contains("auth:") || body.contains(Integer.toString(port()));
        ROWS.addObject().put("subcase", subcase).put("http", r.getStatus()).put("code", code).put("elapsedMillis", elapsed)
                .put("expectHttp", expect).put("leakFree", !leak).put("result", r.getStatus() == expect && !leak ? "PASS" : "FAIL");
        assertThat(r.getStatus()).as(subcase).isEqualTo(expect); assertThat(leak).isFalse();
        return code;
    }

    @Test void actualRedisKeyHashSerializerAndGenerationCompatibility() throws Exception {
        create("legacy_empty_claim_no_key", token(""), 201);
        create("legacy_absent_claim_no_key", token(null), 201);
        create("uuid_claim_no_key", token(UUID.randomUUID().toString()), 401);
        String old = token(""), gen = rotate();
        create("legacy_token_after_first_rotation", old, 401);
        String current = token(gen);
        create("current_generation", current, 201);
        revoke(current);
        assertThat(issuer.getExpire("auth:revoked-token:" + SyntheticSessions.sha256(current))).isPositive(); // issuer TTL semantics
        create("revoked_current_token", current, 401);
        create("other_token_same_generation", token(gen), 201);
        String next = rotate();
        create("old_generation_after_rotation", token(gen), 401);
        create("new_generation_after_rotation", token(next), 201);
        issuer.opsForValue().set("auth:session-generation:" + user, "not-a-uuid");
        create("malformed_stored_generation", token(next), 503);
    }

    @Test void actualRedisPauseTimesOutBoundedThenRecovers() throws Exception {
        String gen = rotate(), live = token(gen);
        create("before_pause", live, 201);
        issuer.execute((RedisCallback<Object>) c -> c.execute("CLIENT", "PAUSE".getBytes(), "1500".getBytes(), "ALL".getBytes()));
        create("during_client_pause_500ms_timeout", live, 503);
        Thread.sleep(1_600);
        create("after_pause_recovery", live, 201);
    }
}
