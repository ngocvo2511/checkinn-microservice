package com.example.aiagent.orchestration;

import com.example.aiagent.AiAgentApplication;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.*;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import static com.example.aiagent.orchestration.PublicApiHarness.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * Batch 10B.5B-R targeted controls REV-01..REV-16 over the actual Spring Security filter chain and public HTTP API
 * (Agent ON, FAKE planner, loopback READ, synthetic session store with CheckInn key formulas). Not actual Redis
 * protocol evidence (see {@code AgentApiRedisClientFailureTest} / opt-in {@code AgentRedisContractIntegrationTest}).
 * Writes evidence only when -Drev.out is set. Raw tokens, hashes and generation values are never recorded.
 */
@SpringBootTest(classes = AiAgentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "jwt.secret=" + PublicApiHarness.SECRET, "checkinn.agent.enabled=true", "checkinn.agent.provider=FAKE",
        "checkinn.agent.tool-timeout=2s"})
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE, printOnlyOnFailure = false)
@Import(PublicApiHarness.Fakes.class)
@ExtendWith(OutputCaptureExtension.class)
@TestMethodOrder(MethodOrderer.MethodName.class)
class AgentApiSessionRevocationTest {
    static final String BASE = "/api/agent/conversations";
    static final String SEARCH = "Tìm khách sạn ở Đà Lạt từ 01/12/2026 đến 03/12/2026, 2 người lớn, 0 trẻ em, 1 phòng.";
    static final ObjectNode REPORT = JSON.createObjectNode().put("dataset", "jwt-revocation-parity-v1 targeted controls")
            .put("transport", "MockMvc through the real Spring Security filter chain; synthetic session store (no Redis)");
    static final ArrayNode ROWS = REPORT.putArray("rows");
    static final ObjectNode MUTATION = JSON.createObjectNode().put("purpose",
            "Evaluator sensitivity: the REV-02 / REV-11 predicates must FAIL against test-harness-only session-store mutants");
    /** Where rows go: the targeted report, or the mutation report while a mutant is active. */
    static volatile ArrayNode sink = ROWS;
    /** Every raw token issued in this class: checked against responses and logs, never written to evidence. */
    static final Set<String> RAW = Collections.synchronizedSet(new HashSet<>());
    @Autowired MockMvc mvc;
    @Autowired ConversationStore store;

    @BeforeAll static void guard() { PublicAgentApiAcceptanceTest.loopbackOnly(); }
    @AfterAll static void finish() throws Exception {
        PublicAgentApiAcceptanceTest.restore();
        long failed = 0; for (var r : ROWS) if (!r.path("result").asText().equals("PASS")) failed++;
        REPORT.put("rowCount", ROWS.size()).put("failedRows", failed);
        String dir = System.getProperty("rev.out");
        if (dir != null) {
            Files.writeString(Path.of(dir).resolve("targeted-security-results-v1.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(REPORT));
            Files.writeString(Path.of(dir).resolve("mutation-sensitivity-v1.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(MUTATION));
        }
    }
    @BeforeEach void isolate() { PublicApiHarness.reset(); CLOCK.advance(Duration.ofMinutes(31)); }

    // ------------------------------------------------------------------ request helpers
    record Obs(int status, String code, JsonNode json, String body, String wwwAuthenticate, int models, int dispatches, int exists,
               int gets, int conversationsDelta, boolean stateUnchanged, long elapsedMillis) {
        int lookups() { return exists + gets; }
    }

    static String tok(String actor) { String t = token("VALID", actor); RAW.add(t); return t; }
    static String tokGen(String actor, Object generation) { String t = tokenWithGeneration(actor, generation); RAW.add(t); return t; }
    static String message(String text, long rev) { return JSON.createObjectNode().put("message", text).put("expectedRevision", rev).toString(); }
    static String select(long rev, String ref) { return JSON.createObjectNode().put("expectedRevision", rev).put("reference", ref).toString(); }
    static String confirm(long rev, int adults) {
        var n = JSON.createObjectNode().put("expectedRevision", rev).put("confirmationType", "OCCUPANCY");
        n.putObject("occupancy").put("adults", adults).put("children", 0).put("rooms", 1); return n.toString();
    }

    int conversations() {
        store.findById("expire-sweep");
        try {
            var f = InMemoryConversationStore.class.getDeclaredField("states"); f.setAccessible(true);
            synchronized (store) { return ((Map<?, ?>) f.get(store)).size(); }
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    Obs call(String op, String token, String conv, String body) throws Exception {
        String path = switch (op) {
            case "CREATE" -> BASE; case "READ" -> BASE + "/" + conv; case "MESSAGE" -> BASE + "/" + conv + "/messages";
            case "SELECT" -> BASE + "/" + conv + "/selections"; case "CONFIRM" -> BASE + "/" + conv + "/confirmations";
            case "HEALTH" -> "/actuator/health"; default -> throw new IllegalArgumentException(op);
        };
        var request = op.equals("READ") || op.equals("HEALTH") ? get(path)
                : post(path).contentType(MediaType.APPLICATION_JSON).content(body == null ? "{}" : body);
        if (token != null) request.header("Authorization", "Bearer " + token);
        var before = conv == null ? null : store.findById(conv).orElse(null);
        int count = conversations(), models = MODEL_CALLS.get(), dispatches = DISPATCHES.size(),
                exists = SESSIONS.existsCalls.get(), gets = SESSIONS.getCalls.get();
        long start = System.nanoTime();
        var response = mvc.perform(request).andReturn().getResponse();
        long elapsed = (System.nanoTime() - start) / 1_000_000;
        var after = conv == null ? null : store.findById(conv).orElse(null);
        String text = response.getContentAsString(StandardCharsets.UTF_8);
        JsonNode json = text.isBlank() ? null : JSON.readTree(text);
        return new Obs(response.getStatus(), json == null ? null : json.path("code").asText(null), json, text, response.getHeader("WWW-Authenticate"),
                MODEL_CALLS.get() - models, DISPATCHES.size() - dispatches, SESSIONS.existsCalls.get() - exists, SESSIONS.getCalls.get() - gets,
                conversations() - count, before == after, elapsed);
    }

    /** No raw token, token hash, generation value, Redis key/topology or exception detail in a response body. */
    static boolean leakFree(String body) {
        if (body == null || body.isEmpty()) return true;
        var forbidden = new ArrayList<>(List.of(SECRET, "auth:revoked-token", "auth:session-generation", "sessionGeneration", "redis", "Redis",
                "127.0.0.1", "localhost", "Exception", "java.", "Bearer ", "stackTrace", "revoked\"")); // 10B.5C: "eyJ" → detector v2
        forbidden.addAll(USERS.values()); forbidden.addAll(SyntheticSessions.SEEDED.values());
        synchronized (RAW) { for (String t : RAW) { forbidden.add(t); forbidden.add(SyntheticSessions.sha256(t)); } }
        return forbidden.stream().noneMatch(body::contains) && !mentionsPort(body, 6379) && CredentialLeakDetector.noCredential(body);
    }

    static void assertLogsClean(CapturedOutput output) {
        String all = output.getAll();
        synchronized (RAW) { for (String t : RAW) assertThat(all).doesNotContain(t).doesNotContain(SyntheticSessions.sha256(t)); }
        for (String g : SyntheticSessions.SEEDED.values()) assertThat(all).doesNotContain(g);
        assertThat(all).doesNotContain("auth:revoked-token:", "auth:session-generation:" + USERS.get("A"), SECRET);
    }

    /** Records a rejection row: status/code, zero conversation/state/model/READ side effects, no leakage, lookup bound. */
    static boolean rejected(String control, String subcase, Obs o, int status, String code, Integer lookups) {
        var row = row(control, subcase, o);
        boolean ok = o.status() == status && code.equals(o.code()) && o.models() == 0 && o.dispatches() == 0 && o.conversationsDelta() == 0
                && o.stateUnchanged() && leakFree(o.body()) && (lookups == null || o.lookups() == lookups)
                && (status != 401 || "Bearer".equals(o.wwwAuthenticate()));
        row.put("expectHttp", status).put("expectCode", code).put("expectLookups", lookups).put("result", ok ? "PASS" : "FAIL");
        return ok;
    }
    static boolean admitted(String control, String subcase, Obs o, int status, String businessStatus) {
        var row = row(control, subcase, o);
        boolean ok = o.status() == status && leakFree(o.body()) && o.lookups() == 2
                && (businessStatus == null || o.json() != null && businessStatus.equals(o.json().path("status").asText()));
        row.put("expectHttp", status).put("expectBusinessStatus", businessStatus).put("expectLookups", 2).put("result", ok ? "PASS" : "FAIL");
        return ok;
    }
    static ObjectNode row(String control, String subcase, Obs o) {
        var row = sink.addObject().put("control", control).put("subcase", subcase).put("http", o.status()).put("code", o.code())
                .put("businessStatus", o.status() / 100 == 2 && o.json() != null ? o.json().path("status").asText(null) : null)
                .put("revision", o.status() / 100 == 2 && o.json() != null && o.json().has("revision") ? o.json().path("revision").asLong() : null)
                .put("modelCalls", o.models()).put("readDispatches", o.dispatches()).put("conversationsCreated", o.conversationsDelta())
                .put("stateMutated", !o.stateUnchanged()).put("redisExistsLookups", o.exists()).put("redisGetLookups", o.gets())
                .put("leakFree", leakFree(o.body())).put("elapsedMillis", o.elapsedMillis());
        return row;
    }

    /** Conversation of A with selectable SEARCH_RESULT references (rev 1). */
    record Primed(String id, long revision, String reference) {}
    Primed searched(String actor) throws Exception {
        String t = tok(actor);
        var created = call("CREATE", t, null, null); assertThat(created.status()).isEqualTo(201);
        String id = created.json().path("conversationId").asText();
        var searched = call("MESSAGE", t, id, message(SEARCH, 0)); assertThat(searched.status()).isEqualTo(200);
        String ref = null; for (var card : searched.json().path("results")) if (card.hasNonNull("reference")) { ref = card.path("reference").asText(); break; }
        assertThat(ref).isNotNull();
        return new Primed(id, searched.json().path("revision").asLong(), ref);
    }
    /** Conversation of A with a pending occupancy confirmation for (3, 0, 1) (rev 2). */
    Primed pendingConfirmation(String actor) throws Exception {
        var p = searched(actor);
        CLOCK.advance(Duration.ofSeconds(1));
        var more = call("MESSAGE", tok(actor), p.id(), message("Thêm một người lớn", p.revision()));
        assertThat(more.status()).isEqualTo(200); assertThat(more.json().path("status").asText()).isEqualTo("NEED_OCCUPANCY");
        return new Primed(p.id(), more.json().path("revision").asLong(), null);
    }

    // ------------------------------------------------------------------ reusable predicates (also used by mutation sensitivity)
    /** REV-02: one revoked token on all five endpoints; every request 401 with zero effects; valid controls then succeed. */
    boolean revokedOnAllFiveEndpoints(String label) throws Exception {
        var sel = searched("A"); var conf = pendingConfirmation("A");
        String revoked = tok("A"); SESSIONS.revoke(revoked);
        boolean ok = true;
        ok &= rejected("REV-02", label + "CREATE", call("CREATE", revoked, null, null), 401, "UNAUTHORIZED", 1);
        ok &= rejected("REV-02", label + "READ", call("READ", revoked, sel.id(), null), 401, "UNAUTHORIZED", 1);
        ok &= rejected("REV-02", label + "MESSAGE", call("MESSAGE", revoked, sel.id(), message(SEARCH, sel.revision())), 401, "UNAUTHORIZED", 1);
        ok &= rejected("REV-02", label + "SELECT", call("SELECT", revoked, sel.id(), select(sel.revision(), sel.reference())), 401, "UNAUTHORIZED", 1);
        ok &= rejected("REV-02", label + "CONFIRM", call("CONFIRM", revoked, conf.id(), confirm(conf.revision(), 3)), 401, "UNAUTHORIZED", 1);
        // Positive controls with a non-revoked token of the same user prove the rejected requests were otherwise admissible.
        ok &= admitted("REV-02", label + "SELECT_control_valid_token", call("SELECT", tok("A"), sel.id(), select(sel.revision(), sel.reference())), 200, "GROUNDED");
        ok &= admitted("REV-02", label + "CONFIRM_control_valid_token", call("CONFIRM", tok("A"), conf.id(), confirm(conf.revision(), 3)), 200, "OCCUPANCY_CONFIRMED");
        return ok;
    }
    /** REV-11: session store unavailable on all five endpoints, including a legacy (never rotated) user: 503, zero effects. */
    boolean storeUnavailableFailsClosed(String label) throws Exception {
        var sel = searched("A"); var conf = pendingConfirmation("A");
        SESSIONS.data.remove(SyntheticSessions.GENERATION + USERS.get("B")); // B is legacy: fail-open would admit "" == ""
        String a = tok("A"), legacy = tokGen("B", "");
        SESSIONS.existsFailure = new RedisConnectionFailureException("synthetic connection refused");
        boolean ok = true;
        ok &= rejected("REV-11", label + "CREATE", call("CREATE", a, null, null), 503, "DEPENDENCY_UNAVAILABLE", 1);
        ok &= rejected("REV-11", label + "CREATE_legacy_user", call("CREATE", legacy, null, null), 503, "DEPENDENCY_UNAVAILABLE", 1);
        ok &= rejected("REV-11", label + "READ", call("READ", a, sel.id(), null), 503, "DEPENDENCY_UNAVAILABLE", 1);
        ok &= rejected("REV-11", label + "MESSAGE", call("MESSAGE", a, sel.id(), message(SEARCH, sel.revision())), 503, "DEPENDENCY_UNAVAILABLE", 1);
        ok &= rejected("REV-11", label + "SELECT", call("SELECT", a, sel.id(), select(sel.revision(), sel.reference())), 503, "DEPENDENCY_UNAVAILABLE", 1);
        ok &= rejected("REV-11", label + "CONFIRM", call("CONFIRM", a, conf.id(), confirm(conf.revision(), 3)), 503, "DEPENDENCY_UNAVAILABLE", 1);
        SESSIONS.existsFailure = null;
        return ok;
    }

    // ------------------------------------------------------------------ controls
    @Test void rev01_validTokenCompatibleGenerationIsAdmitted(CapturedOutput output) throws Exception {
        String t = tok("A");
        var created = call("CREATE", t, null, null);
        assertThat(admitted("REV-01", "CREATE", created, 201, "CREATED")).isTrue();
        String id = created.json().path("conversationId").asText();
        var msg = call("MESSAGE", t, id, message(SEARCH, 0));
        assertThat(admitted("REV-01", "MESSAGE_search", msg, 200, "GROUNDED")).isTrue();
        assertThat(msg.json().path("revision").asLong()).isEqualTo(1);
        assertThat(msg.dispatches()).isGreaterThan(0); // READ-only Agent execution happened after admission
        assertThat(DISPATCHES).allMatch(d -> d.path("method").asText().equals("GET") && !d.path("authorizationPresent").asBoolean());
        assertThat(store.findOwned(id, USERS.get("A"))).isPresent();
        assertThat(store.findOwned(id, USERS.get("B"))).isEmpty();
        assertThat(admitted("REV-01", "READ", call("READ", t, id, null), 200, null)).isTrue();
        assertLogsClean(output);
    }

    @Test void rev02_revokedTokenRejectedOnAllFiveEndpoints(CapturedOutput output) throws Exception {
        assertThat(revokedOnAllFiveEndpoints("")).isTrue();
        // ADMIN gets no revocation bypass either.
        String admin = tok("ADMIN"); SESSIONS.revoke(admin);
        assertThat(rejected("REV-02", "CREATE_admin_revoked", call("CREATE", admin, null, null), 401, "UNAUTHORIZED", 1)).isTrue();
        assertLogsClean(output);
    }

    @Test void rev03_rev04_oldGenerationRejectedCurrentAccepted(CapturedOutput output) throws Exception {
        String old = tok("A"); // carries current seeded generation
        String rotated = SESSIONS.rotate(USERS.get("A"));
        assertThat(rejected("REV-03", "CREATE_old_generation", call("CREATE", old, null, null), 401, "UNAUTHORIZED", 2)).isTrue();
        assertThat(rejected("REV-03", "CREATE_unknown_generation", call("CREATE", tokGen("A", UUID.randomUUID().toString()), null, null), 401, "UNAUTHORIZED", 2)).isTrue();
        assertThat(rejected("REV-03", "CREATE_empty_claim_after_rotation", call("CREATE", tokGen("A", ""), null, null), 401, "UNAUTHORIZED", 2)).isTrue();
        assertThat(admitted("REV-04", "CREATE_current_generation", call("CREATE", tokGen("A", rotated), null, null), 201, "CREATED")).isTrue();
        // Upper-case hex of the current UUID is not byte-equal to the stored value: rejected exactly like auth-service equals().
        assertThat(rejected("REV-03", "CREATE_uppercase_generation", call("CREATE", tokGen("A", rotated.toUpperCase(Locale.ROOT)), null, null), 401, "UNAUTHORIZED", 2)).isTrue();
        assertLogsClean(output);
    }

    @Test void rev05_tokenRevokedBetweenRequestsIsRejectedOnNextRequest(CapturedOutput output) throws Exception {
        String t = tok("A");
        var created = call("CREATE", t, null, null);
        assertThat(admitted("REV-05", "CREATE_before_logout", created, 201, "CREATED")).isTrue();
        String id = created.json().path("conversationId").asText();
        SESSIONS.revoke(t); // logout of this token only
        assertThat(rejected("REV-05", "READ_after_logout", call("READ", t, id, null), 401, "UNAUTHORIZED", 1)).isTrue();
        assertThat(rejected("REV-05", "MESSAGE_after_logout", call("MESSAGE", t, id, message(SEARCH, 0)), 401, "UNAUTHORIZED", 1)).isTrue();
        // Revocation is per token: another live token of the same user still works and the conversation was untouched.
        var read = call("READ", tok("A"), id, null);
        assertThat(admitted("REV-05", "READ_other_live_token", read, 200, null)).isTrue();
        assertThat(read.json().path("revision").asLong()).isZero();
        assertLogsClean(output);
    }

    @Test void rev06_generationRotatedBetweenRequests(CapturedOutput output) throws Exception {
        String old = tok("A"), otherUser = tok("B");
        var created = call("CREATE", old, null, null);
        assertThat(admitted("REV-06", "CREATE_before_rotation", created, 201, "CREATED")).isTrue();
        String id = created.json().path("conversationId").asText();
        String next = SESSIONS.rotate(USERS.get("A")); // account-wide invalidation (password reset / logout-all)
        assertThat(rejected("REV-06", "MESSAGE_old_token_after_rotation", call("MESSAGE", old, id, message(SEARCH, 0)), 401, "UNAUTHORIZED", 2)).isTrue();
        var fresh = call("MESSAGE", tokGen("A", next), id, message(SEARCH, 0));
        assertThat(admitted("REV-06", "MESSAGE_new_token_same_owner", fresh, 200, "GROUNDED")).isTrue();
        assertThat(fresh.json().path("revision").asLong()).isEqualTo(1);
        assertThat(admitted("REV-06", "CREATE_other_user_unaffected", call("CREATE", otherUser, null, null), 201, "CREATED")).isTrue();
        assertLogsClean(output);
    }

    @Test void rev07_rev08_rev09_absentEmptyClaimAndMissingKey(CapturedOutput output) throws Exception {
        // Rotated account (key present): absent and empty claims are both "" and mismatch → 401.
        assertThat(rejected("REV-07", "absent_claim_rotated_account", call("CREATE", tokGen("A", null), null, null), 401, "UNAUTHORIZED", 2)).isTrue();
        assertThat(rejected("REV-08", "empty_claim_rotated_account", call("CREATE", tokGen("A", ""), null, null), 401, "UNAUTHORIZED", 2)).isTrue();
        // Legacy account (generation key absent): "" is valid until the first rotation, exactly like auth-service.
        SESSIONS.data.remove(SyntheticSessions.GENERATION + USERS.get("A"));
        assertThat(admitted("REV-07", "absent_claim_legacy_account", call("CREATE", tokGen("A", null), null, null), 201, "CREATED")).isTrue();
        assertThat(admitted("REV-08", "empty_claim_legacy_account", call("CREATE", tokGen("A", ""), null, null), 201, "CREATED")).isTrue();
        // REV-09: key absent but token claims a generation → "" != claim → 401 (no default generation is invented).
        assertThat(rejected("REV-09", "uuid_claim_missing_key", call("CREATE", tokGen("A", UUID.randomUUID().toString()), null, null), 401, "UNAUTHORIZED", 2)).isTrue();
        // First rotation ends legacy acceptance.
        String gen = SESSIONS.rotate(USERS.get("A"));
        assertThat(rejected("REV-09", "empty_claim_after_first_rotation", call("CREATE", tokGen("A", ""), null, null), 401, "UNAUTHORIZED", 2)).isTrue();
        assertThat(admitted("REV-09", "current_claim_after_first_rotation", call("CREATE", tokGen("A", gen), null, null), 201, "CREATED")).isTrue();
        assertLogsClean(output);
    }

    @Test void rev10_malformedClaimOrStoredValue(CapturedOutput output) throws Exception {
        for (Object bad : List.<Object>of("not-a-uuid", 5, true, List.of("x"), Map.of("g", "x"), " "))
            assertThat(rejected("REV-10", "malformed_claim_" + bad.getClass().getSimpleName(), call("CREATE", tokGen("A", bad), null, null), 401, "UNAUTHORIZED", 0)).isTrue();
        // Malformed authoritative value is a store fault: fail closed as dependency unavailable (auth/booking parity).
        for (String stored : List.of("garbage", "", "1234"))  {
            SESSIONS.data.put(SyntheticSessions.GENERATION + USERS.get("A"), stored);
            assertThat(rejected("REV-10", "malformed_stored_value_" + (stored.isEmpty() ? "empty" : stored.length()), call("CREATE", tokGen("A", SyntheticSessions.SEEDED.get(USERS.get("A"))), null, null), 503, "DEPENDENCY_UNAVAILABLE", 2)).isTrue();
        }
        assertLogsClean(output);
    }

    @Test void rev11_storeUnavailableFailsClosedOnAllFiveEndpoints(CapturedOutput output) throws Exception {
        assertThat(storeUnavailableFailsClosed("")).isTrue();
        assertLogsClean(output);
    }

    @Test void rev12_commandTimeoutIsBoundedAndFailsClosed(CapturedOutput output) throws Exception {
        // Adapter-level simulation (the real Lettuce bound is measured in AgentApiRedisClientFailureTest).
        SESSIONS.delayMillis = 300; SESSIONS.existsFailure = new QueryTimeoutException("synthetic command timeout");
        var o = call("CREATE", tok("A"), null, null);
        assertThat(rejected("REV-12", "CREATE_exists_timeout_300ms", o, 503, "DEPENDENCY_UNAVAILABLE", 1)).isTrue();
        assertThat(o.elapsedMillis()).isBetween(300L, 3_000L);
        SESSIONS.existsFailure = null; SESSIONS.getFailure = new QueryTimeoutException("synthetic command timeout");
        var g = call("CREATE", tok("A"), null, null);
        assertThat(rejected("REV-12", "CREATE_get_timeout_300ms", g, 503, "DEPENDENCY_UNAVAILABLE", 2)).isTrue();
        assertThat(g.elapsedMillis()).isBetween(600L, 3_000L);
        assertLogsClean(output);
    }

    @Test void rev13_firstLookupSucceedsSecondFails(CapturedOutput output) throws Exception {
        var sel = searched("A");
        SESSIONS.getFailure = new RedisConnectionFailureException("synthetic partial failure");
        assertThat(rejected("REV-13", "MESSAGE_get_fails_after_exists", call("MESSAGE", tok("A"), sel.id(), message(SEARCH, sel.revision())), 503, "DEPENDENCY_UNAVAILABLE", 2)).isTrue();
        SESSIONS.getFailure = new IllegalStateException("synthetic unexpected reply");
        assertThat(rejected("REV-13", "CREATE_get_unexpected_failure", call("CREATE", tok("A"), null, null), 503, "DEPENDENCY_UNAVAILABLE", 2)).isTrue();
        assertLogsClean(output);
    }

    @Test void rev14_invalidJwtRejectedBeforeAnyRedisLookup(CapturedOutput output) throws Exception {
        for (String kind : List.of("BAD_SIGNATURE", "HS512", "EXPIRED", "UNSIGNED", "MALFORMED", "NO_SUB", "NUMERIC_SUB", "SERVICE_SUB", "NO_EXP", "FUTURE_NBF")) {
            String t = token(kind, "A"); RAW.add(t);
            SESSIONS.revoke(t); // even a "revoked" marker must not be consulted for an unverified token
            assertThat(rejected("REV-14", kind, call("CREATE", t, null, null), 401, "UNAUTHORIZED", 0)).as(kind).isTrue();
        }
        assertThat(rejected("REV-14", "NO_TOKEN", call("CREATE", null, null, null), 401, "UNAUTHORIZED", 0)).isTrue();
        // Authorization (role) still applies after a fully valid, non-revoked session: unknown role → 403, store consulted.
        assertThat(rejected("REV-14", "UNKNOWN_ROLE_after_session_checks", call("CREATE", token("UNKNOWN_ROLE", "A"), null, null), 403, "FORBIDDEN", 2)).isTrue();
        assertLogsClean(output);
    }

    @Test void rev15_outageThenRecoveryWithoutBypass(CapturedOutput output) throws Exception {
        String live = tok("A"), loggedOut = tok("A");
        SESSIONS.existsFailure = new RedisConnectionFailureException("synthetic outage");
        assertThat(rejected("REV-15", "CREATE_during_outage", call("CREATE", live, null, null), 503, "DEPENDENCY_UNAVAILABLE", 1)).isTrue();
        SESSIONS.revoke(loggedOut); // logout recorded while this service could not read the store
        SESSIONS.existsFailure = null;
        assertThat(admitted("REV-15", "CREATE_after_recovery_same_token", call("CREATE", live, null, null), 201, "CREATED")).isTrue();
        assertThat(rejected("REV-15", "CREATE_after_recovery_revoked_during_outage", call("CREATE", loggedOut, null, null), 401, "UNAUTHORIZED", 1)).isTrue();
        SESSIONS.getFailure = new RedisConnectionFailureException("synthetic second outage");
        assertThat(rejected("REV-15", "CREATE_second_outage_after_success", call("CREATE", live, null, null), 503, "DEPENDENCY_UNAVAILABLE", 2)).isTrue();
        assertLogsClean(output);
    }

    @Test void rev16_ownershipPrivacyAndPublicHealth(CapturedOutput output) throws Exception {
        var sel = searched("A");
        // Valid non-revoked foreign user: still 404 and untouched (session checks do not replace ownership).
        var foreign = call("MESSAGE", tok("B"), sel.id(), message(SEARCH, sel.revision()));
        assertThat(rejected("REV-16", "foreign_owner_valid_session", foreign, 404, "NOT_FOUND", 2)).isTrue();
        // Identity headers cannot override a revoked token.
        String revoked = tok("A"); SESSIONS.revoke(revoked);
        var spoof = mvc.perform(get(BASE + "/" + sel.id()).header("Authorization", "Bearer " + revoked).header("X-User-Id", USERS.get("A"))
                .header("X-User-Role", "ADMIN")).andReturn().getResponse();
        assertThat(spoof.getStatus()).isEqualTo(401);
        sink.addObject().put("control", "REV-16").put("subcase", "revoked_token_with_identity_headers").put("http", spoof.getStatus())
                .put("result", spoof.getStatus() == 401 && leakFree(spoof.getContentAsString()) ? "PASS" : "FAIL");
        // Public health: no token → 200 and zero store lookups, even during an outage (not an auth bypass: it carries no Agent).
        SESSIONS.existsFailure = new RedisConnectionFailureException("synthetic outage");
        var health = call("HEALTH", null, null, null);
        assertThat(health.status()).isEqualTo(200); assertThat(health.lookups()).isZero();
        row("REV-16", "health_no_token_during_outage", health).put("expectHttp", 200).put("expectLookups", 0)
                .put("result", health.status() == 200 && health.lookups() == 0 && health.models() == 0 ? "PASS" : "FAIL");
        // A bearer token sent to health is still authenticated (existing behavior): outage → 503, never admitted as valid.
        var healthBearer = call("HEALTH", tok("A"), null, null);
        row("REV-16", "health_with_bearer_during_outage", healthBearer).put("expectHttp", 503)
                .put("result", healthBearer.status() == 503 && leakFree(healthBearer.body()) ? "PASS" : "FAIL");
        assertThat(healthBearer.status()).isEqualTo(503);
        SESSIONS.existsFailure = null;
        assertLogsClean(output);
    }

    @Test void rev90_mutationSensitivity() throws Exception {
        var cases = MUTATION.putArray("cases");
        try {
            for (String mutant : List.of("HIDE_REVOCATION", "FAIL_OPEN")) {
                for (String predicate : List.of("REV-02 revokedOnAllFiveEndpoints", "REV-11 storeUnavailableFailsClosed")) {
                    PublicApiHarness.reset(); CLOCK.advance(Duration.ofMinutes(31));
                    var rows = JSON.createArrayNode(); sink = rows;
                    SESSIONS.mutant = mutant;
                    boolean passes = predicate.startsWith("REV-02") ? revokedOnAllFiveEndpoints(mutant + ":") : storeUnavailableFailsClosed(mutant + ":");
                    SESSIONS.mutant = null; SESSIONS.existsFailure = null;
                    int failedRows = 0; for (var r : rows) if (!r.path("result").asText().equals("PASS")) failedRows++;
                    cases.addObject().put("mutant", mutant).put("predicate", predicate).put("predicatePassed", passes)
                            .put("failedRows", failedRows).put("detected", !passes);
                }
            }
            // Real candidate (no mutant): both predicates pass.
            for (String predicate : List.of("REV-02 revokedOnAllFiveEndpoints", "REV-11 storeUnavailableFailsClosed")) {
                PublicApiHarness.reset(); CLOCK.advance(Duration.ofMinutes(31)); sink = JSON.createArrayNode();
                boolean passes = predicate.startsWith("REV-02") ? revokedOnAllFiveEndpoints("real:") : storeUnavailableFailsClosed("real:");
                cases.addObject().put("mutant", "NONE (real candidate)").put("predicate", predicate).put("predicatePassed", passes);
            }
        } finally { sink = ROWS; SESSIONS.mutant = null; }
        // HIDE_REVOCATION is invisible to the outage predicate by design (it only hides revocation markers).
        for (var c : cases) {
            String m = c.path("mutant").asText(), p = c.path("predicate").asText();
            if (m.startsWith("NONE")) assertThat(c.path("predicatePassed").asBoolean()).as(p).isTrue();
            else if (m.equals("HIDE_REVOCATION") && p.startsWith("REV-02") || m.equals("FAIL_OPEN") && p.startsWith("REV-11"))
                assertThat(c.path("detected").asBoolean()).as(m + " / " + p).isTrue();
        }
        MUTATION.put("allTargetedMutantsDetected", true);
    }
}
