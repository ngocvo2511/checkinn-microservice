package com.example.aiagent.api;

import com.example.aiagent.orchestration.PublicAgentApplication;
import com.example.aiagent.orchestration.PublicAgentView;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.*;

/**
 * Synchronous authenticated Agent API. The owner is the verified JWT subject only; no body/query/header identity is read.
 * Path is /api/agent (not /api/v1/agent): the Gateway already routes /api/v1/** to hotel-service.
 */
@RestController
@RequestMapping(path = "/api/agent/conversations", produces = MediaType.APPLICATION_JSON_VALUE)
class AgentApiController {
    private static final String ID = "[A-Za-z0-9_-]{22}";
    private final PublicAgentApplication application;
    AgentApiController(PublicAgentApplication application) { this.application = application; }

    @PostMapping
    ResponseEntity<PublicAgentView.Conversation> create(@AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
            @RequestBody(required = false) byte[] body) throws HttpMediaTypeNotSupportedException {
        if (body != null && body.length > 0 && (contentType == null || !MediaType.APPLICATION_JSON.isCompatibleWith(MediaType.parseMediaType(contentType))))
            throw new HttpMediaTypeNotSupportedException("JSON required");
        AgentApiRequests.emptyCreate(body);
        return respond(HttpStatus.CREATED, application.create(owner(jwt)));
    }

    @GetMapping("/{conversationId}")
    ResponseEntity<PublicAgentView.Conversation> read(@AuthenticationPrincipal Jwt jwt, @PathVariable String conversationId) {
        return respond(HttpStatus.OK, application.read(owner(jwt), id(conversationId)));
    }

    /** Phase 9: the owner closes the conversation (204, no body); missing/foreign/expired is the same 404 as GET. */
    @DeleteMapping("/{conversationId}")
    ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable String conversationId) {
        String owner = owner(jwt), id = id(conversationId);
        application.delete(owner, id);
        return ResponseEntity.noContent().header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }

    @PostMapping(path = "/{conversationId}/messages", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PublicAgentView.Conversation> message(@AuthenticationPrincipal Jwt jwt, @PathVariable String conversationId, @RequestBody byte[] body) {
        String owner = owner(jwt), id = id(conversationId);
        var request = AgentApiRequests.message(body);
        return respond(HttpStatus.OK, application.message(owner, id, request.expectedRevision(), request.message()));
    }

    @PostMapping(path = "/{conversationId}/selections", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PublicAgentView.Conversation> select(@AuthenticationPrincipal Jwt jwt, @PathVariable String conversationId, @RequestBody byte[] body) {
        String owner = owner(jwt), id = id(conversationId);
        var request = AgentApiRequests.selection(body);
        return respond(HttpStatus.OK, application.select(owner, id, request.expectedRevision(), request.reference()));
    }

    @PostMapping(path = "/{conversationId}/confirmations", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PublicAgentView.Conversation> confirm(@AuthenticationPrincipal Jwt jwt, @PathVariable String conversationId, @RequestBody byte[] body) {
        String owner = owner(jwt), id = id(conversationId);
        return respond(HttpStatus.OK, switch (AgentApiRequests.confirmation(body)) {
            case AgentApiRequests.OccupancyConfirmation r -> application.confirmOccupancy(owner, id, r.expectedRevision(), r.adults(), r.children(), r.rooms());
            case AgentApiRequests.StayDatesConfirmation r -> application.confirmStayDates(owner, id, r.expectedRevision(), r.checkIn(), r.checkOut());
            case AgentApiRequests.DestinationConfirmation r -> application.confirmDestination(owner, id, r.expectedRevision(), r.cityName());
            case AgentApiRequests.FiltersConfirmation r -> application.confirmFilters(owner, id, r.expectedRevision(), r.accommodationTypes(), r.amenityCodes());
            case AgentApiRequests.CancelBookingConfirmation r -> application.confirmCancelBooking(owner, id, r.expectedRevision(), r.confirmationId(), bearer(jwt));
            case AgentApiRequests.CreateBookingConfirmation r -> application.confirmCreateBooking(owner, id, r.expectedRevision(), r.confirmationId(),
                    r.contact(), r.acceptedCancellationPolicyVersion(), bearer(jwt));
        });
    }

    /** Phase 7: typed READ without NLU; the target is the current selection or a current opaque reference only. */
    @PostMapping(path = "/{conversationId}/reads", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PublicAgentView.Conversation> read(@AuthenticationPrincipal Jwt jwt, @PathVariable String conversationId, @RequestBody byte[] body) {
        String owner = owner(jwt), id = id(conversationId);
        var request = AgentApiRequests.read(body);
        // Phase 8: personal types use the caller's own bearer for this request only (never stored).
        var bearer = request.readType().personal() ? bearer(jwt) : null;
        return respond(HttpStatus.OK, application.read(owner, id, request.expectedRevision(), request.readType(), request.reference(), bearer));
    }

    /** Phase 8: the verified bearer of this request, passed by value to personal booking calls only. */
    private static com.example.aiagent.tools.UserBearer bearer(Jwt jwt) { return com.example.aiagent.tools.UserBearer.of(jwt.getTokenValue()); }
    /** Validated by the decoder (canonical UUID {@code sub}); normalized so owner comparison is exact. */
    private static String owner(Jwt jwt) { return UUID.fromString(jwt.getSubject()).toString(); }
    private static String id(String value) {
        if (value == null || !value.matches(ID)) throw PublicAgentApplication.notFound();
        return value;
    }
    private static ResponseEntity<PublicAgentView.Conversation> respond(HttpStatus status, PublicAgentView.Conversation body) {
        return ResponseEntity.status(status).header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }
}
