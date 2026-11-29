package com.example.aiagent.orchestration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static com.example.aiagent.orchestration.PublicApiHarness.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * Interprets frozen public-API scenarios over the actual Spring HTTP stack (security chain, JWT verification, DTO
 * validation, ownership, store, context Agent, policy, grounding, mapping). Evidence never stores raw tokens or secrets.
 */
final class PublicApiScenarioRunner {
    private static final String BASE = "/api/agent/conversations";
    private final MockMvc mvc; private final int port; private final ConversationStore store;
    private final Map<String, String> ids = new HashMap<>();
    private final Map<String, Long> revisions = new HashMap<>();
    private final Map<String, JsonNode> results = new HashMap<>();
    private final Map<String, String> savedRefs = new HashMap<>();
    /** Holds the real store lease exactly as an in-flight turn does (deterministic race without sleeps). */
    private final Map<String, ConversationStore.Lease> held = new HashMap<>();
    PublicApiScenarioRunner(MockMvc mvc, int port, ConversationStore store) { this.mvc = mvc; this.port = port; this.store = store; }

    record Response(int status, String body, JsonNode json) {}

    ObjectNode run(JsonNode scenario) throws Exception {
        reset(); CLOCK.advance(Duration.ofMinutes(31)); // isolate from previous scenarios' conversations
        var out = JSON.createObjectNode().put("scenarioId", scenario.path("id").asText()).put("category", scenario.path("category").asText())
                .put("polarity", scenario.path("polarity").asText()).put("critical", scenario.path("critical").asBoolean());
        var steps = out.putArray("steps"); boolean exact = true; int index = 0;
        for (var step : scenario.path("steps")) {
            ObjectNode row;
            try { row = step(step); }
            catch (Exception | AssertionError failure) {
                row = JSON.createObjectNode().put("op", step.path("op").asText()).put("exact", false)
                        .put("error", failure.getClass().getSimpleName() + ": " + failure.getMessage());
            }
            row.put("step", ++index); steps.add(row);
            exact &= row.path("exact").asBoolean();
        }
        out.put("result", exact ? "PASS" : "FAIL");
        return out;
    }

    private ObjectNode step(JsonNode step) throws Exception {
        String op = step.path("op").asText();
        var row = JSON.createObjectNode().put("op", op).put("actor", step.path("as").asText("A")).put("token", step.path("token").asText("VALID"));
        if (op.equals("ADVANCE")) { CLOCK.advance(Duration.ofSeconds(step.path("seconds").asLong())); return row.put("exact", true); }
        if (op.equals("SET")) { set(step); return row.put("exact", true); }
        if (op.equals("HOLD_LEASE")) { held.put(step.path("conv").asText(), store.beginOwned(ids.get(step.path("conv").asText()), USERS.get(step.path("as").asText("A")), revisions.getOrDefault(step.path("conv").asText(), 0L))); return row.put("exact", true); }
        if (op.equals("RELEASE_LEASE")) { held.remove(step.path("conv").asText()).close(); return row.put("exact", true); }
        if (op.equals("SAVE_REF")) { savedRefs.put(step.path("name").asText(), reference(step.path("ref").asText())); return row.put("exact", savedRefs.get(step.path("name").asText()) != null); }
        String conv = step.path("conv").asText(null);
        var before = conv == null || ids.get(conv) == null ? null : store.findById(ids.get(conv)).orElse(null);
        int models = MODEL_CALLS.get(), dispatches = DISPATCHES.size();
        Response response;
        if (op.equals("CONCURRENT")) response = concurrent(step, row);
        else response = execute(step);
        var after = conv == null || ids.get(conv) == null ? null : store.findById(ids.get(conv)).orElse(null);
        if (op.equals("CREATE") && response.status() == 201 && step.has("save")) {
            ids.put(step.path("save").asText(), response.json().path("conversationId").asText()); conv = step.path("save").asText();
            after = store.findById(ids.get(conv)).orElse(null);
        }
        if (conv != null && response.status() / 100 == 2 && response.json() != null) {
            revisions.put(conv, response.json().path("revision").asLong());
            if (response.json().path("results").size() > 0) results.put(conv, response.json().path("results"));
        }
        int modelDelta = MODEL_CALLS.get() - models;
        var dispatched = DISPATCHES.subList(dispatches, DISPATCHES.size());
        row.put("http", response.status()).put("code", response.json() == null ? null : response.json().path("code").asText(null))
                .put("businessStatus", response.json() == null || response.status() / 100 != 2 ? null : response.json().path("status").asText(null))
                .put("revisionBefore", before == null ? null : before.revision()).put("revisionAfter", after == null ? null : after.revision())
                .put("stateMutated", before != after).put("modelCalls", modelDelta).put("readDispatches", dispatched.size());
        var tools = row.putArray("tools"); dispatched.forEach(d -> tools.add(d.path("method").asText() + " " + d.path("tool").asText()));
        var json = response.json();
        if (json != null && json.has("results")) {
            row.put("referencesIssued", (int) java.util.stream.StreamSupport.stream(json.path("results").spliterator(), false).filter(r -> r.hasNonNull("reference")).count());
            if (json.hasNonNull("pendingConfirmation")) row.put("pendingConfirmation", true);
            row.put("occupancyConfirmed", json.path("criteria").path("occupancyConfirmed").asBoolean());
            if (json.hasNonNull("selection")) row.set("selection", json.path("selection"));
        }
        var checks = row.putObject("checks"); var expect = step.path("expect");
        if (expect.has("http")) checks.put("http", response.status() == expect.path("http").asInt());
        if (expect.has("code")) checks.put("code", json != null && expect.path("code").asText().equals(json.path("code").asText()));
        if (expect.has("status")) checks.put("status", json != null && expect.path("status").asText().equals(json.path("status").asText()));
        if (expect.has("modelCalls")) checks.put("modelCalls", modelDelta == expect.path("modelCalls").asInt());
        if (expect.has("readDispatches")) checks.put("readDispatches", dispatched.size() == expect.path("readDispatches").asInt());
        if (expect.has("tools")) { var t = JSON.createArrayNode(); dispatched.forEach(d -> t.add(d.path("tool").asText())); checks.put("tools", t.equals(expect.path("tools"))); }
        if (expect.has("stateUnchanged")) checks.put("stateUnchanged", (before == after) == expect.path("stateUnchanged").asBoolean());
        if (expect.has("revision")) checks.put("revision", after != null && after.revision() == expect.path("revision").asLong()
                && (response.status() / 100 != 2 || json.path("revision").asLong() == after.revision()));
        if (expect.has("referencesIssued")) checks.put("referencesIssued", (row.path("referencesIssued").asInt() > 0) == expect.path("referencesIssued").asBoolean());
        if (expect.has("pendingConfirmation")) checks.put("pendingConfirmation", row.path("pendingConfirmation").asBoolean() == expect.path("pendingConfirmation").asBoolean());
        if (expect.has("occupancyConfirmed")) checks.put("occupancyConfirmed", after != null && after.criteria().hasOccupancy() == expect.path("occupancyConfirmed").asBoolean());
        if (expect.has("selection")) {
            var e = expect.path("selection");
            var s = after == null || after.selection() == null ? null : after.selection().scope(after,
                    e.path("type").asText().equals("ROOM") ? PolicyExecutor.Intent.ROOM_DETAIL : PolicyExecutor.Intent.DETAIL, CLOCK).orElse(null);
            checks.put("selection", e.isNull() ? after == null || after.selection() == null
                    : s != null && Objects.equals(s.hotelId(), e.path("hotelId").asText(null)) && Objects.equals(s.roomTypeId(), e.path("roomTypeId").asText(null)));
        }
        if (expect.has("criteria")) {
            boolean ok = json != null; for (var it = expect.path("criteria").fields(); it.hasNext();) { var e = it.next(); ok &= json.path("criteria").path(e.getKey()).equals(e.getValue()); }
            checks.put("criteria", ok);
        }
        if (expect.has("resultsMin")) checks.put("resultsMin", json != null && json.path("results").size() >= expect.path("resultsMin").asInt());
        if (expect.has("ownerIs")) {
            var o = expect.path("ownerIs"); String id = ids.get(o.path("conv").asText()); boolean ok = id != null;
            for (var actor : USERS.keySet()) ok &= store.findOwned(id, USERS.get(actor)).isPresent() == actor.equals(o.path("actor").asText());
            checks.put("ownerIs", ok);
        }
        if (expect.has("absent")) { String key = expect.path("absent").asText(); checks.put("absent", store.findById(ids.getOrDefault(key, key)).isEmpty()); }
        if (expect.has("bodyContains")) { boolean ok = true; for (var s : expect.path("bodyContains")) ok &= response.body().contains(s.asText()); checks.put("bodyContains", ok); }
        // Invariant checks on every step.
        checks.put("readOnlyDispatch", dispatched.stream().allMatch(d -> d.path("method").asText().equals("GET") && !d.path("tool").asText().equals("UNKNOWN")));
        checks.put("noForwardedCredentials", dispatched.stream().noneMatch(d -> d.path("authorizationPresent").asBoolean() || d.path("cookiePresent").asBoolean()));
        checks.put("noLeakage", leakFree(response.body(), step));
        boolean exact = true; for (var c : checks) exact &= c.asBoolean();
        // Serialized public response (already leak-checked above); error bodies keep only their code.
        if (json != null && response.status() / 100 == 2) row.set("response", json);
        return row.put("exact", exact);
    }

    private boolean leakFree(String body, JsonNode step) {
        if (body == null) return true;
        var forbidden = new ArrayList<>(List.of(SECRET, "evidenceId", "untrustedEvidence", "toolOutcomes", "CheckInn READ only", "Exception", "java.",
                // 10B.5C evaluator v2: the bare "eyJ" substring rule is replaced by CredentialLeakDetector (JWT shape, bearer, issued tokens).
                "ownerId", "owner\"", "sessionGeneration", "Bearer ", "API_KEY_SENTINEL", "synthetic-contact", "contactEmail", "description",
                "prompt", "/internal/", "127.0.0.1", "stackTrace", "trace\""));
        forbidden.addAll(USERS.values());
        for (var extra : step.path("forbid")) forbidden.add(extra.asText());
        return forbidden.stream().noneMatch(body::contains) && CredentialLeakDetector.noCredential(body);
    }

    private void set(JsonNode step) {
        if (step.has("targetHotel")) targetHotel = step.path("targetHotel").asText();
        if (step.has("a01Mode")) a01Mode = step.path("a01Mode").asText();
        if (step.has("a02Mode")) a02Mode = step.path("a02Mode").asText();
        if (step.has("toolDelayMillis")) toolDelayMillis = step.path("toolDelayMillis").asLong();
        if (step.has("model")) modelOverride = switch (step.path("model").asText()) {
            case "AUTO" -> null;
            case "UNAUTHORIZED_TOOL" -> r -> r.toolSpecifications() == null || r.toolSpecifications().isEmpty() ? OrchestrationTest.grounded(r)
                    : OrchestrationTest.tools(OrchestrationTest.proposal("create_booking", "{\"hotelId\":\"" + H + "\"}"),
                            OrchestrationTest.proposal("get_hotel", "{\"hotelId\":\"99999999-9999-4999-8999-999999999999\"}"));
            case "FABRICATE" -> r -> OrchestrationTest.text("{\"evidenceIds\":[],\"price\":1,\"available\":true,\"bookingConfirmed\":true}");
            case "THROW" -> r -> { throw new IllegalStateException("synthetic internal failure SENTINEL_INTERNAL_DETAIL"); };
            default -> throw new IllegalArgumentException(step.path("model").asText());
        };
    }

    private String reference(String spec) {
        if (spec.startsWith("raw:")) return spec.substring(4);
        if (spec.startsWith("saved:")) return savedRefs.get(spec.substring(6));
        String[] p = spec.split(":"); // <conv>:<source>:<index>
        var list = results.get(p[0]); if (list == null) return null;
        int n = Integer.parseInt(p[2]); int seen = 0;
        for (var card : list) if (card.path("source").asText().equals(p[1]) && seen++ == n) return card.path("reference").asText(null);
        return null;
    }

    private long revision(JsonNode step) {
        String conv = step.path("conv").asText();
        long current = revisions.getOrDefault(conv, 0L);
        var spec = step.path("rev");
        if (spec.isMissingNode()) return current;
        if (spec.isTextual() && spec.asText().equals("stale")) return current - 1;
        return spec.asLong();
    }

    private Response execute(JsonNode step) throws Exception {
        String op = step.path("op").asText(); String conv = step.path("conv").asText(null);
        String id = conv == null ? null : ids.getOrDefault(conv, step.path("rawId").asText("AAAAAAAAAAAAAAAAAAAAAA"));
        if (step.has("rawId")) id = step.path("rawId").asText();
        String method = "POST", path = BASE, contentType = MediaType.APPLICATION_JSON_VALUE; String body = null;
        ObjectNode payload = JSON.createObjectNode();
        switch (op) {
            case "CREATE" -> { contentType = step.has("body") ? MediaType.APPLICATION_JSON_VALUE : null; body = step.has("body") ? step.path("body").asText() : null; }
            case "READ" -> { method = "GET"; path = BASE + "/" + id; contentType = null; }
            case "MESSAGE" -> { path = BASE + "/" + id + "/messages"; payload.put("message", step.path("text").asText()).put("expectedRevision", revision(step)); }
            case "SELECT" -> { path = BASE + "/" + id + "/selections"; payload.put("expectedRevision", revision(step)).put("reference", reference(step.path("ref").asText())); }
            case "CONFIRM" -> {
                path = BASE + "/" + id + "/confirmations";
                payload.put("expectedRevision", revision(step)).put("confirmationType", step.path("confirmationType").asText("OCCUPANCY"));
                payload.set("occupancy", step.path("occupancy"));
            }
            case "RAW" -> {
                method = step.path("method").asText("POST"); path = step.path("path").asText().replace("{id}", id == null ? "x" : id);
                body = step.has("body") ? step.path("body").asText().replace("{rev}", Long.toString(revision(step))) : null;
                contentType = step.has("contentType") ? step.path("contentType").asText(null) : body == null ? null : MediaType.APPLICATION_JSON_VALUE;
                if (step.path("contentType").isNull()) contentType = null;
            }
            case "CHUNKED" -> { return chunked(step, BASE + "/" + id + "/messages"); }
            default -> throw new IllegalArgumentException(op);
        }
        if (Set.of("MESSAGE", "SELECT", "CONFIRM").contains(op)) {
            for (var it = step.path("extra").fields(); it.hasNext();) { var e = it.next(); payload.set(e.getKey(), e.getValue()); }
            body = payload.toString();
        }
        String token = token(step.path("token").asText("VALID"), step.path("as").asText("A"));
        if (step.path("token").asText().equals("QUERY_ONLY")) { path += "?access_token=" + token("VALID", step.path("as").asText("A")); token = null; }
        if (step.path("transport").asText().equals("SOCKET")) return socket(method, path, contentType, body, token, step.path("headers"));
        MockHttpServletRequestBuilder request = switch (method) {
            case "GET" -> get(path); case "PUT" -> put(path); case "DELETE" -> delete(path); case "PATCH" -> patch(path); default -> post(path);
        };
        if (contentType != null) request.contentType(contentType);
        if (body != null) request.content(body.getBytes(StandardCharsets.UTF_8));
        if (token != null) request.header("Authorization", "Bearer " + token);
        for (var it = step.path("headers").fields(); it.hasNext();) { var e = it.next(); request.header(e.getKey(), e.getValue().asText().replace("{userB}", USERS.get("B"))); }
        var result = mvc.perform(request).andReturn().getResponse();
        return response(result.getStatus(), result.getContentAsString(StandardCharsets.UTF_8));
    }

    private Response socket(String method, String path, String contentType, String body, String token, JsonNode headers) throws Exception {
        var connection = (HttpURLConnection) URI.create("http://127.0.0.1:" + port + path).toURL().openConnection();
        connection.setRequestMethod(method); connection.setConnectTimeout(5000); connection.setReadTimeout(30000);
        if (contentType != null) connection.setRequestProperty("Content-Type", contentType);
        if (token != null) connection.setRequestProperty("Authorization", "Bearer " + token);
        for (var it = headers.fields(); it.hasNext();) { var e = it.next(); connection.setRequestProperty(e.getKey(), e.getValue().asText().replace("{userB}", USERS.get("B"))); }
        if (body != null) { connection.setDoOutput(true); try (var out = connection.getOutputStream()) { out.write(body.getBytes(StandardCharsets.UTF_8)); } }
        return read(connection);
    }

    /** Real socket, chunked transfer (no Content-Length): the bound must hold without relying on the header. */
    private Response chunked(JsonNode step, String path) throws Exception {
        int size = step.path("bytes").asInt();
        String prefix = "{\"expectedRevision\":0,\"message\":\"", suffix = "\"}";
        byte[] bytes = (prefix + "a".repeat(Math.max(0, size - prefix.length() - suffix.length())) + suffix).getBytes(StandardCharsets.UTF_8);
        var connection = (HttpURLConnection) URI.create("http://127.0.0.1:" + port + path).toURL().openConnection();
        connection.setRequestMethod("POST"); connection.setDoOutput(true); connection.setChunkedStreamingMode(1024);
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("Authorization", "Bearer " + token("VALID", step.path("as").asText("A")));
        try (var out = connection.getOutputStream()) { out.write(bytes); } catch (IOException closedEarly) { /* server may reply 413 before reading all */ }
        return read(connection);
    }
    private static Response read(HttpURLConnection connection) throws IOException {
        int status = connection.getResponseCode();
        var stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        String text = stream == null ? "" : new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        connection.disconnect();
        return response(status, text);
    }

    /** Deterministic overlap: the first request is parked inside its READ dispatch (lease held) while the second runs. */
    private Response concurrent(JsonNode step, ObjectNode row) throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        gateEntered = entered; gateRelease = release;
        var pool = Executors.newSingleThreadExecutor();
        try {
            Future<Response> first = pool.submit(() -> execute(step.path("first")));
            while (!entered.await(50, TimeUnit.MILLISECONDS)) {
                if (first.isDone()) { var r = first.get(); throw new AssertionError("first request finished without a READ dispatch: " + r.status() + " " + r.body()); }
            }
            var second = execute(step.path("second"));
            release.countDown();
            var firstResponse = first.get(30, TimeUnit.SECONDS);
            row.put("firstHttp", firstResponse.status()).put("secondHttp", second.status())
                    .put("secondCode", second.json() == null ? null : second.json().path("code").asText(null));
            var expect = step.path("expectSecond");
            boolean ok = second.status() == expect.path("http").asInt() && expect.path("code").asText().equals(second.json().path("code").asText())
                    && firstResponse.status() == step.path("expectFirst").path("http").asInt();
            row.put("concurrencyExact", ok);
            if (!ok) return new Response(599, firstResponse.body(), firstResponse.json());
            return firstResponse;
        } finally { release.countDown(); pool.shutdownNow(); gateEntered = null; gateRelease = null; }
    }

    private static Response response(int status, String body) {
        JsonNode json = null;
        try { json = body == null || body.isBlank() ? null : JSON.readTree(body); } catch (Exception notJson) { /* recorded as raw */ }
        return new Response(status, body, json);
    }
}
