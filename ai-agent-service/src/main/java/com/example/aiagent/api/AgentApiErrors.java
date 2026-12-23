package com.example.aiagent.api;

import com.example.aiagent.orchestration.PublicAgentApplication;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import org.slf4j.*;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * CheckInn error envelope (timestamp/status/error/code/message/path/retryable/requestId). Fixed messages only: never exception
 * text, stack traces, owner identity, foreign conversation state or revision. Missing and foreign conversations share 404.
 */
@Component
@RestControllerAdvice
class AgentApiErrors {
    private static final Logger log = LoggerFactory.getLogger(AgentApiErrors.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    static final Map<String, String> MESSAGES = Map.ofEntries(
            Map.entry("UNAUTHORIZED", "A valid user token is required"), Map.entry("FORBIDDEN", "You are not allowed to do this"),
            Map.entry("NOT_FOUND", "Conversation not found"), Map.entry("STALE_REVISION", "Conversation revision is stale; reload the conversation"),
            Map.entry("SESSION_BUSY", "Conversation is processing another request"), Map.entry("CONVERSATION_LIMIT", "Too many active conversations"),
            Map.entry("CAPACITY_EXHAUSTED", "Conversation capacity is temporarily exhausted"), Map.entry("AGENT_DISABLED", "Agent is disabled"),
            Map.entry("SELECTION_NOT_ADMITTED", "Selection reference is not valid for the current conversation state"),
            Map.entry("CONFIRMATION_NOT_ADMITTED", "Confirmation does not match the current pending confirmation"),
            Map.entry("REQUEST_SUPERSEDED", "A newer message for this conversation replaced this request"),
            Map.entry("INVALID_REQUEST", "Invalid request"), Map.entry("MALFORMED_JSON", "Malformed JSON request body"),
            Map.entry("UNKNOWN_FIELD", "Request contains unsupported fields"), Map.entry("VALIDATION_ERROR", "Request validation failed"),
            Map.entry("PAYLOAD_TOO_LARGE", "Request body is too large"), Map.entry("UNSUPPORTED_MEDIA_TYPE", "Content-Type must be application/json"),
            Map.entry("METHOD_NOT_ALLOWED", "Method not allowed"), Map.entry("UNAVAILABLE", "Service temporarily unavailable"), Map.entry("DEPENDENCY_UNAVAILABLE", "Service temporarily unavailable"),
            Map.entry("INTERNAL_ERROR", "Internal server error"),
            Map.entry("NO_CANDIDATES", "No sight was found in the requested area"),
            Map.entry("PLANNER_BUSY", "The itinerary planner is busy; try again shortly"),
            Map.entry("PLACES_UNAVAILABLE", "Place data is temporarily unavailable; try again shortly"),
            Map.entry("WRITE_DISABLED", "Booking changes through the agent are disabled"),
            Map.entry("UNAUTHENTICATED", "Your session is no longer valid; sign in again"));

    static int status(PublicAgentApplication.Reason reason) {
        return switch (reason) {
            case NOT_FOUND -> 404;
            case STALE_REVISION, SESSION_BUSY, SELECTION_NOT_ADMITTED, CONFIRMATION_NOT_ADMITTED, REQUEST_SUPERSEDED -> 409;
            case CONVERSATION_LIMIT -> 429;
            case INVALID_REQUEST -> 400;
            case AGENT_DISABLED, CAPACITY_EXHAUSTED, UNAVAILABLE -> 503;
            case WRITE_DISABLED -> 403;
            case UNAUTHENTICATED -> 401;
        };
    }

    Map<String, Object> body(HttpServletRequest request, HttpServletResponse response, int status, String code) {
        var reason = HttpStatus.resolve(status);
        var body = new LinkedHashMap<String, Object>();
        body.put("timestamp", Instant.now().toString()); body.put("status", status);
        body.put("error", reason == null ? "Request failed" : reason.getReasonPhrase()); body.put("code", code);
        body.put("message", MESSAGES.getOrDefault(code, "Request failed")); body.put("path", request.getRequestURI());
        // Phase 6A: advice for a user-initiated retry of the same request only (fixed table; unknown code = false).
        body.put("retryable", com.example.aiagent.orchestration.RetryClassification.errorCode(code));
        String id = response.getHeader("X-Request-ID");
        body.put("requestId", id != null && id.matches("[A-Za-z0-9_-]{1,64}") ? id : UUID.randomUUID().toString());
        return body;
    }

    void write(HttpServletRequest request, HttpServletResponse response, int status, String code) throws IOException {
        var body = body(request, response, status, code);
        response.setStatus(status); response.setCharacterEncoding("UTF-8"); response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader("X-Request-ID", body.get("requestId").toString()); response.setHeader("Cache-Control", "no-store");
        response.getOutputStream().write(JSON.writeValueAsBytes(body));
    }

    private ResponseEntity<Map<String, Object>> respond(HttpServletRequest request, HttpServletResponse response, int status, String code) {
        var body = body(request, response, status, code);
        return ResponseEntity.status(status).header("Cache-Control", "no-store").contentType(MediaType.APPLICATION_JSON).body(body);
    }

    @ExceptionHandler(PublicAgentApplication.Rejected.class)
    ResponseEntity<Map<String, Object>> rejected(PublicAgentApplication.Rejected rejected, HttpServletRequest request, HttpServletResponse response) {
        log.info("agent_api outcome=REJECTED reason={}", rejected.reason());
        return respond(request, response, status(rejected.reason()), rejected.reason().name());
    }
    /** Itinerary planner: the envelope gains {@code fields} (request field name to fixed message) for validation errors. */
    @ExceptionHandler(com.example.aiagent.itinerary.PlanningRejected.class)
    ResponseEntity<Map<String, Object>> planningRejected(com.example.aiagent.itinerary.PlanningRejected rejected, HttpServletRequest request, HttpServletResponse response) {
        int status = rejected.code().status();
        var body = body(request, response, status, rejected.code().name());
        if (!rejected.fields().isEmpty()) body.put("fields", rejected.fields());
        return ResponseEntity.status(status).header("Cache-Control", "no-store").contentType(MediaType.APPLICATION_JSON).body(body);
    }

    /** Conversation store (Redis) outage: fail closed like the session store, never 2xx, never 404. */
    @ExceptionHandler(com.example.aiagent.orchestration.ConversationStoreUnavailable.class)
    ResponseEntity<Map<String, Object>> storeUnavailable(com.example.aiagent.orchestration.ConversationStoreUnavailable unavailable,
            HttpServletRequest request, HttpServletResponse response) {
        log.warn("agent_api outcome=DEPENDENCY_UNAVAILABLE dependency=conversation_store category={}", unavailable.category());
        return respond(request, response, 503, "DEPENDENCY_UNAVAILABLE");
    }
    @ExceptionHandler(AgentApiRequests.Invalid.class)
    ResponseEntity<Map<String, Object>> invalid(AgentApiRequests.Invalid invalid, HttpServletRequest request, HttpServletResponse response) {
        return respond(request, response, 400, invalid.code());
    }
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<Map<String, Object>> mediaType(HttpServletRequest request, HttpServletResponse response) {
        return respond(request, response, 415, "UNSUPPORTED_MEDIA_TYPE");
    }
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<Map<String, Object>> method(HttpServletRequest request, HttpServletResponse response) {
        return respond(request, response, 405, "METHOD_NOT_ALLOWED");
    }
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, Object>> unreadable(HttpServletRequest request, HttpServletResponse response) {
        return respond(request, response, 400, "MALFORMED_JSON");
    }
    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<Map<String, Object>> noResource(HttpServletRequest request, HttpServletResponse response) {
        return respond(request, response, 404, "NOT_FOUND");
    }
    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, Object>> unexpected(Exception failure, HttpServletRequest request, HttpServletResponse response) {
        // Category only: never the message, arguments, body, token or stack trace.
        log.warn("agent_api outcome=INTERNAL_ERROR category={}", failure.getClass().getSimpleName());
        return respond(request, response, 500, "INTERNAL_ERROR");
    }
}
