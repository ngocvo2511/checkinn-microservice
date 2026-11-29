package com.example.aiagent.api;

import com.example.aiagent.AiAgentApplication;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.mock.web.*;
import org.springframework.security.oauth2.jwt.Jwt;
import static org.assertj.core.api.Assertions.*;

/** Fail-closed configuration, identity-claim rules, strict request parsing and the safe 500 envelope. Offline only. */
class AgentApiSecurityUnitTest {
    @Test void applicationSecretUsesTheSharedSecretKeyEnvironmentContract() throws Exception {
        var environment = new org.springframework.core.env.StandardEnvironment();
        environment.getPropertySources().remove("systemEnvironment");
        environment.getPropertySources().remove("systemProperties");
        for (var source : new org.springframework.boot.env.YamlPropertySourceLoader().load("application",
                new org.springframework.core.io.ClassPathResource("application.yml")))
            environment.getPropertySources().addLast(source);
        assertThat(environment.getProperty("jwt.secret")).isEmpty();
        environment.getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("synthetic-env",
                Map.of("SECRET_KEY", "synthetic-test-only-hs256-secret-0123456789abcdef")));
        assertThat(environment.getProperty("jwt.secret")).isEqualTo("synthetic-test-only-hs256-secret-0123456789abcdef");
        assertThat(new AgentApiSecurityConfiguration().jwtDecoder(environment.getProperty("jwt.secret"))).isNotNull();
    }

    private static Jwt jwt(Map<String, Object> claims, boolean expires) {
        var builder = Jwt.withTokenValue("synthetic").header("alg", "HS256").issuedAt(Instant.now());
        if (expires) builder.expiresAt(Instant.now().plusSeconds(60));
        claims.forEach(builder::claim);
        return builder.build();
    }

    @Test void missingOrShortSecretFailsClosedAndNeverFallsBackToAnonymous() {
        var config = new AgentApiSecurityConfiguration();
        assertThatThrownBy(() -> config.jwtDecoder("")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> config.jwtDecoder(null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> config.jwtDecoder("short-synthetic-secret")).isInstanceOf(IllegalStateException.class);
        // Whole application: no jwt.secret → startup aborts (no anonymous Agent API).
        assertThatThrownBy(() -> new SpringApplicationBuilder(AiAgentApplication.class)
                .properties("spring.main.banner-mode=off").run("--server.port=0", "--jwt.secret=").close())
                .hasStackTraceContaining("jwt.secret is missing");
    }

    @Test void userIdentityRequiresCanonicalUuidSubjectRoleAndExpiry() {
        String user = "aaaaaaaa-0000-4000-8000-00000000000a";
        assertThat(AgentApiSecurityConfiguration.userIdentity(jwt(Map.of("sub", user, "role", "CUSTOMER", "sessionGeneration", ""), true)).hasErrors()).isFalse();
        assertThat(AgentApiSecurityConfiguration.userIdentity(jwt(Map.of("sub", user, "role", "CUSTOMER",
                "sessionGeneration", "bbbbbbbb-0000-4000-8000-00000000000b"), true)).hasErrors()).isFalse();
        // Upper-case hex is the same UUID; the controller normalizes it, so one user always maps to one owner.
        assertThat(AgentApiSecurityConfiguration.userIdentity(jwt(Map.of("sub", user.toUpperCase(Locale.ROOT), "role", "CUSTOMER"), true)).hasErrors()).isFalse();
        for (var bad : List.<Map<String, Object>>of(Map.of("role", "CUSTOMER"), Map.of("sub", "auth-service", "role", "AUTH_SERVICE"),
                Map.of("sub", 12345, "role", "CUSTOMER"), Map.of("sub", "aaaaaaaa00004000800000000000000a", "role", "CUSTOMER"),
                Map.of("sub", user), Map.of("sub", user, "role", 7), Map.of("sub", user, "role", " "),
                Map.of("sub", user, "role", "CUSTOMER", "sessionGeneration", 5), Map.of("sub", user, "role", "CUSTOMER", "sessionGeneration", "not-a-uuid")))
            assertThat(AgentApiSecurityConfiguration.userIdentity(jwt(bad, true)).hasErrors()).as(bad.toString()).isTrue();
        assertThat(AgentApiSecurityConfiguration.userIdentity(jwt(Map.of("sub", user, "role", "CUSTOMER"), false)).hasErrors()).isTrue();
    }

    @Test void strictParsingRejectsAuthorityInjectionDuplicatesAndCoercion() {
        assertThat(AgentApiRequests.message("{\"message\":\"Tìm khách sạn\",\"expectedRevision\":3}".getBytes()).expectedRevision()).isEqualTo(3);
        for (String body : List.of("{\"message\":\"a\",\"expectedRevision\":1,\"userId\":\"x\"}", "{\"message\":\"a\",\"expectedRevision\":1,\"USER_CONFIRMED\":true}"))
            assertThatThrownBy(() -> AgentApiRequests.message(body.getBytes())).isInstanceOfSatisfying(AgentApiRequests.Invalid.class, e -> assertThat(e.code()).isEqualTo("UNKNOWN_FIELD"));
        for (String body : List.of("{\"message\":\"a\",\"message\":\"b\",\"expectedRevision\":1}", "{\"message\":\"a\",\"expectedRevision\":1} {}", "[]", "null", "{"))
            assertThatThrownBy(() -> AgentApiRequests.message(body.getBytes())).isInstanceOfSatisfying(AgentApiRequests.Invalid.class, e -> assertThat(e.code()).isEqualTo("MALFORMED_JSON"));
        for (String body : List.of("{\"message\":\"a\",\"expectedRevision\":true}", "{\"message\":1,\"expectedRevision\":1}", "{\"message\":\"a\"}",
                "{\"message\":\"a\",\"expectedRevision\":1e2}", "{\"message\":\"" + "ạ".repeat(1366) + "\",\"expectedRevision\":0}"))
            assertThatThrownBy(() -> AgentApiRequests.message(body.getBytes(java.nio.charset.StandardCharsets.UTF_8))).isInstanceOfSatisfying(AgentApiRequests.Invalid.class, e -> assertThat(e.code()).isEqualTo("VALIDATION_ERROR"));
        // 4096 UTF-8 bytes is accepted exactly at the existing bound.
        assertThat(AgentApiRequests.message(("{\"message\":\"" + "a".repeat(4096) + "\",\"expectedRevision\":0}").getBytes()).message()).hasSize(4096);
        assertThatThrownBy(() -> AgentApiRequests.occupancy("{\"expectedRevision\":1,\"confirmationType\":\"OCCUPANCY\",\"occupancy\":{\"adults\":2,\"children\":0,\"rooms\":1,\"provenance\":\"USER_CONFIRMED\"}}".getBytes()))
                .isInstanceOfSatisfying(AgentApiRequests.Invalid.class, e -> assertThat(e.code()).isEqualTo("UNKNOWN_FIELD"));
        assertThatThrownBy(() -> AgentApiRequests.occupancy("{\"expectedRevision\":1,\"confirmationType\":\"OCCUPANCY\",\"occupancy\":{\"adults\":0,\"children\":0,\"rooms\":1}}".getBytes()))
                .isInstanceOf(AgentApiRequests.Invalid.class);
        assertThatThrownBy(() -> AgentApiRequests.emptyCreate("{\"userId\":\"x\"}".getBytes())).isInstanceOf(AgentApiRequests.Invalid.class);
        AgentApiRequests.emptyCreate("{}".getBytes()); AgentApiRequests.emptyCreate(new byte[0]);
    }

    @Test void unexpectedFailureIsSafe500WithoutExceptionDetail() throws Exception {
        var errors = new AgentApiErrors(); var request = new MockHttpServletRequest("POST", "/api/agent/conversations");
        var response = new MockHttpServletResponse();
        var entity = errors.unexpected(new IllegalStateException("SENTINEL_INTERNAL_DETAIL /tmp/secret path"), request, response);
        assertThat(entity.getStatusCode().value()).isEqualTo(500);
        String body = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(entity.getBody());
        assertThat(body).contains("\"code\":\"INTERNAL_ERROR\"").doesNotContain("SENTINEL", "IllegalState", "/tmp", "at com.");
    }
}
